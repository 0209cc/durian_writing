package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// Slider 的 onValueChangeFinished 也可能在取消后触发。在转发交互的当下区分结束和取消，
// 避免异步收集 interactions 时，保存回调已经先一步执行。
private class InkSliderSource(
    private val source: MutableInteractionSource,
    private val onDrag: (DragInteraction) -> Unit,
) : MutableInteractionSource by source {
    override suspend fun emit(interaction: Interaction) {
        if (interaction is DragInteraction) onDrag(interaction)
        source.emit(interaction)
    }

    override fun tryEmit(interaction: Interaction): Boolean {
        if (interaction is DragInteraction) onDrag(interaction)
        return source.tryEmit(interaction)
    }
}

/** 轨道只揭开已走过的笔触，拖动不拉伸墨纹；步进、键盘与读屏仍由 Slider 处理。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InkSlider(
    title: String,
    display: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    onDrag: ((DragInteraction) -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val currentDrag by rememberUpdatedState(onDrag)
    val source = remember {
        InkSliderSource(MutableInteractionSource()) { currentDrag?.invoke(it) }
    }
    Slider(
        value = value,
        valueRange = range,
        steps = steps,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        modifier = modifier.heightIn(min = 48.dp).semantics {
            contentDescription = title
            stateDescription = display
        },
        interactionSource = source,
        thumb = {
            val focused by source.collectIsFocusedAsState()
            val pressed by source.collectIsPressedAsState()
            val dragged by source.collectIsDraggedAsState()
            // 滑块实测高度决定手势区，不能只靠外层留白。
            Canvas(Modifier.size(32.dp, 48.dp)) {
                if (pressed || dragged) drawCircle(c.tertiary.copy(.16f), 16.dp.toPx())
                if (focused) drawCircle(c.primary, 14.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                drawCircle(c.surface, 11.dp.toPx())
                drawCircle(c.tertiary, 9.dp.toPx())
                drawCircle(c.onTertiary, 5.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
        },
        track = { state ->
            Image(
                painterResource(R.drawable.stroke),
                contentDescription = null,
                colorFilter = ColorFilter.tint(c.primary),
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxWidth().height(9.dp).drawWithContent {
                    val width = size.width
                    val fraction = ((state.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    drawLine(c.outline, Offset(0f, center.y), Offset(width, center.y), 1.dp.toPx())
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    clipRect(left = if (rtl) width * (1f - fraction) else 0f, right = if (rtl) width else width * fraction) {
                        this@drawWithContent.drawContent()
                    }
                },
            )
        },
    )
}

@Composable
internal fun InkSettingChoice(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val ink = if (enabled) c.tertiary else c.outline
    Row(
        modifier.clip(NoteShape)
            .background(if (selected) c.primaryContainer else c.surfaceContainer)
            .border(1.dp, if (selected) ink else c.outlineVariant.copy(.46f), NoteShape)
            .selectable(selected, enabled, Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Icon(
                InkIcon.Check, null,
                Modifier.size(16.dp).background(ink, RoundedCornerShape(3.dp)).padding(1.dp),
                tint = if (enabled) c.onTertiary else c.surface,
            )
        } else Icon(InkIcon.Circle, null, Modifier.size(16.dp), tint = c.outline)
        Text(
            label,
            color = if (!enabled) c.onSurfaceVariant else if (selected) c.onPrimaryContainer else c.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun InkSettingSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    label: @Composable ColumnScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = PaperSpace.inline), content = label)
        Switch(
            checked, onCheckedChange = null,
            thumbContent = if (checked) {
                { Icon(InkIcon.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary) }
            } else null,
        )
    }
}
