package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val sections = listOf("设定", "架构", "蓝图", "情节")
private val guides =
    listOf(
        "类型与读者\n写作语言与叙述视角\n计划章数与每章字数\n核心主题与文风",
        "故事前提\n角色名单与动机\n世界观与规则\n情节大纲与转折",
        "主角的小目标\n出场人物与场景\n冲突与转折\n章末悬念",
        "主线事件与因果\n支线与主线的交汇\n关键转折与人物选择\n高潮与收束",
    )

@Composable
internal fun BookDetail(title: String, book: Book, close: () -> Unit, body: @Composable () -> Unit) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val night = LocalMist.current.night
        LaunchedEffect(view, night) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            if (android.os.Build.VERSION.SDK_INT < 35) {
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
            }
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !night
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            ThemePaper()
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 760.dp)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp)
                ) {
                    PaperHeader(actions = { MistIcon(InkIcon.X, "关闭$title", click = close) }) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = LocalWritingFont.current,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "${book.title} · ${book.chapter.title}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    body()
                }
            }
        }
    }
}

/** 只有目录页显示书架而编辑器和素材库直接复用表单 */
internal class PlanTools(val header: @Composable () -> Unit, val makeCard: (String, String) -> Unit)

@Composable
internal fun Outline(book: Book, tab: Int, save: (Book) -> Unit, tools: PlanTools? = null, ask: (String) -> Unit) {
    val title = sections[tab]
    val draft =
        when (tab) {
            0 -> book.story.setting
            1 -> book.story.structure
            2 -> book.chapter.plan
            else -> book.story.plot
        }
    val guide = guides[tab]
    var graph by rememberSaveable(book.id, tab, book.chapter.id) { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (tools != null) tools.header()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when (tab) {
                    0 -> "全书设定"
                    1 -> "全书大纲"
                    2 -> "第 ${book.current + 1} 章蓝图"
                    else -> "全书情节"
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = LocalWritingFont.current,
            )
            if (tab == 1 || tab == 2) MapSwitch(graph) { graph = !graph }
            Text(
                "${remember(draft) { draft.editorCount() }} 字  自动保存",
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
        }
        if (graph && tab in 1..2) MindMapPanel(
            if (tab == 1) book.title else book.chapter.title,
            draft,
            if (tab == 1) book.story.structureLayout else book.chapter.planLayout,
            { layout ->
                if (tab == 1) save(book.copy(story = book.story.copy(structureLayout = layout)))
                else save(book.copy(chapters = book.chapters.map { if (it.id == book.chapter.id) it.copy(planLayout = layout) else it }))
            },
            { save(book.applyPlan(it, "保存$title")) },
            Modifier.fillMaxWidth().height(320.dp),
            onTitle = if (tab == 2 && book.chapter.finalized) null else { name ->
                if (tab == 1) save(book.copy(title = name))
                else save(book.copy(chapters = book.chapters.map { if (it.id == book.chapter.id) it.withMapTitle(name) else it }))
            },
        ) else PaperField(
            draft,
            { save(book.applyPlan(it, "保存$title")) },
            Modifier.fillMaxWidth(),
            label = { Text(if (tab == 2) "本章蓝图" else "作品$title") },
            placeholder = { Text(guide) },
            minLines = 6,
            maxLines = 14,
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (draft.isBlank())
                    TextButton(
                        onClick = {
                            save(book.applyPlan(guide.lines().joinToString("：\n\n", postfix = "："), "保存$title"))
                        }
                    ) {
                        Icon(InkIcon.List, null, Modifier.size(18.dp))
                        Text("填入模板")
                    }
                else if (tools != null)
                    TextButton(
                        onClick = {
                            tools.makeCard(if (tab == 1) "全书大纲" else "全书情节", draft)
                        }
                    ) {
                        Icon(InkIcon.Copy, null, Modifier.size(18.dp))
                        Text(if (tab == 1) "另存为大纲卡" else "另存为情节卡")
                    }
            }
            InkButton(
                onClick = {
                    ask(
                        buildString {
                            append(
                                "请为《${book.title}》起草${if (tab == 2) "第 ${book.current + 1} 章" else "全书"}$title，按以下项目分节，只给出可直接采用的完整草案：\n$guide"
                            )
                            if (tab == 1 && draft.isNotBlank()) append("\n已有架构供修订：\n${draft.take(5000)}")
                            if (tab == 2) append("\n以本章可知信息为限，核对当前人物关系与到期伏笔。")
                            if (tab == 3) {
                                if (book.story.hasStructure()) append("\n全书大纲：\n${book.story.structure.take(3000)}")
                                if (draft.isNotBlank()) append("\n已有情节供修订：\n${draft.take(5000)}")
                            }
                        }
                    )
                }
            ) {
                Icon(InkIcon.Sparkles, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("AI 拟稿")
            }
        }
        if (tab == 2 && draft.isNotBlank())
            LineButton(
                onClick = {
                    ask("请对照本章蓝图、截至本章的人物状态与关系、到期伏笔，逐项指出冲突，给出依据与调整建议。不要补造未提供的线索。")
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            ) {
                Icon(InkIcon.ListChecks, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("检查蓝图一致性")
            }
        val scope =
            when (tab) {
                0 -> "全书共用，随写作请求发送。"
                1 -> "日常写作不自动发送完整大纲。"
                2 -> "蓝图只随本章的写作请求发送。"
                else -> "情节全书共用，不会改动章纲。"
            }
        Text(
            "${scope}AI 拟稿只预填指令，收到草案后可选「保存$title」采用。",
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
        )
    }
}

@Composable
internal fun CastTimeline(book: Book, view: StoryView, save: (Book) -> Unit, tools: PlanTools? = null) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var editId by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    val data = book.story
    val relationships = remember(view) { view.states.filter { it.other.isNotBlank() } }
    val entries =
        when (filter) {
            1 -> relationships
            2 -> view.history
            else -> view.states
        }
    fun commit(list: List<CastChange>) {
        save(book.copy(story = data.copy(cast = list)))
        editId = null
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (tools != null) tools.header()
            RecordHeading("角色与关系", "记录变化", { editId = "" })
            RecordFilters(
                listOf("最新状态 ${view.states.size}", "关系 ${relationships.size}", "全部记录 ${view.history.size}"),
                filter,
            ) {
                filter = it
            }
            if (entries.isEmpty()) {
                EmptyRecords(
                    if (filter == 1) InkIcon.UsersRound else InkIcon.UserRound,
                    if (filter == 1) "暂无关系记录" else "还没有人物记录",
                    if (filter == 1) "填入关系对象，即可记录两人的关系。" else "点「记录变化」写下人物身份、近况或关系，供全书使用。",
                )
            } else
                Text(
                    if (filter == 2) "全书记录和原有章节变化均可在这里编辑。"
                    else "全书记录作为初始状态，已有章节变化按章序更新。",
                    Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
        items(entries, key = { it.id }) { change ->
            val chapter = view.castScope(change)
            RecordEntry(
                if (change.other.isBlank()) InkIcon.UserRound else InkIcon.UsersRound,
                change.label,
                chapter,
                change.text,
                edit = { editId = change.id },
                copy =
                    if (tools == null) null
                    else {
                        { tools.makeCard(change.label, "$chapter\n${change.text}") }
                    },
            )
        }
    }
    editId?.let { id ->
        val exists = id.isNotEmpty()
        val entry = remember(id) { if (exists) data.cast.find { it.id == id } else CastChange("", text = "") } ?: return@let
        Sheet(if (exists) "编辑记录" else "记录变化", { editId = null }) {
            var name by rememberSaveable { mutableStateOf(entry.name) }
            var other by rememberSaveable { mutableStateOf(entry.other) }
            var text by rememberSaveable { mutableStateOf(entry.text) }
            val value = entry.copy(name = name.trim(), other = other.trim(), text = text.trim())
            val conflict =
                data.cast.any { it.id != entry.id && it.chapterId == entry.chapterId && it.pair == value.pair }
            Hint(if (entry.chapterId == null) "全书共用，不绑定章节。" else "从${view.castScope(entry)}生效，直到下一次变化。")
            Field("人物姓名", name, { name = it })
            val people = remember(view) {
                view.states.flatMap { listOf(it.name, it.other) }.filter { it.isNotBlank() }.distinct()
            }
            if (!exists && people.isNotEmpty())
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    people.forEach { person -> TextButton(onClick = { name = person }) { Text(person) } }
                }
            Field("关系对象（留空则记录个人状态）", other, { other = it })
            Field(if (other.isBlank()) "身份、位置、近况与已知信息" else "两人的关系与变化原因", text, { text = it }, true)
            val same = name.isNotBlank() && value.name == value.other
            if (conflict || same)
                Text(if (same) "请选择另一位人物" else "已有相同记录，请在「全部记录」中编辑。", color = MaterialTheme.colorScheme.error)
            SaveActions(
                exists,
                !conflict && !same && name.isNotBlank() && text.isNotBlank(),
                { commit(data.cast - entry) },
            ) {
                filter = 2
                commit((data.cast - entry) + value)
            }
        }
    }
}

@Composable
internal fun Threads(book: Book, view: StoryView, save: (Book) -> Unit, locate: (ThreadNote) -> Unit) {
    var editId by rememberSaveable(book.id) { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val data = book.story
    val (dueNotes, remaining) = remember(view) { view.threads.partition(view::due) }
    val (resolvedNotes, later) = remember(view) { remaining.partition(view::resolved) }
    val entries =
        remember(view, filter) {
            when (filter) {
                1 -> dueNotes
                2 -> later
                3 -> resolvedNotes
                else -> view.threads.sortedByDescending { it.createdAt }
            }
        }
    fun commit(list: List<ThreadNote>) {
        save(book.copy(story = data.copy(threads = list)))
        editId = null
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            RecordFilters(
                listOf(
                    "全部 ${view.threads.size}",
                    "到期 ${dueNotes.size}",
                    "待回收 ${later.size}",
                    "已回收 ${resolvedNotes.size}",
                ),
                filter,
            ) {
                filter = it
            }
            if (entries.isEmpty()) {
                EmptyRecords(
                    InkIcon.Bookmark,
                    when (filter) {
                        1 -> "没有到期或逾期的线索"
                        2 -> "没有待回收的线索"
                        3 -> "暂无回收记录"
                        else -> "还没有伏笔"
                    },
                    if (filter == 0) "在正文中长按选中文字，点「新建伏笔」。" else "切换到「全部」查看其他伏笔。",
                )
            }
        }
        items(entries, key = { it.id }) { note ->
            val chapter = view.index(note.chapterId)?.let { book.chapters[it] }
            ThreadRow(note, chapter, view, edit = { editId = note.id }, locate = { locate(note) })
        }
    }
    editId?.let { id ->
        val entry = data.threads.find { it.id == id } ?: return@let
        ThreadEditor(book, view, entry, true, { editId = null }, { commit(data.threads - entry) }) { value ->
            filter = 0
            commit(data.threads.map { if (it.id == id) value else it })
        }
    }
}

private val threadTime = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm", Locale.ROOT)

@Composable
private fun ThreadRow(note: ThreadNote, chapter: Chapter?, view: StoryView, edit: () -> Unit, locate: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val anchored = chapter != null && note.locatedIn(chapter)
    val time = remember(note.createdAt) {
        if (note.createdAt > 0L) Instant.ofEpochMilli(note.createdAt).atZone(ZoneId.systemDefault()).format(threadTime)
        else ""
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "编辑伏笔", onClick = edit)
        .padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(InkIcon.Pencil, null, Modifier.padding(top = 3.dp).size(16.dp), c.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(note.text, style = type.titleMedium, fontFamily = LocalWritingFont.current,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note.remark.isNotBlank()) Text(note.remark, style = type.bodyMedium,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (note.source.isNotEmpty()) {
                val link = if (anchored) Modifier.clickable(role = Role.Button, onClickLabel = "定位原文", onClick = locate)
                    else Modifier
                Surface(shape = RoundedCornerShape(9.dp), color = c.onSurface.copy(alpha = .055f)) {
                    Row(Modifier.fillMaxWidth().then(link).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(note.source, Modifier.weight(1f), style = type.bodyMedium, color = c.onSurfaceVariant,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (anchored) Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), c.onSurfaceVariant)
                    }
                }
                if (!anchored) Hint("原文已移除，仅保留摘录")
            }
            if (view.resolved(note) || view.target(note) != null) {
                val status = if (view.resolved(note) || view.due(note)) view.status(note) else "计划第 ${view.target(note)} 章回收"
                Text(status, style = type.labelMedium, color = if (view.due(note)) c.tertiary else c.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(chapter?.title ?: "全书", Modifier.weight(1f), style = type.bodySmall, color = c.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (time.isNotEmpty()) Text(time, style = type.bodySmall, color = c.onSurfaceVariant)
            }
        }
    }
    HorizontalDivider(color = c.outlineVariant.copy(alpha = .55f))
}

@Composable
internal fun ThreadEditor(
    book: Book, view: StoryView, entry: ThreadNote, exists: Boolean, close: () -> Unit,
    remove: () -> Unit = {}, save: (ThreadNote) -> Unit,
) {
    key(entry.id) {
        val start = view.index(entry.chapterId) ?: 0
        var due by rememberSaveable { mutableStateOf(entry.dueId) }
        var number by rememberSaveable { mutableStateOf(view.target(entry)?.toString().orEmpty()) }
        var resolved by rememberSaveable { mutableStateOf(entry.resolvedId) }
        var text by rememberSaveable { mutableStateOf(entry.text) }
        var remark by rememberSaveable { mutableStateOf(entry.remark) }
        var picker by rememberSaveable { mutableStateOf("") }
        val custom = if (due != null) null else number.toIntOrNull()?.takeIf { it > start }
        val invalid = due == null && number.isNotEmpty() && custom == null
        val done = view.index(resolved)
        Sheet(if (exists) "编辑伏笔" else "埋下伏笔", close) {
            Field("伏笔标题", text, { text = it }, multiline = entry.source.isEmpty())
            Field("备注（选填）", remark, { remark = it }, true)
            if (entry.source.isNotEmpty()) Hint("原文：${entry.source}", 4)
            PaperField(
                number,
                {
                    number = it.trim()
                    due = null
                },
                Modifier.fillMaxWidth(),
                label = { Text("目标章节（选填）") },
                placeholder = { Text("例如 30") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = invalid,
                suffix = { Text("章") },
                trailingIcon = {
                    if (due != null || number.isNotEmpty())
                        IconButton({ due = null; number = "" }) { Icon(InkIcon.X, "清除目标章节") }
                },
            )
            if (invalid)
                Text("请输入不小于 ${start + 1} 的整数章号。", color = MaterialTheme.colorScheme.error)
            else if (due != null)
                Hint(view.index(due)?.let { "跟随章节《${book.chapters[it].title}》" } ?: "目标章节在回收站，恢复后继续提醒。")
            else Hint("可填未创建的章号，按目录顺序提醒，不会新建章节。")
            LineButton(onClick = { picker = "due" }, modifier = Modifier.fillMaxWidth()) {
                Text("从已有章节选择")
                Icon(InkIcon.ChevronDown, null)
            }
            if (done != null && (view.wholeBook || done <= book.current)) {
                TextButton(onClick = { resolved = null }) { Text("撤销第 ${done + 1} 章的回收") }
            } else if (view.wholeBook) {
                TextButton(onClick = { picker = "resolved" }) { Text("标记回收章节") }
            } else {
                LineButton({ resolved = book.chapter.id }) { Text("确认本章已回收") }
            }
            if (entry.resolvedId != null && resolved != entry.resolvedId) Hint("保存后会替换原回收记录。")
            SaveActions(exists, text.isNotBlank() && !invalid, remove) {
                val value = entry.copy(text = text.trim(), remark = remark.trim(), dueId = due, dueChapter = custom,
                    resolvedId = resolved, createdAt = if (exists) entry.createdAt else System.currentTimeMillis())
                save(value)
            }
        }
        if (picker.isNotEmpty()) {
            val selectingDue = picker == "due"
            val active = if (selectingDue) view.index(due) ?: custom?.minus(1) else done
            ChapterPicker(
                book,
                if (selectingDue) "选择目标章节" else "标记回收章节",
                start,
                active?.takeIf { it in book.chapters.indices } ?: -1,
                { picker = "" },
            ) {
                if (selectingDue) {
                    due = book.chapters[it].id
                    number = (it + 1).toString()
                } else resolved = book.chapters[it].id
                picker = ""
            }
        }
    }
}

@Composable
private fun RecordHeading(title: String, action: String, add: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontFamily = LocalWritingFont.current,
        )
        CreateButton(action, add)
    }
}

@Composable
private fun RecordFilters(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            InkChoice(selected == index, { select(index) }, { Text(label) })
        }
    }
}

@Composable
private fun EmptyRecords(icon: ImageVector, title: String, hint: String) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(24.dp), c.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Hint(hint)
        }
    }
}

@Composable
private fun RecordEntry(
    icon: ImageVector,
    title: String,
    caption: String,
    text: String,
    urgent: Boolean = false,
    edit: () -> Unit,
    copy: (() -> Unit)?,
) {
    val c = MaterialTheme.colorScheme
    val tint = if (urgent) c.error else c.primary
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f)
                .clickable(role = Role.Button, onClickLabel = "编辑记录", onClick = edit)
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, null, Modifier.padding(top = 2.dp).size(20.dp), tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (urgent) tint else c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(caption, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text(
                    text.take(240),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (copy != null)
            IconButton(onClick = copy) { Icon(InkIcon.Copy, "将${title}另存为卡片", Modifier.size(20.dp), c.primary) }
    }
    HorizontalDivider(Modifier.padding(start = 30.dp))
}

@Composable
internal fun KnowledgeList(book: Book, view: StoryView, save: (Book) -> Unit, font: Int = 18) {
    var edit by remember { mutableStateOf<Knowledge?>(null) }
    var reading by remember(book.id) { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val data = book.story
    val visible = remember(data.knowledge, book.current, book.chapters) { book.visibleKnowledge() }
    val volumes = remember(visible) { visible.referenceVolumes() }
    val references = remember(volumes, query) { volumes.filter { it.matches(query.trim()) } }
    val matches = remember(visible, query) { visible.filter { it.sourceTitle.isBlank() && it.matchesMaterial(query.trim()) } }
    val count = matches.size + references.size
    fun commit(list: List<Knowledge>) {
        save(book.copy(story = data.copy(knowledge = list)))
        edit = null
    }
    val c = MaterialTheme.colorScheme
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            PaperField(
                query,
                { query = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索资料标题或正文", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(InkIcon.Search, "搜索资料", Modifier.size(20.dp)) },
                trailingIcon =
                    if (query.isEmpty()) null
                    else ({ IconButton({ query = "" }) { Icon(InkIcon.X, "清空搜索", Modifier.size(18.dp)) } }),
            )
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (query.isBlank()) "本章可见 · $count 条" else "找到 $count 条资料",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = LocalWritingFont.current,
                )
                CreateButton("新增资料", { edit = Knowledge("", "", book.chapter.id) })
            }
        }
        if (count == 0)
            item {
                Column(
                    Modifier.fillMaxWidth().padding(top = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        if (query.isBlank()) InkIcon.BookOpen else InkIcon.TextSearch,
                        null,
                        Modifier.size(38.dp),
                        c.onSurfaceVariant,
                    )
                    Text(
                        if (query.isBlank()) "本章还没有可查阅的资料" else "没有找到匹配的资料",
                        fontFamily = LocalWritingFont.current,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (query.isBlank()) Hint("点「新增资料」记下地理、风俗或人物小传。") else TextButton({ query = "" }) { Text("查看全部资料") }
                }
            }
        items(references, key = { "reference:${it.title}" }) { volume ->
            Entry(volume.title, "参考小说 · ${volume.chapters.size} 章", volume.chapters.first().chapterLabel) {
                reading = volume.title
            }
        }
        items(matches) { note ->
            val start = (note.content.indexOf(query.trim(), ignoreCase = true) - 30).coerceAtLeast(0)
            val excerpt = note.content.substring(start, minOf(start + 180, note.content.length))
            Entry(note.title, view.index(note.chapterId)?.let { "第 ${it + 1} 章起" } ?: "全书可见", excerpt) { edit = note }
        }
    }
    volumes.firstOrNull { it.title == reading }?.let { volume ->
        MaterialReader(book, font, save, { reading = null }, reference = volume, initialSearch = query.trim())
    }
    edit?.let { entry ->
        val exists = entry in data.knowledge
        Sheet(if (exists) "编辑资料" else "新增资料", { edit = null }) {
            var title by remember { mutableStateOf(entry.title) }
            var content by remember { mutableStateOf(entry.content) }
            var global by remember { mutableStateOf(entry.chapterId == null) }
            Field("资料标题", title, { title = it })
            Field("资料正文", content, { content = it }, true)
            val from = entry.chapterId ?: book.chapter.id
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (global) "全书可见" else "从第 ${view.index(from)!! + 1} 章起可见", Modifier.weight(1f))
                TextButton(onClick = { global = !global }) { Text(if (global) "限定章节" else "设为全书") }
            }
            SaveActions(exists, title.isNotBlank() && content.isNotBlank(), { commit(data.knowledge - entry) }) {
                save(book.updateMaterial(entry.copy(title = title.trim(), content = content, chapterId = if (global) null else from)))
                edit = null
            }
        }
    }
}

@Composable
private fun Entry(title: String, caption: String, text: String, open: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        onClick = open,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp),
        shape = NoteShape,
        color = LocalMist.current.field,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.outline.copy(alpha = .24f)),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(InkIcon.Bookmark, null, Modifier.size(17.dp), c.tertiary)
                Text(
                    title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = LocalWritingFont.current,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), c.onSurfaceVariant)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(caption, color = c.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Hint(text: String, lines: Int = Int.MAX_VALUE) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Field(label: String, text: String, change: (String) -> Unit, multiline: Boolean = false) {
    PaperField(
        text,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = !multiline,
        minLines = if (multiline) 4 else 1,
        maxLines = if (multiline) 9 else 1,
    )
}

@Composable
private fun SaveActions(existing: Boolean, valid: Boolean, delete: () -> Unit, save: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (existing) TextButton(onClick = { confirm = true }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.weight(1f))
        InkButton(onClick = save, enabled = valid) { Text("保存") }
    }
    if (confirm)
        InkAlert(
            onDismissRequest = { confirm = false },
            title = { Text("删除这条记录？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = { TextButton(onClick = delete) { Text("确认删除") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    PaperSheet(title, close, content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterPicker(
    book: Book,
    title: String,
    first: Int,
    active: Int,
    close: () -> Unit,
    choose: (Int) -> Unit,
) {
    InkSheet(close) {
        PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭$title") } }) {
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 480.dp),
            state = rememberLazyListState((active - first).coerceAtLeast(0)),
        ) {
            itemsIndexed(book.chapters.drop(first)) { offset, chapter ->
                val index = offset + first
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { choose(index) }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${index + 1}　${chapter.title}",
                        Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chapter.plan.isNotBlank()) Hint("有蓝图")
                    if (index == active) Icon(InkIcon.Check, "已选", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
