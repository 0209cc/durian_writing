package com.liulian.writing

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.unit.dp

/** 沿可见行绘制，不修改正文、富文本样式、剪贴板或导出内容。 */
internal fun Modifier.threadWaves(
    notes: List<ThreadNote>, display: TransformedText, scroll: ScrollState,
    layout: State<TextLayoutResult?>, headerHeight: Int, color: Color,
): Modifier {
    if (notes.isEmpty()) return this
    return drawWithContent {
        drawContent()
        val result = layout.value ?: return@drawWithContent
        val text = display.text.text
        if (text.isEmpty() || result.layoutInput.text.text != text || headerHeight < 0) return@drawWithContent
        val top = (scroll.value - headerHeight).toFloat()
        val first = result.getLineForVerticalPosition(top)
        val last = result.getLineForVerticalPosition(top + scroll.viewportSize)
        val amplitude = 1.dp.toPx()
        val half = 3.dp.toPx()
        val path = Path()
        for (note in notes) {
            val start = display.offsetMapping.originalToTransformed(note.start)
            val end = display.offsetMapping.originalToTransformed(note.end)
            if (end <= start || end <= result.getLineStart(first) || start >= result.getLineEnd(last)) continue
            val from = maxOf(first, result.getLineForOffset(start))
            val to = minOf(last, result.getLineForOffset(end - 1))
            for (line in from..to) {
                val a = maxOf(start, result.getLineStart(line))
                val b = minOf(end, result.getLineEnd(line, visibleEnd = true))
                if (a >= b) continue
                val left = result.getBoundingBox(a)
                val right = result.getBoundingBox(b - 1)
                val baseline = minOf(left.bottom, result.getLineBottom(line)) - amplitude * 1.5f
                var x = minOf(left.left, right.left)
                val limit = maxOf(left.right, right.right)
                path.moveTo(x, baseline)
                var height = amplitude * 2f
                while (x < limit) {
                    val next = minOf(x + half, limit)
                    path.quadraticTo((x + next) / 2f, baseline + height, next, baseline)
                    x = next
                    height = -height
                }
            }
        }
        drawPath(path, color, style = Stroke(width = 1.dp.toPx()))
    }
}
