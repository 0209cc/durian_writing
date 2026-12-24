package com.liulian.writing

import android.graphics.Paint
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 每章只记分页位置而不保存每页的图片或排版结果 */
@Immutable
internal data class LeafMetrics(
    val width: Int,
    val height: Int,
    val body: Float,
    val heading: Float,
    val gap: Int,
    val webFace: Typeface? = null,
    val writingFace: Typeface? = null,
) {
    fun paint(title: Boolean) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            // 部分书源正文包含专用字形；分页和绘制必须使用同一份书源字体。
            typeface =
                if (title) writingFace?.let { Typeface.create(it, Typeface.BOLD) } ?: Typeface.DEFAULT_BOLD
                else webFace ?: writingFace ?: Typeface.DEFAULT
            textSize = if (title) heading else body
        }
}

internal data class LeafLine(val start: Int, val end: Int, val baseline: Float, val heading: Boolean)

internal class ReadingLeaves(val text: String, val metrics: LeafMetrics, val pages: List<List<LeafLine>>) {
    fun pageAt(anchor: Int): Int {
        val index = pages.binarySearch { it.first().start.compareTo(anchor) }
        return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
    }

    fun slice(line: LeafLine) = text.substring(line.start, line.end).trimEnd('\n')
}

internal suspend fun paginateChapter(chapter: Chapter, metrics: LeafMetrics): ReadingLeaves {
    val title = chapter.title.trim().ifEmpty { "正文" }
    val text = buildString {
        append(title)
        chapter.body
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach {
                append("\n　　")
                append(it)
            }
    }
    val pages = mutableListOf<List<LeafLine>>()
    var lines = mutableListOf<LeafLine>()
    val normal = metrics.paint(false)
    val bold = metrics.paint(true)
    var y = 0f
    var start = 0
    val context = currentCoroutineContext()
    while (start < text.length) {
        context.ensureActive()
        val heading = start < title.length
        val paint = if (heading) bold else normal
        val font = paint.fontMetrics
        val step = maxOf(font.descent - font.ascent, paint.textSize * if (heading) 1.55f else 1.79f)
        // 限制每次排版的文字量并从最后排完的整行后接着排以免截断文字
        var end = if (heading) title.length else minOf(text.length, start + 8192)
        if (end < text.length && text[end - 1].isHighSurrogate()) end--
        val layout =
            StaticLayout.Builder.obtain(text, start, end, paint, metrics.width.coerceAtLeast(1))
                .setIncludePad(false)
                .build()
        val count =
            if (end < text.length && !heading && layout.lineCount > 1) layout.lineCount - 1 else layout.lineCount
        val initial = start
        for (i in 0 until count) {
            val from = layout.getLineStart(i)
            val to = layout.getLineEnd(i)
            if (to <= from) continue
            if (y + step > metrics.height && lines.isNotEmpty()) {
                pages.add(lines)
                lines = mutableListOf()
                y = 0f
            }
            lines.add(LeafLine(from, to, y + (step - font.ascent - font.descent) / 2, heading))
            y += step
            if (text[to - 1] == '\n') y += metrics.gap
            start = to
        }
        check(start > initial) { "分页未前进" }
        if (heading) {
            start++
            y += metrics.gap * 1.6f
        }
    }
    if (lines.isNotEmpty()) pages.add(lines)
    return ReadingLeaves(text, metrics, pages)
}
