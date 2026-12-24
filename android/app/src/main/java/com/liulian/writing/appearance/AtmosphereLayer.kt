package com.liulian.writing

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private data class Mark(val x: Float, val y: Float, val speed: Float, val weight: Float)

@Composable
internal fun AtmosphereLayer() {
    val store = LocalAtmosphere.current ?: return
    val motion = store.motion
    if (motion == PaperMotion.Off) return
    val reduced = store.reduced
    val scope = rememberCoroutineScope()
    var seconds by remember(motion) { mutableFloatStateOf(0f) }
    LifecycleResumeEffect(motion, reduced) {
        // 减少动态效果时画面保持静止而播放时也只刷新绘图层不动编辑器
        val clock =
            if (reduced || !ValueAnimator.areAnimatorsEnabled()) null
            else
                scope.launch {
                    var last = withFrameNanos { it }
                    while (isActive && ValueAnimator.areAnimatorsEnabled()) {
                        delay(40)
                        withFrameNanos { now ->
                            seconds += (now - last).coerceAtMost(100_000_000L) / 1_000_000_000f
                            last = now
                        }
                    }
                }
        onPauseOrDispose { clock?.cancel() }
    }
    val marks =
        remember(motion) {
            val random = Random(125)
            List(if (motion == PaperMotion.Ripples) 10 else 46) {
                Mark(random.nextFloat(), random.nextFloat(), random.nextFloat() * .55f + .65f, random.nextFloat())
            }
        }
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val t = seconds
        val unit = 1.dp.toPx()
        for ((index, m) in marks.withIndex()) {
            val x = m.x * size.width
            val y = m.y * size.height
            val alpha = .06f + m.weight * .085f
            when (motion) {
                PaperMotion.Rain -> {
                    val top = (y + t * m.speed * unit * 76f) % (size.height + 24 * unit) - 20 * unit
                    val left = x - top * .12f + size.height * .06f
                    val length = unit * (7 + 12 * m.weight)
                    drawLine(
                        ink,
                        Offset(left, top),
                        Offset(left - length * .12f, top + length),
                        unit * .85f,
                        StrokeCap.Round,
                        alpha = alpha,
                    )
                }
                PaperMotion.Snow -> {
                    val drift = unit * 12f * sin(t * .48f + index)
                    val top = (y + t * m.speed * unit * 16f) % (size.height + 8 * unit) - 4 * unit
                    drawCircle(ink, unit * (1 + m.weight * 1.6f), Offset(x + drift, top), alpha = alpha)
                }
                PaperMotion.Ripples -> {
                    val phase = (m.weight + t * m.speed / 6f) % 1f
                    val radius = unit * (5 + phase * 44)
                    drawOval(
                        ink,
                        Offset(x - radius, y - radius * .36f),
                        Size(radius * 2, radius * .72f),
                        alpha = .12f * sin(PI * phase).toFloat(),
                        style = Stroke(unit * .9f),
                    )
                }
                PaperMotion.Off -> Unit
            }
        }
    }
}
