package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val chapterDate = DateTimeFormatter.ofPattern("yyyy.MM.dd  HH:mm")

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Catalog(
    vm: Notebook,
    back: () -> Unit,
    open: (Page) -> Unit,
    ask: (String) -> Unit,
    export: () -> Unit,
    chapters: () -> Unit,
) {
    val book = vm.book
    val c = MaterialTheme.colorScheme
    var tab by rememberSaveable(book.id) { mutableIntStateOf(0) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf("") }
    var rename by remember { mutableStateOf<Chapter?>(null) }
    var editingId by remember(book.id, tab, reverse) { mutableStateOf<String?>(null) }
    val view = remember(book) { StoryView(book, wholeBook = true) }
    val total = remember(book.chapters) { book.chapters.sumOf { it.body.editorCount().toLong() } }
    val session = EditorSession(book, vm::edit)
    val close = { panel = "" }
    Column(Modifier.fillMaxSize()) {
        PaperHeader(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            leading = {
                IconButton(onClick = back) { Icon(InkIcon.ArrowLeft, "返回") }
                if (tab == 0) IconButton(onClick = chapters) { Icon(InkIcon.Panel, "章节目录") }
            },
            actions = {
                if (tab != 0) IconButton(onClick = { panel = "cards" }) { Icon(InkIcon.Search, "搜索卡片") }
            },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    book.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${"%,d".format(total)} 字", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup()) {
                listOf("章节", "大纲", "情节", "角色", "伏笔").forEachIndexed { index, label ->
                    val active = index == tab
                    Box(
                        Modifier.widthIn(min = 48.dp).heightIn(min = 50.dp).selectable(active, role = Role.Tab) {
                            tab = index
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            Modifier.padding(horizontal = 6.dp),
                            color = if (active) c.tertiary else c.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
            if (tab == 0) {
                if (
                    androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width >=
                        with(androidx.compose.ui.platform.LocalDensity.current) { 396.dp.roundToPx() }
                )
                    IconButton(onClick = { panel = "trash" }) { Icon(InkIcon.Trash, "章节回收站") }
                IconButton(onClick = { reverse = !reverse }) {
                    Icon(if (reverse) InkIcon.ArrowDown else InkIcon.ArrowUp, if (reverse) "切换为正序" else "切换为倒序")
                }
            }
            IconButton(onClick = { panel = "more" }) { Icon(InkIcon.Ellipsis, "作品选项") }
        }
        HorizontalDivider()
        if (tab == 0) {
            val latest =
                remember(book.chapters) { book.chapters.maxByOrNull { it.modified }?.takeIf { it.modified > 0 }?.id }
            key(reverse) {
                val list = rememberLazyListState(if (reverse) 0 else book.current)
                val revealed = remember(book.id, editingId, panel, vm.busy) { mutableStateOf<String?>(null) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                    items(
                        book.chapters.size,
                        key = { book.chapters[if (reverse) book.chapters.lastIndex - it else it].id },
                    ) { pos ->
                        val i = if (reverse) book.chapters.lastIndex - pos else pos
                        val ch = book.chapters[i]
                        val active = i == book.current
                        val color = if (active) c.primary else c.onSurface
                        if (editingId == ch.id && !ch.finalized) {
                            ChapterRenameRow(ch, session) { if (editingId == ch.id) editingId = null }
                        } else
                            ChapterSwipe(
                                ch.id,
                                revealed,
                                !vm.busy && editingId == null,
                                recycle = {
                                    if (!vm.busy && vm.book.id == book.id) {
                                        vm.save(vm.library.recordEdit(vm.book.removeChapter(ch.id)), true)
                                        vm.notify("已移入回收站")
                                    }
                                },
                            ) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                if (revealed.value != null) revealed.value = null
                                                else {
                                                    session.select(ch.id)
                                                    open(Page.Editor)
                                                }
                                            },
                                            onLongClickLabel = if (ch.finalized) null else "修改章节标题",
                                            onLongClick = if (ch.finalized) null else ({ editingId = ch.id }),
                                        )
                                        .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(
                                            ch.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = color,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                "${remember(ch.body){ch.body.editorCount()}} 字",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = c.onSurfaceVariant,
                                            )
                                            val date =
                                                if (ch.modified > 0)
                                                    chapterDate.format(
                                                        Instant.ofEpochMilli(ch.modified).atZone(ZoneId.systemDefault())
                                                    )
                                                else ""
                                            Text(
                                                date,
                                                Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = c.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val status =
                                                when {
                                                    ch.finalized -> "已定稿"
                                                    latest == ch.id -> "最新编辑"
                                                    active -> "上次打开"
                                                    ch.plan.isNotBlank() -> "有蓝图"
                                                    else -> ""
                                                }
                                            if (status.isNotEmpty())
                                                Text(
                                                    status,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (ch.finalized) c.tertiary else c.primary,
                                                )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            rename = ch
                                            panel = "chapter"
                                        }
                                    ) {
                                        Icon(
                                            InkIcon.Ellipsis,
                                            "${ch.title}的操作",
                                            Modifier.size(19.dp),
                                            c.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        HorizontalDivider(Modifier.padding(start = 20.dp), color = c.outlineVariant.copy(.66f))
                    }
                }
            }
            CreateButton(
                "新建章节",
                {
                    if (!vm.busy && vm.book.id == book.id) {
                        EditorSession(vm.book, vm::edit).add()
                        open(Page.Editor)
                    }
                },
                Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp).semantics {
                    contentDescription = "新建章节"
                },
                enabled = !vm.busy,
            )
        } else
            key(tab, book.id) {
                val kind =
                    when (tab) {
                        1 -> CardKind.Outline
                        2 -> CardKind.Plot
                        3 -> CardKind.Character
                        else -> CardKind.Clue
                    }
                var creating by remember { mutableStateOf<Pair<String, String>?>(null) }
                val tools =
                    PlanTools(
                        header = {
                            CardShelf(
                                vm,
                                kind,
                                browse = { panel = "cards" },
                                create = { creating = "" to "" },
                                bind = { card ->
                                    vm.bindCard(card)
                                    open(Page.Chat)
                                },
                            )
                        },
                        makeCard = { title, text -> creating = title to text },
                    )
                Box(
                    Modifier.align(Alignment.CenterHorizontally)
                        .widthIn(max = 720.dp)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp)
                ) {
                    when (tab) {
                        1 -> Outline(book, 1, vm::edit, tools, ask)
                        2 -> Outline(book, 3, vm::edit, tools, ask)
                        3 -> CastTimeline(book, view, vm::edit, tools)
                        4 -> Threads(book, view, vm::edit, tools)
                    }
                }
                if (panel == "cards")
                    CardMenu(vm, kind, close) {
                        close()
                        open(Page.Chat)
                    }
                creating?.let { (title, body) ->
                    CardEditor(kind, title, body, close = { creating = null }, cards = book.cards) { name, text, profile
                        ->
                        vm.saveCard(WritingCard(kind, name, text, profile = profile))
                        creating = null
                    }
                }
            }
    }
    when (panel) {
        "info" ->
            BookSheet(book, vm.library.folderNames, vm.busy, close) {
                vm.edit(it)
                close()
            }
        "more" ->
            PaperSheet("作品选项", close) {
                ToolGrid(columns = 3) {
                    tile(InkIcon.Palette, "封面工坊") {
                        close()
                        open(Page.Cover)
                    }
                    tile(InkIcon.PenLine, "修改书籍信息") { panel = "info" }
                    tile(InkIcon.FolderOpen, "素材库") {
                        close()
                        open(Page.Materials)
                    }
                    tile(InkIcon.Sparkles, "DSH 写作助手") {
                        close()
                        open(Page.Chat)
                    }
                    tile(InkIcon.Download, "导出作品") {
                        close()
                        export()
                    }
                    tile(InkIcon.Trash, "章节回收站", "${book.removed.size} 章") { panel = "trash" }
                }
            }
        "trash" ->
            PaperSheet("章节回收站", close) {
                if (book.removed.isEmpty()) Text("暂无删除的章节", Modifier.padding(16.dp), color = c.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(book.removed, key = { it.chapter.id }) { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                item.chapter.title,
                                Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = {
                                    session.restore(item.chapter.id)
                                    close()
                                }
                            ) {
                                Text("恢复")
                            }
                            IconButton(
                                onClick = {
                                    rename = item.chapter
                                    panel = "purge"
                                }
                            ) {
                                Icon(InkIcon.Trash2, "永久删除${item.chapter.title}", tint = c.error)
                            }
                        }
                    }
                }
            }
    }
    rename?.let { ch ->
        when (panel) {
            "chapter" ->
                PaperSheet(ch.title, close) {
                    ToolGrid(columns = 3) {
                        if (!ch.finalized)
                            tile(InkIcon.Pencil, "修改章节标题") {
                                close()
                                editingId = ch.id
                            }
                        tile(InkIcon.History, "版本与批注") {
                            session.select(ch.id)
                            panel = "review"
                        }
                        if (!vm.busy) tile(InkIcon.Trash, "移入回收站") { panel = "remove" }
                    }
                }
            "review" -> Review(book, null, "", vm::edit, close)
            "remove" ->
                Confirm("删除「${ch.title}」？", "可在章节回收站恢复。", close) {
                    session.delete(ch.id)
                    close()
                }
            "purge" ->
                Confirm("永久删除「${ch.title}」？", "正文、版本及关联规划将无法恢复。", close) {
                    session.purge(ch.id)
                    panel = "trash"
                }
        }
    }
}
