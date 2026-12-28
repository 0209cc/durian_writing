package com.liulian.writing

import org.json.JSONArray
import org.json.JSONObject

// 快照只存正文以免把整章的修改历史反复套进去
data class Manuscript(val label: String, val body: String, val time: Long = System.currentTimeMillis(), val marks: List<TextMark> = emptyList())

data class MarginNote(val quote: String, val request: String, val resolved: Boolean = false)

data class Revision(val versions: List<Manuscript> = emptyList(), val notes: List<MarginNote> = emptyList())

fun Revision.json(): JSONObject =
    JSONObject()
        .put(
            "versions",
            JSONArray().also { rows ->
                versions.forEach {
                    rows.put(JSONObject().put("label", it.label).put("body", it.body).put("time", it.time).apply { putMarks(it.marks) })
                }
            },
        )
        .put(
            "notes",
            JSONArray().also { rows ->
                notes.forEach {
                    rows.put(
                        JSONObject().put("quote", it.quote).put("request", it.request).put("resolved", it.resolved)
                    )
                }
            },
        )

fun parseRevision(o: JSONObject?): Revision {
    fun rows(name: String): List<JSONObject> {
        val array = o?.optJSONArray(name) ?: return emptyList()
        return List(array.length()) { array.getJSONObject(it) }
    }
    return Revision(
        rows("versions").map { Manuscript(it.getString("label"), it.getString("body"), it.optLong("time"), it.readMarks(it.getString("body"))) },
        rows("notes").map { MarginNote(it.getString("quote"), it.getString("request"), it.optBoolean("resolved")) },
    )
}

fun Chapter.snapshot(label: String): Chapter =
    copy(
        revision =
            revision.copy(versions = listOf(Manuscript(label.trim().ifBlank { "手动保存" }, body, marks = marks)) + revision.versions)
    )

internal fun Chapter.replaceDraft(text: String, backup: String): Chapter =
    if (finalized || body == text) this else snapshot(backup).copy(body = text, marks = marks.afterEdit(body, text))

fun Chapter.annotationPrompt(): String =
    revision.notes
        .filterNot { it.resolved }
        .asReversed()
        .mapIndexed { index, note ->
            val source =
                when {
                    note.quote.isBlank() -> "整章"
                    !body.contains(note.quote) -> "原文已变，请跳过此处：${note.quote}"
                    else -> "摘录：${note.quote}"
                }
            "${index + 1}. $source\n修改要求：${note.request}"
        }
        .joinToString("\n\n")

internal const val SELECTIVE_EDIT = "请仅按以下勾选的审稿意见修稿"

internal fun reviewItems(report: String): List<String> {
    val lines = report.lineSequence().map { it.trim().trim('*').trim() }.filter { it.isNotBlank() }.toList()
    val marked = lines.filter { line -> listOf("【严重】", "【建议】", "【待核实】").any { it in line } }
    return marked.ifEmpty { lines }.distinct().take(40)
}

internal fun revisionRequest(items: List<String>, guidance: String): String = buildString {
    appendLine("$SELECTIVE_EDIT。先读取本章完整正文，保留未涉及的内容与段落顺序，只输出修改后的完整正文。")
    items.forEachIndexed { i, item -> appendLine("${i + 1}. $item") }
    if (guidance.isNotBlank()) appendLine("作者补充：${guidance.trim()}")
}

internal data class Passage(val number: Int, val text: String, val gap: String) {
    val key = text.trim()
}

internal data class Comparison(val original: Passage?, val suggestion: Passage?) {
    val changed
        get() = original?.key != suggestion?.key
}

// 保留原稿的分段和缩进以及末尾换行
// 比对只忽略段落两端的空白而不把空行当成删改建议
private fun passages(text: String): List<Passage> = buildList {
    var end = 0
    for (match in Regex("[^\\r\\n]+").findAll(text)) {
        if (match.value.isBlank()) continue
        add(Passage(size + 1, match.value, text.substring(end, match.range.first)))
        end = match.range.last + 1
    }
}

private fun anchors(a: List<Passage>, b: List<Passage>): List<Pair<Int, Int>> = buildList {
    if (a.isEmpty() || b.isEmpty()) return@buildList
    // 限制对照表的大小以免导入长篇小说时占用过多内存
    if (a.size.toLong() * b.size > 1_000_000 || maxOf(a.size, b.size) > 5000) {
        val positions = mutableMapOf<String, ArrayDeque<Int>>()
        b.forEachIndexed { j, p -> positions.getOrPut(p.key) { ArrayDeque() }.addLast(j) }
        var next = 0
        a.forEachIndexed { i, p ->
            val queue = positions[p.key] ?: return@forEachIndexed
            while (queue.isNotEmpty() && queue.first() < next) queue.removeFirst()
            if (queue.isNotEmpty()) {
                val j = queue.removeFirst()
                add(i to j)
                next = j + 1
            }
        }
        return@buildList
    }
    // 先找出顺序不变的相同段落以免插入新段后整篇错位
    val lengths = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        lengths[i][j] =
            if (a[i].key == b[j].key) lengths[i + 1][j + 1] + 1 else maxOf(lengths[i + 1][j], lengths[i][j + 1])
    }
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) {
        if (a[i].key == b[j].key) add(i++ to j++) else if (lengths[i + 1][j] >= lengths[i][j + 1]) i++ else j++
    }
}

internal class ParagraphReview(private val body: String, answer: String) {
    private val old = passages(body)
    private val proposed = passages(answer)
    val rows: List<Comparison> = buildList {
        var x = 0
        var y = 0
        for ((i, j) in anchors(old, proposed) + (old.size to proposed.size)) {
            // 模型只答了部分内容时前后段数可能对不上
            // 对应关系不清楚时不能拿新增内容覆盖无关的原段落
            if (i - x == j - y) while (x < i) add(Comparison(old[x++], proposed[y++]))
            while (x < i) add(Comparison(old[x++], null))
            while (y < j) add(Comparison(null, proposed[y++]))
            if (i < old.size) add(Comparison(old[x++], proposed[y++]))
        }
    }
    val changes = rows.indices.filter { rows[it].changed }

    fun preview(accepted: Set<Int>): String {
        if (changes.none { it in accepted }) return body
        val separator = old.getOrNull(1)?.gap ?: proposed.getOrNull(1)?.gap ?: "\n\n"
        return buildString {
            for ((i, row) in rows.withIndex()) {
                val take = i in accepted && row.changed
                val part = (if (take) row.suggestion else row.original) ?: continue
                if (isEmpty()) append(old.firstOrNull()?.gap.orEmpty())
                else append((row.original?.gap ?: part.gap).ifEmpty { separator })
                if (take && part.text.first().isWhitespace().not()) {
                    append(row.original?.text?.takeWhile { it.isWhitespace() }.orEmpty())
                }
                append(part.text)
            }
            if (isNotEmpty() && old.isNotEmpty()) append(body.substring(old.sumOf { it.gap.length + it.text.length }))
        }
    }
}
