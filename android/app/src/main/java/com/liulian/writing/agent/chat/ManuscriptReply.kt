package com.liulian.writing

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

internal data class ReplySection(val text: String, val title: String? = null, val complete: Boolean = true) {
    // 没有标题字段的是普通回复而空标题表示无章名的续稿
    val manuscript get() = title != null
    val plain get() = if (title.isNullOrEmpty()) text else "$title\n$text"
}

private const val startDraft = "【小说正文】"
private const val endDraft = "【正文结束】"
private val chapterLine = Regex("(?:第[零〇一二三四五六七八九十百千万两0-9０-９]+[章回节]|序章|楔子|尾声|番外|Chapter +[0-9]+)[^。！？；]{0,64}", RegexOption.IGNORE_CASE)
private val writingRequest = Regex("续写|改写|扩写|重写|仿写|润色|接着写|继续写|写一段|写一章|写.{0,10}(?:章|正文|小说|开头|开篇|场景|对白)|只[要给].{0,6}正文")
private val notDraft = Regex("不要写|不写正文|如何写|怎么写|大纲|细纲|章纲|梗概|摘要|总结|分析|点评|审稿|建议|设定|思路|提纲|规划|蓝图|教程|提示词")
private val note = Regex("(?:写作说明|创作说明|改动说明|说明|本章小结|后记|点评|分析|修改建议|字数|全文约|本章约|如果你|如需|以上是|接下来可以|需要我)(?:[：:，、 ].*|.*[。？字]|)")
private val listOrTable = Regex("(?:[-+*] |[0-9]{1,3}[.、)] |[|>]|```|~~~).*")
private val labels = setOf("正文", "小说正文", "【正文】", "正文如下", "以下是正文")
private val assistantLead = Regex("^(?:好的|当然|可以[，。]|以下是|这是[我为]|抱歉|很抱歉|对不起|我(?:可以|无法|不能|需要|建议|已经|已为)|请(?:先|提供|告诉|补充|确认|给我)|你(?:可以|需要|希望|想要)|建议|作为|由于|如果|目前|本章主要|这里是|已(?:完成|生成|写入))")
private fun String.label() = trim().trimStart('#').trim().trimEnd('：', ':').trim('*').trimEnd('：', ':').trim()

// 除章回名外，明确标为稿件时也接受单独的 Markdown 篇名（如「## 渡口」）。
private fun String.draftTitle(marked: Boolean): String? {
    val name = label()
    if (chapterLine.matches(name)) return name
    val line = trim()
    val heading = line.startsWith('#') || (line.startsWith("**") && line.endsWith("**"))
    return name.takeIf { marked && heading && it.length in 1..64 && it.none { c -> c in "。！？；" } }
}

private fun draft(lines: List<String>, complete: Boolean, marked: Boolean = true): ReplySection? {
    val first = lines.indexOfFirst { it.isNotBlank() }
    if (first < 0) return null
    val title = lines[first].draftTitle(marked).orEmpty()
    val body = lines.drop(if (title.isEmpty()) first else first + 1).joinToString("\n").trim('\n')
    return ReplySection(body, title, complete)
}

// 分段标记只用来排版不能带进稿件
internal fun manuscriptSections(source: String, request: Message? = null, streaming: Boolean = false): List<ReplySection> {
    val lines = source.lines()
    val sections = mutableListOf<ReplySection>()
    fun comment(from: Int, to: Int) {
        val text = lines.subList(from, to).joinToString("\n").trim('\n')
        if (text.isNotBlank()) sections += ReplySection(text)
    }
    var from = 0
    var inDraft = false
    var fence = false
    var marked = false
    for ((index, raw) in lines.withIndex()) {
        val line = raw.trim()
        if (line.startsWith("```") || line.startsWith("~~~")) fence = !fence
        if (fence) continue
        val marker = if ('【' in line) line.label() else line
        if (streaming && index == lines.lastIndex && marker.isNotEmpty() &&
            ((marker != startDraft && startDraft.startsWith(marker)) ||
                (inDraft && marker != endDraft && endDraft.startsWith(marker)))) {
            // 标记常横跨两个输出片段，不要临时把半个标记排进稿件或字数。
            if (inDraft) draft(lines.subList(from, index), false)?.let(sections::add) else comment(from, index)
            return sections
        }
        if (marker == startDraft) {
            if (inDraft) draft(lines.subList(from, index), false)?.let(sections::add) else comment(from, index)
            marked = true
            inDraft = true
            from = index + 1
        } else if (inDraft && marker == endDraft) {
            draft(lines.subList(from, index), true)?.let(sections::add)
            inDraft = false
            from = index + 1
        }
    }
    if (marked) {
        if (inDraft) draft(lines.drop(from), false)?.let(sections::add) else comment(from, lines.size)
        return sections
    }

    // 旧对话没有标记时结合写作请求和章名判断并排除普通问答
    val ordinary = listOf(ReplySection(source))
    val prompt = request?.text.orEmpty().take(300)
    if (notDraft.containsMatchIn(prompt) || source.contains("```") || source.contains("~~~")) return ordinary
    val first = lines.indexOfFirst { it.isNotBlank() }
    if (first < 0) return ordinary
    val writing = writingRequest.containsMatchIn(prompt) || request?.cardIds?.contains("preset-6") == true
    val label = lines.indexOfFirst { it.label() in labels }
    val chapter = lines.indexOfFirst { chapterLine.matches(it.label()) && !notDraft.containsMatchIn(it) }
    val begin = when {
        label >= 0 -> (label + 1 until lines.size).firstOrNull { lines[it].isNotBlank() } ?: return ordinary
        chapter >= 0 && (chapter == first || writing) -> chapter
        writing -> first
        else -> return ordinary
    }
    val title = lines[begin].draftTitle(marked = label >= 0) != null
    var end = begin + if (title) 1 else 0
    while (end < lines.size) {
        val line = lines[end].trim()
        if (line.startsWith('#') || line == "---" || line == endDraft || note.matches(line.label())) break
        if (listOrTable.matches(line) || chapterLine.matches(line.label())) return ordinary
        end++
    }
    val body = draft(lines.subList(begin, end), complete = !streaming, marked = label >= 0) ?: return ordinary
    val opening = body.text.trimStart().substringBefore('\n')
    if (assistantLead.containsMatchIn(opening) || opening.endsWith('：') || notDraft.containsMatchIn(body.title.orEmpty())) return ordinary
    if (label < 0 && !(streaming && title) && body.text.none { it in "。！？…“”「」" }) return ordinary
    comment(0, if (label >= 0) label else begin)
    sections += body
    comment(end, lines.size)
    return sections
}

@Composable
internal fun ManuscriptReply(section: ReplySection, append: ((String) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val family = LocalWritingFont.current
    val title = section.title.orEmpty()
    val display = remember(section.text) {
        section.text.lineSequence().filter { it.isNotBlank() }.joinToString("\n") { it.trim() }.indentedText().text
    }
    val count = remember(section.text) { section.text.editorCount() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
        SelectionContainer {
            Column(
                Modifier.fillMaxWidth().border(.75.dp, colors.outline.copy(alpha = .65f), NoteShape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (title.isNotBlank()) Text(
                    title,
                    Modifier.fillMaxWidth().semantics { heading() },
                    textAlign = TextAlign.Center,
                    style = type.titleMedium,
                    fontFamily = family,
                    fontWeight = FontWeight.SemiBold,
                )
                if (section.text.isNotBlank()) Text(
                    display,
                    Modifier.fillMaxWidth(),
                    style = type.bodyLarge.copy(fontSize = 15.sp, lineHeight = 26.sp, fontFamily = family),
                    color = colors.onSurface,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "正文 $count 字",
                Modifier.weight(1f),
                style = type.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (section.complete && append != null && section.text.isNotBlank()) {
                InkButton({ append(section.text) }) {
                    Icon(InkIcon.SquarePen, null, Modifier.size(17.dp))
                    Text("追加正文", Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
