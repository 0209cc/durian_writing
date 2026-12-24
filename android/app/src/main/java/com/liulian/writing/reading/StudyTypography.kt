package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val proseBreak = Regex("(?<=[。！？；])(?=(?:\\s*[-•] |\\s*\\d{1,2}[、.] |\\s*\\*\\*|【))")
private val emphasis = Regex("\\*\\*([^*\\n]{1,120})\\*\\*")
private val labelStart = Regex("^(?:[-•] |[0-9一二三四五六七八九十]{1,3}[.、]\\s*)?[^，,。！：；？\\n]{1,16}：")

// 排版只影响显示而不改变导出文字和引用原文或模型收到的内容
internal fun studyParagraphs(text: String): List<String> = buildList {
    for (line in text.lineSequence()) for (part in line.trim().split(proseBreak)) {
        val p = part.trim()
        var start = 0
        for (i in p.indices) {
            if (i - start >= 68 && p[i] in "。！？" && p.getOrNull(i + 1) !in listOf('”', '」', '』', '…', '！', '？')) {
                add(p.substring(start, i + 1).trim())
                start = i + 1
            }
        }
        if (start < p.length) add(p.substring(start).trim())
    }
}
    .filter(String::isNotBlank)

@Composable
internal fun StudyProse(text: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val family = LocalWritingFont.current
    val paragraphs = remember(text) { studyParagraphs(text) }
    SelectionContainer {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            paragraphs.forEach { raw ->
                val heading = (raw.startsWith('【') && raw.endsWith('】') && raw.length <= 16) || raw.startsWith("## ")
                val marked =
                    remember(raw, c, family) {
                        buildAnnotatedString {
                            val bold =
                                SpanStyle(fontWeight = FontWeight.SemiBold, color = c.onSurface, fontFamily = family)
                            val content = raw.removePrefix("## ")
                            var pos = 0
                            for (hit in emphasis.findAll(content)) {
                                append(content.substring(pos, hit.range.first))
                                withStyle(bold) { append(hit.groupValues[1]) }
                                pos = hit.range.last + 1
                            }
                            append(content.substring(pos))
                            labelStart.find(toString())?.let { addStyle(bold, 0, it.value.length) }
                        }
                    }
                Text(
                    marked,
                    if (heading) Modifier.padding(top = 6.dp).semantics { heading() } else Modifier,
                    style =
                        if (heading) MaterialTheme.typography.titleMedium
                        else MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 26.sp),
                    color = if (heading) c.tertiary else c.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun StudyCaption(title: String) {
    Row(
        Modifier.fillMaxWidth().semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Spacer(Modifier.size(3.dp, 15.dp).background(MaterialTheme.colorScheme.tertiary))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        FormRule(Modifier.weight(1f))
    }
}

@Composable
internal fun BookIntroduction(text: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        StudyCaption("作品简介")
        if (open) StudyProse(text)
        else
            Text(
                text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 24.sp),
                onTextLayout = { clipped = it.hasVisualOverflow },
            )
        if (open || clipped)
            TextButton({ open = !open }, Modifier.align(Alignment.End)) { Text(if (open) "收起简介" else "展开简介") }
    }
}

@Composable
internal fun RankIntroduction(book: Book) {
    val lines = remember(book.chapter.body) { book.chapter.body.lines() }
    val toc = lines.indexOfFirst { it.startsWith("公开章名（") }
    if (lines.size < 4 || !lines[2].startsWith("https://fanqienovel.com/page/")) {
        StudyProse(book.chapter.body)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
        Text(lines[1], style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            lines[3].split(" · ").filter(String::isNotBlank).forEach { field ->
                Text(
                    field,
                    Modifier.background(LocalMist.current.pill, MaterialTheme.shapes.small)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val synopsis = lines.subList(4, if (toc >= 4) toc else lines.size).joinToString("\n").removePrefix("简介：").trim()
        if (synopsis.isNotBlank()) BookIntroduction(synopsis)
        if (toc >= 4) {
            StudyCaption(lines[toc].removeSuffix("："))
            lines.drop(toc + 1).filter(String::isNotBlank).forEachIndexed { i, name ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                    Text(
                        (i + 1).toString().padStart(2, '0'),
                        Modifier.width(28.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        StudyCaption("资料来源")
        SelectionContainer {
            Text(
                lines[2],
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
