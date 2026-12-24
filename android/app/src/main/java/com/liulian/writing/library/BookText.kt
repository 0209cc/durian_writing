package com.liulian.writing

import org.json.JSONObject

private val heading =
    Regex("^(?:第[零〇一二三四五六七八九十百千万两0-9]+[章卷节回部]|序章|楔子|尾声|番外|chapter\\s+\\d+).{0,72}$", RegexOption.IGNORE_CASE)
private const val bookRule = "=============================="
private const val chapterRule = "--------------------"

fun Book.txt() = buildString {
    appendLine(title)
    appendLine(bookRule)
    appendLine()
    for (ch in chapters) {
        appendLine(ch.title)
        appendLine(chapterRule)
        appendLine(ch.body)
        appendLine()
    }
}

fun Book.markdown() = buildString {
    appendLine("# $title")
    appendLine()
    for (ch in chapters) {
        appendLine("## ${ch.title}")
        appendLine()
        appendLine(ch.body)
        appendLine()
    }
}

fun importBook(text: String, name: String): Book {
    val raw = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    require(raw.isNotBlank()) { "文件为空" }
    if (name.endsWith(".json", true)) return parseBook(JSONObject(raw), fresh = true)
    val lines = raw.lines()
    val markdown = name.endsWith(".md", true) || name.endsWith(".markdown", true)
    val old = !markdown && lines.getOrNull(1) == bookRule
    val mainHeading = markdown && lines.first().startsWith("# ") && lines.any { it.startsWith("## ") }
    val title =
        (if (old) lines[0] else if (mainHeading) lines[0].drop(2) else name.substringBeforeLast('.')).trim().ifBlank {
            "导入作品"
        }
    val sections = mutableListOf<Chapter>()
    var label: String? = null
    var notes = ""
    val body = StringBuilder()
    fun finish() {
        val value = body.toString().trim('\n')
        if (old && label == null && value.startsWith("简介：")) notes = value.removePrefix("简介：")
        else if (label != null || value.isNotBlank()) sections += Chapter(title = label ?: "正文", body = value)
        body.clear()
    }
    var i = if (old) 2 else if (mainHeading) 1 else 0
    val mdHeading = markdown && lines.any { it.startsWith("## ") || it.startsWith("# ") }
    while (i < lines.size) {
        val s = lines[i++]
        if (
            if (old) lines.getOrNull(i) == chapterRule
            else if (mdHeading) s.startsWith("## ") || s.startsWith("# ") else heading.matches(s.trim())
        ) {
            finish()
            label = (if (mdHeading) s.trimStart('#') else s).trim().ifBlank { "未命名章节" }
            if (old) i++
        } else body.appendLine(s)
    }
    finish()
    return Book(title = title, chapters = sections.ifEmpty { listOf(Chapter(title = "第一章")) }, notes = notes)
}
