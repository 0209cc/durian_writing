package com.liulian.writing

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 滑动只露出操作按钮而收起时向右滑仍交给侧栏 */
@Composable
internal fun ChapterSwipe(
    id: String,
    revealed: MutableState<String?>,
    enabled: Boolean,
    recycle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val width = 88.dp
    val limit = with(LocalDensity.current) { width.toPx() }
    val open = enabled && revealed.value == id
    var drag by remember(id, enabled) { mutableStateOf<Float?>(null) }
    val shift by
        animateFloatAsState(
            drag ?: if (open) limit else 0f,
            tween(if (drag == null) 160 else 0),
            label = "回收操作",
        )
    val background = MaterialTheme.colorScheme.error
    val ink = MaterialTheme.colorScheme.onError
    Box(
        Modifier.fillMaxWidth().clipToBounds().pointerInput(id, enabled, limit, revealed) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val wasOpen = revealed.value == id
                var offset = if (wasOpen) limit else 0f
                val start =
                    awaitHorizontalTouchSlopOrCancellation(down.id) { change, delta ->
                        if (delta < 0 || wasOpen) {
                            change.consume()
                            offset = (offset - delta).coerceIn(0f, limit)
                        }
                    } ?: return@awaitEachGesture
                if (!wasOpen) revealed.value = null
                drag = offset
                try {
                    val completed =
                        horizontalDrag(start.id) { change ->
                            offset = (offset - change.positionChange().x).coerceIn(0f, limit)
                            drag = offset
                            change.consume()
                        }
                    if (completed) revealed.value = if (offset >= limit * .4f) id else null
                } finally {
                    drag = null
                }
            }
        }
    ) {
        // 保留标题方便作者核对要移进回收站的是哪章
        Box(
            Modifier.layout { measurable, constraints ->
                val available = (constraints.maxWidth - shift.roundToInt()).coerceAtLeast(0)
                val row = measurable.measure(constraints.copy(minWidth = 0, maxWidth = available))
                layout(constraints.maxWidth, row.height) { row.place(0, 0) }
            }
        ) {
            content()
        }
        if (shift > 0f || open) {
            Box(Modifier.matchParentSize(), contentAlignment = androidx.compose.ui.AbsoluteAlignment.CenterRight) {
                Column(
                    Modifier.width(width)
                        .fillMaxHeight()
                        .absoluteOffset { IntOffset((limit - shift).roundToInt(), 0) }
                        .background(background)
                        .clickable(enabled = open, role = Role.Button) {
                            revealed.value = null
                            recycle()
                        },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(InkIcon.Trash, null, Modifier.size(18.dp), ink)
                    Text("回收", style = MaterialTheme.typography.labelLarge, color = ink)
                }
            }
        }
    }
}
