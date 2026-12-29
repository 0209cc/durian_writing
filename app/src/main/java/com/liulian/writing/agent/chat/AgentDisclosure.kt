package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class ChangeBlock(val sign: Char?, val body: String)

// 仅合并展示，原始回执、书稿缩进和用于断点续答的差异记录保持不变。
internal fun changeBlocks(details: String): List<ChangeBlock> = buildList {
    var sign: Char? = null
    val body = StringBuilder()
    fun flush() {
        if (body.isNotEmpty() || sign != null) add(ChangeBlock(sign, body.toString().ifEmpty { "空行" }))
        body.clear()
    }
    for (raw in details.lineSequence()) {
        val line = raw.trimStart(' ', '\t')
        val mark = when (line.firstOrNull()) {
            '+', '＋' -> '+'
            '-', '−', '－' -> '-'
            else -> null
        }
        if (mark != sign) {
            flush()
            sign = mark
        }
        val value = if (mark == null) raw else line.drop(1).removePrefix(" ")
        if (value.isBlank()) continue
        if (body.isNotEmpty()) body.append('\n')
        body.append(value)
    }
    flush()
}

@Composable
private fun ChangeDetails(details: String) {
    val colors = MaterialTheme.colorScheme
    val night = LocalMist.current.night
    val added = if (night) Color(0xFF88D8AF) else Color(0xFF186044)
    val removed = if (night) Color(0xFFFFAB9D) else Color(0xFF9D392D)
    val type = MaterialTheme.typography
    val blocks = remember(details) { changeBlocks(details) }
    Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), Arrangement.spacedBy(3.dp)) {
        for ((sign, body) in blocks) {
            if (sign == null) {
                Text(body, Modifier.padding(horizontal = 4.dp, vertical = 2.dp), color = colors.onSurfaceVariant,
                    style = type.labelLarge, lineHeight = 19.sp)
                continue
            }
            val accent = if (sign == '+') added else removed
            val fill = accent.copy(alpha = .085f).compositeOver(colors.surface)
            Row(Modifier.fillMaxWidth().background(fill, MaterialTheme.shapes.small).padding(8.dp, 6.dp)) {
                Text(if (sign == '+') "+" else "−", Modifier.width(20.dp), color = accent,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
                Text(body, Modifier.weight(1f), color = colors.onSurface, style = type.bodyMedium,
                    fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
}

@Composable
internal fun AgentDisclosure(label: String, details: String, change: Boolean = false) {
    if (details.isBlank()) return
    // 流式回复会不断追加 details，不能以它作为展开状态的键。
    var expanded by rememberSaveable(label, change) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val excerpt = remember(details) { details.trimStart().take(80).lineSequence().first().trimEnd() }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开") { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (change) InkIcon.PenLine else InkIcon.Lightbulb, null, Modifier.size(18.dp), colors.tertiary)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, style = type.labelLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!expanded) Text(
                    excerpt,
                    Modifier.weight(1f),
                    style = type.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(if (expanded) InkIcon.ChevronDown else InkIcon.ChevronRight, null, Modifier.size(18.dp), colors.onSurfaceVariant)
        }
        if (expanded) {
            SelectionContainer {
                if (change) ChangeDetails(details) else Text(
                    details,
                    Modifier.fillMaxWidth().padding(start = 34.dp, end = 8.dp, bottom = 12.dp),
                    style = type.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}
