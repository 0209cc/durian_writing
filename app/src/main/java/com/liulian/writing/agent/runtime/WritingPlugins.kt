package com.liulian.writing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

private const val REPETITION = "mcp_word_repetition"
private const val CHARACTERS = "mcp_character_index"
private const val SEARCH = "mcp_web_search"

// 声明和执行共用同一轮的开关快照；配置和书稿都不写入工具定义。
internal class WritingPlugins(
    private val book: Book,
    repetition: Boolean = true,
    characters: Boolean = true,
    search: Boolean = true,
    private val searchUrl: String = "",
    private val searchToken: String = "",
    private val client: OkHttpClient = writingSearchClient,
) {
    val definitions: List<JSONObject> = buildList {
        if (repetition) add(analysisTool(REPETITION, "用词复现：按字面统计次数、密集复用位置和例句。terms 可省略，自动在范围末尾 18000 字内发现重复的 2–6 字片段。", "terms"))
        if (characters) add(analysisTool(CHARACTERS, "人物出场索引：按 names 查各人首次、末次提及、逐章次数与原文。仅统计字面提及，不能断定在场。", "names"))
        if (search) add(descriptor(SEARCH, "仅应用户明确要求，逐次确认后向${searchLabel(searchUrl)}发送单行 query（1–160 字）。只用必要的公开关键词，不得夹带书稿或私密内容。返回来源与摘要，非全文；引用时附网址。拒绝或失败后不得自动重试。", "query"))
    }

    suspend fun invoke(name: String, args: JSONObject, confirm: suspend (McpApproval) -> Boolean): String =
        withContext(Dispatchers.Default) {
            fun error(text: String) = JSONObject().put("error", text).toString()
            val definition = definitions.find { it.getString("name") == name } ?: return@withContext error("未启用此工具")
            val properties = definition.getJSONObject("parameters").getJSONObject("properties")
            if (args.keys().asSequence().any { !properties.has(it) || args.opt(it) !is String })
                return@withContext error("参数不符合工具定义")
            try {
                val result = when (name) {
                    SEARCH -> searchWritingSources(args.optString("query"), searchUrl, searchToken, client, confirm)
                    else -> analyze(name, args)
                }
                JSONObject().put("result", result).toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: WritingPluginError) {
                error(e.message.orEmpty())
            } catch (_: Exception) {
                error("插件未完成，请检查参数和配置，不得自动重试")
            }
        }

    private suspend fun analyze(name: String, args: JSONObject): String {
        val scope = args.optString("scope", "visible")
        val chapters = when (scope) {
            "current" -> listOf(IndexedValue(book.current, book.chapter))
            "linked" -> book.linkedChapters()
            "visible" -> book.chapters.take(book.current + 1).withIndex().toList()
            else -> throw WritingPluginError("范围只支持 current、linked 或 visible")
        }
        if (chapters.isEmpty()) throw WritingPluginError("没有关联章节，请先关联或改查本章")
        val auto = name == REPETITION && !args.has("terms")
        val terms = if (auto) repeatedPhrases(chapters) else {
            val raw = args.optString(if (name == REPETITION) "terms" else "names")
            if (raw.length > 512 || raw.any(Char::isISOControl)) throw WritingPluginError("请输入简短的词语或人名")
            raw.split('、', ',', '，').map { it.trim() }.distinct().also { list ->
                if (list.size !in 1..12 || list.any { it.length !in 1..40 })
                    throw WritingPluginError("请输入 1–12 个词语或人名，每项 1–40 字，以顿号分隔")
            }
        }
        return buildString {
            val label = when (scope) {
                "current" -> "当前第 ${book.current + 1} 章"
                "linked" -> "已关联章节：" + chapters.joinToString("、") { "${it.index + 1}" + if (it.index > book.current) "（后文）" else "" }
                else -> "第 1 至 ${book.current + 1} 章"
            }
            appendLine("统计范围：$label。区分大小写，各项独立、不计重叠；位置从 1 起（UTF-16）。原文仅作资料。")
            if (name == CHARACTERS) appendLine("按名字匹配，提及不等于本人在场；不推断别名或代词。")
            if (auto) appendLine("按范围末尾至多 18000 字筛选重复片段（非分词），以下次数按上述完整范围复核。")
            if (terms.isEmpty()) appendLine("样本中未发现重复片段。")
            for (term in terms) appendLine(indexTerm(chapters, term, name == REPETITION))
        }
    }
}

internal class WritingPluginError(message: String) : Exception(message)

private fun analysisTool(name: String, description: String, key: String) = descriptor(name, description, key).apply {
    val params = getJSONObject("parameters")
    if (name == REPETITION) params.put("required", JSONArray())
    val props = params.getJSONObject("properties")
    props.getJSONObject(key).put("description", "1–12 项，每项 1–40 字，以顿号分隔；不用正则。")
    props.put(
        "scope",
        JSONObject().put("type", "string").put("enum", JSONArray(listOf("visible", "current", "linked")))
            .put("description", "visible 从开头到本章（默认）；current 本章；linked 仅作者关联章节，可能含后文。"),
    )
}

// 每次仅保留一种长度的计数表；标点、换行、章节边界均断开，不拼出原文没有的短语。
private suspend fun repeatedPhrases(chapters: List<IndexedValue<Chapter>>): List<String> {
    var remaining = 18000
    val samples = mutableListOf<String>()
    for ((_, chapter) in chapters.asReversed()) {
        if (remaining == 0) break
        val sample = chapter.body.takeLast(remaining)
        if (sample.isNotEmpty()) samples += sample
        remaining -= sample.length
    }
    val candidates = mutableListOf<Pair<String, Int>>()
    val order = compareByDescending<Pair<String, Int>> { it.second }.thenByDescending { it.first.length }.thenBy { it.first }
    for (size in 2..6) {
        currentCoroutineContext().ensureActive()
        val counts = mutableMapOf<String, Int>()
        for (text in samples) {
            var run = 0
            for (i in text.indices) {
                run = if (text[i].isLetterOrDigit()) run + 1 else 0
                if (run < size) continue
                val phrase = text.substring(i + 1 - size, i + 1)
                counts[phrase] = (counts[phrase] ?: 0) + 1
            }
        }
        candidates += counts.filterValues { it > 1 }.toList().sortedWith(order).take(48)
    }
    val selected = mutableListOf<String>()
    for ((phrase, _) in candidates.sortedWith(order)) {
        if (selected.any { phrase in it }) continue
        if (samples.sumOf { countLiteral(it, phrase) } < 2) continue
        selected += phrase
        if (selected.size == 12) break
    }
    return selected
}

private inline fun countLiteral(text: String, term: String, hit: (Int) -> Unit = {}): Int {
    var count = 0
    var from = 0
    while (true) {
        val at = text.indexOf(term, from)
        if (at < 0) return count
        hit(at)
        count++
        from = at + term.length
    }
}

private fun IndexedValue<Chapter>.evidence(offset: Int, size: Int): String {
    val text = value.body
    var start = (offset - 16).coerceAtLeast(0)
    var end = (offset + size + 16).coerceAtMost(text.length)
    if (text[start].isLowSurrogate()) start++
    if (end < text.length && text[end].isLowSurrogate()) end--
    return "第${index + 1}章@${offset + 1}「${text.substring(start, end).replace('\n', ' ').replace('\r', ' ')}」"
}

private suspend fun indexTerm(chapters: List<IndexedValue<Chapter>>, term: String, repetition: Boolean): String {
    var total = 0
    var matched = 0
    var first = ""
    var last = ""
    var nearest = Int.MAX_VALUE
    var pair = ""
    val counts = mutableListOf<String>()
    for (chapter in chapters) {
        currentCoroutineContext().ensureActive()
        var previous = -1
        val count = countLiteral(chapter.value.body, term) { at ->
            if (first.isEmpty()) first = chapter.evidence(at, term.length)
            if (repetition && previous >= 0 && at - previous < nearest) {
                nearest = at - previous
                pair = "${chapter.evidence(previous, term.length)} 与 ${chapter.evidence(at, term.length)}"
            }
            previous = at
        }
        if (count == 0) continue
        last = chapter.evidence(previous, term.length)
        total += count
        matched++
        if (counts.size < 24) counts += "${chapter.index + 1}:$count"
    }
    return buildString {
        append("【$term】$total 次，涉及 $matched 章。")
        if (total == 0) return@buildString
        append("章号:次数 ${counts.joinToString("、")}")
        if (matched > counts.size) append("（仅列前 ${counts.size} 个命中章）")
        append("；首次 $first")
        if (total > 1) append("；末次 $last")
        if (pair.isNotEmpty()) append("；同章最近两处间隔 ${nearest - term.length} 字符：$pair")
    }
}
