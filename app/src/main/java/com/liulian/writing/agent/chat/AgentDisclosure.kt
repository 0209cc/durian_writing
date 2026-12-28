package com.liulian.writing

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
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val changedLine = Regex("""^[ \t]*([+＋\-−－]).*""", RegexOption.MULTILINE)

// 只给原文加色，不删差异符号、不改换行，便于选中复制。
internal fun changeDetails(details: String, colors: ColorScheme) = buildAnnotatedString {
    append(details)
    for (line in changedLine.findAll(details)) {
        val color = if (line.groupValues[1].first() in "+＋") colors.primary else colors.error
        addStyle(SpanStyle(color = color), line.range.first, line.range.last + 1)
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
            val text = remember(details, change, colors) {
                if (change) changeDetails(details, colors) else AnnotatedString(details)
            }
            SelectionContainer {
                Text(
                    text,
                    Modifier.fillMaxWidth().padding(start = 34.dp, end = 8.dp, bottom = 12.dp),
                    style = type.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}
