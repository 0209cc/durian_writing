package com.liulian.writing

import android.graphics.*
import android.icu.text.BreakIterator
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.*
import org.json.JSONObject

internal const val posterWidth = 1080
internal val posterFonts = listOf("宋体", "黑体", "细宋", "斜黑")
internal val posterStyles = listOf("自动", "水墨玄幻", "赛博修仙", "悬疑惊悚", "古言唯美", "都市写实", "二次元")
internal val posterTones = listOf("自动", "暖色", "冷色", "明亮", "暗黑", "清新")

internal fun String.coverLimit(count: Int): String =
    if (length <= count || codePointCount(0, length) <= count) this else substring(0, offsetByCodePoints(0, count))

// 中心位置和框的大小按页面比例记录而字号按设计稿宽度换算
internal data class CoverLettering(
    val text: String,
    val visible: Boolean = false,
    val vertical: Boolean = true,
    val x: Float = .7f,
    val y: Float = .38f,
    val width: Float = .38f,
    val height: Float = .6f,
    val size: Int = 166,
    val font: Int = 0,
    val color: Int = 0xfffff8e5.toInt(),
    val bold: Boolean = true,
    val shadow: Boolean = true,
    val stroke: Boolean = false,
) {
    val shown
        get() = visible && text.isNotBlank()

    fun fit(): CoverLettering {
        val w = width.coerceIn(.14f, .98f)
        val h = height.coerceIn(.08f, .98f)
        return copy(
            width = w,
            height = h,
            x = x.coerceIn(w / 2, 1 - w / 2),
            y = y.coerceIn(h / 2, 1 - h / 2),
            size = size.coerceIn(24, 300),
            font = font.coerceIn(posterFonts.indices),
            color = color or 0xff000000.toInt(),
        )
    }

    fun json() =
        JSONObject()
            .put("text", text)
            .put("visible", visible)
            .put("vertical", vertical)
            .put("x", x)
            .put("y", y)
            .put("w", width)
            .put("h", height)
            .put("size", size)
            .put("font", font)
            .put("color", color)
            .put("bold", bold)
            .put("shadow", shadow)
            .put("stroke", stroke)

    companion object {
        fun from(o: JSONObject, limit: Int) =
            CoverLettering(
                    o.getString("text").coverLimit(limit),
                    o.getBoolean("visible"),
                    o.getBoolean("vertical"),
                    o.getDouble("x").toFloat(),
                    o.getDouble("y").toFloat(),
                    o.getDouble("w").toFloat(),
                    o.getDouble("h").toFloat(),
                    o.getInt("size"),
                    o.getInt("font"),
                    o.getInt("color"),
                    o.getBoolean("bold"),
                    o.getBoolean("shadow"),
                    o.getBoolean("stroke"),
                )
                .fit()
    }
}

internal data class CoverDesign(
    val title: CoverLettering,
    val author: CoverLettering,
    val prompt: String = "",
    val style: Int = 0,
    val tone: Int = 0,
    val tall: Boolean = false,
) {
    val height
        get() = if (tall) 1920 else 1440

    fun layer(byline: Boolean) = if (byline) author else title

    fun replace(byline: Boolean, next: CoverLettering) =
        if (byline) copy(author = next.fit()) else copy(title = next.fit())

    fun description() =
        listOfNotNull(
                prompt.trim(),
                posterStyles[style].takeIf { style != 0 && it !in prompt }?.plus("风格"),
                posterTones[tone].takeIf { tone != 0 && it !in prompt }?.let { "色调：$it" },
            )
            .joinToString("，")

    fun imagePrompt() = "小说封面插画，${if (tall) "9:16" else "3:4"} 竖幅。${description()}。构图留出标题空间，画面中不要文字、签名、水印、标志或边框。"

    fun polishPrompt(book: String) =
        "为小说《${book.coverLimit(120)}》润色封面插画描述。保留原意，具体描绘主体、构图、色彩和光影，给标题留白。只输出一段不超过 200 字的中文画面描述，不添加标题、作者或解释。原始描述：${description()}"

    fun encode(): String =
        JSONObject()
            .put("title", title.json())
            .put("author", author.json())
            .put("prompt", prompt)
            .put("style", style)
            .put("tone", tone)
            .put("tall", tall)
            .toString()

    companion object {
        fun initial(title: String, author: String) =
            CoverDesign(
                CoverLettering(title.coverLimit(120)),
                CoverLettering(
                    author.coverLimit(30),
                    vertical = false,
                    x = .5f,
                    y = .87f,
                    width = .68f,
                    height = .13f,
                    size = 58,
                    bold = false,
                ),
            )

        fun decode(value: String): CoverDesign {
            val o = JSONObject(value)
            return CoverDesign(
                CoverLettering.from(o.getJSONObject("title"), 120),
                CoverLettering.from(o.getJSONObject("author"), 30),
                o.getString("prompt").coverLimit(200),
                o.getInt("style").coerceIn(posterStyles.indices),
                o.getInt("tone").coerceIn(posterTones.indices),
                o.getBoolean("tall"),
            )
        }
    }
}

// 画完后再回到主线程更新最新作品以免旧副本覆盖后来的改动
internal fun Library.withStudioCover(owner: String, encoded: String): Library? {
    val current = books.firstOrNull() ?: return null
    if (current.id != owner || current.trash || books.count { it.id == owner } != 1) return null
    return copy(books = listOf(current.copy(coverImage = encoded)) + books.drop(1))
}

private fun Canvas.nightLandscape(h: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader =
        LinearGradient(
            0f,
            0f,
            0f,
            h,
            intArrayOf(
                0xff112f3d.toInt(),
                0xff396466.toInt(),
                0xffcbaf8a.toInt(),
                0xff142e36.toInt(),
            ),
            floatArrayOf(0f, .4f, .66f, 1f),
            Shader.TileMode.CLAMP,
        )
    drawRect(0f, 0f, posterWidth.toFloat(), h, p)
    p.shader = null
    p.color = 0xffffe4b3.toInt()
    drawCircle(264f, h * .34f, 93f, p)
    val random = kotlin.random.Random(188)
    repeat(140) {
        p.alpha = random.nextInt(60, 190)
        drawCircle(random.nextFloat() * posterWidth, random.nextFloat() * h * .49f, 1 + random.nextFloat() * 2, p)
    }
    for (layer in 0..5) {
        val path =
            Path().apply {
                moveTo(0f, h)
                var grain = 0f
                for (x in 0..posterWidth step 3) {
                    grain = grain * .9f + random.nextFloat() * 9 - 4.5f
                    val y =
                        h *
                            (.56f +
                                layer * .057f +
                                .061f * sin(x * .005f + layer * 1.93f) +
                                .015f * cos(x * .026f + layer))
                    lineTo(x.toFloat(), y + grain)
                }
                lineTo(posterWidth.toFloat(), h)
                close()
            }
        p.color = Color.argb(65 + layer * 35, 12, 40, 50)
        drawPath(path, p)
    }
}

internal fun CoverLettering.box(pageHeight: Int) =
    RectF(
        (x - width / 2) * posterWidth,
        (y - height / 2) * pageHeight,
        (x + width / 2) * posterWidth,
        (y + height / 2) * pageHeight,
    )

private fun characters(value: String): List<String> {
    val breaker = BreakIterator.getCharacterInstance()
    breaker.setText(value)
    return buildList {
        var start = breaker.first()
        while (true) {
            val end = breaker.next()
            if (end == BreakIterator.DONE) break
            add(value.substring(start, end))
            start = end
        }
    }
}

private fun Canvas.letter(layer: CoverLettering, h: Int, song: Typeface, byline: Boolean) {
    if (!layer.shown) return
    val frame = layer.box(h)
    val text = layer.text.trim().replace("\r", "") + if (byline && !layer.text.trimEnd().endsWith("著")) " 著" else ""
    val p =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface =
                when (layer.font) {
                    0,
                    2 -> song
                    else -> Typeface.SANS_SERIF
                }
            if (layer.font == 2) setFontVariationSettings("'wght' 250")
            if (layer.font == 3) textSkewX = -.18f
            isFakeBoldText = layer.bold
            textSize = layer.size.toFloat()
            textAlign = Paint.Align.CENTER
        }
    val vertical = layer.vertical
    val pitch = p.textSize * 1.25f
    val reach = if (vertical) frame.height() else frame.width()
    val lines = mutableListOf(mutableListOf<String>())
    var advance = 0f
    for (glyph in characters(text)) {
        val step = if (vertical) pitch else p.measureText(glyph)
        if (glyph == "\n" || (advance + step > reach && lines.last().isNotEmpty())) {
            lines.add(mutableListOf())
            advance = 0f
        }
        if (glyph != "\n") {
            lines.last().add(glyph)
            advance += step
        }
    }
    val runs = lines.map { it.joinToString("") }
    val w = if (vertical) lines.size * pitch else runs.maxOf { p.measureText(it) }.coerceAtLeast(1f)
    val height = if (vertical) lines.maxOf { it.size } * pitch else lines.size * pitch
    val scale = minOf(1f, frame.width() / (w + p.textSize * .18f), frame.height() / (height + p.textSize * .15f))
    val baseline = -(p.ascent() + p.descent()) / 2f
    val edge = if (Color.luminance(layer.color) > .3f) Color.BLACK else Color.WHITE
    fun stamp(run: String, x: Float, y: Float) {
        if (layer.shadow) p.setShadowLayer(p.textSize * .09f, 0f, p.textSize * .045f, 0xb0000000.toInt())
        if (layer.stroke) {
            p.color = edge
            p.style = Paint.Style.STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeWidth = p.textSize * .065f
            drawText(run, x, y + baseline, p)
            p.clearShadowLayer()
        }
        p.color = layer.color
        p.style = Paint.Style.FILL
        drawText(run, x, y + baseline, p)
    }
    save()
    translate(frame.centerX(), frame.centerY())
    scale(scale, scale)
    if (vertical)
        lines.forEachIndexed { column, glyphs ->
            glyphs.forEachIndexed { row, glyph ->
                stamp(glyph, w / 2 - (column + .5f) * pitch, (row + .5f) * pitch - height / 2)
            }
        }
    else runs.forEachIndexed { row, run -> stamp(run, 0f, (row + .5f) * pitch - height / 2) }
    restore()
}

/** 预览和历史缩略图以及导出图片和书架封面都用同样的画法 */
internal fun Canvas.drawPoster(design: CoverDesign, background: Bitmap?, song: Typeface) {
    val h = design.height.toFloat()
    if (background == null) nightLandscape(h)
    else {
        val factor = max(posterWidth.toFloat() / background.width, h / background.height)
        val dx = (posterWidth - background.width * factor) / 2f
        val dy = (h - background.height * factor) / 2f
        drawColor(Color.WHITE)
        drawBitmap(background, null, RectF(dx, dy, posterWidth - dx, h - dy), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    letter(design.title, design.height, song, false)
    letter(design.author, design.height, song, true)
}

internal fun renderPoster(
    design: CoverDesign,
    background: Bitmap?,
    song: Typeface,
    height: Int = design.height,
): Bitmap {
    val width = (height.toFloat() * posterWidth / design.height).roundToInt()
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            scale(width.toFloat() / posterWidth, height.toFloat() / design.height)
            drawPoster(design, background, song)
        }
    }
}

internal fun shelfPoster(design: CoverDesign, background: Bitmap?, song: Typeface): String {
    val bitmap = renderPoster(design, background, song, 960)
    try {
        val buffer = ByteArrayOutputStream()
        for (quality in listOf(94, 84, 72, 55, 35, 20)) {
            buffer.reset()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, buffer))
            if (buffer.size() <= 384 * 1024) return Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP)
        }
        error("封面压缩失败")
    } finally {
        bitmap.recycle()
    }
}
