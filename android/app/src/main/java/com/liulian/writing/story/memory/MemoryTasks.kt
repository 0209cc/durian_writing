package com.liulian.writing

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 任务由笔记本在主线程管理所以关闭章节面板不会中断任务 */
internal class MemoryTasks(
    private val scope: CoroutineScope,
    private val library: () -> Library,
    private val store: (Library) -> Unit,
    private val notice: (String) -> Unit,
    private val complete: suspend (Route, String) -> String = ::generateWritingText,
) {
    private data class Key(val owner: String, val id: String)

    private val running = mutableStateMapOf<Key, Deferred<Boolean>>()
    private val errors = mutableStateMapOf<Key, String>()
    private val scans = mutableStateMapOf<String, ScanState>()
    private val scanJobs = mutableMapOf<String, Job>()
    val working get() = running.isNotEmpty() || scanJobs.isNotEmpty()
    // 同本书已取消的请求要等真正结束后才算空闲而不同的书可以同时处理
    private val locks = mutableMapOf<String, Mutex>()

    private fun lock(book: Book) = locks.getOrPut(book.id) { Mutex() }

    fun active(book: Book, ch: Chapter) = running.containsKey(Key(book.id, ch.id))

    fun error(book: Book, ch: Chapter) = errors[Key(book.id, ch.id)]

    fun cancel(book: Book, ch: Chapter) {
        running.remove(Key(book.id, ch.id))?.cancel()
    }

    fun scanState(book: Book) = scans[book.id]

    fun stopScan(book: Book) {
        val job = scanJobs[book.id]?.takeIf { it.isActive } ?: return
        job.cancel()
        scans[book.id]?.let { scans[book.id] = it.copy(running = false, status = "已停止，可从未完成章节重试") }
    }

    suspend fun awaitVisible(book: Book) {
        val visible = book.chapters.take(book.current + 1).mapTo(hashSetOf()) { it.id }
        running.filterKeys { it.owner == book.id && it.id in visible }.values.toList().joinAll()
        scanJobs[book.id]?.join()
    }

    suspend fun awaitAll(book: Book) {
        while (true) {
            val jobs = running.filterKeys { it.owner == book.id }.values.toList() + listOfNotNull(scanJobs[book.id])
            if (jobs.all { it.isCompleted }) {
                // 取消单章任务后界面会立即清掉进度但服务可能还没停下
                // 续写要等这个请求结束以免同时处理同本书
                val lock = locks[book.id] ?: return
                if (!lock.isLocked) return
                lock.withLock {}
            } else jobs.joinAll()
        }
    }

    private fun requireModel(model: Route) {
        if (model.model.isBlank() || model.key.isBlank()) throw CreationError("请先配置文本模型")
    }

    private fun failure(e: Exception) =
        when (e) {
            is TimeoutCancellationException -> "请求超时，请重试"
            is CreationError -> e.message ?: "请求失败，请重试"
            else -> "未获得完整结果，请重试或更换模型"
        }

    private fun Library.liveBook(book: Book, state: ScanState): Book =
        books.firstOrNull { it.id == book.id && !state.isStale(it) } ?: throw CreationError("章节、设定或记忆已变化，请重新通读")

    fun scan(book: Book, model: Route) {
        val previous = scans[book.id]
        if (previous?.running == true) return
        val initial =
            if (previous != null && previous.done < previous.total && !previous.isStale(book))
                previous.copy(running = true, status = "准备继续通读")
            else ScanState(book)
        if (running.keys.any { it.owner == book.id }) {
            scans[book.id] = initial.copy(running = false, status = "本书正在提取记忆，请稍后重试")
            return
        }
        scans[book.id] = initial
        val work =
            scope.launch(start = CoroutineStart.LAZY) {
                var state = initial
                try {
                    lock(book).withLock {
                        if (state.total == 0) throw CreationError("本书还没有可通读的正文")
                        requireModel(model)
                        val indices = book.chapters.indices.filter { book.chapters[it].body.isNotBlank() }
                        for (index in indices.drop(state.done)) {
                            ensureActive()
                            val live = library().liveBook(book, state)
                            val chapter = live.chapters[index]
                            val result =
                                live.readChapter(index, model, true, complete) { status ->
                                    ensureActive()
                                    library().liveBook(book, state)
                                    state = state.copy(status = status)
                                    scans[book.id] = state
                                }
                            ensureActive()
                            val current = library()
                            current.liveBook(book, state)
                            val updated = current.withMemory(book.id, chapter, result.memory)
                            if (updated === current) throw CreationError("章节已变化，请重新通读")
                            store(updated)
                            errors.remove(Key(book.id, chapter.id))
                            state = state.recorded(index, result.memory, result.report)
                            scans[book.id] = state
                        }
                        scans[book.id] = state.copy(running = false, status = "已完成全书通读，共 ${state.done} 章")
                    }
                } catch (e: Exception) {
                    ensureActive()
                    scans[book.id] = state.copy(running = false, status = "${state.status}失败：${failure(e)}")
                } finally {
                    if (scanJobs[book.id] === coroutineContext.job) scanJobs.remove(book.id)
                }
            }
        scanJobs[book.id] = work
        work.start()
    }

    fun start(book: Book, id: String, model: Route): Deferred<Boolean> {
        val index = book.chapters.indexOfFirst { it.id == id }
        if (index < 0 || book.trash) return CompletableDeferred(false)
        val ch = book.chapters[index]
        if (ch.body.isBlank()) return CompletableDeferred(false)
        val key = Key(book.id, id)
        if (scanState(book)?.running == true) {
            errors[key] = "本书正在通读，请停止通读后重试"
            return CompletableDeferred(false)
        }
        running.remove(key)?.cancel()
        errors.remove(key)
        val work =
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    lock(book).withLock {
                        requireModel(model)
                        val original = ScanChapter(ch)
                        fun requireCurrent(): Library {
                            ensureActive()
                            val current = library()
                            val live =
                                current.books.firstOrNull { it.id == book.id && !it.trash }?.chapters?.getOrNull(index)
                            if (live == null || !original.matches(live)) throw CreationError("章节已变化，请重新提取")
                            return current
                        }
                        val source = book.withLatestMemories(requireCurrent())
                        val memory = source.readChapter(index, model, false, complete) { requireCurrent() }.memory
                        val current = requireCurrent()
                        val updated = current.withMemory(book.id, ch, memory)
                        if (updated === current) throw CreationError("章节已变化，请重新提取")
                        store(updated)
                        true
                    }
                } catch (e: Exception) {
                    ensureActive()
                    errors[key] = failure(e)
                    notice("《${ch.title.take(18)}》记忆未更新，可在故事记忆中重试")
                    false
                } finally {
                    if (running[key] === coroutineContext.job) running.remove(key)
                }
            }
        running[key] = work
        work.start()
        return work
    }
}

/** 只更新记忆而不能暗中替换已编辑的章节或把对话换到别的作品 */
internal fun Book.withLatestMemories(library: Library): Book {
    val source = library.books.firstOrNull { it.id == id && !it.trash } ?: return this
    val live = source.chapters.associateBy { it.id }
    return copy(
        chapters =
            chapters.map { ch ->
                val latest = live[ch.id]
                if (latest != null && ch.body == latest.body && ch.memory !== latest.memory)
                    ch.copy(memory = latest.memory)
                else ch
            }
    )
}
