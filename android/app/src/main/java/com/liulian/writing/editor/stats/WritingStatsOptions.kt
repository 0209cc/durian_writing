package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

internal enum class WritingMetric(val label: String) {
    Words("净增字数"),
    Duration("码字时长"),
    Speed("速度（字/时）"),
    IdleCount("摸鱼次数"),
    IdleTime("摸鱼时长"),
    Device("码字设备"),
    Plan("计划完成率"),
    Streak("连续天数"),
    Books("码字书籍"),
}

internal data class WritingOptions(
    val order: List<WritingMetric> = WritingMetric.entries,
    val hidden: Set<WritingMetric> = emptySet(),
    val byBook: Boolean = true,
    val byDevice: Boolean = true,
    val markMissing: Boolean = true,
    val countMissing: Boolean = true,
) {
    fun move(from: Int, to: Int): WritingOptions {
        if (from !in order.indices || to !in order.indices || from == to) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun save(context: Context) {
        context
            .getSharedPreferences(PREFS, 0)
            .edit()
            .putString("order", order.joinToString(",") { it.name })
            .putStringSet("hidden", hidden.map { it.name }.toSet())
            .putBoolean("byBook", byBook)
            .putBoolean("byDevice", byDevice)
            .putBoolean("markMissing", markMissing)
            .putBoolean("countMissing", countMissing)
            .apply()
    }

    companion object {
        private const val PREFS = "writing-stats-options"

        fun load(context: Context): WritingOptions {
            val prefs = context.getSharedPreferences(PREFS, 0)
            val all = WritingMetric.entries.associateBy { it.name }
            val sorted = prefs.getString("order", null).orEmpty().split(',').mapNotNull(all::get)
            val hidden = prefs.getStringSet("hidden", null).orEmpty().mapNotNull(all::get).toSet()
            return WritingOptions(
                (sorted + all.values).distinct(),
                hidden,
                prefs.getBoolean("byBook", true),
                prefs.getBoolean("byDevice", true),
                prefs.getBoolean("markMissing", true),
                prefs.getBoolean("countMissing", true),
            )
        }
    }
}

@Composable
internal fun WritingOptionsSheet(options: WritingOptions, change: (WritingOptions) -> Unit, close: () -> Unit) {
    PaperSheet("自定义码字数据", close) {
        Text("每日概览", style = MaterialTheme.typography.titleMedium)
        Text(
            "轻点显示或隐藏，长按拖动调整顺序。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MetricOrder(options, change)
        HorizontalDivider()
        ToggleLine("分书字数明细", options.byBook) { change(options.copy(byBook = it)) }
        ToggleLine("本机设备字数明细", options.byDevice) { change(options.copy(byDevice = it)) }
        ToggleLine("突出未码字日期", options.markMissing) { change(options.copy(markMissing = it)) }
        ToggleLine("计算未码字天数", options.countMissing) { change(options.copy(countMissing = it)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { change(WritingOptions()) }) { Text("恢复默认") }
            Spacer(Modifier.weight(1f))
            InkButton(onClick = close) { Text("完成") }
        }
    }
}

@Composable
private fun ToggleLine(label: String, checked: Boolean, toggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = toggle).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun MetricOrder(options: WritingOptions, change: (WritingOptions) -> Unit) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val cellHeight = (80 * density.fontScale.coerceAtLeast(1f)).dp
    var drag by remember { mutableIntStateOf(-1) }
    var delta by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stepX = with(density) { maxWidth.toPx() / 3f }.coerceAtLeast(1f)
        val stepY = with(density) { cellHeight.toPx() }
        fun destination(): Int {
            val col = (drag % 3 + (delta.x / stepX).roundToInt()).coerceIn(0, 2)
            val row = (drag / 3 + (delta.y / stepY).roundToInt()).coerceIn(0, 2)
            return row * 3 + col
        }
        val target = if (drag >= 0) destination() else -1
        val latest by rememberUpdatedState(options)
        val onChange by rememberUpdatedState(change)
        Column {
            repeat(3) { row ->
                Row(Modifier.fillMaxWidth().zIndex(if (drag >= 0 && drag / 3 == row) 1f else 0f)) {
                    repeat(3) { col ->
                        val index = row * 3 + col
                        val item = options.order[index]
                        val shown = item !in options.hidden
                        val lift = drag == index
                        val tint =
                            when {
                                lift -> c.primary
                                index == target -> c.tertiaryContainer
                                shown -> c.primaryContainer
                                else -> c.surfaceContainer
                            }
                        Column(
                            Modifier.weight(1f)
                                .height(cellHeight)
                                .zIndex(if (lift) 1f else 0f)
                                .pointerInput(item, stepX, stepY) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            drag = index
                                            delta = Offset.Zero
                                        },
                                        onDragCancel = { drag = -1 },
                                        onDragEnd = {
                                            if (drag >= 0) onChange(latest.move(drag, destination()))
                                            drag = -1
                                        },
                                    ) { event, offset ->
                                        event.consume()
                                        delta += offset
                                    }
                                }
                                .graphicsLayer {
                                    translationX = if (lift) delta.x else 0f
                                    translationY = if (lift) delta.y else 0f
                                }
                                .toggleable(shown, role = Role.Checkbox) {
                                    change(
                                        options.copy(
                                            hidden = if (shown) options.hidden + item else options.hidden - item
                                        )
                                    )
                                }
                                .semantics {
                                    customActions = buildList {
                                        if (index > 0)
                                            add(
                                                CustomAccessibilityAction("前移") {
                                                    change(options.move(index, index - 1))
                                                    true
                                                }
                                            )
                                        if (index < 8)
                                            add(
                                                CustomAccessibilityAction("后移") {
                                                    change(options.move(index, index + 1))
                                                    true
                                                }
                                            )
                                    }
                                }
                                .padding(3.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(tint),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val ink = if (lift) c.onPrimary else c.onSurface
                            Text(
                                item.label,
                                color = ink,
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                            )
                            if (shown) Icon(InkIcon.Check, null, Modifier.size(18.dp), tint = ink)
                            else Text("已隐藏", color = ink, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
