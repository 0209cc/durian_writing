package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 横屏时键盘可能挡住按钮所以整个对话框都能滚动 */
@Composable
internal fun EditorDialog(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth(),
            shape = DialogShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
                verticalArrangement = PaperSpace.fields,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PaperHeader(actions = { EditorIcon(InkIcon.X, "关闭", click = close) }) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                FormRule()
                content()
            }
        }
    }
}

@Composable
internal fun EditorLayout(
    size: Int,
    onFont: (Int) -> Unit,
    body: String,
    input: WritingInput,
    locked: Boolean,
    apply: () -> Unit,
    open: (EditorPanel) -> Unit,
    close: () -> Unit,
) {
    PaperSheet("码字设置", close) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("正文字号", Modifier.weight(1f))
            EditorIcon(InkIcon.Minus, "减小字号", size > 14) { onFont(size - 1) }
            Text("$size", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            EditorIcon(InkIcon.Plus, "增大字号", size < 26) { onFont(size + 1) }
        }
        val sample = body.take(55).trimEnd().ifEmpty { "雨停了，檐下的水珠还在往下落。\n风从廊下穿过。" }
        Text(
            sample.manuscriptText(input.indent).withParagraphSpacing(input).text,
            Modifier.fillMaxWidth(input.widthPercent / 100f),
            fontFamily = LocalWritingFont.current,
            fontSize = size.sp,
            lineHeight = input.lineHeight(size),
            maxLines = 3,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeightStyle = manuscriptLineStyle),
        )
        PaperPanel(Modifier.fillMaxWidth(), 16) {
            Column {
                ActionLine(InkIcon.TextAlignStart, "排版设置", "段首缩进、空行、间距与编辑区域") { open(EditorPanel.Typesetting) }
                ActionLine(InkIcon.Feather, "字体与氛围", "字体、动态效果与环境音") { open(EditorPanel.Atmosphere) }
                ActionLine(InkIcon.Palette, "页面背景", "纸张与自定义图片") { open(EditorPanel.Paper) }
                ActionLine(InkIcon.Keyboard, "智能输入", "双换行与标点补全") { open(EditorPanel.SmartInput) }
            }
        }
        Spacer(Modifier.height(4.dp))
        if (locked) {
            Text("已定稿，重新打开修改后可排版。")
            return@PaperSheet
        }
        Text("本章排版", style = MaterialTheme.typography.titleMedium)
        val prefix = if (input.indent) "段首缩进两字符" else "段首不缩进"
        val gap = if (input.doubleBreak) "段间空一行" else "段间不空行"
        Text(
            "清理每行首尾空白，$prefix，$gap。可撤销。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val formatted = remember(body, input) { body.editorFormat(input) }
        InkButton(
            onClick = apply,
            enabled = formatted != body && formatted.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (body.isNotBlank() && formatted == body) "已按此格式排版" else "应用到本章")
        }
    }
}

private data class WritingAction(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val enabled: Boolean = true,
    val action: () -> Unit,
)

@Composable
internal fun EditorAssistant(value: TextFieldValue, annotations: String, ask: (String) -> Unit, close: () -> Unit) {
    val selection = value.selection
    val excerpt = remember(value.text, selection) { value.text.substring(selection.min, selection.max) }
    val selected = excerpt.isNotBlank()
    val target = if (selected) "选段" else "本章"
    fun request(task: String) {
        val context = if (selected) "\n\n【选段】\n$excerpt" else ""
        ask(task + context)
    }
    val hasText = value.text.isNotBlank()
    val actions =
        listOf(
            WritingAction("续写正文", InkIcon.Feather) { request("请承接${target}结尾续写，保持叙事视角、人物语气与情节连贯，只输出新增正文。") },
            WritingAction("润色$target", InkIcon.WandSparkles, hasText) {
                request("请润色${target}，保留情节、信息和原有文风，调整措辞与节奏。只输出润色后的正文。")
            },
            WritingAction("扩写$target", InkIcon.TextAlignStart, hasText) {
                request("请扩写${target}，补充动作、环境和人物心理，不改变情节走向，只输出扩写后的正文。")
            },
            WritingAction("构思后续情节", InkIcon.Lightbulb) { request("请结合${target}和本书设定，给出三种不同的后续情节走向，说明人物动机和潜在冲突。") },
            WritingAction("改成对话", InkIcon.MessagesSquare, hasText) {
                request("将${target}改成有潜台词的对白，保留必要的动作与场景描写。只输出改稿。")
            },
            WritingAction("整章审稿", InkIcon.ListChecks, hasText) {
                ask(
                    "请先读取本章完整正文，对照蓝图、人物状态与到期伏笔审稿。按严重程度从高到低，每条独立占一行，格式为【严重/建议/待核实】「原文」问题与修改建议。最多列出 12 条，若未发现问题只回复“检查通过”。不直接重写。"
                )
            },
            WritingAction(if (annotations.isBlank()) "按意见修稿" else "按批注统一修稿", InkIcon.SquarePen, hasText) {
                ask("读取本章全部正文，参考对话中的审稿意见及以下作者要求，保持段落顺序，只返回修订后的完整章节正文，用于逐段对照。\n$annotations")
            },
            WritingAction("提炼本章摘要", InkIcon.NotebookText, hasText) { ask(EDITOR_SUMMARY_PROMPT) },
        )
    PaperSheet("DSH 智能体", close) {
        val c = MaterialTheme.colorScheme
        Text(
            if (selected) "已选 ${excerpt.editorCount()} 字，确认指令后再发送。" else "将带上本章和相关资料，确认指令后再发送。",
            Modifier.padding(start = 10.dp, end = 8.dp, bottom = 10.dp),
            color = c.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        ToolGrid {
            actions.forEach { item -> tile(item.icon, item.label, enabled = item.enabled, action = item.action) }
        }
    }
}

internal const val EDITOR_SUMMARY_PROMPT = "请阅读本章完整正文，提炼 100 至 200 字的章节摘要，包含关键情节、人物变化与未解伏笔。只输出摘要。"
