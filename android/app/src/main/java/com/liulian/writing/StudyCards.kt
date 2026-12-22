package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@Composable
internal fun StudyCover(source: Book, title: String, description: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(75.dp, 100.dp).clip(RoundedCornerShape(6.dp))) {
            BindingArt(source.cover, source.coverImage, title)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StudyCards(report: StudyReport, onMessage: (String) -> Unit) {
    val cards = report.cards
    if (cards.isEmpty()) {
        if (report.complete) Text("未找到带有对应目录证据的分项，请查看原始笔记。", style = MaterialTheme.typography.bodySmall)
        return
    }
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var selected by rememberSaveable(report.title, report.scope) { mutableIntStateOf(0) }
    val card = cards.getOrElse(selected) { cards.first() }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
        cards.forEachIndexed { index, entry ->
            Column {
                InkChoice(entry == card, { selected = index }, { Text(entry.topic.title) })
                if (entry == card) Spacer(Modifier.align(Alignment.CenterHorizontally).size(28.dp, 2.dp).background(c.tertiary))
            }
        }
    }
    PaperPanel(Modifier.fillMaxWidth().padding(vertical = 10.dp), 14) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(card.topic.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({
                    clipboard.setText(AnnotatedString(card.copyText(report.title, report.scope)))
                    onMessage("已复制${card.topic.title}")
                }) { Icon(InkIcon.Copy, null, Modifier.size(16.dp)); Text("复制", Modifier.padding(start = 6.dp)) }
            }
            SelectionContainer { Text(card.analysis) }
            HorizontalDivider()
            Text("证据 · ${card.evidence}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            if (card.method.isNotBlank()) Text("借鉴 · ${card.method}", style = MaterialTheme.typography.bodyMedium, color = c.tertiary)
        }
    }
}
