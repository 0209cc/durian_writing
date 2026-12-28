package com.liulian.writing

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal data class OnlineEntry(
    val hit: StudyHit,
    val titles: List<String> = emptyList(),
    val position: Int = 0,
    val cached: Int = 0,
    val version: String = "",
    val anchor: Int = 0,
    val offline: Set<Int> = emptySet(),
    val displayOnly: Boolean = false,
)

private fun fingerprint(value: String): String =
    java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

private fun File.atomicText(text: String) = atomicBytes(text.toByteArray())

internal fun File.atomicBytes(bytes: ByteArray) = replaceReadingFile { it.writeBytes(bytes) }

internal inline fun File.replaceReadingFile(write: (File) -> Unit) {
    val tmp = File.createTempFile("tmp", ".part", parentFile)
    try {
        write(tmp)
        Files.move(tmp.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        tmp.delete()
    }
}

// 共用目录时只在写入各章时依次处理而不用等整本书下载完
// 更新目录后让其他实例重新读取目录而不直接改动磁盘上的旧索引
private class OnlineLock {
    val mutex = Mutex()
    var revision = 0L
}

private val onlineLocks = Array(64) { OnlineLock() }
private val File.guard
    get() = onlineLocks[name.hashCode() and 63]

private fun File.lock() = guard.mutex

private val File.manifest
    get() = resolve("index.json")
private val File.bookmark
    get() = resolve("position")

private class Catalog(val folder: File, val directory: StudyDirectory, val version: String) {
    var revision = folder.guard.revision
        private set

    val rows = directory.rows
    val font = PageFont(folder)
    private val titles = rows.map { it.title }
    // 章节调序后仍能用旧缓存但同个网址换了标题就要重新下载
    val files = rows.mapIndexed { i, row ->
        val key = if (row.url.isEmpty()) "$version-$i" else fingerprint(row.url + "\u0000" + row.title)
        folder.resolve("$key.txt")
    }

    fun bookmark(index: Int) = if (rows[index].url.isEmpty()) "$index:${titles[index]}" else files[index].name

    fun entry(): OnlineEntry {
        val names = folder.list().orEmpty().toHashSet()
        val mark = if (folder.bookmark.isFile) folder.bookmark.readText() else ""
        val index = files.indices.firstOrNull { bookmark(it) == mark.substringBefore('\n') }
        val offset = if (index == null) 0 else mark.substringAfter('\n', "").toIntOrNull()?.coerceAtLeast(0) ?: 0
        val offline = files.indices.filterTo(mutableSetOf()) { files[it].name in names }
        return OnlineEntry(
            directory.hit,
            titles,
            index ?: 0,
            offline.size,
            version,
            offset,
            offline,
            directory.hit.fromRank && names.any { it.endsWith(".otf") },
        )
    }

    fun checkIndex(entry: OnlineEntry, index: Int) {
        if (entry.version.isNotEmpty() && entry.titles.isNotEmpty() && entry.version != version)
            throw StudyError("目录已更新，请重新打开")
        if (index !in rows.indices) throw StudyError("章节不存在")
    }

    fun save() {
        val hit = directory.hit
        val items = JSONArray()
        rows.forEach { items.put(JSONArray().put(it.title).put(it.url)) }
        val json =
            JSONObject()
                .put("provider", if (hit.fromRank) "fanqie-v1" else "rules")
                .put("source", hit.source.json())
                .put("url", hit.url)
                .put("title", hit.title)
                .put("detail", hit.detail)
                .put("cover", hit.coverUrl)
                .put("directory", hit.directory)
                .put("intro", hit.intro)
                .put("rows", items)
                .put("pages", JSONArray(directory.pages))
                .put("version", version)
        folder.manifest.atomicText(json.toString())
        revision = ++folder.guard.revision
    }

    suspend fun load(index: Int, fetch: StudyFetch, skipCached: Boolean): Chapter? {
        val file = files[index]
        if (file.isFile)
            return if (skipCached) null
            else Chapter(id = file.nameWithoutExtension, title = rows[index].title, body = file.readText())
        if (rows[index].url.isEmpty()) throw StudyError("单页正文缺失，请刷新目录")
        val chapter =
            if (directory.hit.fromRank) {
                directory.fanqieChapter(rows[index], fetch).also { if (it.body.requiresWebFont()) font.ensure() }
            } else directory.chapter(index, fetch)
        currentCoroutineContext().ensureActive()
        file.atomicText(chapter.body)
        return chapter.copy(id = file.nameWithoutExtension)
    }
}

internal class OnlineStore(private val root: File, private val fetch: StudyFetch = ::fetchStudy) {
    // 只缓存最近解析的目录以便连续导出大量章节时不用反复读取目录
    @Volatile private var recent: Catalog? = null

    private fun folder(hit: StudyHit) = root.resolve(fingerprint(hit.storageKey))

    // 搜索预检不写书架，不下载单页正文。只短暂保留几份目录，打开时免去重复请求。
    private val previews = linkedMapOf<StudyHit, StudyDirectory>()

    suspend fun preview(hit: StudyHit): StudyDirectory = withContext(Dispatchers.IO) {
        if (hit.source.searchOnly || hit.source.toc.isBlank()) throw StudyError("没有可核对的目录")
        var remaining = 4_000_000
        var pages = 0
        val directory = studyDirectory(hit) { url, limit ->
            if (++pages > 6 || remaining <= 0) throw StudyError("请打开作品查看完整目录")
            fetch(url, minOf(limit, remaining)).also { remaining -= it.length }
        }
        ensureActive()
        if (directory.rows.size <= 5000) synchronized(previews) {
            previews[directory.hit] = directory
            while (previews.size > 4) previews.remove(previews.keys.first())
        }
        directory
    }

    fun resetPreviews() = synchronized(previews) { previews.clear() }

    suspend fun webFace(entry: OnlineEntry, chapter: Chapter): android.graphics.Typeface? =
        withContext(Dispatchers.IO) {
            if (!entry.hit.fromRank || !chapter.body.requiresWebFont()) return@withContext null
            val dir = folder(entry.hit)
            dir.lock().withLock { catalog(dir).font.ensure() }
        }

    private fun catalog(folder: File): Catalog {
        if (!folder.manifest.isFile) throw StudyError("作品已移出在线书架")
        recent?.let { if (it.folder == folder && it.revision == folder.guard.revision) return it }
        val json = JSONObject(folder.manifest.readText())
        val source =
            if (json.optString("provider") == "fanqie-v1") fanqieSource
            else parseStudySources(json.getJSONObject("source").toString()).single()
        val hit =
            StudyHit(
                source,
                json.getString("url"),
                json.getString("title"),
                json.getString("detail"),
                json.getString("cover"),
                json.getString("directory"),
                json.getString("intro"),
            )
        if (this.folder(hit) != folder) throw StudyError("在线书架信息不匹配")
        val items = json.getJSONArray("rows")
        val rows =
            List(items.length()) { i -> items.getJSONArray(i).let { StudyRow(it.getString(0), it.getString(1)) } }
        val pages = json.getJSONArray("pages")
        val directory = StudyDirectory(hit, rows, List(pages.length()) { pages.getString(it) }.toSet())
        val version = java.util.UUID.fromString(json.getString("version")).toString()
        return Catalog(folder, directory, version).also { recent = it }
    }

    suspend fun list(): List<OnlineEntry> =
        withContext(Dispatchers.IO) {
            root
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory }
                .sortedByDescending { it.manifest.lastModified() }
                .mapNotNull { dir ->
                    ensureActive()
                    dir.lock().withLock {
                        if (!dir.manifest.isFile) null
                        else
                            try {
                                catalog(dir).entry()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            } // 跳过索引损坏的书以免其他书也无法显示
                    }
                }
        }

    suspend fun add(hit: StudyHit): OnlineEntry =
        withContext(Dispatchers.IO) {
            val dir = folder(hit)
            dir.lock().withLock {
                if (dir.manifest.isFile) return@withLock catalog(dir).entry()
                if (!hit.fromRank && hit.source.checked().searchOnly) throw StudyError("该书源仅支持搜索")
                hit.source.resolve(hit.url)
                Files.createDirectories(dir.toPath())
                val book = Catalog(dir, StudyDirectory(hit, emptyList(), emptySet()), uid())
                book.save()
                book.entry()
            }
        }

    private suspend fun opened(dir: File, refresh: Boolean = false): Catalog {
        val old = catalog(dir)
        if (!refresh && old.rows.isNotEmpty()) return old
        val hit = old.directory.hit
        val preview = synchronized(previews) { previews.remove(hit) }
        val fresh = when {
            hit.fromRank -> hit.fanqieDirectory(fetch)
            !refresh && preview != null -> preview
            else -> studyDirectory(hit, fetch)
        }
        // 单页作品没有各章链接所以先把全部正文写到新版本再切换目录
        val book = Catalog(dir, StudyDirectory(fresh.hit, fresh.rows, fresh.pages), uid())
        var staged = 0
        try {
            fresh.direct.forEachIndexed { i, ch ->
                currentCoroutineContext().ensureActive()
                book.files[i].atomicText(ch.body)
                staged++
            }
            currentCoroutineContext().ensureActive()
            book.save()
        } catch (e: Exception) {
            // 只有新目录保存成功才切换所以失败时只清理本次写入的章节
            repeat(staged) { book.files[it].delete() }
            throw e
        }
        recent = book
        val active = book.files.toHashSet()
        dir.listFiles()?.forEach { if (it.extension == "txt" && it !in active) it.delete() }
        return book
    }

    suspend fun open(entry: OnlineEntry, refresh: Boolean = false): OnlineEntry =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            dir.lock().withLock { opened(dir, refresh).entry() }
        }

    suspend fun read(entry: OnlineEntry, index: Int): Chapter =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            dir.lock().withLock {
                val book = opened(dir)
                book.checkIndex(entry, index)
                checkNotNull(book.load(index, fetch, skipCached = false))
            }
        }

    suspend fun switchSource(current: ReadingVolume, author: String, target: StudyHit, anchor: Int): SourcePage =
        withContext(Dispatchers.IO) {
            if (!current.accepts(target, author)) throw StudyError("请核对书名、作者和书源后重试")
            val dir = folder(target)
            // 先在临时书架试读。新书源打不开时，不留下空书，也不碰原来的目录和进度。
            Files.createDirectories(root.toPath())
            val existing = dir.lock().withLock { dir.manifest.isFile }
            val staging = if (existing) null else Files.createTempDirectory(root.toPath(), "switch-").toFile()
            try {
                val store = if (staging == null) this@OnlineStore else OnlineStore(staging, fetch)
                val saved = store.add(target)
                // 以前保存过同一链接时还要核对缓存，不能把另一套规则读到的正文当成新版本。
                if (!current.accepts(saved.hit, author) || saved.hit.source != target.source || saved.hit.directory != target.directory)
                    throw StudyError("此链接的缓存与所选版本不一致，请换一个书源")
                val book = store.open(saved)
                val index = current.matchChapter(book.titles)
                val chapter = store.read(book, index)
                if (chapter.body.isBlank()) throw StudyError("新书源的这一章没有正文，请换一个书源")
                val face = store.webFace(book, chapter)
                ensureActive()
                val marked = store.progress(book, index, anchor.coerceAtLeast(0))
                if (staging != null) {
                    dir.lock().withLock {
                        ensureActive()
                        if (dir.manifest.exists()) throw StudyError("书架已更新，请重新选择书源")
                        Files.move(store.folder(target).toPath(), dir.toPath(), ATOMIC_MOVE)
                        dir.guard.revision++
                    }
                }
                SourcePage(marked, chapter, face)
            } finally {
                staging?.deleteRecursively()
            }
        }

    suspend fun saveAnchor(entry: OnlineEntry, offset: Int) =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            dir.lock().withLock {
                if (!dir.manifest.isFile || !dir.bookmark.isFile) return@withLock
                val book = catalog(dir)
                if (book.version != entry.version) return@withLock
                val id = book.bookmark(entry.position)
                if (dir.bookmark.readText().substringBefore('\n') == id) dir.bookmark.atomicText("$id\n$offset")
            }
        }

    suspend fun progress(entry: OnlineEntry, index: Int, offset: Int? = 0): OnlineEntry =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            dir.lock().withLock {
                val book = catalog(dir)
                book.checkIndex(entry, index)
                val id = book.bookmark(index)
                if (offset != null || !dir.bookmark.isFile || dir.bookmark.readText().substringBefore('\n') != id) {
                    dir.bookmark.atomicText("$id\n${offset ?: 0}")
                }
                book.entry()
            }
        }

    suspend fun download(entry: OnlineEntry, range: IntRange? = null, stage: suspend (String) -> Unit): OnlineEntry =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            val book =
                dir.lock().withLock {
                    val current = opened(dir)
                    if (
                        !current.directory.hit.fromRank &&
                            current.directory.hit.source.toc.isBlank() &&
                            current.files.any { !it.isFile }
                    )
                        opened(dir, true)
                    else current
                }
            fun currentBook() =
                catalog(dir).also {
                    if (it.version != book.version) throw StudyError("目录已变更，请重新下载")
                }
            val indices = range ?: book.rows.indices
            if (indices.isEmpty() || indices.first < 0 || indices.last >= book.rows.size) throw StudyError("请检查起止章节")
            if (range != null) book.checkIndex(entry, range.first)
            if (entry.hit.fromRank) {
                // 网络请求不占用目录锁。按章序提交，更新目录或移除作品后，旧请求不能再落盘。
                val pending = indices.filterNot { book.files[it].isFile }
                var completed = 0
                for (batch in pending.chunked(3)) {
                    ensureActive()
                    stage("读取公开正文 · ${completed + 1}/${pending.size}")
                    coroutineScope {
                        val pages = batch.mapIndexed { slot, i ->
                            async {
                                delay(slot * 120L)
                                try {
                                    book.directory.fanqieChapter(book.rows[i], fetch)
                                } catch (e: StudyError) {
                                    throw StudyError("第 ${i + 1} 章：${e.message}。已下载章节保留，可继续下载。")
                                }
                            }
                        }
                        batch.forEachIndexed { slot, i ->
                            val part = pages[slot].await()
                            dir.lock().withLock {
                                val active = currentBook()
                                if (part.body.requiresWebFont()) active.font.ensure()
                                ensureActive()
                                if (!active.files[i].isFile) active.files[i].atomicText(part.body)
                            }
                            completed++
                        }
                    }
                    if (completed < pending.size) delay(350)
                }
                return@withContext dir.lock().withLock { currentBook().entry() }
            }
            for (i in indices) {
                ensureActive()
                if (book.files[i].isFile) continue
                stage("正在下载第 ${i + 1} 章 · ${i - indices.first + 1}/${indices.last - indices.first + 1}")
                ensureActive()
                try {
                    dir.lock().withLock { currentBook().load(i, fetch, skipCached = true) }
                } catch (e: StudyError) {
                    throw StudyError("第 ${i+1} 章：${e.message}。已下载章节保留，可继续下载。")
                }
            }
            dir.lock().withLock { currentBook().entry() }
        }

    suspend fun remove(entry: OnlineEntry): Unit =
        withContext(Dispatchers.IO) {
            val dir = folder(entry.hit)
            dir.lock().withLock {
                if (dir.exists() && !dir.deleteRecursively()) throw StudyError("移除在线作品失败")
                if (recent?.folder == dir) recent = null
            }
        }
}
