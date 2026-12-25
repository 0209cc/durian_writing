package com.liulian.writing

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/** 实色表示已完成的部分；等待下一批时，淡墨在余下的笔画上移动，不虚增进度。 */
@Composable
internal fun InkProgress(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    active: Boolean = false,
) {
    val fraction = progress?.invoke()?.coerceIn(0f, 1f)
    val filled = if (active && fraction != null) animateFloatAsState(fraction, tween(380), label = "已完成批次") else null
    val phase =
        if (fraction == null || active && fraction < 1f)
            rememberInfiniteTransition(label = "运笔")
                .animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(1550, easing = LinearEasing), RepeatMode.Reverse),
                    label = "笔锋",
                )
        else null
    val measure = if (fraction == null) modifier.progressSemantics() else modifier.progressSemantics(fraction)
    Spacer(
        measure.height(12.dp).drawWithCache {
            val w = size.width
            val h = size.height
            val wash =
                Path().apply {
                    moveTo(0f, h * .52f)
                    cubicTo(.04f * w, .07f * h, .27f * w, .42f * h, .56f * w, .27f * h)
                    quadraticTo(.87f * w, .22f * h, w, .46f * h)
                    cubicTo(.83f * w, .47f * h, .55f * w, .8f * h, .14f * w, .7f * h)
                    lineTo(.012f * w, .79f * h)
                    close()
                }
            val rng = Random(71)
            val hairs =
                List(19) {
                    val y = .19f + .65f * rng.nextFloat()
                    Offset(w * .12f * rng.nextFloat(), h * y) to
                        Offset(w * (.7f + .3f * rng.nextFloat()), h * (.2f + .55f * y))
                }
            onDrawBehind {
                drawPath(wash, color.copy(alpha = .2f))
                val start = if (fraction == null) checkNotNull(phase).value * .64f * w else 0f
                val end = (filled?.value ?: fraction)?.let { it * w } ?: (start + w * .36f)
                clipRect(left = start, right = end) {
                    drawPath(wash, color.copy(alpha = .87f))
                    hairs.forEach { (a, b) -> drawLine(color.copy(.46f), a, b, .48.dp.toPx()) }
                }
                if (fraction != null && phase != null) {
                    val tip = end + phase.value * (w - end) * .8f
                    clipRect(left = tip, right = tip + (w - end) * .2f) { drawPath(wash, color.copy(.45f)) }
                }
            }
        }
    )
}
