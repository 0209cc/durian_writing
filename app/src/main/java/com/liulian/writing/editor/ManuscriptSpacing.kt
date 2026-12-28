package com.liulian.writing

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

internal fun String.manuscriptText(indent: Boolean, firstParagraph: Boolean = true): TransformedText =
    if (indent) indentedText(firstParagraph) else TransformedText(AnnotatedString(this), OffsetMapping.Identity)

internal fun WritingInput.lineHeight(size: Int) = (size * linePercent / 100f).sp

// 只放大换行符让段末所在行自然增高
// 固定行高会压掉这段间距而拆段又可能多出空行
// 这样既不打断自动换行也不影响输入法和头像及查找结果的位置
internal val manuscriptLineStyle =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
        mode = LineHeightStyle.Mode.Minimum,
    )

internal fun TransformedText.withParagraphSpacing(input: WritingInput): TransformedText {
    if (input.paragraphPercent <= 100 || '\n' !in text.text) return this
    val spaced = AnnotatedString.Builder(text)
    val gap = SpanStyle(fontSize = (input.linePercent / 100f * input.paragraphPercent / 100f).em)
    var hasContent = false
    text.text.forEachIndexed { i, c ->
        if (c == '\n') {
            if (hasContent) spaced.addStyle(gap, i, i + 1)
            hasContent = false
        } else if (!c.isWhitespace()) hasContent = true
    }
    return TransformedText(spaced.toAnnotatedString(), offsetMapping)
}

// 缩进只在显示时添加以便在段首按退格能直接合并段落
// 输入和撤销以及查找和修订都按不含这些空格的原文定位
private data class Prefix(val start: Int, val end: Int, val visibleEnd: Int)

private class ParagraphOffsets(val prefixes: List<Prefix>) : OffsetMapping {
    override fun originalToTransformed(offset: Int): Int {
        val i = prefixes.binarySearchBy(offset) { it.start }
        val p = prefixes.getOrNull(if (i >= 0) i else -i - 2) ?: return offset
        return p.visibleEnd + (offset - p.end).coerceAtLeast(0)
    }

    override fun transformedToOriginal(offset: Int): Int {
        val i = prefixes.binarySearchBy(offset) { it.visibleEnd - 2 }
        val p = prefixes.getOrNull(if (i >= 0) i else -i - 2) ?: return offset
        return p.end + (offset - p.visibleEnd).coerceAtLeast(0)
    }
}

internal fun String.indentedText(firstParagraph: Boolean = true): TransformedText {
    val lines = mutableListOf<Prefix>()
    val output = StringBuilder(length + 2)
    var start = 0
    while (start <= length) {
        val newline = indexOf('\n', start)
        var end = start
        if (start > 0 || firstParagraph) {
            while (end < length && (this[end] == ' ' || this[end] == '　' || this[end] == '\t')) end++
            output.append("　　")
            lines.add(Prefix(start, end, output.length))
        }
        if (newline < 0) {
            output.append(this, end, length)
            break
        }
        output.append(this, end, newline + 1)
        start = newline + 1
    }
    return TransformedText(AnnotatedString(output.toString()), ParagraphOffsets(lines))
}
