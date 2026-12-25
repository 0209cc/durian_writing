package com.liulian.writing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun EditorTypesetting(
    input: WritingInput, preview: (WritingInput?) -> Unit, change: (WritingInput) -> Unit, close: () -> Unit,
) {
    var active by remember { mutableStateOf<String?>(null) }
    val dragging = active != null
    // 不移除弹层或重建滑杆，手势、坐标和滚动位置始终由同一个控件持有。
    PaperSheet("排版设置", close, preview = dragging) {
        @Composable
        fun scale(title: String, steps: IntProgression, value: Int, label: (Int) -> String, update: (Int) -> WritingInput) {
            LayoutScale(title, steps, value, label, active,
                onPreview = {
                    active = if (it == null) null else title
                    preview(it?.let(update))
                },
                set = { change(update(it)) },
            )
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
            scale("行距", LINE_STEPS, input.linePercent, ::multiple) { input.copy(linePercent = it) }
            scale("段间距", PARAGRAPH_STEPS, input.paragraphPercent, ::multiple) { input.copy(paragraphPercent = it) }
            scale("编辑区域宽度", WIDTH_STEPS, input.widthPercent, { "$it%" }) { input.copy(widthPercent = it) }
            scale("顶部边距", TOP_STEPS, input.topDp, { "$it dp" }) { input.copy(topDp = it) }
            scale("光标下方留白", BELOW_STEPS, input.belowPercent, { "$it%" }) { input.copy(belowPercent = it) }
        }
        LayoutRules(input, change, close, Modifier.fillMaxWidth().keepSpaceWhenHidden(dragging))
    }
}

@Composable
private fun LayoutRules(input: WritingInput, change: (WritingInput) -> Unit, close: () -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = PaperSpace.fields) {
        InkRule()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
            InkSettingSwitch(input.indent, { change(input.copy(indent = it)) }) {
                RuleLabel(InkIcon.Indent, "段首缩进两字符")
            }
            LayoutRule(
                InkIcon.EnterLine,
                "段落空行规则",
                listOf(true, false),
                input.doubleBreak,
                { if (it) "段间空一行" else "段间不空行" },
            ) {
                change(input.copy(doubleBreak = it))
            }
            LayoutRule(InkIcon.TextAlignStart, "正文输入空格规则", SpaceRule.entries, input.spaceRule, { it.label }) {
                change(input.copy(spaceRule = it))
            }
            LayoutRule(InkIcon.Backspace, "删除缩进规则", EraseRule.entries, input.eraseRule, { it.label }) {
                change(input.copy(eraseRule = it))
            }
        }
        Text(
            "设置自动保存。空行规则用于回车和本章排版，不会自动改写已有正文。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
    }
}

private fun multiple(value: Int) = "${value / 100}.${(value % 100).toString().padStart(2, '0')} 倍"

@Composable
private fun RuleLabel(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun <T> LayoutRule(
    icon: ImageVector, title: String, choices: List<T>, current: T, label: (T) -> String, set: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.padding(end = PaperSpace.inline)) { RuleLabel(icon, title) }
                    Text(
                        label(current),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Icon(if (expanded) InkIcon.ChevronUp else InkIcon.ChevronDown, null, Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { value ->
                DropdownMenuItem(
                    text = { Text(label(value)) },
                    modifier = Modifier.semantics { selected = current == value },
                    trailingIcon = {
                        if (current == value) Icon(InkIcon.Check, null, Modifier.size(18.dp))
                    },
                    onClick = {
                        expanded = false
                        set(value)
                    },
                )
            }
        }
    }
}

/** 字行缩略图跟随拖动显示相对变化，不参与正文测量。 */
@Composable
private fun LayoutSample(steps: IntProgression, preview: Int) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val mark = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.size(24.dp)) {
        val amount = (preview - steps.first).toFloat() / (steps.last - steps.first)
        val margin = if (steps == WIDTH_STEPS) (100 - preview) / 200f else 0f
        val gap = if (steps == LINE_STEPS) .17f + .22f * amount else .23f
        val extra = if (steps == PARAGRAPH_STEPS) .08f + .24f * amount else 0f
        val top = when (steps) {
            TOP_STEPS -> .13f + .32f * amount
            BELOW_STEPS -> .4f - .3f * amount
            else -> .5f - gap - extra / 2
        }
        fun line(y: Float, length: Float) {
            drawLine(ink, Offset(.08f + margin, y) * size.width, Offset(length - margin, y) * size.width,
                1.5.dp.toPx(), StrokeCap.Round)
        }
        line(top, .92f)
        line(top + gap, if (steps == PARAGRAPH_STEPS) .62f else .92f)
        val last = top + 2 * gap + extra
        line(last, if (steps == PARAGRAPH_STEPS) .92f else .64f)
        if (steps == BELOW_STEPS) {
            drawLine(mark, Offset(.76f, last - .1f) * size.width, Offset(.76f, last + .1f) * size.width, 1.5.dp.toPx())
        }
    }
}

@Composable
private fun LayoutScale(
    title: String,
    steps: IntProgression,
    current: Int,
    label: (Int) -> String,
    active: String?,
    onPreview: (Int?) -> Unit,
    set: (Int) -> Unit,
) {
    var preview by remember(current) { mutableIntStateOf(current) }
    var dragging by remember { mutableStateOf(false) }
    val displayValue = label(preview)
    val tick = rememberInkTick()
    val colors = MaterialTheme.colorScheme
    val background = if (active == title) Modifier.background(colors.surface, MaterialTheme.shapes.medium) else Modifier
    Column(Modifier.fillMaxWidth().keepSpaceWhenHidden(active != null && active != title).then(background)) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { hideFromAccessibility() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LayoutSample(steps, preview)
            Text(title, Modifier.weight(1f).padding(horizontal = PaperSpace.inline), style = MaterialTheme.typography.titleMedium)
            Text(
                displayValue,
                color = colors.tertiary,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            )
        }
        InkSlider(
            title = title,
            display = displayValue,
            value = preview.toFloat(),
            range = steps.first.toFloat()..steps.last.toFloat(),
            steps = (steps.last - steps.first) / steps.step - 1,
            onValueChange = {
                preview = it.roundToInt()
                if (dragging) onPreview(preview)
            },
            onDrag = { event ->
                when (event) {
                    is DragInteraction.Start -> {
                        dragging = true
                        onPreview(preview)
                    }
                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragging = false
                        if (event is DragInteraction.Cancel) preview = current
                        onPreview(null)
                    }
                }
            },
            onValueChangeFinished = {
                if (preview != current) {
                    set(preview)
                    tick()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
