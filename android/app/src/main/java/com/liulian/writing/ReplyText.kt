package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

private val heading = Regex("^(#{1,6})[ \\t]+(.+)$")
private val bullet = Regex("^(\\s*)([-*+] |[0-9]{1,4}[.)、] ?)(.+)$")
private val inlineToken = Regex("`([^`\\n]+)`|\\*\\*([^*\\n]+)\\*\\*|__([^_\\n]+)__|~~([^~\\n]+)~~")

// Keep the original message intact for copy, export and chapter review. Never render HTML or launch URLs.
internal fun formatReply(source: String, c: ColorScheme): AnnotatedString = buildAnnotatedString {
    val accent = SpanStyle(color = c.primary, fontWeight = FontWeight.SemiBold)
    val code = SpanStyle(fontFamily = FontFamily.Monospace, background = c.surfaceContainerHighest, color = c.onSurface, fontSize = 15.sp)
    fun rich(line: String) {
        var start = 0
        inlineToken.findAll(line).forEach { token ->
            append(line.substring(start, token.range.first))
            val span = when (token.value.first()) {
                '`' -> code
                '~' -> SpanStyle(color = c.onSurfaceVariant, textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)
                else -> accent
            }
            withStyle(span) { append(token.groupValues.drop(1).first { it.isNotEmpty() }) }
            start = token.range.last + 1
        }
        append(line.substring(start))
    }
    var fenced = false
    source.lineSequence().forEach { line ->
        if (line.trimStart().startsWith("```")) { fenced = !fenced; return@forEach }
        if (length > 0) append('\n')
        val title = if (!fenced) heading.matchEntire(line) else null
        val item = if (!fenced) bullet.matchEntire(line) else null
        when {
            fenced -> withStyle(code) { append(line) }
            title != null -> withStyle(ParagraphStyle(textAlign = TextAlign.Center, lineHeight = 34.sp)) {
                withStyle(accent.copy(fontSize = if (title.groupValues[1].length <= 2) 21.sp else 18.sp, fontWeight = FontWeight.Bold)) { rich(title.groupValues[2]) }
            }
            line.startsWith("> ") -> {
                withStyle(accent) { append("┃ ") }
                withStyle(SpanStyle(color = c.onSurfaceVariant)) { rich(line.drop(2)) }
            }
            item != null -> {
                val (indent, mark, rest) = item.destructured
                append(indent)
                withStyle(accent) { append(if (mark.first().isDigit()) mark.trim() + "  " else "•  ") }
                rich(rest)
            }
            else -> rich(line)
        }
    }
}

@Composable
internal fun ReplyText(source: String, incomplete: Boolean) {
    val c = MaterialTheme.colorScheme
    val styled = remember(source, c) { formatReply(source, c) }
    Text(styled, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), color = if (incomplete) c.onSurfaceVariant else c.onSurface,
        style = MaterialTheme.typography.bodyLarge)
}
