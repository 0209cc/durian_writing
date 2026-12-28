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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun StudyCover(source: Book, title: String, description: String, showIntro: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PaperSpace.group, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.size(75.dp, 100.dp).clip(RoundedCornerShape(6.dp))) {
            BindingArt(source.cover, source.coverImage, title)
        }
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
            Text(title.removeSuffix(" · 番茄榜单资料"), style = MaterialTheme.typography.titleLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (showIntro && source.blurb.isNotBlank()) {
        BookIntroduction(source.blurb, Modifier.padding(bottom = 6.dp))
    }
}

@Composable
internal fun StudyCards(report: StudyReport, onMessage: (String) -> Unit) {
    val cards = report.cards
    val topics =
        StudyTopic.entries.filter { topic ->
            topic in listOf(StudyTopic.World, StudyTopic.Advantage, StudyTopic.Hook, StudyTopic.Opening) ||
                cards.any { it.topic == topic }
        }
    val context = LocalContext.current
    var selected by rememberSaveable(report.title, report.scope) { mutableIntStateOf(0) }
    val topic = topics.getOrElse(selected) { topics.first() }
    val card = cards.find { it.topic == topic }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
        topics.forEachIndexed { index, entry ->
            Column {
                InkChoice(entry == topic, { selected = index }, { Text(entry.title) })
                if (entry == topic)
                    Spacer(Modifier.align(Alignment.CenterHorizontally).size(28.dp, 2.dp).background(c.tertiary))
            }
        }
    }
    PaperPanel(Modifier.fillMaxWidth().padding(vertical = 10.dp), 14) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = PaperSpace.fields) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    topic.title,
                    Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (card != null)
                    TextButton({
                        context.copyPlainText(
                            card.copyText(report.title, report.scope),
                            "已复制${card.topic.title}",
                            onMessage,
                        )
                    }) {
                        Icon(InkIcon.Copy, null, Modifier.size(16.dp))
                        Text("复制", Modifier.padding(start = 6.dp))
                    }
            }
            if (card == null) {
                Text(
                    when (topic) {
                        StudyTopic.World -> "缺少可核对的世界规则。可补充设定揭晓的章节。"
                        StudyTopic.Hook,
                        StudyTopic.Opening ->
                            if (report.scope == "番茄公开资料") "本次没有可核对的推演。可重新分析榜单简介，或导入第一章正文，查看原作的开篇写法。"
                            else "没有第一章的有效证据。请从目录第 1 章开始拆解，并保留开头。"
                        else -> "未找到有出处的特殊优势。可补充主角获得能力或资源的章节。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
                return@Column
            }
            val projection = report.scope == "番茄公开资料" && topic in listOf(StudyTopic.Hook, StudyTopic.Opening)
            if (projection) StudyCaption("选题推演 · 并非原作正文")
            StudyProse(if (projection) card.analysis.removePrefix("选题推演：").trim() else card.analysis)
            Column(
                Modifier.fillMaxWidth().background(c.primary.copy(.055f), NoteShape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(if (report.scope == "番茄公开资料") "公开资料依据" else "原文线索", style = MaterialTheme.typography.titleSmall)
                SelectionContainer {
                    Text(
                        if (report.scope == "番茄公开资料") card.evidence.substringAfter("·").trim() else card.evidence,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
            }
            if (card.method.isNotBlank()) {
                StudyCaption("写作借鉴")
                StudyProse(card.method.removePrefix("技法与适用边界："))
            }
        }
    }
}
