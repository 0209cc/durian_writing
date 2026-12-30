package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ChapterPlansPage(vm: Notebook, back: () -> Unit) {
    key(vm, vm.book.id) { ChapterPlansContent(vm, back) }
}

private class PlanSelection(val book: Book, val index: Int?)

@Composable
internal fun MapSwitch(graph: Boolean, toggle: () -> Unit) {
    val focus = LocalFocusManager.current
    IconButton({ focus.clearFocus(); toggle() }) {
        Icon(if (graph) InkIcon.FileText else InkIcon.Workflow, if (graph) "切换到文字" else "切换到思维导图", Modifier.size(21.dp))
    }
}

@Composable
private fun ChapterPlansContent(vm: Notebook, back: () -> Unit) {
    val book = vm.book
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState(book.current)
    val filled = remember(book.chapters) { book.chapters.count { it.plan.isNotBlank() } }
    var picking by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<PlanSelection?>(null) }
    var preview by remember { mutableStateOf<ChapterPlanDraft?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val available = vm.ready && !vm.busy && !vm.importing && !book.trash
    val canGenerate = available && !vm.saveError && job == null

    fun leave() {
        job?.cancel()
        back()
    }
    BackHandler(job != null, onBack = ::leave)

    fun prepare(index: Int?) {
        focus.clearFocus()
        selection = PlanSelection(book, index)
    }

    fun start(plan: PlanSelection, indices: List<Int>, direction: String, route: Route) {
        if (job != null || selection !== plan) return
        selection = null
        val batch = plan.index == null
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var written = 0
            fun current(): Book {
                if (!vm.ready || vm.busy || vm.importing || vm.saveError || vm.book.id != plan.book.id)
                    throw CreationError("作品或保存状态已变化，请检查书库后重试")
                if (vm.route != route) throw CreationError("模型配置已变化，请重新确认")
                return vm.book
            }
            try {
                preview = generateChapterPlans(
                    source = plan.book,
                    targets = indices,
                    batch = batch,
                    direction = direction,
                    liveBook = ::current,
                    request = { prompt ->
                        if (tokensOf(prompt) + 180 > inputBudget(route.contextLimit))
                            throw CreationError("素材超出模型窗口，请缩短要求或选择更大窗口的模型")
                        generateWritingText(route, prompt)
                    },
                    progress = { pos, index ->
                        progress = "正在生成第 ${index + 1} 章" + if (batch) "（${pos + 1}/${indices.size}）" else ""
                    },
                    save = { next ->
                        vm.edit(next)
                        written++
                    },
                )
                if (batch) vm.notify("已填入 $written 章，原有章纲未改动")
            } catch (e: CancellationException) {
                if (vm.book.id == plan.book.id) vm.notify(if (written > 0) "已取消，保留已填的 $written 章" else "已取消章纲生成")
                throw e
            } catch (e: Exception) {
                val reason = if (e is CreationError) e.message else null
                error = (reason ?: "生成失败，请检查网络及模型设置后重试") + if (written > 0) "。已保留 $written 章。" else ""
            } finally {
                progress = ""
                job = null
            }
        }
        job = work
        work.start()
    }

    Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
        PaperHeader(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            leading = { IconButton(onClick = ::leave) { Icon(InkIcon.ArrowLeft, "返回") } },
            actions = {
                IconButton(onClick = { focus.clearFocus(); picking = true }) { Icon(InkIcon.List, "定位章节") }
            },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("章纲", style = MaterialTheme.typography.titleLarge)
                Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (job != null) {
                Text(progress, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { job?.cancel() }) { Text("取消生成") }
            } else {
                Text(
                    when {
                        !available -> "书库忙，暂时只读"
                        vm.saveError -> "保存失败，请先重试"
                        else -> "已填 $filled / ${book.chapters.size} 章　自动保存"
                    },
                    Modifier.weight(1f),
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                InkButton({ prepare(null) }, enabled = canGenerate && filled < book.chapters.size, compact = true) {
                    Icon(InkIcon.Sparkles, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("AI 填空")
                }
            }
        }
        if (job != null) InkProgress(Modifier.fillMaxWidth()) else HorizontalDivider()
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            itemsIndexed(book.chapters, key = { _, chapter -> chapter.id }) { index, chapter ->
                val name = "${index + 1}　${chapter.title}"
                var expanded by rememberSaveable { mutableStateOf(false) }
                var graph by rememberSaveable { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 52.dp).clickable(role = Role.Button) {
                        focus.clearFocus()
                        expanded = !expanded
                    }.semantics { heading(); stateDescription = if (expanded) "已展开" else "已收起" },
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (expanded) InkIcon.ChevronDown else InkIcon.ChevronRight, null, Modifier.size(18.dp))
                        Text(name, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (index == book.current) c.tertiary else c.onSurface)
                    }
                    if (expanded) MapSwitch(graph) { graph = !graph }
                    val label = if (chapter.plan.isBlank()) "AI 生成" else "AI 重写"
                    TextButton(
                        { prepare(index) },
                        Modifier.semantics { contentDescription = "$label 第 ${index + 1} 章章纲" },
                        enabled = canGenerate,
                    ) { Text(label) }
                }
                if (!expanded) {
                    HorizontalDivider(color = c.outlineVariant)
                    return@itemsIndexed
                }
                val edit: (String) -> Unit = { text ->
                    if (job == null && vm.ready && !vm.busy && !vm.importing)
                        vm.book.editChapterPlan(book.id, index, chapter.id, text)?.let(vm::edit)
                }
                if (graph) MindMapPanel(chapter.title, chapter.plan, chapter.planLayout, { layout ->
                    val live = vm.book
                    if (job == null && available && live.id == book.id && live.chapters.getOrNull(index)?.id == chapter.id)
                        vm.edit(live.copy(chapters = live.chapters.toMutableList().apply { this[index] = this[index].copy(planLayout = layout) }))
                }, edit, Modifier.fillMaxWidth().height(290.dp), readOnly = !available || job != null,
                    onTitle = if (chapter.finalized) null else { title ->
                        val live = vm.book
                        if (job == null && vm.ready && !vm.busy && !vm.importing && live.id == book.id &&
                            !live.trash && live.chapters.getOrNull(index)?.id == chapter.id)
                            vm.edit(live.copy(chapters = live.chapters.toMutableList().apply { this[index] = this[index].withMapTitle(title) }))
                    })
                else PaperField(
                    chapter.plan, edit,
                    Modifier.fillMaxWidth().semantics { contentDescription = "第 ${index + 1} 章章纲" },
                    placeholder = { Text(Slip.Plan.hint) },
                    minLines = 3,
                    maxLines = 10,
                    readOnly = !available || job != null,
                )
            }
        }
    }

    if (picking) {
        ChapterPicker(book, "定位章节", 0, list.firstVisibleItemIndex, { picking = false }) { index ->
            picking = false
            scope.launch { list.scrollToItem(index) }
        }
    }
    selection?.let { plan ->
        val route = vm.route
        PlanRequestDialog(plan, route, canGenerate, { selection = null }) { targets, direction ->
            start(plan, targets, direction, route)
        }
    }
    preview?.let { draft ->
        val rewrite = draft.chapter.plan.isNotBlank()
        EditorDialog("章纲预览", { preview = null }) {
            Text("${draft.index + 1}　${draft.chapter.title}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
            Text(draft.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
            if (rewrite) {
                HorizontalDivider()
                Text("原章纲", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall, color = c.onSurfaceVariant)
                Text(draft.chapter.plan, Modifier.fillMaxWidth(), color = c.onSurfaceVariant)
            }
            InkButton(
                {
                    if (vm.ready && !vm.busy && !vm.importing && !vm.saveError) {
                        val next = draft.applyTo(vm.book)
                        if (next == null) error = "章节或参考内容已变，未写入。请重新生成。"
                        else vm.edit(next)
                        preview = null
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = canGenerate,
            ) { Text(if (rewrite) "替换原章纲" else "填入本章") }
            TextButton({ preview = null }) { Text(if (rewrite) "保留原章纲" else "放弃草稿") }
        }
    }
    if (error.isNotBlank()) EditorDialog("未完成生成", { error = "" }) {
        Text(error, Modifier.fillMaxWidth(), color = c.error)
        InkButton({ error = "" }, Modifier.fillMaxWidth()) { Text("返回章纲") }
    }
}

@Composable
private fun PlanRequestDialog(
    plan: PlanSelection,
    route: Route,
    enabled: Boolean,
    close: () -> Unit,
    start: (List<Int>, String) -> Unit,
) {
    val book = plan.book
    val index = plan.index
    val count = book.chapters.size
    val initial = remember(plan) { if (count <= PLAN_BATCH_LIMIT) 1 else book.chapters.indexOfFirst { it.plan.isBlank() } + 1 }
    var first by remember(plan) { mutableStateOf(initial.toString()) }
    var last by remember(plan) { mutableStateOf(minOf(count, initial + PLAN_BATCH_LIMIT - 1).toString()) }
    var direction by remember(plan) { mutableStateOf("") }
    val from = first.toIntOrNull() ?: 0
    val to = last.toIntOrNull() ?: 0
    val targets = remember(plan, from, to) { if (index == null) book.emptyPlanIndices(from, to) else listOf(index) }
    val problem = when {
        index != null -> ""
        from !in 1..count || to !in from..count -> "章号限 1 至 $count，结束章不能早于起始章"
        targets.isEmpty() -> "所选章节均有章纲"
        targets.size > PLAN_BATCH_LIMIT -> "每次最多填 $PLAN_BATCH_LIMIT 章"
        else -> ""
    }
    val configured = route.configured && route.endpoint.isNotBlank()
    val c = MaterialTheme.colorScheme
    EditorDialog(if (index == null) "AI 批量填空" else "AI 生成章纲", close) {
        if (index == null) {
            Text("目录共 $count 章", Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlanNumber("起始章", first, Modifier.weight(1f)) { first = it }
                PlanNumber("结束章", last, Modifier.weight(1f)) { last = it }
            }
            if (problem.isNotEmpty()) Text(problem, Modifier.fillMaxWidth(), color = c.error)
            else Text("仅补全 ${targets.size} 个空白章纲，中断后保留已填内容。", Modifier.fillMaxWidth())
        } else {
            Text("${index + 1}　${book.chapters[index].title}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
        }
        if (configured) {
            PaperField(
                direction,
                { direction = it },
                Modifier.fillMaxWidth(),
                label = { Text("创作要求（选填）") },
                minLines = 2,
                maxLines = 4,
                isError = direction.length > 800,
            )
            if (direction.length > 800) Text("创作要求限 800 字", color = c.error)
            if (problem.isEmpty()) Text(
                "发送简介、设定、情节、提纲、摘要及正文节选至 ${route.model}，共 ${targets.size} 次，可能收费。",
                Modifier.fillMaxWidth(),
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            InkButton(
                { start(targets, direction) },
                Modifier.fillMaxWidth(),
                enabled = enabled && problem.isEmpty() && direction.length <= 800,
            ) { Text(if (index == null) "开始填空" else "生成预览") }
        } else {
            Text("请在模型管理中登录或配置文本模型", Modifier.fillMaxWidth(), color = c.error)
            InkButton(close, Modifier.fillMaxWidth()) { Text("返回章纲") }
        }
    }
}

@Composable
private fun PlanNumber(label: String, value: String, modifier: Modifier, change: (String) -> Unit) {
    PaperField(
        value,
        { if (it.all(Char::isDigit)) change(it) },
        modifier,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}
