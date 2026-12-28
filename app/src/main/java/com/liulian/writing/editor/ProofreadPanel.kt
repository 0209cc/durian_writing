package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun ProofreadPanel(book: Book, value: TextFieldValue, revise: (TextFieldValue) -> Unit, close: () -> Unit) {
    val vm = LocalNotebook.current ?: androidx.lifecycle.viewmodel.compose.viewModel<Notebook>()
    val route = remember { vm.route }
    val draft = remember { book }
    val initial = remember { value }
    val editor by rememberUpdatedState(value)
    val hasSelection = !initial.selection.collapsed
    var selected by remember { mutableStateOf(hasSelection) }
    val source = remember(selected) { ProofreadSource(draft, initial, selected, route.contextLimit) }
    val host = remember { runCatching { route.url().host }.getOrNull() }
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<ProofreadResult?>(null) }
    var checked by remember { mutableStateOf(emptySet<Int>()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var cancelled by remember { mutableStateOf(false) }
    val stale = "正文或章节已变动，请关闭后重新纠错。"
    fun blocked(): String? =
        when {
            book.chapter.finalized || vm.book.chapter.finalized -> "本章已定稿，取消定稿后才能纠错。"
            !source.matches(book, editor) || !source.matches(vm.book, editor) -> stale
            vm.route != route -> "模型设置已改变，请关闭后重新纠错。"
            route.model.isBlank() || route.key.isBlank() || host == null -> "请先在模型设置中填写 HTTPS 地址、模型名和 API Key。"
            else -> null
        }
    val problem = blocked()
    val busy = task != null
    fun stop() {
        // 取消校对任务时也会停止正在进行的网络请求
        task?.cancel()
        task = null
    }
    LaunchedEffect(problem) { if (problem != null) stop() }
    fun dismiss() {
        stop()
        close()
    }
    fun reset() {
        checked = emptySet()
        failure = null
        cancelled = false
        result = null
    }
    fun start() {
        if (task != null || source.parts.isEmpty() || blocked() != null) return
        reset()
        progress = 1
        task =
            scope.launch(start = CoroutineStart.LAZY) {
                val client = ModelClient(route)
                try {
                    result =
                        source.checkParts(route.model) { number, request ->
                            blocked()?.let { throw ProofreadFailure(it) }
                            progress = number
                            client.request(request) {}
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val why = (e as? ProofreadFailure)?.message ?: client.failure ?: "请检查模型和请求头设置后重试。"
                    failure = "第 $progress 段检查失败：$why"
                } finally {
                    if (task == coroutineContext[Job]) task = null
                }
            }
        task?.start()
    }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val review = result
    val changes = review?.changes.orEmpty()
    val sections = source.parts.size
    InkSheet(::dismiss) {
        PaperHeader(
            Modifier.padding(horizontal = 12.dp),
            actions = {
                IconButton(onClick = ::dismiss) { Icon(InkIcon.X, "关闭纠错并停止检查") }
            },
        ) {
            Text("AI 纠错", style = type.titleLarge, fontFamily = LocalWritingFont.current)
        }
        InkRule(Modifier.padding(horizontal = 16.dp))
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(18.dp, 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().selectableGroup()) {
                    for (part in listOf(true, false)) {
                        val enabled = problem == null && !busy && (!part || hasSelection)
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).selectable(
                                selected == part,
                                enabled,
                                Role.RadioButton,
                            ) {
                                if (selected != part) {
                                    reset()
                                    selected = part
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected == part, null, enabled = enabled)
                            Text(
                                if (part) "选段" else "本章",
                                Modifier.padding(start = 8.dp),
                                style = type.bodyLarge,
                                color = if (enabled || selected == part) colors.onSurface else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (problem != null) {
                item { Text(problem, color = colors.error) }
            } else if (sections == 0) {
                item { Text(if (selected) "请选择完整且非空的文字，或切换至本章。" else "本章暂无正文。") }
            } else {
                item {
                    Text(
                        "${source.count} 字 · $sections 段",
                        style = type.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                item {
                    val info =
                        when {
                            busy -> "正在检查第 $progress / $sections 段…"
                            failure != null -> failure.orEmpty()
                            cancelled -> "已停止，不再发送后续段落。正文未修改。"
                            review == null -> "确认后仅分段发送所选范围的正文，可能产生模型费用。建议需勾选后才会应用。"
                            else ->
                                buildString {
                                    append(
                                        when {
                                            changes.isNotEmpty() -> "共 ${changes.size} 处建议，请核对后勾选。"
                                            review.rejected > 0 -> "没有可安全应用的建议。"
                                            else -> "未发现明确错误，正文未修改。"
                                        }
                                    )
                                    if (review.rejected > 0) append("已忽略 ${review.rejected} 条定位不明、冲突或格式异常的建议。")
                                }
                        }
                    Text(
                        info,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.bodyMedium,
                        color = if (failure != null) colors.error else colors.onSurface,
                    )
                    if (busy) InkProgress(Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                itemsIndexed(changes, key = { _, change -> change.start }) { index, change ->
                    val on = change.start in checked
                    InkRule()
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(on, role = Role.Checkbox) { yes ->
                                checked = if (yes) checked + change.start else checked - change.start
                            }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(on, null, Modifier.padding(top = 3.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "${index + 1} · ${change.reason}",
                                style = type.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Text("原文　${change.original}", style = type.bodyLarge, fontFamily = LocalWritingFont.current)
                            Text(
                                "改为　${change.replacement}",
                                style = type.bodyLarge,
                                fontFamily = LocalWritingFont.current,
                                color = colors.tertiary,
                            )
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            when {
                problem != null || sections == 0 -> LineButton(::dismiss, Modifier.fillMaxWidth()) { Text("返回编辑器") }
                busy ->
                    LineButton(
                        {
                            stop()
                            cancelled = true
                        },
                        Modifier.fillMaxWidth(),
                    ) {
                        Text("停止检查")
                    }
                review != null -> {
                    if (changes.isNotEmpty()) {
                        InkButton(
                            {
                                val next = source.revise(vm.book, editor, changes.filter { it.start in checked })
                                if (next != null && blocked() == null) {
                                    revise(next)
                                    dismiss()
                                } else {
                                    reset()
                                    failure = stale
                                }
                            },
                            Modifier.fillMaxWidth(),
                            enabled = checked.isNotEmpty(),
                        ) {
                            Text("应用所选（${checked.size}）")
                        }
                    } else LineButton(::dismiss, Modifier.fillMaxWidth()) { Text("返回编辑器") }
                }
                else ->
                    InkButton(::start, Modifier.fillMaxWidth()) {
                        Text(if (failure != null || cancelled) "重新发送并检查" else "发送并检查${if (selected) "选段" else "本章"}")
                    }
            }
        }
    }
}
