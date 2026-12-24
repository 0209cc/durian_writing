package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable
internal fun StoryMemoryPage(vm: Notebook, back: () -> Unit) {
    val book = vm.book
    // 这里选的章节只用来筛选记忆而不会切换正在写的章节
    var selected by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    val index = selected?.let { id -> book.chapters.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
    val chapter = index?.let { book.chapters[it] }
    val until = index ?: book.chapters.lastIndex
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
    val overview = rememberLazyListState()
    var category by rememberSaveable { mutableStateOf(RecordKind.Events) }
    val scan = vm.memories.scanState(book)
    val stale = remember(scan, book) { scan?.isStale(book) == true }
    val colors = MaterialTheme.colorScheme
    fun show(id: String) {
        selected = id
        tab = 0
    }
    BackHandler(enabled = chapter != null) { selected = null }
    Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = PaperSpace.section)) {
        PaperHeader(
            leading = { NavIcon(InkIcon.ArrowLeft, "返回创意工坊", click = back) },
            actions = {
                if (chapter == null && tab == 0 && overview.canScrollBackward) {
                    NavIcon(InkIcon.ArrowUp, "回到记忆开头") { overview.requestScrollToItem(0) }
                }
            },
        ) {
            Text("故事记忆", style = MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (chapter != null) TextButton({ selected = null }) { Text("返回全书") }
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { picker = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (chapter == null) {
                    Text(
                        book.title,
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant,
                    )
                    Text(if (tab == 0) "选择章节" else "范围：全书", style = MaterialTheme.typography.titleSmall)
                } else {
                    Text(
                        (if (tab == 0) "" else "截至 ") + chapter.title,
                        Modifier.weight(1f),
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Icon(InkIcon.ChevronDown, "选择记忆章节", Modifier.size(18.dp))
            }
        }
        InkRule()
        Row(Modifier.selectableGroup()) {
            listOf(if (chapter == null) "全书记忆" else "本章记忆", "时间线", "关系图谱").forEachIndexed { i, text ->
                InkChoice(tab == i, { tab = i }, { Text(text) }, Modifier.weight(1f))
            }
        }
        key(tab, chapter?.id) {
            when (tab) {
                0 ->
                    if (chapter == null) {
                        BookRecords(vm, book, scan, stale, overview, category, { category = it }, ::show)
                    } else ChapterRecords(vm, book, chapter, scan, stale)
                1 -> Timeline(book, until, ::show)
                else -> RelationshipGraph(book, until, ::show)
            }
        }
    }
    if (picker)
        MemoryPicker(book, index, { picker = false }) {
            selected = it
            picker = false
        }
}

@Composable
private fun MemoryPicker(book: Book, active: Int?, close: () -> Unit, choose: (String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState(active ?: book.current)
    fun search(value: String) {
        query = value
        list.requestScrollToItem(0)
    }
    val matches =
        remember(book.chapters, query) {
            val term = query.trim()
            book.chapters.indices.filter { book.chapters[it].title.contains(term, true) || (it + 1).toString() == term }
        }
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = PaperSpace.section)) {
            PaperHeader(actions = { NavIcon(InkIcon.X, "关闭选择记忆章节", click = close) }) {
                Text("选择记忆章节", style = MaterialTheme.typography.titleLarge)
            }
            if (book.chapters.size > 8)
                PaperField(
                    query,
                    ::search,
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("搜索章名或序号") },
                    leadingIcon = { Icon(InkIcon.Search, null) },
                    trailingIcon =
                        if (query.isEmpty()) null
                        else {
                            { NavIcon(InkIcon.X, "清空搜索") { search("") } }
                        },
                )
            TextButton({ choose(null) }, Modifier.fillMaxWidth()) { Text("查看全书") }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                state = list,
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (matches.isEmpty()) item { Text("没有匹配的章节", Modifier.padding(12.dp)) }
                items(matches, key = { book.chapters[it].id }) { i ->
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { choose(book.chapters[i].id) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${i + 1}　${book.chapters[i].title}",
                            Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (i == active) Icon(InkIcon.Check, "已选", tint = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private enum class RecordKind(val title: String, val facts: ((ChapterMemory) -> List<MemoryFact>)? = null) {
    Events("事件"),
    Cast("角色", ChapterMemory::cast),
    Clues("伏笔", ChapterMemory::clues),
    World("世界观", ChapterMemory::world),
    Links("关系", ChapterMemory::links),
}

@Composable
private fun AutoMemory(vm: Notebook, book: Book) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            book.autoMemory,
            enabled = !vm.busy,
            role = Role.Switch,
        ) {
            vm.edit(vm.book.copy(autoMemory = it))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text("自动提取", style = MaterialTheme.typography.titleMedium)
            Note("AI 写入正文后，发送该章和前文名称提取记忆，可能计费。续写会引用全书有效记忆。")
        }
        Switch(book.autoMemory, null, enabled = !vm.busy)
    }
}

@Composable
private fun BookRecords(
    vm: Notebook,
    book: Book,
    scan: ScanState?,
    stale: Boolean,
    list: LazyListState,
    category: RecordKind,
    select: (RecordKind) -> Unit,
    show: (String) -> Unit,
) {
    val chapters = book.chapters
    val written = remember(chapters) { chapters.count { it.body.isNotBlank() } }
    val covered = remember(chapters) { chapters.count { it.validMemory() != null && it.body.isNotBlank() } }
    val facts = category.facts
    val entries =
        remember(chapters, category) {
            if (facts == null) chapters
            else chapters.filter { ch -> ch.validMemory()?.let(facts)?.isNotEmpty() == true }
        }
    var confirm by remember { mutableStateOf(false) }
    var reports by remember { mutableStateOf(false) }
    val running = scan?.running == true
    val extracting = !running && chapters.any { vm.memories.active(book, it) }
    val canScan = written > 0 && !vm.busy && !running && !extracting
    val c = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        Modifier.weight(1f).widthIn(min = 160.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("记忆覆盖 $covered / $written 章", style = MaterialTheme.typography.titleMedium)
                        InkProgress(
                            Modifier.fillMaxWidth(),
                            progress = { covered.toFloat() / written.coerceAtLeast(1) },
                        )
                        Note("共 ${chapters.size} 章，空章不计入覆盖率")
                    }
                    if (running) LineButton({ vm.memories.stopScan(book) }) { Text("停止核查") }
                    else InkButton({ confirm = true }, enabled = canScan, compact = true) { Text("通读全书核查") }
                }
                if (written == 0) Note("写下正文后即可通读全书。")
                else if (extracting) Note("单章记忆提取完成后即可通读。") else if (scan == null) Note("逐章核对人物、时间线、称谓与伏笔。")
                if (scan != null) {
                    ScanProgress(scan, stale)
                    if (scan.reports.isNotEmpty())
                        LineButton({ reports = true }, Modifier.fillMaxWidth()) {
                            Text("查看核查报告（${scan.reports.size} 章）")
                        }
                }
                FormRule()
                AutoMemory(vm, book)
                FormRule()
            }
        }
        item {
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
                RecordKind.entries.forEach { kind ->
                    InkChoice(
                        category == kind,
                        { select(kind) },
                        { Text(kind.title) },
                        Modifier.background(
                            if (category == kind) c.tertiaryContainer.copy(.45f) else c.surface.copy(0f),
                            NoteShape,
                        ),
                    )
                }
            }
            if (entries.isEmpty())
                Text("全书暂无${category.title}记录。", Modifier.padding(vertical = 16.dp), color = c.onSurfaceVariant)
        }
        items(entries, key = { it.id }) { ch ->
            val memory = ch.validMemory()
            Column(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "查看本章记忆") { show(ch.id) }
                    .padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ch.title,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when {
                        vm.memories.active(book, ch) -> Note("提取中")
                        vm.memories.error(book, ch) != null ->
                            Text("提取失败", style = MaterialTheme.typography.bodySmall, color = c.error)
                        ch.body.isBlank() -> Note("尚无正文")
                        memory == null -> Note(if (ch.memory == null) "未提取" else "正文已改，待更新")
                    }
                    Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = c.onSurfaceVariant)
                }
                if (memory != null) {
                    if (facts == null) memory.events.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    else
                        facts(memory).forEach {
                            Text("${it.label}　${it.detail}", style = MaterialTheme.typography.bodyLarge)
                        }
                }
            }
            FormRule()
        }
    }
    if (confirm)
        InkAlert(
            onDismissRequest = { confirm = false },
            title = { Text("通读全书核查？") },
            text = {
                val resume = scan != null && !stale && scan.done in 1 until scan.total
                Text(
                    buildString {
                        append("通读《${book.title}》会按章分段，将全部 $written 章非空正文、故事记忆与相关设定发送给文本模型，核对人物、时间线、称谓与伏笔。")
                        if (resume) append("本次从未完成章节继续。")
                        else if (!scan?.reports.isNullOrEmpty()) append("重新通读将替换上次核查报告。")
                        append("\n\n每段分别提取和核查，可能多次计费。逐章更新记忆，不会修改正文。可随时停止，已完成的章节会保留。")
                    }
                )
            },
            confirmButton = {
                TextButton(
                    {
                        confirm = false
                        if (canScan && vm.book == book) vm.memories.scan(book, vm.route)
                    },
                    enabled = canScan,
                ) {
                    Text("开始核查")
                }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } },
        )
    if (reports && scan != null)
        ScanReports(book, scan, stale, { reports = false }) {
            reports = false
            show(it)
        }
}

@Composable
private fun ScanProgress(scan: ScanState, stale: Boolean) {
    val c = MaterialTheme.colorScheme
    Text("已核查 ${scan.done} / ${scan.total} 章", style = MaterialTheme.typography.titleSmall)
    if (scan.running) {
        InkProgress(
            Modifier.fillMaxWidth(),
            progress = { scan.done.toFloat() / scan.total.coerceAtLeast(1) },
            color = c.tertiary,
        )
        Note("离开本页不会中断核查。")
    }
    if (scan.status.isNotBlank())
        Text(
            scan.status,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (!scan.running && scan.done < scan.total) c.tertiary else c.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    if (stale) StaleWarning()
}

@Composable private fun StaleWarning() = Text("核查报告已过期，请重新通读全书。", color = MaterialTheme.colorScheme.error)

@Composable
private fun ReportText(report: ScanReport) {
    // 同章可能有多次生成的内容所以要分块排版
    val blocks = remember(report.text) { splitArticle(report.text, 1200) }
    SelectionContainer {
        Column { blocks.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) } }
    }
}

@Composable
private fun ScanReports(book: Book, scan: ScanState, stale: Boolean, close: () -> Unit, show: (String) -> Unit) {
    val byId = remember(book.chapters) { book.chapters.associateBy { it.id } }
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().padding(horizontal = PaperSpace.section)) {
            PaperHeader(actions = { NavIcon(InkIcon.X, "关闭核查报告", click = close) }) {
                Text("全书核查报告", style = MaterialTheme.typography.titleLarge)
            }
            if (stale) StaleWarning()
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(scan.reports, key = { it.chapterId }) { report ->
                    val chapter = byId[report.chapterId]
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(
                            enabled = chapter != null,
                            role = Role.Button,
                            onClickLabel = "查看本章记忆",
                        ) {
                            show(report.chapterId)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            chapter?.title ?: "原章节已移除",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (chapter != null) Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp))
                    }
                    ReportText(report)
                    FormRule(Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun ChapterRecords(vm: Notebook, book: Book, chapter: Chapter, scan: ScanState?, stale: Boolean) {
    val busy = vm.memories.active(book, chapter)
    val error = vm.memories.error(book, chapter)
    val memory = chapter.validMemory()
    val report = scan?.reports?.firstOrNull { it.chapterId == chapter.id }
    val editable = !vm.busy && scan?.running != true
    var clear by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        verticalArrangement = PaperSpace.fields,
    ) {
        AutoMemory(vm, book)
        FormRule()
        if (scan?.running == true) {
            ScanProgress(scan, stale)
            LineButton({ vm.memories.stopScan(book) }) { Text("停止核查") }
        }
        when {
            busy -> {
                InkProgress(Modifier.fillMaxWidth())
                Note("正在提取，离开本页不会中断。")
            }
            error != null -> Text(error, color = c.error)
            chapter.body.isBlank() -> Note("本章还没有正文。可在上方选择已写好的章节。")
            memory == null -> Note(if (chapter.memory == null) "还没有本章记忆。" else "正文已修改，旧记忆已暂停引用。请重新提取。")
        }
        if (editable && !busy && chapter.body.isNotBlank()) Note("提取会分段发送本章正文及前文名称，可能多次计费。")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (busy) LineButton({ vm.memories.cancel(book, chapter) }) { Text("停止提取") }
            else {
                LineButton(
                    { vm.memories.start(book, chapter.id, vm.route) },
                    Modifier.weight(1f),
                    enabled = editable && chapter.body.isNotBlank(),
                ) {
                    Text(if (chapter.memory != null || error != null) "重新提取" else "提取本章记忆")
                }
                if (chapter.memory != null) NavIcon(InkIcon.Trash2, "清除本章记忆", editable) { clear = true }
            }
        }
        if (report != null) {
            FormRule()
            Text("本章核查报告", style = MaterialTheme.typography.titleMedium, color = c.tertiary)
            if (stale && scan?.running != true) StaleWarning()
            ReportText(report)
        }
        if (memory != null)
            SelectionContainer {
                Column(verticalArrangement = PaperSpace.fields) {
                    MemorySection("关键事件", memory.events)
                    listOf(
                            "角色状态" to memory.cast,
                            "伏笔进度" to memory.clues,
                            "世界观更新" to memory.world,
                            "人物关系" to memory.links,
                        )
                        .forEach { (title, facts) ->
                            MemorySection(title, facts.map { "${it.label}　${it.detail}" })
                        }
                }
            }
    }
    if (clear && editable && !busy)
        InkAlert(
            onDismissRequest = { clear = false },
            title = { Text("清除本章记忆？") },
            text = { Text("只清除《${chapter.title}》的自动摘录，正文、手动设定和其他章节不变。") },
            confirmButton = {
                TextButton({
                    val live = vm.book
                    if (
                        live.id == book.id &&
                            !vm.busy &&
                            vm.memories.scanState(live)?.running != true &&
                            !vm.memories.active(live, chapter)
                    ) {
                        vm.edit(
                            live.copy(
                                chapters = live.chapters.map { if (it == chapter) it.copy(memory = null) else it }
                            )
                        )
                    }
                    clear = false
                }) {
                    Text("清除")
                }
            },
            dismissButton = { TextButton({ clear = false }) { Text("取消") } },
        )
}

@Composable
private fun MemorySection(title: String, rows: List<String>) {
    FormRule()
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
    if (rows.isEmpty()) Note("本章无变化") else rows.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
}

@Composable
private fun Timeline(book: Book, index: Int, show: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    val changes = remember(book.story) { book.story.cast.groupBy { it.chapterId } }
    val threads = remember(book.story) { book.story.threads.groupBy { it.chapterId } }
    val resolved = remember(book.story) { book.story.threads.groupBy { it.resolvedId } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item { Note("按章节倒序排列，点章节查看记忆。") }
        items(index + 1, key = { book.chapters[index - it].id }) { offset ->
            val ch = book.chapters[index - offset]
            val data = ch.validMemory()
            Column(
                Modifier.fillMaxWidth()
                    .clickable { show(ch.id) }
                    .drawBehind {
                        val x = 7.dp.toPx()
                        val y = 26.dp.toPx()
                        drawLine(
                            c.outlineVariant,
                            Offset(x, if (offset == 0) y else 0f),
                            Offset(x, if (offset == index) y else size.height),
                            1.dp.toPx(),
                        )
                        drawCircle(if (offset == 0) c.tertiary else c.primary, 4.dp.toPx(), Offset(x, y))
                    }
                    .padding(start = 26.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    ch.title,
                    color = if (offset == 0) c.tertiary else c.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (data != null) data.events.forEach { Text(it) }
                else Note(ch.summary.ifBlank { if (ch.body.isBlank()) "尚无正文" else "未提取有效记忆" })
                changes[ch.id]?.forEach { Note("${it.label} · ${it.text}") }
                threads[ch.id]?.forEach { Note("埋下 · ${it.text}") }
                resolved[ch.id]?.forEach { Note("回收 · ${it.text}") }
                data?.clues?.forEach { Note("${it.name} · ${it.detail}") }
            }
        }
    }
}

@Composable
private fun RelationshipGraph(book: Book, index: Int, show: (String) -> Unit) {
    val edges = remember(book, index) { book.relations(index) }
    if (edges.isEmpty()) {
        Text("所选范围内还没有关系记录。可提取章节记忆，或在人物状态中添加两人的关系。", Modifier.padding(vertical = 18.dp))
        return
    }
    val names =
        remember(edges) {
            edges
                .flatMap { listOf(it.fact.name, it.fact.other) }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .map { it.key }
        }
    var center by rememberSaveable { mutableStateOf("") }
    val person = center.takeIf { it in names } ?: names.first()
    val around = edges.filter { it.fact.name == person || it.fact.other == person }
    var page by rememberSaveable(person) { mutableIntStateOf(0) }
    val pages = around.chunked(6)
    val visible = pages[page.coerceIn(pages.indices)]
    val c = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            LazyRow(Modifier.fillMaxWidth().selectableGroup()) {
                items(names) { name -> InkChoice(name == person, { center = name }, { Text(name) }) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().height(254.dp)) {
                val r = minOf(maxWidth - 80.dp, maxHeight - 64.dp) / 2
                visible.forEachIndexed { i, edge ->
                    val a = (i * 2.0 / visible.size - .5) * PI
                    val x = r * cos(a).toFloat()
                    val y = r * sin(a).toFloat()
                    val label = if (edge.fact.name == person) edge.fact.other else edge.fact.name
                    Canvas(Modifier.matchParentSize()) {
                        drawLine(c.outline, this.center, this.center + Offset(x.toPx(), y.toPx()), 1.dp.toPx())
                    }
                    Box(
                        Modifier.align(Alignment.Center)
                            .offset(x, y)
                            .width(72.dp)
                            .height(54.dp)
                            .clip(NoteShape)
                            .background(c.surface)
                            .border(1.dp, c.outlineVariant, NoteShape)
                            .clickable { center = label }
                            .padding(4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
                Box(
                    Modifier.align(Alignment.Center).size(68.dp).background(c.tertiary, CircleShape).padding(7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        person,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = c.onTertiary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
            if (pages.size > 1)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton({ page-- }, enabled = page > 0) { Text("上一组") }
                    Note("${page + 1} / ${pages.size}")
                    TextButton({ page++ }, enabled = page < pages.lastIndex) { Text("下一组") }
                }
            InkRule()
        }
        items(visible) { edge ->
            val ch = book.chapters[edge.index]
            Column(
                Modifier.fillMaxWidth().clickable { show(ch.id) }.padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(edge.fact.label, style = MaterialTheme.typography.titleMedium)
                Text(edge.fact.detail)
                Note("出自《${ch.title}》")
            }
            FormRule()
        }
    }
}
