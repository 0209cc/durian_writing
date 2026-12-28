package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*

// 旋转屏幕时保留付费任务和笔记草稿但不把书稿写入系统保存的页面状态
internal class StudySession : ViewModel() {
    var tab by mutableIntStateOf(0)
    val ranking = RankShelf()
    val catalog = SourceCatalog()
    val reader = StudyReader(this)
    var rankedSearch by mutableStateOf<RankedBook?>(null)
    var query by mutableStateOf("")
    var results by mutableStateOf(emptyList<StudyHit>())
    val lookup = BookSearch(this)
    var target by mutableStateOf<Book?>(null)
    var offset by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var from by mutableStateOf("1")
    var to by mutableStateOf("1")
    var plan by mutableStateOf<StudyPlan?>(null)
    var confirm by mutableStateOf<Pair<StudyPlan, Route>?>(null)
    val notes = mutableStateListOf<StudyPart>()
    var done by mutableIntStateOf(0)
    var status by mutableStateOf("")
    var task by mutableStateOf<Job?>(null)
    var analyzing by mutableStateOf(false)
        private set
    var report by mutableStateOf<Book?>(null)
    var exporting: Book? = null
    var sourceCredit = ""
    var error by mutableStateOf("")

    fun select(book: Book?, downloaded: Boolean = false, start: Int = 1, count: Int = book?.chapters?.size ?: 0) {
        offset = start - 1
        total = count
        sourceCredit = if (downloaded) book?.notes.orEmpty() else ""
        target = book
        from = start.toString()
        to = from
        error = ""
        status = ""
        resetNotes()
    }

    fun resetNotes() {
        plan = null
        report = null
        done = 0
        notes.clear()
        status = ""
        error = ""
    }

    fun work(label: String, analysis: Boolean = false, block: suspend () -> Unit) {
        if (task != null) return
        analyzing = analysis
        status = label
        error = ""
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } catch (_: CancellationException) {
                    error =
                        when {
                            analysis -> "已取消，已完成的批次仍可保存"
                            label == "正在准备整书下载" || label == "正在准备选章下载" -> "已暂停，已下载章节保留在在线书架"
                            else -> "已取消"
                        }
                } catch (e: StudyError) {
                    error = e.message.orEmpty()
                } catch (_: Exception) {
                    error = "操作失败，请检查网络、文件格式和读写权限后重试"
                } finally {
                    analyzing = false
                    status = ""
                    task = null
                }
            }
        task = job
        job.start()
    }

    fun search() {
        error = ""
        lookup.start()
    }

    fun start(next: StudyPlan, route: Route) {
        resetNotes()
        plan = next
        work("准备分章研读", analysis = true) {
            analyzeStudy(
                next,
                route,
                { n, label ->
                    done = n
                    status = label
                },
                { notes.add(it) },
            )
        }
    }

    fun reportBook(): Book {
        report?.let {
            return it
        }
        val p = checkNotNull(plan)
        return StudyReport(p.title, p.scope, p.calls, notes.toList()).toBook(checkNotNull(target)).also { report = it }
    }
}

@Composable
internal fun StudyPage(vm: Notebook, back: () -> Unit) {
    val s = viewModel<StudySession>()
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    LaunchedEffect(s) {
        withContext(Dispatchers.IO) { s.catalog.load(context) }
        launch {
            s.reader.attach(context)
            s.lookup.probe()
        }
        s.ranking.attach(context)
    }
    if (!s.catalog.loaded) {
        InkProgress(Modifier.fillMaxWidth())
        return
    }
    val focus = LocalFocusManager.current
    val searchList = rememberLazyListState()
    val rankingList = rememberLazyListState()
    val busy = s.task != null
    val book = s.target
    val plan = s.plan
    val saved = remember(book) { book?.savedStudy() }
    var discard by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        when {
            busy -> s.task?.cancel()
            plan != null && s.notes.isNotEmpty() && vm.library.books.none { it.id == s.report?.id } -> discard = true
            plan != null -> s.resetNotes()
            s.reader.localVolume != null -> s.reader.exitPage()
            book != null -> s.select(null)
            s.reader.entry != null -> {
                s.reader.leave()
                s.error = ""
            }
            s.lookup.detailKey != null && s.tab == 0 -> s.lookup.show(null)
            s.rankedSearch != null && s.tab == 0 -> {
                s.lookup.clear()
                s.rankedSearch = null
                s.tab = 1
                s.error = ""
            }
            else -> {
                s.lookup.stop()
                back()
            }
        }
    }
    BackHandler(onBack = leave)
    val local =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) s.work("正在读取本地书") { s.select(resolver.studyLocalBook(uri)) }
        }
    val coverPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && book != null && s.plan == null)
                s.work("正在读取封面") {
                    val image = loadCover(context, uri)
                    if (s.target === book) s.target = book.copy(coverImage = image)
                }
        }
    val writer =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            val export = s.exporting
            s.exporting = null
            if (uri != null && export != null)
                s.work("正在保存 TXT") {
                    withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
                            if (export.notes.isNotBlank()) out.appendLine(export.notes).appendLine()
                            out.write(export.txt())
                        }
                    }
                    vm.notify("已保存 TXT")
                }
        }
    fun export(target: Book) {
        s.exporting = target.copy(notes = if (target.id == s.target?.id) s.sourceCredit else "")
        writer.launch(target.title.replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), "_").take(60) + ".txt")
    }
    fun store(target: Book) {
        if (vm.library.books.none { it.id == target.id }) {
            vm.save(vm.library.copy(books = vm.library.books + target), now = true)
            vm.notify("已加入书架，未更改当前作品")
        }
    }
    val reading = s.reader.entry.takeIf { book == null }
    val chapter = s.reader.chapter
    val volume = s.reader.localVolume ?: remember(reading) { reading?.let(::ReadingVolume) }
    if (!s.catalog.managing && volume != null && chapter != null) {
        ReadingStatusBar()
        key(volume.key) { PagedChapter(s.reader, volume, chapter, !busy, vm::notify) }
        return
    }
    Column(
        Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = PaperSpace.section),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (s.catalog.managing) {
            SourceManager(s)
            return@Column
        }
        val detail = if (book == null && reading == null && s.tab == 0) s.lookup.detail else null
        HomeHeader(reading?.hit?.title ?: when {
            detail != null -> "作品详情"
            plan != null || saved != null -> "拆书笔记"
            else -> "AI 拆书"
        }, leave)
        val analyzing = s.analyzing
        if (analyzing && plan != null) {
            StudyProgress(plan, s.done, s.status) { s.task?.cancel() }
        } else if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.status, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2)
                TextButton({ s.task?.cancel() }) { Text("取消") }
            }
            InkProgress(Modifier.fillMaxWidth())
        }
        if (s.error.isNotBlank())
            Text(
                s.error,
                Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
            )
        if (reading != null) {
            ReadingDesk(s.reader, reading, !busy, vm::notify)
            return@Column
        }
        if (detail != null) {
            SearchBookDetail(s, detail, !busy)
            return@Column
        }
        key(book?.id, plan != null, s.tab) {
            var raw by rememberSaveable { mutableStateOf(false) }
            val live =
                if (plan != null && !analyzing && s.done == plan.calls)
                    remember(plan, s.done) { StudyReport(plan.title, plan.scope, plan.calls, s.notes.toList()) }
                else null
            val report = saved ?: live
            val showNotes = raw || report == null || !report.complete
            val list = when {
                book == null && s.tab == 0 -> searchList
                book == null && s.tab == 1 -> rankingList
                else -> rememberLazyListState()
            }
            val scope = rememberCoroutineScope()
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = PaperSpace.fields,
            ) {
                if (book == null) {
                    item {
                        StudyTabs(listOf("在线找书", "番茄榜单", "我的书架"), s.tab, !busy) {
                            s.tab = it
                            s.error = ""
                            if (it == 1 && s.ranking.index == null) s.ranking.load(s)
                        }
                    }
                    if (s.tab != 1)
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                                LineButton(
                                    {
                                        local.launch(
                                            arrayOf("text/*", "application/epub+zip", "application/octet-stream")
                                        )
                                    },
                                    Modifier.weight(1f),
                                    !busy,
                                ) {
                                    Icon(InkIcon.FolderOpen, null, Modifier.size(16.dp))
                                    Text("本地书", Modifier.padding(start = 8.dp))
                                }
                                LineButton({ s.catalog.managing = true }, Modifier.weight(1f), !busy) {
                                    Icon(InkIcon.Settings, null, Modifier.size(16.dp))
                                    Text("书源管理", Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    if (s.tab == 1) rankList(s, !busy)
                    else if (s.tab == 0) {
                        onlineBooks(s, !busy)
                    } else {
                        val books = vm.library.books.filter { it.onShelf }
                        readingShelf(s.reader, !busy)
                        if (books.isEmpty() && s.reader.books.isEmpty()) item { StudyHint("在「在线找书」里加入作品，或打开本地书。") }
                        if (books.isNotEmpty()) item { StudyCaption("本地作品与笔记") }
                        items(books, key = { it.id }) { b ->
                            StudyRow(
                                b.title,
                                "${b.chapters.size} 章",
                                if (remember(b) { b.savedStudy() != null }) "回看" else "选用",
                                !busy,
                                b,
                            ) {
                                s.select(b)
                            }
                        }
                    }
                } else if (saved != null && plan == null) {
                    item {
                        StudyCover(book, saved.title, saved.scope)
                        if (saved.complete) StudyReportView(saved, raw, { raw = it }, vm::notify)
                        LineButton({ export(book) }, enabled = !busy) { Text("保存 TXT") }
                    }
                    if (showNotes)
                        items(saved.notes.asReversed()) { note -> StudyNote(note) }
                } else if (plan == null) {
                    item {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = PaperSpace.fields,
                        ) {
                            StudyCover(
                                book,
                                book.title.removeSuffix(" · 番茄榜单资料"),
                                if (book.isRankMaterial) "番茄公开资料 · 非正文"
                                else "${book.chapters.size} 章 · ${book.chapters.sumOf { it.body.length.toLong() }} 字",
                                showIntro = false,
                            )
                            val stored = vm.library.books.any { it.id == book.id }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = PaperSpace.actions,
                            ) {
                                StudyActions(
                                    stored,
                                    !busy && !vm.busy,
                                    { store(book) },
                                    { export(book) },
                                    Modifier.weight(1f, false),
                                )
                                if (!stored)
                                    IconButton({ coverPicker.launch(arrayOf("image/*")) }, enabled = !busy) {
                                        Icon(InkIcon.Image, if (book.coverImage.isEmpty()) "添加封面" else "更换封面")
                                    }
                            }
                            if (!book.isRankMaterial && s.reader.entry == null && book.chapters.isNotEmpty())
                                LineButton({ s.reader.readLocal(book) }, enabled = !busy) { Text("阅读本地书") }
                            if (!book.isRankMaterial && book.blurb.isNotBlank()) BookIntroduction(book.blurb)
                            FormRule()
                        }
                    }
                    item {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = PaperSpace.fields,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (!book.isRankMaterial)
                                Row(
                                    Modifier.widthIn(max = 340.dp).fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = PaperSpace.actions,
                                ) {
                                    StudyIndex("起章", s.from, !busy, Modifier.weight(1f)) { s.from = it }
                                    StudyIndex("末章", s.to, !busy, Modifier.weight(1f)) { s.to = it }
                                    TextButton(
                                        {
                                            s.from = (s.offset + 1).toString()
                                            s.to = (s.offset + book.chapters.size).toString()
                                        },
                                        enabled = !busy,
                                    ) {
                                        Text(if (s.total == book.chapters.size) "全书" else "全选")
                                    }
                                }
                            InkButton(
                                {
                                    focus.clearFocus()
                                    val route = vm.route
                                    val limit = route.contextLimit
                                    val first = s.from.toIntOrNull() ?: 0
                                    val last = s.to.toIntOrNull() ?: 0
                                    s.work("正在计算批次") {
                                        if (route.model.isBlank() || route.endpoint.isBlank())
                                            throw StudyError("请先在模型管理中配置文本模型")
                                        try {
                                            route.url()
                                        } catch (_: IllegalArgumentException) {
                                            throw StudyError("请先在模型管理中检查 HTTPS 接口地址")
                                        }
                                        val offset = s.offset
                                        val count = s.total
                                        val p =
                                            withContext(Dispatchers.Default) {
                                                planStudy(book, first, last, limit, offset, count)
                                            }
                                        s.confirm = p to route
                                    }
                                },
                                Modifier.widthIn(max = 216.dp).fillMaxWidth(),
                                enabled = !busy,
                                compact = true,
                            ) {
                                Text(if (book.isRankMaterial) "核对资料分析用量" else "核对拆书用量")
                            }
                            FormRule()
                        }
                    }
                    if (book.isRankMaterial)
                        item {
                            RankIntroduction(book)
                        }
                    else item { StudyTitle("目录") }
                    if (!book.isRankMaterial)
                        itemsIndexed(book.chapters, key = { _, ch -> ch.id }) { i, ch ->
                            StudyRow("${s.offset + i + 1}  ${ch.title}", "${ch.body.length} 字", "单章", !busy) {
                                s.from = (s.offset + i + 1).toString()
                                s.to = s.from
                                scope.launch { list.scrollToItem(1) }
                            }
                        }
                } else {
                    item {
                        StudyCover(
                            book,
                            plan.title,
                            if (analyzing) plan.scope
                            else "${plan.scope} · ${if (s.done == plan.calls) "已完成" else "未完成"} ${s.done}/${plan.calls} 批",
                        )
                        if (live != null) StudyReportView(live, raw, { raw = it }, vm::notify)
                        if (!busy && s.notes.isNotEmpty())
                            StudyActions(
                                vm.library.books.any { it.id == s.report?.id },
                                !vm.busy,
                                { store(s.reportBook()) },
                                { export(s.reportBook()) },
                            )
                    }
                    if (showNotes) {
                        // 新批次插在前面时，让正在读旧笔记的人停在原处。
                        items(s.notes.toList().asReversed(), key = { it.label }) { note -> StudyNote(note) }
                    }
                }
            }
        }
    }
    s.confirm?.let { (p, route) ->
        InkAlert(
            onDismissRequest = { s.confirm = null },
            title = { Text("确认拆书") },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
                    Text(
                        "《${p.title.removeSuffix(" · 番茄榜单资料")}》",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Column(
                        Modifier.fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow, NoteShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudyFact("范围", "${p.scope} · ${p.inputSize} 字")
                        if (p.empty > 0) StudyFact("跳过", "${p.empty} 个空章")
                        StudyFact("模型", route.model)
                        StudyFact("发送至", route.url().host)
                        StudyFact("用量", "最多 ${p.calls} 次 · 每次输出 ≤ 2400 token")
                    }
                    StudyHint(
                        if (book?.isRankMaterial == true) "发送榜单数据、简介、标签、章名和技能，不含正文。" else "仅发送有权分享的书名、章名、选文、笔记及技能。"
                    )
                    StudyHint("服务商按用量计费，取消前的请求也可能收费。")
                }
            },
            confirmButton = {
                TextButton({
                    s.confirm = null
                    s.start(p, route)
                }) {
                    Text("同意并开始", color = MaterialTheme.colorScheme.tertiary)
                }
            },
            dismissButton = { TextButton({ s.confirm = null }) { Text("取消") } },
        )
    }
    if (discard)
        InkAlert(
            onDismissRequest = { discard = false },
            title = { Text("关闭本次笔记？") },
            text = { Text("未保存的笔记将被清除。") },
            confirmButton = {
                TextButton({
                    discard = false
                    s.resetNotes()
                }) {
                    Text("关闭笔记")
                }
            },
            dismissButton = { TextButton({ discard = false }) { Text("继续查看") } },
        )
}

@Composable
private fun StudyProgress(plan: StudyPlan, done: Int, status: String, cancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fraction = done.toFloat() / plan.calls
    val stage = when {
        done >= plan.calls -> "研读完成"
        plan.scope == "番茄公开资料" -> "研读资料"
        done < plan.parts.size -> "研读正文"
        done + 1 == plan.calls -> "汇总笔记"
        else -> "对照章节"
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("$stage · 已完成 $done/${plan.calls} 批", style = MaterialTheme.typography.titleSmall, color = colors.tertiary)
                Text(
                    studyLabel(status), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(cancel) { Text("取消") }
        }
        InkProgress(Modifier.fillMaxWidth().padding(top = 4.dp), { fraction }, colors.tertiary, active = true)
    }
}

// 批次标签含正文序号、目录序号和章名，后者可能已带章节编号。
private val studyBatchLabel = Regex("""^(正文|资料) (\d+/\d+) · (\d+) · (.+)$""")

private fun studyLabel(label: String): String {
    val match = studyBatchLabel.matchEntire(label) ?: return label
    val (_, _, index, title) = match.destructured
    return if (title.headingSplit() != null) title else "目录 $index · $title"
}

@Composable
private fun StudyNote(note: StudyPart) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StudyCaption(if (studyBatchLabel.matches(note.label)) note.label.substringBefore(" · ") else "研读笔记")
        StudyTitle(studyLabel(note.label))
        SelectionContainer { RichReply(note.body, incomplete = false, study = true) }
        FormRule(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun StudyTitle(title: String) =
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)

@Composable
private fun StudyHint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StudyTabs(labels: List<String>, selected: Int, enabled: Boolean, choose: (Int) -> Unit) {
    Row(Modifier.selectableGroup()) {
        labels.forEachIndexed { i, label ->
            Column(Modifier.weight(1f)) {
                InkChoice(i == selected, { choose(i) }, { Text(label) }, Modifier.fillMaxWidth(), enabled)
                HorizontalDivider(
                    thickness = 1.dp,
                    color =
                        if (i == selected) MaterialTheme.colorScheme.tertiary
                        else MaterialTheme.colorScheme.outlineVariant.copy(.6f),
                )
            }
        }
    }
}

@Composable
internal fun StudyIndex(label: String, value: String, enabled: Boolean, modifier: Modifier, update: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value,
        { update(it.filter { ch -> ch in '0'..'9' }.take(10)) },
        modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        interactionSource = interaction,
        cursorBrush = SolidColor(colors.tertiary),
        textStyle = ComposerText.copy(textAlign = TextAlign.Center, color = colors.onSurface),
    ) { field ->
        Row(
            Modifier.padding(vertical = 5.dp)
                .background(LocalMist.current.field, NoteShape)
                .border(if (focused) 1.5.dp else .8.dp, if (focused) colors.tertiary else colors.outline, NoteShape)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudyHint(label)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { field() }
        }
    }
}

@Composable
private fun StudyRow(
    title: String,
    detail: String,
    action: String,
    enabled: Boolean,
    book: Book? = null,
    click: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = PaperSpace.actions) {
        if (book != null) ShelfThumbnail(book)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) StudyHint(detail)
        }
        TextButton(click, enabled = enabled, modifier = Modifier.semantics { contentDescription = "$action$title" }) {
            Text(action)
        }
    }
    FormRule(Modifier.padding(top = 12.dp))
}

@Composable
private fun StudyActions(
    saved: Boolean,
    enabled: Boolean,
    store: () -> Unit,
    export: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.widthIn(max = 280.dp).fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
        LineButton(store, Modifier.weight(1f), enabled = enabled && !saved) { Text(if (saved) "已在书架" else "加入书架") }
        LineButton(export, Modifier.weight(1f), enabled = enabled) { Text("保存 TXT") }
    }
}

@Composable
private fun StudyFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
        Text(
            label,
            Modifier.width(48.dp),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun StudyReportView(report: StudyReport, raw: Boolean, toggle: (Boolean) -> Unit, notify: (String) -> Unit) {
    StudyTabs(listOf("分项解读", "原始笔记"), if (raw) 1 else 0, true) { toggle(it == 1) }
    if (!raw) StudyCards(report, notify)
}
