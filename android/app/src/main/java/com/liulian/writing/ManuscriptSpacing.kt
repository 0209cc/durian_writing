package com.liulian.writing

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText

// Keep indentation outside the IME buffer: Backspace at a new paragraph joins the lines,
// and neither composition, undo, search nor revision offsets include synthetic whitespace.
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
