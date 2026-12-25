package com.liulian.writing

import android.text.Html
import android.util.Xml
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

/** 只在本机解析而不打开网页或解压到磁盘或加载外部资源 */
internal fun epub(input: InputStream, name: String): Book {
    val docs = mutableMapOf<String, String>()
    val pictures = mutableMapOf<String, ByteArray>()
    var imageBudget = 8 * 1024 * 1024
    var budget = 24 * 1024 * 1024
    var count = 0
    val bytes = ByteArray(8192)
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            require(++count <= 6000)
            val keep = entry.name.substringAfterLast('.').lowercase() in setOf("xml", "opf", "htm", "html", "xhtml")
            val picture =
                imageBudget > 0 && entry.name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp")
            var stream = if (keep || picture) java.io.ByteArrayOutputStream() else null
            while (true) {
                val n = zip.read(bytes)
                if (n < 0) break
                budget -= n
                require(budget >= 0)
                if (picture && (stream?.size() ?: 0) + n > minOf(imageBudget, 4 * 1024 * 1024)) stream = null
                stream?.write(bytes, 0, n)
            }
            if (stream != null && picture) {
                pictures[entry.name] = stream.toByteArray()
                imageBudget -= stream.size()
            } else if (stream != null) docs[entry.name] = stream.toString("UTF-8")
        }
    }
    fun tags(path: String, read: XmlPullParser.() -> Unit) {
        val data = docs.getValue(path)
        require(!data.contains("<!DOCTYPE", true))
        val parser = Xml.newPullParser()
        parser.setInput(data.reader())
        while (parser.next() != XmlPullParser.END_DOCUMENT) if (parser.eventType == XmlPullParser.START_TAG)
            parser.read()
    }
    var opf = ""
    tags("META-INF/container.xml") {
        if (this.name == "rootfile" && opf.isBlank()) opf = getAttributeValue(null, "full-path")
    }
    val paths = mutableMapOf<String, String>()
    val order = mutableListOf<String>()
    var title = name.substringBeforeLast('.')
    var coverId: String? = null
    tags(opf) {
        when (this.name.substringAfter(':')) {
            "title" -> title = nextText().trim().ifBlank { title }
            "meta" -> if (getAttributeValue(null, "name") == "cover") coverId = getAttributeValue(null, "content")
            "item" -> {
                if ("cover-image" in getAttributeValue(null, "properties").orEmpty().split(' '))
                    coverId = getAttributeValue(null, "id")
                val ref = getAttributeValue(null, "href") ?: return@tags
                val uri = URI(null, null, "/$opf", null).resolve(ref.replace(" ", "%20"))
                if (!uri.isAbsolute && uri.authority == null)
                    paths[getAttributeValue(null, "id")] = uri.path.removePrefix("/")
            }
            "itemref" -> if (getAttributeValue(null, "linear") != "no") order.add(getAttributeValue(null, "idref"))
        }
    }
    val heading = Regex("(?is)<h[1-3]\\b[^>]*>(.*?)</h[1-3]\\s*>")
    fun plain(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()
    var chars = 0L
    val chapters =
        order
            .distinct()
            .mapNotNull { key ->
                val html = docs[paths[key]] ?: return@mapNotNull null
                val body =
                    Regex("(?is)<body\\b[^>]*>(.*)</body\\s*>").find(html)?.groupValues?.get(1)
                        ?: return@mapNotNull null
                val label = heading.find(body)?.let { plain(it.groupValues[1]) }.orEmpty().take(160)
                val text = plain(heading.replaceFirst(body, ""))
                if (text.isBlank()) return@mapNotNull null
                chars += text.length
                require(chars <= 4_000_000)
                Chapter(title = label, body = text)
            }
            .mapIndexed { i, ch -> if (ch.title.isBlank()) ch.copy(title = "第${i+1}章") else ch }
    require(chapters.isNotEmpty())
    val cover =
        paths[coverId]?.let { pictures[it] }
            ?: pictures.entries
                .firstOrNull {
                    it.key.substringAfterLast('/').substringBeforeLast('.').equals("cover", true)
                }
                ?.value
    val encoded =
        try {
            cover?.let(::encodeStudyCover).orEmpty()
        } catch (_: Exception) {
            ""
        }
    return Book(title = title, chapters = chapters, coverImage = encoded)
}

internal fun Book.exportChapters(output: java.io.OutputStream) {
    java.util.zip.ZipOutputStream(output.buffered()).use { zip ->
        chapters.forEachIndexed { index, ch ->
            val label = ch.title.filter { it.isLetterOrDigit() || it == ' ' }.trim().take(48)
            zip.putNextEntry(java.util.zip.ZipEntry("${(index + 1).toString().padStart(4, '0')}-${label}.md"))
            zip.write("# ${ch.title}\n\n${ch.body}\n".toByteArray())
            zip.closeEntry()
        }
    }
}

internal fun Book.addReference(source: Book): Book {
    val items =
        source.chapters
            .filter { it.body.isNotBlank() }
            .map { Knowledge("《${source.title}》 · ${it.title}", it.body, sourceTitle = source.title) }
    return copy(story = story.copy(knowledge = story.knowledge + items))
}

internal const val ANALYZE_REFERENCE = "拆解知识库中的参考小说"

/** 即使和草稿没有共同词语也要从导入作品的开头到结尾分散取样 */
internal fun Book.referenceSamples(prompt: String): String {
    val sources = visibleKnowledge().filter { it.sourceTitle.isNotBlank() && it.content.isNotBlank() }
    val name =
        sources.lastOrNull { it.sourceTitle in prompt }?.sourceTitle
            ?: sources.lastOrNull()?.sourceTitle
            ?: return "没有可用的参考小说，请提示作者先在书架导入，不得推测原文。"
    val entries = sources.filter { it.sourceTitle == name }
    val samples = (0..4).map { it * entries.lastIndex / 4 }.distinct()
    return buildString {
        appendLine("《$name》共 ${entries.size} 个非空章节，仅提供以下抽样；请说明范围，不要推测未提供的情节。")
        samples.forEach { index ->
            val entry = entries[index]
            val piece = entry.content
            appendLine("【${entry.title.take(120)}】")
            appendLine(if (piece.length <= 800) piece else piece.take(400) + "\n…\n" + piece.takeLast(400))
        }
    }
}

/** 按固定长度的片段排序而非整章排序并限制候选和结果的数量 */
internal fun Book.recall(prompt: String, exclude: Set<String> = emptySet()): String {
    if (ANALYZE_REFERENCE in prompt) return referenceSamples(prompt)
    val query =
        (prompt.take(160) +
                " " +
                chapter.title.take(48) +
                " " +
                chapter.plan.take(80) +
                " " +
                chapter.body.takeLast(80))
            .lowercase()
    val tokens =
        Regex("[\\p{IsHan}]{2,}|[a-z0-9]{3,}")
            .findAll(query)
            .flatMap { match ->
                if (match.value.first() in 'a'..'z') listOf(match.value) else match.value.windowed(2)
            }
            .filterNot { it in setOf("本章", "正文", "当前", "文章", "章节", "第一", "请先") }
            .toSet()
    if (tokens.isEmpty()) return ""
    val top = mutableListOf<Pair<Int, String>>()
    fun search(label: String, body: String) {
        val titleHits = tokens.count { label.contains(it, true) } * 2
        for (start in body.indices step 480) {
            val part = body.substring(start, minOf(start + 540, body.length))
            val sample = part.lowercase()
            val hits =
                sample.asSequence().zipWithNext { a, b -> "$a$b" }.filter { it in tokens }.toSet().size +
                    tokens.count { it.length > 2 && it in sample } +
                    if (start == 0) titleHits else 0
            if (hits > 0 && (top.size < 4 || hits > top.last().first)) {
                top += hits to "【${label.take(100)}】$part"
                top.sortByDescending { it.first }
                if (top.size > 4) top.removeAt(4)
            }
        }
    }
    visibleKnowledge().forEach { search(it.title, it.content) }
    chapters.take(current).filter { it.finalized && it.id !in exclude }.forEach { search(it.title, it.body) }
    return top.joinToString("\n") { it.second }
}

@Composable
internal fun ImportPreview(vm: Notebook, incoming: Book, backup: Boolean) {
    val count = remember(incoming) { incoming.chapters.sumOf { it.body.editorCount().toLong() } }
    EditorDialog(if (backup) "从备份恢复" else "导入与拆书", vm::cancelImport) {
        var expanded by rememberSaveable(incoming.id) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(incoming.title, style = MaterialTheme.typography.titleMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                    Text("${incoming.chapters.size} 章 · $count 字", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ expanded = !expanded }) { Text(if (expanded) "收起预览" else "分章预览") }
            }
            if (expanded) {
                incoming.chapters.take(3).forEach { Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (incoming.chapters.size > 3) Secondary("还有 ${incoming.chapters.size - 3} 章")
                Text(incoming.chapters.firstOrNull()?.body.orEmpty().take(400).trim(),
                    fontFamily = LocalWritingFont.current, maxLines = 4, overflow = TextOverflow.Ellipsis)
                FormRule()
            }
        }
        InkButton(modifier = Modifier.fillMaxWidth(), enabled = !vm.busy, onClick = { vm.acceptImport(false, false) }) {
            Text(if (backup) "恢复为独立副本" else "作为新作品编辑")
        }
        if (!backup && count > 0) {
            LineButton(
                modifier = Modifier.fillMaxWidth(),
                enabled = !vm.busy,
                onClick = { vm.acceptImport(false, true) },
            ) {
                Text("我的原稿 · 定稿后续写")
            }
            LineButton(
                modifier = Modifier.fillMaxWidth(),
                enabled = !vm.busy,
                onClick = { vm.acceptImport(true, false) },
            ) {
                Text("参考小说 · 只加入知识库")
            }
            Text("参考小说会按章加入《${vm.book.title}》，不写入正文。提问时匹配的片段会发送给所选模型。", style = MaterialTheme.typography.bodySmall)
        }
    }
}
