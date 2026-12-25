package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*

internal enum class ReplyKind {
    Heading,
    Quote,
    Code,
    Table,
    Rule,
    ListItem,
    Prose,
}

internal data class ReplyPart(val kind: ReplyKind, val body: String, val label: String = "")

private val titlePattern = Regex("^(#{1,6}) +(.+)$")
private val listPattern = Regex("^ *([-*+] |[0-9]{1,4}[.)、] ?)(.+)$")
private val divider = Regex(":?-{3,}:?")

private fun columns(line: String) = line.trim().trim('|').split('|').map { it.trim() }

internal fun replyParts(source: String): List<ReplyPart> {
    val lines = source.lines()
    val result = mutableListOf<ReplyPart>()
    var i = 0
    val paragraph = mutableListOf<String>()
    fun flush() {
        if (paragraph.isNotEmpty()) result.add(ReplyPart(ReplyKind.Prose, paragraph.joinToString("\n")))
        paragraph.clear()
    }
    while (i < lines.size) {
        val line = lines[i++]
        val head = titlePattern.matchEntire(line)
        val item = listPattern.matchEntire(line)
        val next = lines.getOrNull(i).orEmpty()
        when {
            result.size >= 250 -> {
                flush()
                result.add(ReplyPart(ReplyKind.Prose, lines.drop(i - 1).joinToString("\n")))
                break
            }
            line.isBlank() -> flush()
            line.trimStart().startsWith("```") -> {
                flush()
                val start = i
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) i++
                result.add(
                    ReplyPart(
                        ReplyKind.Code,
                        lines.subList(start, i).joinToString("\n"),
                        line.substringAfter("```").take(30),
                    )
                )
                if (i < lines.size) i++
            }
            head != null -> {
                flush()
                result.add(ReplyPart(ReplyKind.Heading, head.groupValues[2], head.groupValues[1]))
            }
            line.trim() in setOf("---", "***", "___") -> {
                flush()
                result.add(ReplyPart(ReplyKind.Rule, ""))
            }
            line.startsWith("> ") -> {
                flush()
                result.add(ReplyPart(ReplyKind.Quote, line.drop(2)))
            }
            item != null -> {
                flush()
                val mark = item.groupValues[1].trim()
                result.add(
                    ReplyPart(ReplyKind.ListItem, item.groupValues[2], if (mark.first().isDigit()) mark else "•")
                )
            }
            '|' in line &&
                '|' in next &&
                columns(next).size in 2..10 &&
                columns(next).all { divider.matches(it) } &&
                columns(line).size == columns(next).size -> {
                flush()
                i++
                val rows = mutableListOf(line)
                while (
                    i < lines.size && '|' in lines[i] && rows.size < 60 && columns(lines[i]).size == columns(line).size
                ) rows.add(lines[i++])
                result.add(ReplyPart(ReplyKind.Table, rows.joinToString("\n")))
            }
            else -> paragraph.add(line)
        }
    }
    flush()
    return result
}

private val linkPattern = Regex("""\[([^\]\n]{1,256})\]\(<?(https://[^\s)>]{1,2048})>?\)""")

private fun inlineReply(text: String, c: ColorScheme, codeFont: FontFamily) = buildAnnotatedString {
    var pos = 0
    for (m in linkPattern.findAll(text)) {
        append(formatReply(text.substring(pos, m.range.first), c, codeFont))
        val url = m.groupValues[2]
        withStyle(
            SpanStyle(color = c.tertiary, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
        ) {
            append(m.groupValues[1])
            append(" ↗")
        }
        withStyle(SpanStyle(fontSize = 13.sp, color = c.onSurfaceVariant)) { append("  $url") }
        pos = m.range.last + 1
    }
    append(formatReply(text.substring(pos), c, codeFont))
}

@Composable
internal fun RichReply(source: String, incomplete: Boolean, study: Boolean = false) {
    val c = MaterialTheme.colorScheme
    val ink = if (incomplete) c.onSurfaceVariant else c.onSurface
    val codeFont = CodeFont
    val parts = remember(source) { replyParts(source) }
    val base = MaterialTheme.typography.bodyLarge.copy(lineHeight = 27.sp, color = ink)
    Column(Modifier.fillMaxWidth().padding(horizontal = if (study) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        parts.forEach { part ->
            val content =
                remember(part, c, codeFont) {
                    if (part.kind in listOf(ReplyKind.Code, ReplyKind.Table) || study && part.kind == ReplyKind.Prose) AnnotatedString("")
                    else inlineReply(part.body, c, codeFont)
                }
            when (part.kind) {
                ReplyKind.Rule -> HorizontalDivider(Modifier.padding(vertical = 5.dp))
                ReplyKind.Prose -> if (study) StudyProse(part.body) else Text(content, style = base)
                ReplyKind.Heading ->
                    Text(
                        content,
                        Modifier.padding(top = 6.dp).semantics { heading() },
                        style =
                            base.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (study) c.tertiary else ink,
                                fontSize = if (study) (if (part.label.length <= 2) 18.sp else 16.sp)
                                    else when (part.label.length) {
                                        1 -> 23.sp
                                        2 -> 20.sp
                                        else -> 18.sp
                                    },
                                lineHeight = if (study) 26.sp else 30.sp,
                            ),
                    )
                ReplyKind.ListItem ->
                    Row {
                        Text(
                            part.label,
                            Modifier.widthIn(min = 21.dp).padding(end = 6.dp),
                            color = c.tertiary,
                            style = base,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(content, Modifier.weight(1f), style = base)
                    }
                ReplyKind.Quote ->
                    Row(Modifier.height(IntrinsicSize.Min).fillMaxWidth().background(c.primary.copy(alpha = .05f))) {
                        VerticalDivider(thickness = 3.dp, color = c.primary)
                        Text(
                            content,
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = base.copy(fontFamily = LocalWritingFont.current),
                        )
                    }
                ReplyKind.Code ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(c.surfaceContainerHighest)
                            .padding(12.dp)
                    ) {
                        if (part.label.isNotBlank()) Secondary(part.label, Modifier.padding(bottom = 6.dp))
                        Text(
                            part.body,
                            Modifier.horizontalScroll(rememberScrollState()),
                            fontFamily = codeFont,
                            fontSize = 14.sp,
                            lineHeight = 23.sp,
                            color = ink,
                        )
                    }
                ReplyKind.Table -> {
                    val rows = remember(part) { part.body.lines().map(::columns) }
                    val widths =
                        remember(part) {
                            rows.first().indices.map { k ->
                                (26 + rows.maxOf { it[k].length } * 15).coerceIn(84, 218).dp
                            }
                        }
                    Column(Modifier.horizontalScroll(rememberScrollState()).border(1.dp, c.outlineVariant)) {
                        rows.forEachIndexed { r, row ->
                            if (r != 0) HorizontalDivider(Modifier.width(widths.reduce { a, b -> a + b }))
                            Row(
                                Modifier.height(IntrinsicSize.Min)
                                    .background(
                                        if (r == 0) c.primary.copy(alpha = .09f) else c.surface.copy(alpha = .35f)
                                    )
                            ) {
                                row.forEachIndexed { k, cell ->
                                    Box(Modifier.width(widths[k])) {
                                        if (k != 0) VerticalDivider()
                                        Text(
                                            remember(cell, c, codeFont) { inlineReply(cell, c, codeFont) },
                                            Modifier.padding(10.dp),
                                            color = ink,
                                            fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 15.sp,
                                            lineHeight = 23.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
