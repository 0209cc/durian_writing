package com.liulian.writing

import java.util.UUID
import kotlin.math.*
import org.json.JSONArray
import org.json.JSONObject

internal enum class AtlasPaper(val label: String, val width: Int, val height: Int) {
    Landscape("横幅", 1920, 1280),
    Portrait("竖幅", 1280, 1920),
    Square("方幅", 1600, 1600),
}

internal enum class AtlasTool(val label: String) {
    Pen("画笔"),
    River("河流"),
    Road("驿道"),
    Land("区域"),
    Erase("橡皮"),
    Line("直线"),
    Arrow("箭头"),
    Box("矩形"),
    Round("圆角"),
    Oval("椭圆"),
    Star("星形"),
    Stamp("标记"),
    Text("文字"),
    Select("选择"),
    Pan("平移"),
    Bucket("填色"),
    Ridge("山脉"),
    Pines("松林"),
    Dunes("沙丘");

    val terrain
        get() = this == Ridge || this == Pines || this == Dunes

    val freehand
        get() = this in Pen..Erase || terrain

    val shape
        get() = this in Line..Star

    val closed
        get() = this in Box..Star

    val single
        get() = this == Stamp || this == Text
}

internal enum class AtlasSeal(val label: String) {
    City("城池"),
    Town("村落"),
    Pass("关隘"),
    Peak("山岭"),
    Forest("林地"),
    Harbor("港口"),
    Temple("古寺"),
    Flag("营地"),
    Spring("水源"),
    North("罗盘"),
}

internal data class AtlasPoint(val x: Float, val y: Float) {
    operator fun plus(p: AtlasPoint) = AtlasPoint(x + p.x, y + p.y)

    operator fun minus(p: AtlasPoint) = AtlasPoint(x - p.x, y - p.y)

    operator fun times(f: Float) = AtlasPoint(x * f, y * f)

    fun distance(p: AtlasPoint) = hypot(x - p.x, y - p.y)

    fun inside(paper: AtlasPaper) = x >= 0 && x <= paper.width && y >= 0 && y <= paper.height

    fun clip(paper: AtlasPaper) =
        AtlasPoint(x.coerceIn(0f, paper.width.toFloat()), y.coerceIn(0f, paper.height.toFloat()))

    fun rotate(degrees: Float): AtlasPoint {
        if (degrees == 0f) return this
        val a = degrees * PI.toFloat() / 180f
        return AtlasPoint(x * cos(a) - y * sin(a), y * cos(a) + x * sin(a))
    }
}

// 坐标按纸面像素保存而缩放以整张纸刚好放下时为准
internal data class AtlasView(val zoom: Float = 1f, val pan: AtlasPoint = AtlasPoint(0f, 0f)) {
    fun transform(anchorFromCenter: AtlasPoint, drag: AtlasPoint, factor: Float, fitted: AtlasPoint): AtlasView {
        val scale = (zoom * factor).coerceIn(.5f, 12f)
        val next = anchorFromCenter + drag + (pan - anchorFromCenter) * (scale / zoom)
        val bound = fitted * (scale * .5f)
        return AtlasView(scale, AtlasPoint(next.x.coerceIn(-bound.x, bound.x), next.y.coerceIn(-bound.y, bound.y)))
    }
}

internal data class AtlasMark(
    val tool: AtlasTool,
    val points: List<AtlasPoint>,
    val color: Int = 0xff243433.toInt(),
    val size: Float = 7f,
    val filled: Boolean = false,
    val seal: AtlasSeal = AtlasSeal.City,
    val text: String = "",
    val angle: Float = 0f,
    val engraved: Boolean = false,
) {
    // 填色时按行记录连续的像素范围并包含左端但不含右端
    // 只保存填过的区域而不把整张地图合成图片
    val center: AtlasPoint
        get() =
            if (points.size == 1) points.first()
            else
                AtlasPoint(
                    (points.minOf { it.x } + points.maxOf { it.x }) / 2,
                    (points.minOf { it.y } + points.maxOf { it.y }) / 2,
                )

    fun moved(delta: AtlasPoint, paper: AtlasPaper): AtlasMark {
        val origin = center
        val actual = (origin + delta).clip(paper) - origin
        return copy(points = points.map { it + actual })
    }

    fun scaled(factor: Float): AtlasMark {
        val pivot = center
        val next = points.map { pivot + (it - pivot) * factor }
        if (next.any { abs(it.x) > 8192 || abs(it.y) > 8192 }) return this
        return copy(points = next, size = (size * factor).coerceIn(1f, 400f))
    }
}

internal data class AtlasMap(
    val name: String,
    val note: String = "",
    val paper: AtlasPaper = AtlasPaper.Landscape,
    val background: Int = 0xfff8f1dd.toInt(),
    val marks: List<AtlasMark> = emptyList(),
    val id: String = UUID.randomUUID().toString(),
    val updated: Long = System.currentTimeMillis(),
    val grid: AtlasGrid = AtlasGrid(),
) {
    fun replace(index: Int, mark: AtlasMark?) =
        copy(
            marks =
                marks.toMutableList().apply {
                    if (mark == null) removeAt(index) else this[index] = mark
                }
        )

    fun encode(): String =
        JSONObject()
            .put("version", 1)
            .put("id", id)
            .put("name", name)
            .put("note", note)
            .put("paper", paper.name)
            .put("background", background)
            .put("updated", updated)
            .put(
                "grid",
                JSONObject()
                    .put("type", grid.type.name)
                    .put("step", grid.step)
                    .put("snap", grid.snap)
                    .put("export", grid.export),
            )
            .put(
                "marks",
                JSONArray().apply {
                    for (mark in marks) {
                        val coords = JSONArray()
                        for (point in mark.points) coords.put(point.x.toDouble()).put(point.y.toDouble())
                        put(
                            JSONObject()
                                .put("tool", mark.tool.name)
                                .put("xy", coords)
                                .put("color", mark.color)
                                .put("size", mark.size.toDouble())
                                .put("filled", mark.filled)
                                .put("seal", mark.seal.name)
                                .put("text", mark.text)
                                .put("angle", mark.angle.toDouble())
                                .apply { if (mark.engraved) put("engraved", true) }
                        )
                    }
                },
            )
            .toString()

    companion object {
        fun decode(raw: String): AtlasMap {
            val obj = JSONObject(raw)
            require(obj.getInt("version") == 1)
            val list = obj.getJSONArray("marks")
            val marks =
                List(list.length()) { index ->
                    val m = list.getJSONObject(index)
                    val tool = AtlasTool.valueOf(m.getString("tool"))
                    val xy = m.getJSONArray("xy")
                    require(xy.length() > 0 && xy.length() % 2 == 0)
                    require(
                        when {
                            tool.shape -> xy.length() == 4
                            tool.single -> xy.length() == 2
                            tool == AtlasTool.Bucket -> xy.length() % 4 == 0
                            else -> tool.freehand
                        }
                    )
                    fun coord(i: Int) = xy.getDouble(i).toFloat().also { require(abs(it) <= 20000f) }
                    AtlasMark(
                        tool,
                        List(xy.length() / 2) { AtlasPoint(coord(2 * it), coord(2 * it + 1)) },
                        m.getInt("color"),
                        m.getDouble("size").toFloat().also { require(it in 1f..400f) },
                        m.getBoolean("filled"),
                        AtlasSeal.valueOf(m.getString("seal")),
                        m.getString("text"),
                        m.getDouble("angle").toFloat().also { require(it.isFinite()) },
                        m.optBoolean("engraved", false),
                    )
                }
            return AtlasMap(
                obj.getString("name"),
                obj.getString("note"),
                AtlasPaper.valueOf(obj.getString("paper")),
                obj.getInt("background"),
                marks,
                obj.getString("id"),
                obj.getLong("updated"),
                obj.optJSONObject("grid")?.let { grid ->
                    AtlasGrid(
                        AtlasGridType.entries.find { it.name == grid.optString("type") } ?: AtlasGridType.Off,
                        grid.optInt("step", 80).coerceIn(40, 160),
                        grid.optBoolean("snap"),
                        grid.optBoolean("export"),
                    )
                } ?: AtlasGrid(),
            )
        }
    }
}

// 各份历史记录共用不会再改动的笔画
// 无论收到多少次触摸消息都把整次手势算作一次操作包括拖动已有物件
internal class AtlasHistory(initial: AtlasMap) {
    private val past = ArrayDeque<AtlasMap>()
    private val future = ArrayDeque<AtlasMap>()
    var current = initial
        private set

    val canUndo
        get() = past.isNotEmpty()

    val canRedo
        get() = future.isNotEmpty()

    fun push(next: AtlasMap) {
        if (current == next) return
        if (past.size >= 60) past.removeFirst()
        past.addLast(current)
        future.clear()
        current = next
    }

    fun undo() {
        if (!canUndo) return
        future.addLast(current)
        current = past.removeLast()
    }

    fun redo() {
        if (!canRedo) return
        past.addLast(current)
        current = future.removeLast()
    }
}

// 逐行向上下左右相连的区域填色并直接改写临时像素数据
internal fun atlasFlood(pixels: IntArray, width: Int, x: Int, y: Int, color: Int): List<AtlasPoint> {
    require(width > 0 && pixels.size % width == 0)
    val height = pixels.size / width
    if (x !in 0 until width || y !in 0 until height) return emptyList()
    val target = pixels[y * width + x]
    if (target == color) return emptyList()
    val queue = ArrayDeque<Int>()
    queue.add(y * width + x)
    val runs = mutableListOf<AtlasPoint>()
    while (queue.isNotEmpty()) {
        val seed = queue.removeLast()
        if (pixels[seed] != target) continue
        val row = seed / width
        val start = row * width
        var left = seed
        var right = seed + 1
        while (left > start && pixels[left - 1] == target) left--
        while (right < start + width && pixels[right] == target) right++
        pixels.fill(color, left, right)
        require(runs.size < 120000) { "区域过于复杂，请缩小填色范围" }
        runs.add(AtlasPoint((left - start).toFloat(), row.toFloat()))
        runs.add(AtlasPoint((right - start).toFloat(), row.toFloat()))
        for (side in -1..1 step 2) {
            if (row + side !in 0 until height) continue
            var matching = false
            for (i in left until right) {
                val n = i + side * width
                if (pixels[n] == target && !matching) queue.add(n)
                matching = pixels[n] == target
            }
        }
    }
    return runs
}
