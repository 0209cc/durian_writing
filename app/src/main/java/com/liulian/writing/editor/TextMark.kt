package com.liulian.writing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextDecoration
import org.json.JSONArray
import org.json.JSONObject

/** 位置与 TextRange 一样基于未排版的 UTF-16 正文，颜色 0 为跟随纸张。 */
data class TextMark(
    val start: Int = 0, val end: Int = 0, val ink: Int = 0, val highlight: Int = 0,
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val strike: Boolean = false,
) {
    val empty get() = ink == 0 && highlight == 0 && !bold && !italic && !underline && !strike
}

private fun MutableList<TextMark>.addRun(run: TextMark) {
    if (run.empty || run.end <= run.start) return
    val last = lastOrNull()
    if (last != null && last.end == run.start && last.copy(start = run.start, end = run.end) == run)
        this[lastIndex] = last.copy(end = run.end)
    else add(run)
}

internal fun List<TextMark>.activeMark(range: TextRange): TextMark {
    val plain = TextMark(range.min, range.max)
    var at = range.min
    var active: TextMark? = null
    for (part in this) {
        if (part.end <= at) continue
        if (part.start > at) return plain
        val old = active
        active = if (old == null) part.copy(start = range.min, end = range.max) else old.copy(
            ink = if (old.ink == part.ink) old.ink else 0,
            highlight = if (old.highlight == part.highlight) old.highlight else 0,
            bold = old.bold && part.bold, italic = old.italic && part.italic,
            underline = old.underline && part.underline, strike = old.strike && part.strike,
        )
        at = part.end
        if (at >= range.max) return active
    }
    return plain
}

/** 只改动点选的属性。例如给红蓝混排的句子加下划线，不能把颜色抹掉。 */
internal fun List<TextMark>.restyle(range: TextRange, style: TextMark?): List<TextMark> {
    if (range.collapsed) return this
    val common = activeMark(range)
    val left = range.min
    val right = range.max
    return buildList {
        var at = left
        fun paint(to: Int, old: TextMark = TextMark()) {
            if (at >= to) return
            if (style != null) addRun(TextMark(at, to,
                if (style.ink != common.ink) style.ink else old.ink,
                if (style.highlight != common.highlight) style.highlight else old.highlight,
                if (style.bold != common.bold) style.bold else old.bold,
                if (style.italic != common.italic) style.italic else old.italic,
                if (style.underline != common.underline) style.underline else old.underline,
                if (style.strike != common.strike) style.strike else old.strike))
            at = to
        }
        for (part in this@restyle) {
            if (part.start < left) addRun(part.copy(end = minOf(left, part.end)))
            paint(minOf(right, part.start))
            paint(minOf(right, part.end), part)
            if (part.end > right) addRun(part.copy(start = maxOf(right, part.start)))
        }
        paint(right)
    }
}

// 从前往后移动区间端点，避免把两次替换之间未变的文字当成删掉再插入。
internal fun List<TextMark>.afterReplace(hits: IntArray, removed: Int, inserted: Int): List<TextMark> {
    if (isEmpty() || hits.isEmpty()) return this
    var index = 0
    fun map(offset: Int, left: Boolean): Int {
        while (index < hits.size && hits[index] + removed <= offset) index++
        val delta = index * (inserted - removed)
        if (index == hits.size || hits[index] >= offset) return offset + delta
        return hits[index] + delta + if (left) inserted else 0
    }
    return buildList {
        for (m in this@afterReplace) addRun(m.copy(start = map(m.start, true), end = map(m.end, false)))
    }
}

internal fun List<TextMark>.afterFormat(old: String, next: String): List<TextMark> {
    if (isEmpty() || old == next) return this
    var i = 0
    var j = 0
    fun map(limit: Int, left: Boolean): Int {
        while (i < limit) {
            if (!old[i++].isWhitespace()) {
                while (j < next.length && next[j].isWhitespace()) j++
                if (j < next.length) j++
            }
        }
        if (left) while (j < next.length && next[j].isWhitespace()) j++
        return j
    }
    return buildList {
        for (m in this@afterFormat) addRun(m.copy(start = map(m.start, true), end = map(m.end, false)))
    }
}

internal fun editedRange(old: String, next: String, selection: TextRange?): TextRange {
    val delta = next.length - old.length
    var start = 0
    var end = old.length
    // 键入重复字时，仍以光标和实际选区为准。
    if (selection != null && selection.max + delta >= selection.min &&
        old.regionMatches(0, next, 0, selection.min) &&
        old.regionMatches(selection.max, next, selection.max + delta, old.length - selection.max)) {
        start = selection.min
        end = selection.max
    } else {
        while (start < minOf(old.length, next.length) && old[start] == next[start]) start++
        if (start > 0 && old.getOrNull(start)?.isLowSurrogate() == true) start--
        while (end > start && end + delta > start && old[end - 1] == next[end + delta - 1]) end--
        if (old.getOrNull(end)?.isLowSurrogate() == true) end++
    }
    return TextRange(start, end)
}

internal fun List<TextMark>.afterEdit(old: String, next: String, selection: TextRange? = null): List<TextMark> {
    if (isEmpty() || old == next) return this
    if (next.isEmpty()) return emptyList()
    val delta = next.length - old.length
    val range = editedRange(old, next, selection)
    val start = range.start
    val end = range.end
    return buildList {
        for (part in this@afterEdit) {
            if (part.start < start) addRun(part.copy(end = minOf(start, part.end)))
            if (part.start < start && part.end > end) addRun(part.copy(start = start, end = end + delta))
            if (part.end > end) addRun(part.copy(start = maxOf(end, part.start) + delta, end = part.end + delta))
        }
    }
}

internal fun MarkedManuscript.styled(marks: List<TextMark>, dark: Boolean): MarkedManuscript {
    if (marks.isEmpty()) return this
    val map = display.offsetMapping
    val text = AnnotatedString.Builder(display.text)
    for (m in marks) {
        val decor = when {
            m.underline && m.strike -> TextDecoration.Underline + TextDecoration.LineThrough
            m.underline -> TextDecoration.Underline
            m.strike -> TextDecoration.LineThrough
            else -> null
        }
        text.addStyle(SpanStyle(
            color = if (m.ink == 0) Color.Unspecified else characterColor(m.ink - 1, dark),
            background = if (m.highlight == 0) Color.Unspecified else characterColor(m.highlight - 1, dark).copy(alpha = .21f),
            fontWeight = if (m.bold) FontWeight.Bold else null,
            fontStyle = if (m.italic) FontStyle.Italic else null,
            textDecoration = decor,
        ), map.originalToTransformed(m.start), map.originalToTransformed(m.end))
    }
    for (face in faces) text.addStyle(SpanStyle(color = Color.Transparent), face.offset, face.offset + 1)
    return copy(display = TransformedText(text.toAnnotatedString(), map))
}

internal fun JSONObject.putMarks(marks: List<TextMark>) {
    if (marks.isEmpty()) return
    put("marks", JSONArray().also { rows ->
        for (m in marks) rows.put(JSONArray().put(m.start).put(m.end).put(m.ink).put(m.highlight)
            .put(m.bold).put(m.italic).put(m.underline).put(m.strike))
    })
}

internal fun JSONObject.readMarks(body: String): List<TextMark> {
    val rows = optJSONArray("marks") ?: return emptyList()
    return buildList {
        for (i in 0 until minOf(body.length, rows.length())) {
            val row = rows.optJSONArray(i) ?: continue
            val start = row.optInt(0, -1)
            val end = row.optInt(1, -1)
            if (start < (lastOrNull()?.end ?: 0) || end <= start || end > body.length ||
                body[start].isLowSurrogate() || body.getOrNull(end)?.isLowSurrogate() == true) continue
            fun color(index: Int) = row.optInt(index).takeIf { it in 1..characterInks.size } ?: 0
            addRun(TextMark(start, end, color(2), color(3), row.optBoolean(4), row.optBoolean(5), row.optBoolean(6), row.optBoolean(7)))
        }
    }
}
