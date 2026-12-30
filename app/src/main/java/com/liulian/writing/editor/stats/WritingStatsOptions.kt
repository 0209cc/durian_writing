package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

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
        MetricOrder(options, change)
        FormRule()
        Column {
            ToggleLine("分书字数明细", options.byBook) { change(options.copy(byBook = it)) }
            ToggleLine("本机设备字数明细", options.byDevice) { change(options.copy(byDevice = it)) }
            ToggleLine("突出未码字日期", options.markMissing) { change(options.copy(markMissing = it)) }
            ToggleLine("计算未码字天数", options.countMissing) { change(options.copy(countMissing = it)) }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { change(WritingOptions()) }) { Text("恢复默认") }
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
    val items = options.order
    var sorting by remember { mutableStateOf(false) }
    var picked by remember(items, sorting) { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxWidth()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FlowRow(
                Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text("每日概览", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(
                    "已显示 ${items.size - options.hidden.size}/${items.size}",
                    color = c.tertiary, style = MaterialTheme.typography.bodyMedium,
                )
            }
            TextButton(onClick = { sorting = !sorting }) {
                Icon(InkIcon.ListOrdered, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (sorting) "结束排序" else "排序")
            }
        }
        Text(
            when {
                !sorting -> "轻点切换显示，长按排序"
                picked < 0 -> "选择要移动的项目"
                else -> "选择目标位置，再点原项取消"
            },
            style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = PaperSpace.inline
        val tileWidth = 72.dp + 76.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = ((maxWidth + gap) / (tileWidth + gap)).toInt().coerceIn(1, 3)
        // 用实际布局中心确定落点，换行、放大字体和最后一行不满时也能正确排序。
        val centers = remember(items) { Array(items.size) { Offset.Zero } }
        var drag by remember(items, columns) { mutableIntStateOf(-1) }
        var delta by remember { mutableStateOf(Offset.Zero) }
        val latest by rememberUpdatedState(options)
        val onChange by rememberUpdatedState(change)
        fun destination(): Int {
            if (drag < 0) return -1
            val point = centers[drag] + delta
            return centers.indices.minBy { (centers[it] - point).getDistanceSquared() }
        }
        val target = destination()
        FlowRow(
            Modifier.fillMaxWidth(), maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            items.forEachIndexed { index, item ->
                val shown = item !in options.hidden
                val lifted = drag == index
                val active = lifted || picked == index
                val drop = index == target && !lifted
                val control = if (sorting) {
                    Modifier.toggleable(picked == index, role = Role.Checkbox) {
                        if (picked < 0) picked = index
                        else {
                            change(options.move(picked, index))
                            picked = -1
                        }
                    }
                } else {
                    Modifier.toggleable(shown, role = Role.Checkbox) {
                        change(options.copy(hidden = if (shown) options.hidden + item else options.hidden - item))
                    }
                }
                MetricOption(
                    item, shown, active, drop, sorting,
                    Modifier.weight(1f).heightIn(min = 52.dp).zIndex(if (lifted) 1f else 0f)
                        .onPlaced { centers[index] = it.boundsInParent().center }
                        .pointerInput(items, columns, sorting) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    picked = -1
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
                            translationX = if (lifted) delta.x else 0f
                            translationY = if (lifted) delta.y else 0f
                        }
                        .clip(MaterialTheme.shapes.medium)
                        .then(control)
                        .semantics {
                            stateDescription = when {
                                active -> "待移动，第 ${index + 1} 项"
                                sorting -> "第 ${index + 1} 项"
                                shown -> "已显示"
                                else -> "已隐藏"
                            }
                            customActions = buildList {
                                if (index > 0) add(CustomAccessibilityAction("前移") {
                                    change(options.move(index, index - 1))
                                    true
                                })
                                if (index < items.lastIndex) add(CustomAccessibilityAction("后移") {
                                    change(options.move(index, index + 1))
                                    true
                                })
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun MetricOption(
    item: WritingMetric, shown: Boolean, active: Boolean, drop: Boolean, sorting: Boolean, modifier: Modifier,
) {
    val c = MaterialTheme.colorScheme
    val ink = when {
        active -> c.onPrimary
        drop -> c.onTertiaryContainer
        shown -> c.onSurface
        else -> c.onSurfaceVariant
    }
    val fill = when {
        active -> c.primary
        drop -> c.tertiaryContainer
        shown -> LocalMist.current.card
        else -> c.surfaceContainer
    }
    Row(
        modifier.background(fill)
            .border(if (drop) 2.dp else 1.dp, if (drop) c.tertiary else c.outlineVariant, MaterialTheme.shapes.medium)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(26.dp, 34.dp).inkWash(ink.copy(alpha = .10f)), contentAlignment = Alignment.Center) {
            Icon(item.symbol(), null, Modifier.size(20.dp), tint = ink)
        }
        Text(
            if (item == WritingMetric.Speed) "码字速度" else item.label,
            Modifier.weight(1f), color = ink, style = MaterialTheme.typography.titleSmall,
        )
        when {
            active || sorting -> Icon(InkIcon.Menu, null, Modifier.size(18.dp), tint = ink)
            !shown -> Icon(InkIcon.EyeOff, null, Modifier.size(18.dp), tint = ink)
            else -> Icon(
                InkIcon.Check, null,
                Modifier.size(18.dp).background(c.tertiary, RoundedCornerShape(5.dp)).padding(2.dp), c.onTertiary,
            )
        }
    }
}

internal fun WritingMetric.symbol(): ImageVector = when (this) {
    WritingMetric.Words -> InkIcon.Feather
    WritingMetric.Duration -> InkIcon.History
    WritingMetric.Speed -> InkIcon.Zap
    WritingMetric.IdleCount -> teaBreak
    WritingMetric.IdleTime -> hourglass
    WritingMetric.Device -> phone
    WritingMetric.Plan -> InkIcon.ListChecks
    WritingMetric.Streak -> statsCalendar
    WritingMetric.Books -> InkIcon.BookOpen
}

private val teaBreak by metricLine("tea", "M4 9h13v5a6 6 0 0 1-6 6h-1a6 6 0 0 1-6-6z M17 10h2a3 3 0 0 1 0 6h-2 M8 3v3 M13 3v3")
private val hourglass by metricLine("sand", "M5 3h14 M5 21h14 M7 3v3q0 3 5 6q5 3 5 6v3 M17 3v3q0 3-5 6q-5 3-5 6v3 M8 7h8 M10 18h4")
private val phone by metricLine("device", "M7 2h10q2 0 2 2v16q0 2-2 2H7q-2 0-2-2V4q0-2 2-2z M11 18h2")
internal val statsCalendar by metricLine("days", "M5 5h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V7q0-2 2-2z M7 3v4 M17 3v4 M3 10h18 M8 15l3 3 5-5")
internal val statsTrend by metricLine("trend", "M3 18l7-7 4 4 7-9 M14 6h7v7")

private fun metricLine(name: String, path: String) = lazy {
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}
