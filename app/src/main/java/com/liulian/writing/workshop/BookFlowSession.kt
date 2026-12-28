package com.liulian.writing

import android.app.Application
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** 尚未确认的想法和模型备选稿及章节草稿只存本机而不写入书库 */
internal class BookFlowSession(app: Application) : AndroidViewModel(app) {
    private val file = AtomicFile(File(app.filesDir, "book-flows.json"))
    private val saves = Channel<List<BookFlowDraft>>(Channel.CONFLATED)
    var drafts by mutableStateOf(emptyList<BookFlowDraft>())
        private set

    val draft
        get() = drafts.first()

    var readError by mutableStateOf(false)
        private set

    var saveError by mutableStateOf(false)
        private set

    var error by mutableStateOf("")
        private set

    var status by mutableStateOf("")
        private set

    val running
        get() = status.isNotEmpty()

    private var job: Job? = null

    init {
        // 即使页面正在关闭也要保存完最后排队的改动
        CoroutineScope(Dispatchers.IO).launch {
            for (snapshot in saves) {
                val result = runCatching {
                    val bytes = snapshot.encodeFlows().toByteArray()
                    file.writeAtomically { it.write(bytes) }
                }
                withContext(Dispatchers.Main) { saveError = result.isFailure }
            }
        }
        load()
    }

    override fun onCleared() {
        saves.close()
    }

    fun load() {
        readError = false
        viewModelScope.launch {
            try {
                drafts =
                    withContext(Dispatchers.IO) {
                            if (!file.hasSnapshot()) emptyList()
                            else decodeFlows(file.readFully().toString(Charsets.UTF_8))
                        }
                        .ifEmpty { listOf(BookFlowDraft()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                readError = true
            }
        }
    }

    private fun save(all: List<BookFlowDraft>) {
        drafts = all.ifEmpty { listOf(BookFlowDraft()) }
        saves.trySend(drafts)
    }

    fun retrySave() = save(drafts)

    private fun put(d: BookFlowDraft) = save(listOf(d) + drafts.filterNot { it.id == d.id })

    fun change(d: BookFlowDraft) {
        if (running || d.id != draft.id) return
        error = ""
        put(d)
    }

    fun choose(d: BookFlowDraft, library: Library) {
        if (running) return
        error = ""
        put(d.reconcile(library))
    }

    fun remove(id: String, library: Library) {
        if (running) return
        error = ""
        save(drafts.filterNot { it.id == id }.mapIndexed { i, d -> if (i == 0) d.reconcile(library) else d })
    }

    fun pause() {
        job?.cancel()
    }

    private fun submit(vm: Notebook, action: suspend () -> Unit) {
        if (running || job?.isActive == true) return
        error = ""
        status = "正在准备"
        job = viewModelScope.launch {
            try {
                check(vm.ready && !vm.busy && !vm.importing) { "书库正在处理其他任务，请稍后重试。" }
                check(!saveError && !vm.saveError) { "请先重试保存，避免丢失进度。" }
                action()
            } catch (e: CancellationException) {
                put(draft.copy(paused = "已暂停，完成的部分已保留。"))
                throw e
            } catch (e: Exception) {
                error = e.message?.take(200) ?: "未能完成这一步，请重试。"
            } finally {
                status = ""
            }
        }
    }

    fun create(vm: Notebook) =
        submit(vm) {
            val library = draft.create(vm.library)
            vm.save(library, now = true)
            put(draft.reconcile(library))
        }

    fun publish(vm: Notebook) = submit(vm) { commit(vm) }

    private suspend fun commit(vm: Notebook) {
        currentCoroutineContext().ensureActive()
        check(!vm.saveError && !saveError && !vm.importing && vm.ready) { "请检查书库与草稿的保存状态。" }
        check(!vm.busy) { "智能体正在工作，草稿已保留，请稍后写入。" }
        val target = draft.target
        val library = draft.publish(vm.library)
        vm.save(library, now = true)
        put(draft.afterPublish(library))
        if (library.book.autoMemory) {
            status = "正文已写入，正在提取故事记忆"
            val ok = vm.memories.start(library.book, target, vm.route).await()
            check(ok) { "正文已写入，记忆未更新。可到创意工坊的故事记忆中重试，再继续写作。" }
        }
    }

    private suspend fun generate(vm: Notebook, part: FlowPart, preview: Boolean = false, request: String = "") {
        val d = draft
        val book = if (part in chapterParts) requireNotNull(d.bookIn(vm.library)) { "未找到原书。" } else null
        if (book != null) require(d.pending(book).firstOrNull()?.id == d.target) { "书库有变动，请核对目标章节。" }
        val label = book?.chapters?.find { it.id == d.target }?.title.orEmpty()
        status = if (label.isBlank()) "正在生成${part.label}" else "${label.take(20)} · ${part.label}"
        put(d.copy(paused = "上次停在${part.label}，可继续生成。"))
        val model = vm.route
        if (book != null) vm.memories.awaitAll(book)
        val manuscript = book?.withLatestMemories(vm.library)
        val response =
            if (manuscript == null) generateWritingText(model, d.prompt(part, null, request))
            else {
                val writing = manuscript.copy(current = manuscript.chapters.indexOfFirst { it.id == d.target })
                val base = d.prompt(part, writing, request, memory = "")
                val room = inputBudget(model.contextLimit) - tokensOf(base) - 180
                check(room >= 0) { "本章素材超出模型窗口，请缩短素材或切换更大窗口。" }
                val archive =
                    withContext(Dispatchers.Default) {
                        val memory = BookMemory(writing, request + d[FlowPart.Beats])
                        memory.prepare(model.contextLimit, room, { status = it }) { plan ->
                            val client = ModelClient(model)
                            try {
                                plan.digest(model.model, { status = "全书记忆 · $it" }) { json -> client.request(json) {} }
                            } finally {
                                client.stop()
                            }
                        }
                    }
                status = "${label.take(20)} · ${part.label}"
                generateWritingText(model, d.prompt(part, writing, request, memory = archive))
            }
        currentCoroutineContext().ensureActive()
        put(d.response(part, response, preview))
    }

    fun one(vm: Notebook, part: FlowPart, request: String = "") =
        submit(vm) {
            generate(vm, part, preview = request.isNotBlank(), request = request)
        }

    fun fill(vm: Notebook, parts: List<FlowPart>) =
        submit(vm) {
            for (part in parts) if (draft[part].isBlank()) generate(vm, part)
        }

    fun write(vm: Notebook, batch: Boolean) =
        submit(vm) {
            do {
                require(draft.stage == FlowStage.Write && draft.target.isNotEmpty() && draft.proposal == null)
                if (draft[FlowPart.Body].isBlank()) {
                    if (draft[FlowPart.Beats].isBlank()) generate(vm, FlowPart.Beats)
                    generate(vm, FlowPart.Body)
                }
                if (draft.proof && draft[FlowPart.Check].isBlank()) generate(vm, FlowPart.Check)
                if (!batch) break
                if (draft.proof && draft[FlowPart.Check].trimEnd('。', '.', '！', '!') != "通过") {
                    put(draft.copy(paused = "校读有建议，请修改或确认后写入本章。"))
                    break
                }
                commit(vm)
                yield()
            } while (draft.target.isNotBlank())
        }
}
