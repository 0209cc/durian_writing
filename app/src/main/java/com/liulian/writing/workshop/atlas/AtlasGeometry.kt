package com.liulian.writing

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class AtlasGridType(val label: String) {
    Off("无格线"), Square("方格"), Hex("六角格"),
}

// 格宽按纸面像素记录。尖顶六边形的奇数行错开半格，绘制和吸附共用同一套格心。
internal data class AtlasGrid(
    val type: AtlasGridType = AtlasGridType.Off,
    val step: Int = 80,
    val snap: Boolean = false,
    val export: Boolean = false,
) {
    init {
        require(step in 40..160)
    }

    val hexRadius = step / sqrt(3f)
    private val rowHeight = if (type == AtlasGridType.Hex) hexRadius * 1.5f else step.toFloat()
    private val originY = if (type == AtlasGridType.Hex) hexRadius else step / 2f

    private fun originX(row: Int) = if (type == AtlasGridType.Hex && row % 2 != 0) 0f else step / 2f

    fun forEachCenter(paper: AtlasPaper, draw: (Float, Float) -> Unit) {
        if (type == AtlasGridType.Off) return
        // 多画一圈，保证截断的边缘格也有完整的边。
        for (row in -1..ceil(paper.height / rowHeight).toInt()) {
            for (col in -1..ceil(paper.width.toFloat() / step).toInt()) {
                draw(originX(row) + col * step, originY + row * rowHeight)
            }
        }
    }

    fun align(point: AtlasPoint, paper: AtlasPaper, tool: AtlasTool): AtlasPoint {
        if (!snap || type == AtlasGridType.Off || !(tool.single || tool.shape)) return point
        val row = ((point.y - originY) / rowHeight).roundToInt()
        var nearest = point
        var distance = Float.POSITIVE_INFINITY
        for (r in row - 1..row + 1) {
            val y = originY + r * rowHeight
            if (y < 0 || y > paper.height) continue
            val x = originX(r)
            val col = ((point.x - x) / step).roundToInt().coerceIn(0, floor((paper.width - x) / step).toInt())
            val center = AtlasPoint(x + col * step, y)
            val d = center.distance(point)
            if (d < distance) {
                nearest = center
                distance = d
            }
        }
        return nearest
    }
}

// 按弧长而非触摸事件数量布景。跨过折点时保留上段余量，慢画和快画的密度相同。
internal inline fun AtlasMark.forEachTerrain(draw: (AtlasPoint, Float) -> Unit) {
    val spacing = (size * .88f).coerceAtLeast(2f)
    var remaining = spacing
    var count = 1
    draw(points.first(), size)
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val length = a.distance(b)
        while (remaining <= length) {
            val center = a + (b - a) * (remaining / length)
            // 高低错落但不使用随机数，移动、重绘与导出保持一致。
            val scale = when (count % 5) {
                1 -> .74f
                2 -> .91f
                3 -> .81f
                4 -> 1.06f
                else -> 1f
            }
            draw(center, size * scale)
            if (++count >= 2048) return
            remaining += spacing
        }
        remaining -= length
    }
}
