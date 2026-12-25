package com.liulian.writing

import androidx.compose.animation.core.animate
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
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
    val limit = with(LocalDensity.current) { width.roundToPx().toFloat() }
    val open = enabled && revealed.value == id
    val target = if (open) limit else 0f
    var shift by remember(id, enabled, limit) { mutableFloatStateOf(target) }
    var dragging by remember(id, enabled, limit) { mutableStateOf(false) }
    // 手指拖动时直接跟随；松手或另一个章节展开时才吸附到端点。
    if (!dragging && shift != target) {
        LaunchedEffect(target) {
            animate(shift, target, animationSpec = tween(160)) { value, _ ->
                if (!dragging) shift = value
            }
        }
    }
    val background = MaterialTheme.colorScheme.error
    val ink = MaterialTheme.colorScheme.onError
    Box(
        Modifier.fillMaxWidth().clipToBounds().pointerInput(id, enabled, limit, revealed) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val wasOpen = revealed.value == id
                val start =
                    awaitHorizontalTouchSlopOrCancellation(down.id) { change, delta ->
                        if (delta < 0 || wasOpen || shift > 0f) {
                            change.consume()
                            dragging = true
                            shift = (shift - delta).coerceIn(0f, limit)
                        }
                    } ?: return@awaitEachGesture
                if (!wasOpen) revealed.value = null
                try {
                    val completed =
                        horizontalDrag(start.id) { change ->
                            shift = (shift - change.positionChange().x).coerceIn(0f, limit)
                            change.consume()
                        }
                    if (completed) revealed.value = if (shift >= limit * .4f) id else null
                } finally {
                    dragging = false
                }
            }
        }
    ) {
        // 目录行可能透明：后层按钮固定在右侧，只绘制前景让出的部分。
        if (dragging || shift > 0f || open) {
            Box(Modifier.matchParentSize(), contentAlignment = androidx.compose.ui.AbsoluteAlignment.CenterRight) {
                Column(
                    Modifier.width(width)
                        .fillMaxHeight()
                        .drawWithContent {
                            clipRect(left = size.width - shift.roundToInt()) { this@drawWithContent.drawContent() }
                        }
                        .background(background)
                        .clickable(enabled = open && !dragging && shift == limit, role = Role.Button) {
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
        Box(Modifier.fillMaxWidth().absoluteOffset { IntOffset(-shift.roundToInt(), 0) }) { content() }
    }
}
