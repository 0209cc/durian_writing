package com.liulian.writing

import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// 不让无目录的站点占满第一批连接。解析 HTML 仍在 IO 线程，回调在调用方串行合并。
internal suspend fun searchTogether(
    sources: List<StudySource>,
    query: String,
    fetch: suspend (StudySource, String) -> List<StudyHit> = ::searchStudyBooks,
    emit: (StudySource, List<StudyHit>?) -> Unit,
) = coroutineScope {
    val gates = Semaphore(12)
    sources.searchableSources().sortedBy { if (it.searchOnly) 2 else if (it.toc.isBlank()) 1 else 0 }.forEach { source ->
        launch {
            val batch = gates.withPermit {
                try {
                    withTimeoutOrNull(10000) { fetch(source, query) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            ensureActive()
            emit(source, batch)
        }
    }
}

internal fun StudySession.findText(book: RankedBook) {
    lookup.clear()
    rankedSearch = book
    query = book.title
    tab = 0
    error = ""
    if (catalog.sources.any { it.enabled }) search()
}

// 搜书与阅读/下载分开持有 Job 和消息，迟到的网络回调不能改变新查询或覆盖阅读进度。
internal class BookSearch(private val session: StudySession) {
    var rows by mutableStateOf(emptyList<SearchWork>())
        private set
    var detailKey by mutableStateOf<String?>(null)
        private set
    var chosenUrl by mutableStateOf<String?>(null)
        private set
    val detail get() = detailKey?.let { key -> rows.find { it.key == key } }
    var progress by mutableStateOf("")
        private set
    var message by mutableStateOf("")
        private set
    var running by mutableStateOf(false)
        private set
    var more by mutableStateOf("")
        private set
    private var pages: StudySearchPages? = null
    private var job: Job? = null
    private var refresh: Job? = null
    private val checks = mutableMapOf<String, Job>()
    private var budget = 0
    private var paused = false
    private val scope get() = session.viewModelScope

    fun show(key: String?) {
        detailKey = key
        chosenUrl = null
        if (key != null) budget = maxOf(budget, 4)
        session.error = ""
        probe()
    }

    fun choose(hit: StudyHit) {
        chosenUrl = hit.url
        session.error = ""
        probe()
    }

    fun stop() {
        paused = true
        job?.cancel()
        refresh?.cancel()
        checks.values.toList().forEach { it.cancel() }
        checks.clear()
        if (running) message = "搜索已停止，已找到的书仍可查看"
        running = false
        pages?.let { publish(it) }
    }

    fun clear() {
        pages = null
        stop()
        if (session.reader.ready) session.reader.store.resetPreviews()
        rows = emptyList()
        session.results = emptyList()
        detailKey = null
        chosenUrl = null
        progress = ""
        message = ""
        more = ""
    }

    fun start(fetch: suspend (StudySource, String, Int) -> List<StudyHit> = ::searchStudyPage) {
        clear()
        val active = session.catalog.active
        val term = session.query.trim()
        if (term.isBlank() || term.length > 80 || active.isEmpty()) {
            message = "请启用书源并输入 1 至 80 字的关键词"
            return
        }
        pages = StudySearchPages(active, term, session.rankedSearch)
        next(fetch)
    }

    fun next(fetch: suspend (StudySource, String, Int) -> List<StudyHit> = ::searchStudyPage) {
        val index = pages ?: return
        if (running || index.pending.isEmpty()) return
        val pending = index.pending
        var done = 0
        var failed = 0
        budget = 16
        paused = false
        running = true
        message = ""
        progress = "0/${pending.size} 个书源"
        job = scope.launch {
            try {
                searchTogether(pending.keys.toList(), index.term, { source, term ->
                    fetch(source, term, pending.getValue(source))
                }) { source, hits ->
                    if (hits == null) failed++ else index.accept(source, hits)
                    progress = "${++done}/${pending.size} 个书源"
                    if (rows.isEmpty() && index.size > 0) publish(index) else schedule(index)
                }
                ensureActive()
                message = when {
                    failed == pending.size -> "书源均未响应，请检查网络或重试"
                    index.size == 0 && index.ranked != null -> "未找到书名和作者都一致的版本"
                    index.size == 0 -> "没找到这本书，试试作者名或更短的书名"
                    failed > 0 -> "$failed 个书源未响应"
                    else -> ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "搜索中断，可重试未完成的书源"
            } finally {
                if (pages === index && isActive) {
                    running = false
                    publish(index)
                }
            }
        }
    }

    // 首本立即显示，密集返回时合并刷新，避免每个站点都对上千条结果排序和重绘。
    private fun schedule(index: StudySearchPages) {
        if (refresh?.isActive == true) return
        refresh = scope.launch {
            delay(140)
            refresh = null
            if (pages === index) publish(index)
        }
    }

    private fun publish(index: StudySearchPages) {
        rows = index.rows()
        session.results = rows.map { it.best.hit }
        val pending = index.pending
        more = when {
            pending.isEmpty() -> ""
            pending.values.all { it == 1 } -> "重试未响应的书源"
            else -> "加载下一页"
        }
        probe()
    }

    // 最多两个预检；只看前几本和当前详情，不对每条搜索结果逐个拉取目录。
    fun probe() {
        val index = pages ?: return
        val reader = session.reader
        if (paused || !reader.ready || checks.size >= 2) return
        val focus = detail
        val targets = if (focus == null) rows.take(8) else listOf(focus)
        for (work in targets) {
            val selected = chosenUrl.takeIf { focus != null }
            if (selected == null && work.best.priority == 0) continue
            val hit = work.editions.firstOrNull {
                it.priority == 1 && it.hit.url !in checks && (selected == null || selected == it.hit.url)
            }?.hit ?: continue
            if (budget <= 0 && selected == null) return
            if (selected == null) budget--
            val check = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val saved = reader.books.find { it.hit.storageKey == hit.storageKey && it.titles.isNotEmpty() }
                    if (saved != null) index.verified(hit, saved.titles.size)
                    else {
                        val directory = withTimeoutOrNull(6500) { reader.store.preview(hit) }
                        ensureActive()
                        index.verified(hit, directory?.rows?.size ?: 0, directory?.hit ?: hit)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    index.verified(hit, 0)
                } finally {
                    if (pages === index && isActive) {
                        checks.remove(hit.url)
                        schedule(index)
                    }
                }
            }
            checks[hit.url] = check
            check.start()
            if (checks.size >= 2) return
        }
    }
}
