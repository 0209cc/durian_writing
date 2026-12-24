package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class StudyError(message: String) : Exception(message)

private const val LIMIT = 4_000_000

private val studyHeading =
    Regex(
        "^(?:第[零〇一二三四五六七八九十百千万萬两兩0-9０-９]+[章节節回卷部篇]|楔子|序章|尾声|尾聲|番外|chapter\\s+[0-9ivxlcdm]+)(?:[\\s　:：.、—-].*)?$",
        RegexOption.IGNORE_CASE,
    )

internal fun studyTextBook(title: String, text: String, local: Boolean = true): Book {
    if (local && text.length > LIMIT) throw StudyError("仅支持 400 万字符以内的纯文本")
    if ('\u0000' in text) throw StudyError("仅支持纯文本")
    val chapters = mutableListOf<Chapter>()
    val body = StringBuilder()
    var heading = ""
    fun finish() {
        if (heading.isNotEmpty() || body.isNotBlank()) {
            if (local && chapters.size >= 5000) throw StudyError("目录超过 5000 项，请分卷导入")
            chapters += Chapter(title = heading.ifBlank { "正文" }, body = body.toString().trim('\n'))
        }
        body.clear()
    }
    for (line in text.removePrefix("\uFEFF").lineSequence()) {
        val s = line.trim()
        val label =
            when {
                s.length !in 1..150 -> null
                s.startsWith("## ") || s.startsWith("# ") -> s.trimStart('#').trim().ifBlank { null }
                studyHeading.matches(s) -> s
                else -> null
            }
        if (label != null && label != heading) {
            finish()
            heading = label
        } else if (!(body.isEmpty() && heading.isNotEmpty() && s.length >= 10 && s.all { it == '-' }))
            body.appendLine(line)
    }
    finish()
    if (chapters.none { it.body.isNotBlank() }) throw StudyError("未找到可分析的正文")
    return Book(title = title.take(180).ifBlank { "本地作品" }, chapters = chapters)
}

private fun InputStream.studyText(): String =
    java.io.InputStreamReader(this, Charsets.UTF_8.newDecoder()).buffered().use { reader ->
        reader.readLimited(LIMIT) { throw StudyError("文本超过 400 万字符，请分卷导入") }
    }

internal suspend fun ContentResolver.studyLocalBook(uri: Uri): Book =
    withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val name = documentName(uri) ?: "本地作品.txt"
        checkNotNull(openInputStream(uri)).use { stream ->
            if (name.endsWith(".epub", true)) epub(stream, name)
            else {
                val text = stream.studyText()
                if (
                    text.take(500).lineSequence().elementAtOrNull(1) == "==============================" &&
                        text.count { it == '\n' } < 100_000
                )
                    importBook(text, "本地作品.txt")
                else studyTextBook(name.substringBeforeLast('.'), text)
            }
        }
    }
