package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentToolsPanel(
    vm: Notebook,
    show: (String) -> Unit,
    open: (Page) -> Unit,
    pick: () -> Unit,
    attach: () -> Unit,
) {
    val book = vm.book
    val studio = book.chat.isStudioChat
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (studio) {
            ToolGrid {
                tile(InkIcon.SquarePlus, "新建普通对话", "可使用作品、附件与卡片", !vm.busy) {
                    vm.newChat()
                    show("")
                }
            }
        } else {
            val night = LocalMist.current.night
            val blue = if (night) Color(0xFFA8D1EE) else Color(0xFF304F68)
            val green = if (night) Color(0xFF9FD4BF) else Color(0xFF326153)
            val ochre = if (night) Color(0xFFEAC891) else Color(0xFF875421)
            val red = MaterialTheme.colorScheme.tertiary
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth < 288.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 4
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns, horizontalArrangement = PaperSpace.actions) {
                    QuickInk(InkIcon.FileText, "添加附件", blue, "任意格式 · 每个最多 32 MB", action = attach)
                    QuickInk(InkIcon.BookOpen, "关联章节", green, "为本对话多选参考章节", !vm.busy) { show("chapterContext") }
                    QuickInk(InkIcon.FolderOpen, "素材库", ochre) { open(Page.Materials) }
                    QuickInk(InkIcon.Workflow, "子代理审稿", red, "分工审读本章并汇总", !vm.busy) { show("reviewers") }
                }
            }
        }
        PaperPanel(Modifier.fillMaxWidth(), radius = 16) {
            Column {
                ContextSummary(vm) { show("context") }
                if (!studio) {
                    FormRule(Modifier.padding(horizontal = 16.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { show("desk") }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("本书权限", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(
                            vm.workspace.options(book.id).access.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp))
                    }
                }
            }
        }
        if (!studio) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth < 280.dp * LocalDensity.current.fontScale) 1 else 2
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns, horizontalArrangement = PaperSpace.actions) {
                    ToolLink(InkIcon.NotebookText, "提示词") { show("prompts") }
                    ToolLink(InkIcon.Sparkles, "Skill 与 MCP") { open(Page.Extensions) }
                    ToolLink(InkIcon.FileInput, "导入作品", pick)
                    ToolLink(InkIcon.Download, "导出当前作品") { show("export") }
                }
            }
        }
    }
}

@Composable
private fun RowScope.QuickInk(
    icon: ImageVector,
    label: String,
    ink: Color,
    hint: String = "",
    enabled: Boolean = true,
    action: () -> Unit,
) {
    val tint = if (enabled) ink else MaterialTheme.colorScheme.outline
    Column(
        Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(enabled, role = Role.Button, onClick = action)
            .semantics { if (hint.isNotBlank()) stateDescription = hint }.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(60.dp, 56.dp).inkWash(tint.copy(alpha = .20f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(26.dp), tint)
        }
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else tint,
        )
    }
}

@Composable
private fun RowScope.ToolLink(icon: ImageVector, label: String, open: () -> Unit) {
    Row(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = open).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContextSummary(vm: Notebook, open: () -> Unit) {
    // 累计输入跨越多次调用，不代表一次占用。缺少本次回传时才展示下轮估算。
    val usage = vm.book.chat.usage
    val reported = usage.reports > 0 && usage.last > 0
    val count = if (reported) usage.last else estimatedContext(vm).total
    val limit = vm.route.contextLimit
    val fraction = count.toFloat() / limit
    val c = MaterialTheme.colorScheme
    val ink = if (fraction > .8f) c.error else c.primary
    val percent = when {
        count == 0 -> "…"
        fraction < .01f -> "<1%"
        else -> "${(fraction * 100).toInt()}%"
    }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("本轮上下文", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(percent, color = ink, style = MaterialTheme.typography.labelLarge)
            Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp))
        }
        InkProgress(Modifier.fillMaxWidth(), progress = { fraction }, color = ink)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                if (reported) "上次输入 / 当前窗口" else "下次输入估算",
                Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
            Text(
                if (count == 0) "估算中…" else "${count.shortTokens()} / ${limit.shortTokens()} tokens",
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
        }
    }
}
