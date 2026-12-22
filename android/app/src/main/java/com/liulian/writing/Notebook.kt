package com.liulian.writing

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ExportFormat { TXT, MARKDOWN, CHAPTERS, JSON }

internal class Vault(app: android.content.Context, images: Boolean = false, extensions: Boolean = false) {
    private val prefs = app.getSharedPreferences(when { extensions -> "extensions"; images -> "image-model"; else -> "models" }, 0)
    private val alias = when { extensions -> "novel.extensions.v1"; images -> "novel.image.v1"; else -> "novel.model.v1" }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun save(r: ModelBook) = store(r.encode())
    fun load(): ModelBook = read()?.let { ModelBook.decode(it) } ?: ModelBook()
    fun clear() = check(prefs.edit().remove("route").commit())
    fun store(json: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = json.toByteArray()
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(bytes), Base64.NO_WRAP)
        check(prefs.edit().putString("route", encrypted).commit())
    }
    fun read(): JSONObject? {
        val bytes = Base64.decode(prefs.getString("route", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }
}

private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
class Notebook(private val app: Application) : AndroidViewModel(app) {
    internal val paper = PaperStore(app, viewModelScope)
    internal val harness = Harness(app, viewModelScope)
    private val vault = Vault(app)
    private val file = AtomicFile(File(app.filesDir, "library.json"))
    private val queue = Channel<Library>(Channel.CONFLATED)
    private val events = Channel<String>(Channel.BUFFERED)
    val notices = events.receiveAsFlow()
    var library by mutableStateOf(Library()); private set
    val book get() = library.book
    internal val writingLog = WritingLog()
    var ready by mutableStateOf(false); private set
    var loadError by mutableStateOf(false); private set
    var saveError by mutableStateOf(false); private set
    internal var models by mutableStateOf(ModelBook()); private set
    val route get() = models.route
    var busy by mutableStateOf(false); private set
    var partial by mutableStateOf(""); private set
    internal var chatOrigin: Page? = null
    var steps by mutableStateOf(emptyList<String>()); private set
    var error by mutableStateOf(""); private set
    var exporting: Pair<Book, ExportFormat>? = null
    private var run: Job? = null
    private var client: ModelClient? = null
    init {
        reload()
        // Complete pending writes even if the activity is finished during a save.
        writer.launch {
            for (snapshot in queue) {
                saveError = runCatching {
                    val bytes = snapshot.encode().toByteArray()
                    val out = file.startWrite()
                    try { out.write(bytes); file.finishWrite(out) }
                    catch (e: Exception) { file.failWrite(out); throw e }
                }.isFailure
            }
        }
    }
    fun reload() {
        loadError = false
        viewModelScope.launch {
            try {
                library = withContext(Dispatchers.IO) {
                    if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) Library()
                    else decodeLibrary(file.readFully().toString(Charsets.UTF_8))
                }
                withContext(Dispatchers.IO) { runCatching { app.pruneAttachments(library) } }
                models = withContext(Dispatchers.IO) { runCatching { vault.load() }.getOrElse { notify("请重新设置模型凭据"); ModelBook() } }
                withContext(Dispatchers.IO) { harness.restore() }
                withContext(Dispatchers.IO) { runCatching { writingLog.restore(app) } }
                ready = true
            } catch (_: Exception) { loadError = true }
        }
    }
    fun notify(text: String) { events.trySend(text) }
    fun save(value: Library = library, now: Boolean = false) {
        if (!ready) return
        if (value.book.id != book.id || value.book.chat.id != book.chat.id) {
            if (busy) return notify("请先停止生成再切换作品或对话")
            error = ""
        }
        library = value
        pending?.cancel()
        if (now) {
            queue.trySend(value)
            writingLog.flush(app)
        } else pending = viewModelScope.launch {
            delay(450)
            queue.trySend(value)
            writingLog.flush(app)
        }
    }
    private var pending: Job? = null
    override fun onCleared() {
        client?.stop()
        if (ready) {
            queue.trySend(library)
            writingLog.flush(app)
        }
        queue.close()
    }
    fun edit(b: Book) {
        val now = System.currentTimeMillis()
        val updated = library.recordEdit(b, now)
        if (ready) recordWriting(library, updated, now)
        save(updated)
    }
    val cards get() = library.availableCards
    val boundCards get() = cards.resolve(book.chat.cardIds)
    fun saveCard(card: WritingCard) = save(library.upsert(card), true)
    fun deleteCard(card: WritingCard) = save(library.withoutCard(card), true)
    fun bindCard(card: WritingCard) {
        if (cards.any { it.id == card.id }) edit(book.withChat(book.chat.bind(card.id)))
    }
    fun unbindCard(id: String) = edit(book.withChat(book.chat.copy(cardIds = book.chat.cardIds - id)))
    fun linkChapters(owner: Book, ids: List<String>) {
        if (busy || !book.sameChat(owner) || book.chapter.id != owner.chapter.id) return
        val next = book.withLinkedChapters(ids)
        if (next !== book) save(library.select(next), now = true)
    }
    fun retry(message: Message) {
        if (busy) return notify("请先停止生成")
        // Keep the visible selection, never silently re-link a discarded future chapter.
        val target = if (book.chat.hasDraft) Chat(chapterIds = book.chat.chapterIds) else book.chat
        val ids = cards.resolve(message.cardIds).map { it.id }
        edit(book.withChat(target.copy(draft = message.text, cardIds = ids, files = message.files)))
        if (ids.size != message.cardLabels.size) notify("部分卡片已删除，请重新选择")
    }
    fun ask(prompt: String) {
        if (busy) return notify("请先停止生成")
        if (book.chat.hasDraft) newChat()
        draft(prompt)
    }
    fun draft(text: String) = edit(book.withChat(book.chat.copy(draft = text)))
    fun newChat() { if (!busy && book.chat.canStartNew) edit(book.withChat(Chat())) }
    var savingSettings by mutableStateOf(false); private set
    internal fun configure(r: ModelBook, done: () -> Unit) {
        if (savingSettings) return
        savingSettings = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { vault.save(r) }
                models = r; done()
            } catch (_: Exception) { notify("安全存储失败，设置未更改") }
            finally { savingSettings = false }
        }
    }
    fun stop() { run?.cancel(); client?.stop() }
    fun send(approvedFiles: List<ChatFile> = emptyList()) {
        if (busy) return
        if (harness.progress.isNotEmpty()) return notify("请等待环境安装完成")
        val snapshot = book
        if (snapshot.chat.files != approvedFiles) return notify("请重新确认本轮附件")
        val bound = boundCards
        if (bound.size != snapshot.chat.cardIds.size) return notify("卡片不可用，请重新选择")
        if (bound.sumOf { it.body.length.toLong() } > 32000) return notify("卡片总长超过 32000 字，请减少本轮卡片")
        val prompt = snapshot.chat.requestText(bound)
        if (prompt.isEmpty() || route.model.isBlank() || route.key.isBlank()) return
        val model = route
        val prefs = library.style
        val http = ModelClient(model)
        client = http; busy = true; partial = ""; steps = emptyList(); error = ""
        edit(snapshot.submitted(bound))
        run = viewModelScope.launch {
            val owner = coroutineContext.job
            fun update(block: () -> Unit) { viewModelScope.launch { if (owner.isActive && busy) block() } }
            var usage = snapshot.chat.usage
            var windowError = ""
            var answer = ""
            val outputs = mutableListOf<ChatFile>()
            try {
                answer = withTimeout(30 * 60_000L) {
                    val sourcePage = chatOrigin
                    val status = harness.status
                    val selectedPaper = paper.kind.name
                    val media = withContext(Dispatchers.IO) { app.prepareMedia(snapshot.chat.files) }
                    val tools = withContext(Dispatchers.IO) {
                        readExtensions(app).forTurn(DeviceTools(app, snapshot, sourcePage, status, selectedPaper, model.model))
                    }
                    suspend fun complete(request: String, stream: Boolean): String {
                        val response = http.request(request) { text -> if (stream) update { partial = text } }
                        usage = usage.record(JSONObject(response))
                        return response
                    }
                    fun progress(step: String) = update { steps = steps + step }
                    val input = withContext(Dispatchers.IO) {
                        val plan = snapshot.readingPlan(prompt, model.contextLimit)
                        val digest = plan.digest(model.model, ::progress) { complete(it, false) }
                        tools.attach(snapshot.agentInput(model, prefs, prompt, digest, plan.promptOverflow))
                    }
                    var compressed = false
                    harness.turn(input, ::progress, { file ->
                        require(outputs.size < 4); outputs.add(file)
                    }, { call -> tools.invoke(call, harness::confirm) }) { request ->
                        update { partial = "" }
                        val fitted = try {
                            fitWindow(request, model.contextLimit, media.count) {
                                if (!compressed) progress("已压缩本轮上下文 · 原稿和记录不变")
                                compressed = true
                            }
                        } catch (e: ContextTooLarge) { windowError = e.message.orEmpty(); throw e }
                        complete(media.attachTo(fitted), true)
                    }
                }
            } catch (_: TimeoutCancellationException) { error = "生成超时" }
            catch (_: CancellationException) { error = "已停止生成" }
            catch (e: ContextTooLarge) { error = e.message.orEmpty() }
            catch (e: AttachmentException) { error = e.message ?: "附件读取失败，请重新添加" }
            catch (_: Exception) { error = windowError.ifBlank { http.failure ?: "DSH 未能完成本轮，请确认模型支持工具调用" } }
            finally {
                http.stop()
                val result = answer.ifBlank { partial }
                val origin = library.books.firstOrNull { it.id == snapshot.id }
                val chat = origin?.chats?.firstOrNull { it.id == snapshot.chat.id }
                if (chat != null) {
                    val next = chat.copy(usage = usage, messages = chat.messages + Message(false, result.ifBlank { error }, steps, error.isNotEmpty(), snapshot.chapter.id,
                        files = if (error.isEmpty()) outputs.toList() else emptyList(), contextIds = snapshot.chat.chapterIds))
                    save(library.copy(books = library.books.map { b -> if (b.id != origin.id) b else b.copy(chats = b.chats.map { if (it.id == next.id) next else it }) }), true)
                }
                busy = false; client = null; partial = ""; steps = emptyList()
            }
        }
    }
    fun attach(file: ChatFile) {
        val chat = book.chat
        if (chat.files.size >= 4) return notify("每轮最多添加 4 个文件")
        if (chat.files.any { it.name.equals(file.name, true) }) return notify("已有同名附件，请先移除")
        edit(book.withChat(chat.copy(files = chat.files + file)))
    }
    fun detach(file: ChatFile) = edit(book.withChat(book.chat.copy(files = book.chat.files - file)))
    fun pickAttachment(uri: Uri, bookId: String, chatId: String) = viewModelScope.launch {
        if (importing) return@launch
        importing = true
        try {
            val file = withContext(Dispatchers.IO) { app.readAttachment(uri) }
            if (book.id == bookId && book.chat.id == chatId) attach(file) else notify("作品或对话已切换，请重新添加附件")
        } catch (e: AttachmentException) { notify(e.message ?: "附件读取失败") }
        catch (_: Exception) { notify("附件读取失败，请检查权限和可用空间") }
        finally { importing = false }
    }
    var fileToSave: ChatFile? = null
    fun saveAttachment(uri: Uri?) {
        val file = fileToSave
        fileToSave = null
        if (uri == null) return
        if (file == null) return notify("请重新选择要保存的文件")
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    app.saveAttachment(file, uri)
                }
                notify("已保存 ${file.name}")
            } catch (_: Exception) { notify("保存失败，请检查文件权限和空间") }
        }
    }
    var incoming by mutableStateOf<Book?>(null); private set
    var backup = false; private set
    var importing by mutableStateOf(false); private set
    fun cancelImport() { incoming = null }
    fun acceptImport(reference: Boolean, finalize: Boolean) {
        val source = incoming ?: return
        if (busy) return
        val next = when {
            reference -> book.addReference(source)
            finalize -> source.copy(chapters = source.chapters.map { it.copy(finalized = it.body.isNotBlank()) } +
                Chapter(title = source.nextChapterTitle()), current = source.chapters.size)
            else -> source
        }
        save(library.select(next), true)
        cancelImport()
        notify(if (reference) "已加入《${next.title}》的知识库" else "已导入《${next.title}》 · ${next.chapters.size} 章")
    }
    fun importFile(uri: Uri) = viewModelScope.launch {
        if (importing) return@launch
        importing = true
        try {
            val imported = withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "导入作品.txt"
                if (name.endsWith(".epub", true)) return@withContext epub(checkNotNull(resolver.openInputStream(uri)), name) to false
                val json = name.endsWith(".json", true)
                val limit = if (json) 16_000_000 else 4_000_000
                val content = checkNotNull(resolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val chars = CharArray(8192)
                    buildString {
                        while (true) {
                            val n = reader.read(chars); if (n < 0) break
                            require(length + n <= limit); append(chars, 0, n)
                        }
                    }
                }
                importBook(content, name) to json
            }
            backup = imported.second
            incoming = imported.first
        } catch (_: Exception) { notify("导入失败，请检查格式及大小：UTF-8 TXT、Markdown、无加密 EPUB 或本应用作品 JSON") }
        finally { importing = false }
    }
    fun exportFile(uri: Uri?) {
        val (target, format) = exporting ?: return notify("请重新选择要导出的作品")
        exporting = null
        if (uri == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val stream = checkNotNull(app.contentResolver.openOutputStream(uri, "wt"))
                    if (format == ExportFormat.CHAPTERS) target.exportChapters(stream)
                    else stream.bufferedWriter().use { it.write(when (format) {
                        ExportFormat.CHAPTERS -> error("需要 ZIP 输出流")
                        ExportFormat.JSON -> target.json().toString()
                        ExportFormat.MARKDOWN -> target.markdown()
                        ExportFormat.TXT -> target.txt()
                    }) }
                }
                notify("已导出《${target.title}》")
            } catch (_: Exception) { notify("导出失败，请检查可用空间及文件权限") }
        }
    }
}
