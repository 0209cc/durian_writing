package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun TaskStrip(tasks: List<AgentTask>, active: Boolean) {
    if (tasks.isEmpty()) return
    val c = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    val done = tasks.count { it.status == "completed" }
    val doing = tasks.count { it.status == "in_progress" }
    val pending = tasks.size - done - doing
    val summary =
        when {
            done == tasks.size -> "全部完成"
            !active -> "尚有 ${tasks.size - done} 项未完成"
            doing == 0 -> "$pending 待处理"
            else -> "$doing 进行中 · $pending 待处理"
        }
    PaperPanel(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(horizontal = 4.dp), 18) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics {
                        contentDescription = "任务清单"
                        stateDescription = if (expanded) "已展开" else "已收起"
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(InkIcon.ListChecks, null, Modifier.size(19.dp))
                Text("$done/${tasks.size}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(
                    summary,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                )
                InkProgress(Modifier.width(36.dp), progress = { done.toFloat() / tasks.size }, color = c.tertiary)
                Icon(if (expanded) InkIcon.ChevronDown else InkIcon.ChevronUp, null, Modifier.size(18.dp))
            }
            if (expanded)
                Column(
                    Modifier.heightIn(max = 162.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
                ) {
                    tasks.forEach { task ->
                        val finished = task.status == "completed"
                        val current = task.status == "in_progress" && active
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
                            Icon(
                                when {
                                    finished -> InkIcon.Check
                                    current -> InkIcon.ChevronRight
                                    else -> InkIcon.Circle
                                },
                                when {
                                    finished -> "已完成"
                                    current -> "进行中"
                                    else -> "待处理"
                                },
                                Modifier.padding(top = 3.dp).size(14.dp),
                                if (current || finished) c.tertiary else c.onSurfaceVariant,
                            )
                            Text(
                                task.content,
                                Modifier.padding(start = 10.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (finished) c.onSurfaceVariant else c.onSurface,
                                textDecoration = if (finished) TextDecoration.LineThrough else null,
                            )
                        }
                    }
                }
        }
    }
}

@Composable
internal fun AgentButton(agents: List<AgentThread>, click: () -> Unit) {
    val active = agents.count { it.running }
    Row(
        Modifier.heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = click)
            .semantics {
                contentDescription = "子代理"
                stateDescription = "共 ${agents.size} 个，$active 个运行中"
            }
            .padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            InkIcon.Workflow,
            null,
            Modifier.size(21.dp),
            if (active > 0) MaterialTheme.colorScheme.tertiary else LocalContentColor.current,
        )
        if (agents.isNotEmpty())
            Text(
                if (agents.size > 99) "99+" else agents.size.toString(),
                Modifier.padding(start = 4.dp),
                style = MaterialTheme.typography.labelLarge,
            )
    }
}

@Composable
internal fun AgentList(
    agents: List<AgentThread>,
    canReview: Boolean,
    close: () -> Unit,
    review: () -> Unit,
    select: (String) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${agents.size} 个子代理", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(close) { Icon(InkIcon.X, "关闭子代理") }
            }
            if (agents.isEmpty()) Secondary("本次对话还没有分工。可请智能体委派任务，或选择编辑一起审稿。")
            else {
                val running = agents.count { it.running }
                val done = agents.count { it.state == "已完成" }
                Secondary("$running 运行中　$done 已完成　${agents.size - running - done} 已中断")
                LazyColumn(Modifier.weight(1f, false).padding(vertical = 10.dp)) {
                    items(agents.sortedByDescending { it.running }, key = { it.id }) { child ->
                        val tint =
                            when (child.state) {
                                "已完成" -> c.tertiary
                                "运行中" -> c.primary
                                else -> c.error
                            }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) { select(child.id) }
                                .padding(vertical = 13.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(34.dp).background(tint.copy(alpha = .1f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(InkIcon.Feather, null, Modifier.size(18.dp), tint)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    child.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    if (child.running) "正在处理任务" else "可继续 · ${child.lines.size} 条消息",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant,
                                )
                            }
                            Text(
                                child.state,
                                Modifier.background(tint.copy(alpha = .09f), CircleShape)
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                color = tint,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Icon(InkIcon.ChevronRight, null, Modifier.size(16.dp), c.onSurfaceVariant)
                        }
                    }
                }
            }
            if (canReview)
                TextButton(review, Modifier.heightIn(min = 48.dp)) {
                    Icon(InkIcon.Plus, null, Modifier.size(18.dp))
                    Text(" 子代理审稿")
                }
        }
    }
}

@Composable
internal fun ChildChat(vm: Notebook, thread: AgentThread, back: () -> Unit) {
    BackHandler(onBack = back)
    val c = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    var draft by rememberSaveable(thread.id) { mutableStateOf("") }
    var needsModel by remember(thread.id, vm.models) { mutableStateOf(false) }
    val sending = vm.talkingTo == thread.id
    val partial = if (sending) vm.partial else ""
    LaunchedEffect(thread.lines.size, thread.running, partial.length) {
        if (!list.isScrollInProgress) list.scrollToItem(thread.lines.size)
    }
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxSize().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NavIcon(InkIcon.ArrowLeft, "返回主对话", click = back)
            Column(Modifier.weight(1f)) {
                Text(
                    thread.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "子代理 · ${thread.state} · ${vm.models.option.title.ifBlank { "未配置模型" }}",
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            state = list,
            contentPadding = PaddingValues(8.dp, 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            itemsIndexed(thread.lines) { _, line ->
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = if (line.user) Alignment.End else Alignment.Start,
                ) {
                    SelectionContainer {
                        if (line.user)
                            Text(
                                line.text,
                                Modifier.background(LocalMist.current.bubble, MaterialTheme.shapes.large).padding(14.dp),
                            )
                        else RichReply(line.text, false)
                    }
                }
            }
            item {
                when {
                    partial.isNotEmpty() -> RichReply(partial, false)
                    thread.running -> InkProgress(Modifier.width(80.dp))
                    thread.error.isNotEmpty() -> Text(thread.error, color = c.error)
                    else -> Spacer(Modifier.height(1.dp))
                }
            }
        }
        TaskStrip(thread.tasks, thread.running)
        if (needsModel) Text("请先在「我的 → 模型管理」配置写作模型。", style = MaterialTheme.typography.bodySmall, color = c.error)
        PaperField(
            draft,
            { draft = it },
            Modifier.fillMaxWidth().padding(top = 8.dp).semantics { contentDescription = "子代理消息" },
            placeholder = {
                Text(if (vm.busy && !sending) "当前任务结束后可发送" else "继续提问…", maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            maxLines = 4,
            trailingIcon = {
                IconButton(
                    {
                        when {
                            sending -> vm.stop()
                            vm.route.model.isBlank() || vm.route.key.isBlank() -> needsModel = true
                            vm.followUp(thread.id, draft) -> {
                                focus.clearFocus()
                                draft = ""
                            }
                        }
                    },
                    enabled = sending || (!vm.busy && !thread.running && draft.isNotBlank()),
                ) {
                    Icon(if (sending) InkIcon.Square else InkIcon.ArrowUp, if (sending) "停止子代理" else "发送给子代理")
                }
            },
        )
    }
}
