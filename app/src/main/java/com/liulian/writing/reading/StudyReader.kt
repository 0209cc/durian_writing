package com.liulian.writing

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.Writer
import kotlinx.coroutines.*

internal val OnlineEntry.complete
    get() = titles.isNotEmpty() && cached == titles.size

internal fun OnlineEntry.downloadLabel() =
    when {
        complete -> "已下载"
        cached > 0 -> "继续下载"
        else -> "下载整书"
    }

// 在线参考书与写作书库分开存放以免把参考书当成可编辑的书稿
internal class StudyReader(private val session: StudySession) : PageNavigation {
    lateinit var store: OnlineStore
    var books by mutableStateOf(emptyList<OnlineEntry>())
    var entry by mutableStateOf<OnlineEntry?>(null)
    var chapter by mutableStateOf<Chapter?>(null)
    override var anchor by mutableIntStateOf(0)
    override var webFace by mutableStateOf<android.graphics.Typeface?>(null)
        private set

    private var marking: Job? = null
    var localVolume by mutableStateOf<ReadingVolume?>(null)
        private set
    private var localReturn: Book? = null
    private var localSelection = "" to ""
    private val localMarks = mutableMapOf<String, Pair<Int, Int>>()

    // 阅读进度和写作光标是两回事。只在本次拆书会话里记住本地书读到哪里。
    fun readLocal(book: Book) {
        if (session.task != null || book.chapters.isEmpty() || session.target !== book || entry != null) return
        val mark = localMarks[book.id]
        val index = (mark?.first ?: book.current).coerceIn(book.chapters.indices)
        showLocal(book, index, mark?.second ?: 0)
    }

    private fun showLocal(book: Book, index: Int, offset: Int) {
        localVolume = ReadingVolume(book, index)
        localMarks[book.id] = index to offset
        anchor = offset
        webFace = null
        chapter = book.chapters[index]
        session.error = ""
    }

    override fun markPage(volume: ReadingVolume, offset: Int) {
        if (session.task != null || !isCurrent(volume)) return
        anchor = offset
        val book = volume.online
        if (book == null) {
            localMarks[checkNotNull(volume.local).id] = volume.position to offset
            return
        }
        val previous = marking
        marking =
            session.viewModelScope.launch {
                previous?.join()
                try {
                    store.saveAnchor(book, offset)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    session.error = "未能保存页内进度，请检查存储空间"
                }
            }
    }

    override val feedback
        get() = session.status.ifBlank { session.error }

    override fun exitPage() {
        if (session.task != null) session.task?.cancel()
        else {
            leave()
            session.error = ""
        }
    }

    var ready by mutableStateOf(false)
    private var revision = 0

    suspend fun attach(context: Context) {
        if (ready) return
        store = OnlineStore(File(context.filesDir, "study-reading"))
        try {
            reload()
            ready = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            session.error = "读取在线书架失败，请检查存储空间"
        }
    }

    private suspend fun reload() {
        val before = revision
        val list = store.list()
        if (before == revision) {
            books = list
            entry?.let { old -> entry = list.find { it.hit.storageKey == old.hit.storageKey } }
        }
    }

    private fun update(next: OnlineEntry) {
        revision++
        books = listOf(next) + books.filterNot { it.hit.storageKey == next.hit.storageKey }
        if (entry?.hit?.storageKey == next.hit.storageKey) entry = next
    }

    fun leave() {
        if (chapter != null) {
            chapter = null
            localVolume = null
            webFace = null
        } else {
            entry = null
            // 从未加入书架的本地文件换到在线版后，返回时仍能找到刚才的文件和选段。
            localReturn?.let {
                session.select(it)
                session.from = localSelection.first
                session.to = localSelection.second
                localReturn = null
            }
        }
    }

    private fun isCurrent(volume: ReadingVolume) =
        chapter != null && (if (volume.local != null) localVolume === volume else entry === volume.online)

    fun analyzeChapter(volume: ReadingVolume) {
        if (session.task != null || !isCurrent(volume)) return
        val number = (volume.position + 1).toString()
        if (volume.online != null) prepare(volume.online, number, number)
        else {
            session.from = number
            session.to = number
            exitPage()
        }
    }

    override fun turn(volume: ReadingVolume, index: Int, last: Boolean) {
        if (session.task != null || !isCurrent(volume) || index !in volume.titles.indices) return
        if (volume.online != null) turn(volume.online, index, last)
        else showLocal(checkNotNull(volume.local), index, if (last) Int.MAX_VALUE else 0)
    }

    fun availableSources(volume: ReadingVolume) = session.catalog.sources.searchableSources().filter {
        !it.searchOnly && it.readerSite != volume.online?.hit?.source?.readerSite
    }

    fun alternatives(volume: ReadingVolume, author: String): List<StudyHit> {
        val sources = availableSources(volume).toSet()
        val groups = session.lookup.rows
        val known = books.map { it.hit } + if (groups.isEmpty()) session.results else groups.flatMap { row -> row.editions.map { it.hit } }
        return known.filter { (it.fromRank || it.source in sources) && volume.accepts(it, author) }.distinctBy { it.storageKey }
    }

    fun switchSource(volume: ReadingVolume, author: String, target: StudyHit) =
        session.work("正在核对新书源的目录和正文") {
            if (!isCurrent(volume) || (!target.fromRank && target.source !in availableSources(volume)))
                throw StudyError("书源或章节已变更，请重新选择")
            marking?.join()
            val page = store.switchSource(volume, author, target, anchor)
            currentCoroutineContext().ensureActive()
            if (!isCurrent(volume)) return@work
            if (volume.local != null) {
                localReturn = volume.local
                localSelection = session.from to session.to
                session.select(null)
                localVolume = null
            }
            update(page.entry)
            entry = page.entry
            anchor = page.entry.anchor
            webFace = page.face
            chapter = page.chapter
        }

    fun add(hit: StudyHit) =
        session.work("加入在线书架") {
            update(store.add(hit))
            if (session.lookup.detailKey == null) session.tab = 2
        }

    fun open(hit: StudyHit, resume: Boolean = false, refresh: Boolean = false) =
        session.work("正在读取目录") {
            marking?.join()
            val saved = books.find { it.hit.storageKey == hit.storageKey } ?: store.add(hit).also(::update)
            val book = store.open(saved, refresh)
            update(book)
            entry = book
            chapter = null
            if (resume) load(book, book.position, restore = true)
        }

    private suspend fun load(book: OnlineEntry, index: Int, restore: Boolean = false, last: Boolean = false) {
        session.status = "正在读取第 ${index + 1} 章"
        val part = store.read(book, index)
        val face = store.webFace(book, part)
        val marked = store.progress(book, index, if (restore) null else if (last) Int.MAX_VALUE else 0)
        anchor = marked.anchor
        webFace = face
        update(marked)
        chapter = part
    }

    fun turn(book: OnlineEntry, index: Int, last: Boolean = false) =
        session.work("读取章节") { load(book, index, last = last) }

    fun remove(book: OnlineEntry) =
        session.work("正在移出书架") {
            store.remove(book)
            revision++
            books = books.filterNot { it.hit.storageKey == book.hit.storageKey }
        }

    fun download(hit: StudyHit, range: IntRange? = null) =
        session.work(if (range == null) "正在准备整书下载" else "正在准备选章下载") {
            val saved = books.find { it.hit.storageKey == hit.storageKey } ?: store.add(hit).also(::update)
            try {
                val copy =
                    store.download(saved, range) { message ->
                        withContext(Dispatchers.Main.immediate) { session.status = message }
                    }
                update(copy)
                if (entry == null) {
                    entry = copy
                    chapter = null
                }
            } finally {
                withContext(NonCancellable) { reload() }
            }
        }

    fun prepareRank(hit: StudyHit, start: String, end: String) =
        session.work("核对番茄目录") {
            val book = store.open(store.add(hit))
            update(book)
            collectSelection(book, start, end)
        }

    fun prepare(book: OnlineEntry, start: String, end: String) =
        session.work("读取拆书选段") { collectSelection(book, start, end) }

    private suspend fun collectSelection(book: OnlineEntry, start: String, end: String) {
            val first = start.toIntOrNull() ?: 0
            val last = end.toIntOrNull() ?: 0
            if (first < 1 || last !in first..book.titles.size) throw StudyError("请输入 1 至 ${book.titles.size} 之间的起止章")
            if (last - first >= 1500) throw StudyError("单次 AI 分析最多 1500 批，请缩小选段。下载和阅读不受影响。")
            val hit = book.hit
            val chapters = mutableListOf<Chapter>()
            var size = 0L
            if (hit.fromRank) {
                try {
                    store.download(book, (first - 1) until last) { message ->
                        withContext(Dispatchers.Main.immediate) { session.status = message }
                    }
                } finally {
                    withContext(NonCancellable) { reload() }
                }
            }
            for (i in first..last) {
                session.status = "整理正文 · ${i - first + 1}/${last - first + 1}"
                val raw = store.read(book, i - 1)
                val part = if (hit.fromRank) raw.forFanqieStudy() else raw
                if (part.body.isBlank() || (hit.fromRank && part.body.requiresWebFont()))
                    throw StudyError("第 $i 章没有可分析的正文，请更换选段")
                size += part.body.length
                if (size > 4_000_000 || chapters.size >= 1500) throw StudyError("超出单次 AI 分析容量，请分段拆书。下载和阅读不受影响。")
                chapters += part
            }
            val title = if (first == 1 && last == book.titles.size) hit.title else "${hit.title} · 第 $first–$last 章"
            update(store.open(book))
            session.select(
                Book(
                    title = title,
                    chapters = chapters,
                    notes = listOf(hit.detail, hit.source.label, hit.url).filter(String::isNotBlank).joinToString("\n"),
                    blurb = hit.intro,
                    coverImage = fetchStudyCover(hit.coverUrl),
                ),
                downloaded = true,
                start = first,
                count = book.titles.size,
            )
            session.to = last.toString()
        }

    fun saveText(context: Context, uri: android.net.Uri, book: OnlineEntry, notify: (String) -> Unit) =
        session.work("导出整书") {
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                    export(book, it)
                }
            }
            notify("已导出整书 TXT")
        }

    suspend fun export(book: OnlineEntry, out: Writer) =
        withContext(Dispatchers.IO) {
            if (book.displayOnly) throw StudyError("含网页字体的作品不能导出为纯文本")
            out.appendLine(book.hit.title).appendLine(book.hit.detail).appendLine(book.hit.url)
            for (i in book.titles.indices) {
                ensureActive()
                val ch = store.read(book, i)
                if (book.hit.fromRank && ch.body.requiresWebFont()) throw StudyError("本章不能导出为纯文本")
                out.appendLine().appendLine(ch.title).appendLine(ch.body)
            }
        }
}

internal fun LazyListScope.readingShelf(reader: StudyReader, enabled: Boolean) {
    if (reader.books.isEmpty()) return
    item { StudyCaption("在线书架 · ${reader.books.size}") }
    items(reader.books, key = { "web:${it.hit.storageKey}" }) { book ->
        var remove by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clickable(enabled, onClickLabel = "查看目录") { reader.open(book.hit) },
                    horizontalArrangement = PaperSpace.actions,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RemoteStudyCover(book.hit.title, book.hit.coverUrl)
                    Column(Modifier.weight(1f)) {
                        Text(
                            book.hit.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Secondary(book.hit.source.label, lines = 1)
                        Secondary(
                            when {
                                book.complete -> "已离线 · ${book.titles.size} 章"
                                book.cached > 0 -> "已下载 ${book.cached}/${book.titles.size} 章"
                                else -> "在线阅读"
                            }
                        )
                    }
                }
                NavIcon(InkIcon.Trash2, "移除${book.hit.title}", enabled) { remove = true }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ reader.open(book.hit, resume = true) }, enabled = enabled) {
                    Text(if (book.titles.isEmpty()) "开始阅读" else "续读第 ${book.position + 1} 章")
                }
                TextButton({ reader.open(book.hit) }, enabled = enabled) { Text("目录") }
                if (!book.complete)
                    TextButton({ reader.download(book.hit) }, enabled = enabled) { Text(book.downloadLabel()) }
            }
            FormRule()
        }
        if (remove)
            InkAlert(
                { remove = false },
                title = { Text("移出在线书架？") },
                text = { Text("将删除《${book.hit.title}》的阅读进度和已下载章节，保留本地作品及笔记。") },
                confirmButton = {
                    TextButton({
                        remove = false
                        reader.remove(book)
                    }) {
                        Text("移除")
                    }
                },
                dismissButton = { TextButton({ remove = false }) { Text("取消") } },
            )
    }
}

@Composable
internal fun ReadingDesk(reader: StudyReader, book: OnlineEntry, enabled: Boolean, notify: (String) -> Unit) {
    val pos = book.position
    val context = LocalContext.current.applicationContext
    val writer =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) reader.saveText(context, uri, book, notify)
        }
    var filter by rememberSaveable(book.hit.url) { mutableStateOf("") }
    var range by rememberSaveable(book.hit.url) { mutableStateOf(false) }
    val matching =
        remember(filter, book.titles) {
            book.titles.indices.filter {
                filter.isBlank() ||
                    filter.trim() == (it + 1).toString() ||
                    book.titles[it].contains(filter.trim(), true)
            }
        }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = PaperSpace.actions) {
                RemoteStudyCover(book.hit.title, book.hit.coverUrl)
                Column(Modifier.weight(1f)) {
                    Text(
                        listOf(book.hit.detail, book.hit.source.label).filter(String::isNotBlank).joinToString(" · "),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Secondary("共 ${book.titles.size} 章 · " + if (book.complete) "整书已离线" else "已下载 ${book.cached} 章")
                }
                NavIcon(InkIcon.RefreshCw, "更新目录", enabled) { reader.open(book.hit, refresh = true) }
            }
        }
        item {
            Row(horizontalArrangement = PaperSpace.actions) {
                InkButton({ reader.open(book.hit, resume = true) }, Modifier.weight(1f), enabled, compact = true) {
                    Text("阅读第 ${pos+1} 章")
                }
                if (book.displayOnly && book.complete) Unit
                else if (book.complete)
                    LineButton(
                        {
                            writer.launch(
                                book.hit.title.replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), "_").take(60) + ".txt"
                            )
                        },
                        Modifier.weight(1f),
                        enabled,
                    ) {
                        Text("导出整书")
                    }
                else
                    LineButton({ reader.download(book.hit) }, Modifier.weight(1f), enabled) {
                        Text(book.downloadLabel())
                    }
            }
        }
        if (book.hit.fromRank) item { FanqieRange(reader, book, enabled) }
        if (book.hit.intro.isNotBlank()) item { BookIntroduction(book.hit.intro) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { StudyCaption("目录 · ${matching.size}") }
                if (!book.hit.fromRank)
                    TextButton({ range = !range }, enabled = enabled) { Text(if (range) "收起选段" else "分章拆书") }
            }
            if (range && !book.hit.fromRank) {
                var start by rememberSaveable { mutableStateOf("${pos+1}") }
                var end by rememberSaveable { mutableStateOf(start) }
                Row(horizontalArrangement = PaperSpace.actions) {
                    StudyIndex("起章", start, enabled, Modifier.weight(1f)) { start = it }
                    StudyIndex("末章", end, enabled, Modifier.weight(1f)) { end = it }
                    TextButton(
                        {
                            start = "1"
                            end = book.titles.size.toString()
                        },
                        enabled = enabled,
                    ) {
                        Text("全书")
                    }
                }
                LineButton({ reader.prepare(book, start, end) }, Modifier.fillMaxWidth(), enabled) { Text("载入选段并核对用量") }
                Secondary("仅载入所选章节，确认前不发送给模型。")
            }
            InkSearch(filter, { filter = it.take(80) }, "按序号或章名查找", enabled = enabled)
        }
        if (matching.isEmpty()) item { Secondary("没有匹配的章节") }
        items(matching, key = { it }) { i ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled) { reader.turn(book, i) }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${i+1}",
                    Modifier.widthIn(min = 36.dp).padding(end = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Text(book.titles[i], Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (i in book.offline)
                    Text(
                        "已离线",
                        Modifier.padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                if (i == pos)
                    Icon(InkIcon.Bookmark, "当前章节", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
            }
            FormRule()
        }
    }
}

@Composable
private fun FanqieRange(reader: StudyReader, book: OnlineEntry, enabled: Boolean) {
    val first = book.position + 1
    val total = book.titles.size
    var start by rememberSaveable(book.version) { mutableStateOf(first.toString()) }
    var end by rememberSaveable(book.version) { mutableStateOf(minOf(first + 9, total).toString()) }
    val a = start.toIntOrNull() ?: 0
    val b = end.toIntOrNull() ?: 0
    val valid = a in 1..total && b in a..total
    val selected = (a - 1) until b
    val missing = if (valid) selected.count { it !in book.offline } else 0
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InkProgress(Modifier.fillMaxWidth(), { book.cached.toFloat() / total })
        Row(horizontalArrangement = PaperSpace.actions, verticalAlignment = Alignment.CenterVertically) {
                StudyIndex("起章", start, enabled, Modifier.weight(1f)) { start = it }
                StudyIndex("末章", end, enabled, Modifier.weight(1f)) { end = it }
                TextButton(
                    {
                        start = "1"
                        end = total.toString()
                    },
                    enabled = enabled,
                ) {
                    Text("全选")
                }
            }
        if (!book.complete) {
            LineButton({ reader.download(book.hit, selected) }, Modifier.fillMaxWidth(), enabled && missing > 0) {
                Text(
                    when {
                        !valid -> "请输入 1 至 $total 的有效起止章"
                        missing == 0 -> "所选章节已离线"
                        else -> "下载所选 · $missing 章"
                    }
                )
            }
        }
        LineButton({ reader.prepare(book, start, end) }, Modifier.fillMaxWidth(), enabled && valid) {
            Text("拆解所选正文")
        }
        Secondary("只读取选中的公开章节，复用已下载内容。核对用量并确认后才发送给模型。")
    }
}
