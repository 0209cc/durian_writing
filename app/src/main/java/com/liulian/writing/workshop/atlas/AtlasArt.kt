package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Typeface
import java.io.OutputStream
import java.util.IdentityHashMap
import kotlin.math.*

// 选图和编辑以及导出时都用同样的方形画布绘制图标
private fun Path.seal(seal: AtlasSeal) {
    fun trace(vararg xy: Int) {
        moveTo(xy[0].toFloat(), xy[1].toFloat())
        for (i in 2 until xy.size step 2) lineTo(xy[i].toFloat(), xy[i + 1].toFloat())
    }
    fun ring(x: Int, y: Int, r: Int) = addCircle(x.toFloat(), y.toFloat(), r.toFloat(), Path.Direction.CW)
    when (seal) {
        AtlasSeal.City -> {
            trace(
                -40,
                36,
                -40,
                -24,
                -24,
                -24,
                -24,
                -10,
                -9,
                -10,
                -9,
                -28,
                9,
                -28,
                9,
                -10,
                24,
                -10,
                24,
                -24,
                40,
                -24,
                40,
                36,
                -40,
                36,
            )
            trace(-11, 35, -11, 14, 0, 6, 11, 14, 11, 35)
        }
        AtlasSeal.Town -> {
            trace(-41, 0, 0, -35, 41, 0)
            trace(-29, -8, -29, 33, 29, 33, 29, -8)
            trace(-6, 32, -6, 11, 6, 11, 6, 32)
        }
        AtlasSeal.Pass -> {
            trace(-38, -33, -38, 33, -21, 33, -21, -33, -38, -33)
            trace(38, -33, 38, 33, 21, 33, 21, -33, 38, -33)
            trace(-21, -9, 21, -9)
            trace(-21, 7, 21, 7)
        }
        AtlasSeal.Peak -> {
            trace(-46, 32, -7, -38, 31, 32, -46, 32)
            trace(11, -5, 24, -24, 47, 32, 30, 32)
            trace(-20, -12, -10, -4, 0, -12, 9, -7)
        }
        AtlasSeal.Forest -> {
            trace(-10, -41, -40, 9, -28, 9, -44, 28, 23, 28, 8, 9, 20, 9, -10, -41)
            trace(-10, 28, -10, 43)
            trace(10, -13, 23, -32, 46, 10, 36, 10, 46, 28, 23, 28)
        }
        AtlasSeal.Harbor -> {
            ring(0, -30, 10)
            trace(0, -20, 0, 38)
            trace(-20, -8, 20, -8)
            trace(-41, 22, -39, 5, -22, 10)
            trace(-39, 5, -29, 24, 0, 38, 29, 24, 39, 5)
            trace(22, 10, 39, 5, 41, 22)
        }
        AtlasSeal.Temple -> {
            trace(0, -42, 0, -29, -42, -8, 42, -8, 0, -29)
            trace(-31, -6, -31, 31, 31, 31, 31, -6)
            trace(-10, -6, -10, 30)
            trace(10, -6, 10, 30)
            trace(-42, 37, 42, 37)
        }
        AtlasSeal.Flag -> {
            trace(-24, 40, -24, -40, 38, -18, -24, 5)
            trace(-41, 40, -6, 40)
        }
        AtlasSeal.Spring -> {
            moveTo(0f, -42f)
            cubicTo(-94f, 67f, 94f, 67f, 0f, -42f)
            trace(-13, 11, -9, 19, -3, 21)
        }
        AtlasSeal.North -> {
            ring(0, 0, 34)
            trace(0, -47, -13, 21, 0, 10, 13, 21, 0, -47)
            trace(-45, 0, -25, 0)
            trace(45, 0, 25, 0)
            trace(0, 31, 0, 45)
        }
    }
}

// 以落笔点为中心的水墨纹样。整条地形共用一个 Path，命中、旋转和撤销都以这一笔为单位。
private fun Path.terrain(mark: AtlasMark) {
    val glyph = Path().apply {
        when (mark.tool) {
            AtlasTool.Ridge -> {
                moveTo(-50f, 30f)
                lineTo(-23f, 3f)
                lineTo(-7f, -39f)
                lineTo(11f, -13f)
                lineTo(17f, -18f)
                lineTo(37f, 20f)
                lineTo(49f, 28f)
                moveTo(-7f, -39f)
                lineTo(-3f, -14f)
                lineTo(-9f, -7f)
                lineTo(7f, 17f)
                moveTo(6f, -4f)
                lineTo(19f, 18f)
            }
            AtlasTool.Pines -> {
                for ((x, y) in listOf(-24f to 8f, 0f to -8f, 24f to 14f)) {
                    moveTo(x, y - 35f)
                    lineTo(x, y + 30f)
                    for (tier in 0..2) {
                        val half = 10f + tier * 4f
                        val top = y - 32f + 15f * tier
                        moveTo(x - half, top + 18f)
                        lineTo(x, top)
                        lineTo(x + half, top + 18f)
                    }
                }
            }
            AtlasTool.Dunes -> {
                moveTo(-48f, 15f)
                cubicTo(-20f, 13f, -24f, -37f, 13f, -15f)
                quadTo(32f, 0f, 49f, 1f)
                moveTo(3f, -19f)
                quadTo(-9f, -20f, -13f, 6f)
                moveTo(0f, 26f)
                quadTo(19f, 7f, 34f, 20f)
            }
            else -> return
        }
    }
    val matrix = android.graphics.Matrix()
    mark.forEachTerrain { p, width ->
        matrix.setScale(width / 100, width / 100)
        matrix.postTranslate(p.x, p.y)
        addPath(glyph, matrix)
    }
}

private fun AtlasMark.path(): Path =
    Path().apply {
        val a = points.first()
        val b = points.last()
        val box = RectF(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
        val cw = Path.Direction.CW
        when (tool) {
            AtlasTool.Ridge, AtlasTool.Pines, AtlasTool.Dunes -> terrain(this@path)
            AtlasTool.Stamp -> {
                seal(this@path.seal)
                transform(
                    android.graphics.Matrix().apply {
                        setScale(size / 100, size / 100)
                        postTranslate(a.x, a.y)
                    }
                )
            }
            AtlasTool.Line,
            AtlasTool.Arrow -> {
                moveTo(a.x, a.y)
                lineTo(b.x, b.y)
                if (tool == AtlasTool.Arrow) {
                    val d = a.distance(b).coerceAtLeast(1f)
                    val v = (a - b) * min(.45f, (size * 3 + 24f) / d)
                    for (angle in listOf(-28f, 28f)) {
                        val end = b + v.rotate(angle)
                        moveTo(b.x, b.y)
                        lineTo(end.x, end.y)
                    }
                }
            }
            AtlasTool.Box -> addRect(box, cw)
            AtlasTool.Round -> addRoundRect(box, 42f, 42f, cw)
            AtlasTool.Oval -> addOval(box, cw)
            AtlasTool.Star -> {
                for (i in 0 until 10) {
                    val angle = i * PI.toFloat() / 5
                    val r = if (i % 2 == 0) .5f else .22f
                    val x = box.centerX() + sin(angle) * box.width() * r
                    val y = box.centerY() - cos(angle) * box.height() * r
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            AtlasTool.Bucket ->
                for (i in points.indices step 2) {
                    val p = points[i]
                    addRect(p.x, p.y, points[i + 1].x, p.y + 1f, cw)
                }
            else -> {
                moveTo(a.x, a.y)
                for (i in 1 until points.lastIndex) {
                    val p = points[i]
                    val mid = (p + points[i + 1]) * .5f
                    quadTo(p.x, p.y, mid.x, mid.y)
                }
                lineTo(b.x, b.y)
                if (tool == AtlasTool.Land) close()
            }
        }
    }

// 全图共用一份无缝纸纹。只参与显示和导出，避免纸纹把填色区域切碎。
private val atlasGrain by lazy {
    val size = 256
    val rng = kotlin.random.Random(805)
    val values = FloatArray(size * size)
    for (step in intArrayOf(64, 32, 16, 8, 4, 2, 1)) {
        val n = size / step
        val noise = FloatArray(n * n) { (rng.nextFloat() - .5f) * (if (step == 1) 30 else 20) }
        for (y in 0 until size) for (x in 0 until size) {
            val a = (x % step).toFloat() / step
            val b = (y % step).toFloat() / step
            fun row(r: Int): Float {
                val off = r % n * n
                return noise[off + x / step] * (1 - a) + noise[off + (x / step + 1) % n] * a
            }
            values[y * size + x] += row(y / step) * (1 - b) + row(y / step + 1) * b
        }
    }
    val pixels = IntArray(values.size) { i ->
        (abs(values[i]).toInt() shl 24) or (if (values[i] > 0) 0xfffbdc else 0x281c12)
    }
    BitmapShader(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}

private class AtlasInk(val mark: AtlasMark) {
    private val tool = mark.tool
    private val path = mark.path()
    private val pivot = mark.center
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mark.color
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = when {
                tool.terrain -> mark.size * .045f
                tool == AtlasTool.Stamp -> mark.size * .066f
                else -> mark.size
            }
            style =
                when {
                    tool == AtlasTool.Text || tool == AtlasTool.Land || tool == AtlasTool.Bucket -> Paint.Style.FILL
                    tool.closed && mark.filled -> Paint.Style.FILL_AND_STROKE
                    else -> Paint.Style.STROKE
                }
            if (tool == AtlasTool.Road) pathEffect = DashPathEffect(floatArrayOf(mark.size * 3f, mark.size * 2f), 0f)
            if (tool == AtlasTool.Text) {
                typeface = Typeface.SERIF
                textAlign = Paint.Align.CENTER
                textSize = mark.size
            }
        }
    private val lines = mark.text.lines()
    private val lineHeight = 1.25f * mark.size
    private val bounds =
        RectF().apply {
            if (tool == AtlasTool.Text) {
                val halfWidth = lines.maxOf { paint.measureText(it) } / 2
                val halfHeight = lineHeight * lines.size / 2
                set(pivot.x - halfWidth, pivot.y - halfHeight, pivot.x + halfWidth, pivot.y + halfHeight)
            } else {
                @Suppress("DEPRECATION") path.computeBounds(this, true)
                if (paint.style != Paint.Style.FILL) inset(-paint.strokeWidth / 2, -paint.strokeWidth / 2)
            }
        }

    private val rim = if (!mark.engraved) null else Paint(paint).apply {
        style = Paint.Style.STROKE
        color = when (tool) {
            AtlasTool.Land -> 0xff514739.toInt()
            AtlasTool.Text, AtlasTool.Stamp -> 0xfffff1cd.toInt()
            else -> 0xfff1dfaf.toInt()
        }
        if (mark.seal == AtlasSeal.North) color = 0xff283e46.toInt()
        alpha = (paint.alpha * .82f).toInt()
        strokeWidth = when (tool) {
            AtlasTool.Land -> mark.size
            AtlasTool.Text -> mark.size * .105f
            AtlasTool.Stamp -> mark.size * .14f
            else -> paint.strokeWidth + 2f
        }
    }
    private val relief = if (mark.engraved && tool == AtlasTool.Land) Paint(paint).apply {
        shader = LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom,
            intArrayOf(0x52fffbd3, 0x00fffbd3, 0x30392616), null, Shader.TileMode.CLAMP)
    } else null
    private val grain = relief?.let { Paint(paint).apply { shader = atlasGrain } }

    fun shore(c: Canvas, pen: Paint) {
        if (relief == null) return
        val saved = c.save()
        c.rotate(mark.angle, pivot.x, pivot.y)
        pen.alpha = paint.alpha / 12
        for (width in floatArrayOf(40f, 22f, 10f)) {
            pen.strokeWidth = width
            c.drawPath(path, pen)
        }
        c.restoreToCount(saved)
    }

    fun hit(point: AtlasPoint, tolerance: Float): Boolean {
        if (tool == AtlasTool.Erase || tool == AtlasTool.Bucket) return false
        val local = pivot + (point - pivot).rotate(-mark.angle)
        if (!RectF(bounds).apply { inset(-tolerance, -tolerance) }.contains(local.x, local.y)) return false
        if (tool.single || mark.points.size == 1) return true
        val outline = Path()
        Paint(paint)
            .apply {
                pathEffect = null
                strokeWidth = (if (style == Paint.Style.FILL) 0f else strokeWidth) + 2 * tolerance
                if (style == Paint.Style.FILL) style = Paint.Style.FILL_AND_STROKE
            }
            .getFillPath(path, outline)
        val x = local.x.roundToInt()
        val y = local.y.roundToInt()
        return Region().apply { setPath(outline, Region(x - 1, y - 1, x + 2, y + 2)) }.contains(x, y)
    }

    fun draw(c: Canvas, paperColor: Int, highlight: Float = 0f, shading: Boolean = true) {
        val saved = c.save()
        c.rotate(mark.angle, pivot.x, pivot.y)
        when {
            highlight > 0 -> {
                val frame = RectF(bounds).apply { inset(-highlight * 3, -highlight * 3) }
                val pen =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        color = Color.WHITE
                        strokeWidth = highlight * 2
                    }
                c.drawRect(frame, pen)
                pen.strokeWidth = highlight
                pen.color = 0xffa93626.toInt()
                pen.pathEffect = DashPathEffect(floatArrayOf(5 * highlight, 3 * highlight), 0f)
                c.drawRect(frame, pen)
            }
            tool == AtlasTool.Text -> {
                val first = pivot.y - (paint.ascent() + paint.descent() + (lines.size - 1) * lineHeight) / 2
                lines.forEachIndexed { i, text ->
                    val y = first + i * lineHeight
                    if (rim != null) c.drawText(text, pivot.x, y, rim)
                    c.drawText(text, pivot.x, y, paint)
                }
            }
            else -> {
                if (tool == AtlasTool.Erase) paint.color = paperColor
                if (rim != null && tool != AtlasTool.Land) c.drawPath(path, rim)
                if (mark.points.size == 1 && tool.freehand && !tool.terrain) c.drawPoint(pivot.x, pivot.y, paint)
                else c.drawPath(path, paint)
                if (relief != null && shading) c.drawPath(path, relief)
                if (grain != null && shading) c.drawPath(path, grain)
                if (rim != null && tool == AtlasTool.Land) c.drawPath(path, rim)
                if (tool == AtlasTool.River && mark.size > 4f) {
                    val center =
                        Paint(paint).apply {
                            color = Color.WHITE
                            alpha = paint.alpha / 2
                            strokeWidth = mark.size * .24f
                        }
                    c.drawPath(path, center)
                }
            }
        }
        c.restoreToCount(saved)
    }
}

private fun AtlasGrid.path(paper: AtlasPaper) = Path().apply {
    when (type) {
        AtlasGridType.Off -> Unit
        AtlasGridType.Square -> {
            for (x in step until paper.width step step) {
                moveTo(x.toFloat(), 0f)
                lineTo(x.toFloat(), paper.height.toFloat())
            }
            for (y in step until paper.height step step) {
                moveTo(0f, y.toFloat())
                lineTo(paper.width.toFloat(), y.toFloat())
            }
        }
        AtlasGridType.Hex -> forEachCenter(paper) { x, y ->
            // 每格只画右侧三条边，避免公共边叠墨。
            moveTo(x, y - hexRadius)
            lineTo(x + step / 2f, y - hexRadius / 2)
            lineTo(x + step / 2f, y + hexRadius / 2)
            lineTo(x, y + hexRadius)
        }
    }
}

// 拖动时复用已有路径但不留存删掉的笔画或临时预览和撤销记录
internal class AtlasRenderer {
    private val cache = IdentityHashMap<AtlasMark, AtlasInk>()
    private var last: List<AtlasMark>? = null
    private var gridPath = Path()
    private var lastGrid: AtlasGrid? = null
    private var lastPaper: AtlasPaper? = null
    private val gridPen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val coastPen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = 0xffc8efdb.toInt()
    }

    fun hit(map: AtlasMap, p: AtlasPoint, tolerance: Float): Int =
        map.marks.indexOfLast {
            cache.getOrPut(it) { AtlasInk(it) }.hit(p, tolerance)
        }

    fun draw(
        c: Canvas,
        map: AtlasMap,
        selected: Int = -1,
        draft: AtlasMark? = null,
        line: Float = 0f,
        grid: Boolean = map.grid.export,
        shading: Boolean = true,
    ) {
        if (map.marks !== last) {
            val previous = IdentityHashMap(cache)
            cache.clear()
            for (mark in map.marks) cache[mark] = previous[mark] ?: AtlasInk(mark)
            last = map.marks
        }
        val saved = c.save()
        val w = map.paper.width.toFloat()
        val h = map.paper.height.toFloat()
        c.clipRect(0f, 0f, w, h)
        c.drawColor(map.background)
        val preview = draft?.let { AtlasInk(it) }
        if (shading) map.marks.forEachIndexed { index, mark ->
            if (mark.engraved && mark.tool == AtlasTool.Land) {
                val ink = if (index == selected && preview != null) preview else cache.getValue(mark)
                ink.shore(c, coastPen)
            }
        }
        var chosen: AtlasInk? = null
        map.marks.forEachIndexed { index, mark ->
            val ink = if (index == selected && preview != null) preview else cache.getValue(mark)
            ink.draw(c, map.background, shading = shading)
            if (index == selected) chosen = ink
        }
        if (selected == -1) preview?.draw(c, map.background)
        if (grid && map.grid.type != AtlasGridType.Off) {
            if (lastGrid != map.grid || lastPaper != map.paper) {
                gridPath = map.grid.path(map.paper)
                lastGrid = map.grid
                lastPaper = map.paper
            }
            gridPen.color = if (Color.valueOf(map.background).luminance() > .4f) 0x50273134 else 0x70ffffff
            gridPen.strokeWidth = if (line > 0f) line * .5f else 1.6f
            c.drawPath(gridPath, gridPen)
        }
        if (line > 0f) chosen?.draw(c, map.background, line)
        c.restoreToCount(saved)
    }
}

private inline fun <T> AtlasMap.renderBitmap(includeGrid: Boolean, shading: Boolean = true, block: (Bitmap) -> T): T {
    val bitmap = Bitmap.createBitmap(paper.width, paper.height, Bitmap.Config.ARGB_8888)
    try {
        AtlasRenderer().draw(Canvas(bitmap), this, grid = includeGrid, shading = shading)
        return block(bitmap)
    } finally {
        bitmap.recycle()
    }
}

internal fun AtlasMap.writePng(out: OutputStream) = renderBitmap(grid.export) {
    check(it.compress(Bitmap.CompressFormat.PNG, 100, out))
}

internal fun AtlasMap.bucket(point: AtlasPoint, color: Int): AtlasMap {
    val runs = renderBitmap(includeGrid = false, shading = false) { bitmap ->
        val pixels = IntArray(paper.width * paper.height)
        bitmap.getPixels(pixels, 0, paper.width, 0, 0, paper.width, paper.height)
        atlasFlood(pixels, paper.width, point.x.toInt(), point.y.toInt(), color)
    }
    return if (runs.isEmpty()) this else copy(marks = marks + AtlasMark(AtlasTool.Bucket, runs, color))
}
