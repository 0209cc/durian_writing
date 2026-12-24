package com.liulian.writing

import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** 只识别约定好的写法而不把下载来的表达式交给正则或路径查询及脚本引擎执行 */
private fun invalidRule(): Nothing = throw StudyError("仅支持静态阅读、CSS 或 JSON 路径和字面清理")

internal fun legacyReadingField(raw: String): String {
    if (raw.startsWith('/') || raw.startsWith("@css:", true) || raw.contains("@js:", true)) return raw
    val cleanup =
        if ("##" in raw) raw.indexOf("##")
        else raw.indexOf('#', startIndex = if (raw.startsWith('-') || raw.startsWith('+')) 2 else 1)
    val head = if (cleanup < 0) raw else raw.take(cleanup)
    val suffix = if (cleanup < 0) "" else raw.drop(cleanup).let { if ("##" in it) it else it.replace("#", "##") }
    return head.replace("||", "|").replace("|", "||").replace("&&", "&").replace("&", "&&") + suffix
}

private class JsonSteps(rule: String) {
    private val steps = buildList {
        var start = 1
        while (start < rule.length) {
            val match = token.matchAt(rule, start) ?: invalidRule()
            add(match.value)
            if (size > 16) invalidRule()
            start += match.value.length
        }
    }

    fun select(root: Any, rows: Boolean): List<Any> {
        var current = listOf(root)
        for (key in steps) {
            val next = mutableListOf<Any>()
            for (node in current) {
                when {
                    key == "[*]" || key == ".*" || key == "[:]" ->
                        when (node) {
                            is JSONArray -> for (i in 0 until node.length()) node.opt(i)?.let { next.add(it) }
                            is JSONObject -> node.keys().forEach { node.opt(it)?.let { value -> next.add(value) } }
                        }
                    key.startsWith('.') -> (node as? JSONObject)?.opt(key.drop(1))?.let { next.add(it) }
                    key[1] == '\'' || key[1] == '"' ->
                        (node as? JSONObject)?.opt(key.substring(2, key.length - 2))?.let { next.add(it) }
                    node is JSONArray -> {
                        val subscript = key.substring(1, key.lastIndex)
                        fun index(k: Int) = if (k < 0) node.length() + k else k
                        if (':' in subscript) {
                            val from = index(subscript.substringBefore(':').toIntOrNull() ?: 0).coerceAtLeast(0)
                            val until =
                                index(subscript.substringAfter(':').toIntOrNull() ?: node.length())
                                    .coerceAtMost(node.length())
                            for (i in from until until) node.opt(i)?.let { next.add(it) }
                        } else node.opt(index(subscript.toInt()))?.let { next.add(it) }
                    }
                }
            }
            current = next
        }
        if (!rows || current.none { it is JSONArray }) return current
        return current.flatMap { value ->
            if (value is JSONArray) List(value.length()) { value.get(it) } else listOf(value)
        }
    }

    companion object {
        private val token =
            Regex(
                """\.(?:[\p{L}\p{N}_-]+|\*)|\[(?:\*|-?\d{1,6}|(?:-?\d{1,6})?:(?:-?\d{1,6})?|'[\p{L}\p{N}_.-]+'|"[\p{L}\p{N}_.-]+")\]"""
            )
    }
}

internal class StaticReadingRule(raw: String, private val rows: Boolean = false, link: Boolean = false) {
    val reversed = rows && raw.startsWith('-')
    private val branches: List<Branch>
    private val operation: String?
    private val removals: List<String>
    private val replacement: String

    init {
        if (
            raw.length > 512 || raw.contains("@js:", true) || raw.contains("<js", true) || raw.any { it.isISOControl() }
        )
            invalidRule()
        val rule = if (rows) raw.removePrefix("-").removePrefix("+").trim() else raw
        val parts = rule.split("##")
        if (parts.size > 3 || rows && parts.size > 1) invalidRule()
        removals =
            parts
                .getOrNull(1)
                ?.split('|')
                ?.map { word ->
                    word.replace("\\(", "(").replace("\\)", ")").also { if (!literal.matches(it)) invalidRule() }
                }
                .orEmpty()
        replacement = parts.getOrNull(2).orEmpty()
        if (
            replacement.isNotEmpty() &&
                (!literal.matches(replacement) || link || removals.any { it.length < replacement.length })
        )
            invalidRule()
        val expression = parts.first()
        val operators = listOf("||", "&&", "%%").filter { it in expression }
        if (operators.size > 1) invalidRule()
        operation = operators.firstOrNull()
        val alternatives = operation?.let { expression.split(it) } ?: listOf(expression)
        if (alternatives.size > 8) invalidRule()
        branches =
            if (raw.isEmpty()) emptyList()
            else
                alternatives.map { text ->
                    val path = text.trim().replaceFirst(prefix, "").trim()
                    if (path.isEmpty()) invalidRule()
                    when {
                        path == clickPath && link -> Branch(click = true)
                        path == "@book-id-path" && link -> Branch(bookId = true)
                        path.startsWith('$') -> Branch(json = JsonSteps(path))
                        path.startsWith('/') && !path.startsWith("//") && link && template.matches(path) -> {
                            val fields = slot.findAll(path).associate { it.value to JsonSteps(it.groupValues[1]) }
                            Branch(url = path, fields = fields)
                        }
                        else -> Branch(html = ReadingPath.parse(path, rows))
                    }
                }
    }

    private class Branch(
        val html: ReadingPath? = null,
        val json: JsonSteps? = null,
        val click: Boolean = false,
        val bookId: Boolean = false,
        val url: String = "",
        val fields: Map<String, JsonSteps> = emptyMap(),
    ) {
        fun values(root: Any): List<String> {
            if (bookId && root is Element) {
                val id = root.selectFirst("a[data-bid]")?.attr("data-bid").orEmpty()
                return if (id.length in 1..20 && id.all { it in '0'..'9' }) listOf("/book/$id/") else emptyList()
            }
            if (click && root is Element)
                return listOfNotNull(clickLiteral.matchEntire(root.attr("onclick").trim())?.groupValues?.get(1))
            if (url.isNotEmpty()) {
                val encoded = mutableMapOf<String, String>()
                for ((key, path) in fields) {
                    val value = path.select(root, false).singleOrNull()
                    if (value !is String && value !is Number || value.toString().length > 2048) return emptyList()
                    encoded[key] = URLEncoder.encode(value.toString(), "UTF-8")
                }
                return listOf(slot.replace(url) { encoded.getValue(it.value) })
            }
            if (root is Element) return html?.values(root).orEmpty()
            return json?.select(root, false).orEmpty().mapNotNull {
                if (it is String || it is Number) it.toString().trim() else null
            }
        }
    }

    private fun <T> combine(select: (Branch) -> List<T>): List<T> {
        val groups = mutableListOf<List<T>>()
        for (branch in branches) {
            val values = select(branch)
            if (values.isNotEmpty()) {
                if (operation == "||") return values
                groups.add(values)
            }
        }
        if (operation != "%%") return groups.flatten()
        return buildList {
            for (i in 0 until (groups.maxOfOrNull { it.size } ?: 0)) for (group in groups) if (i in group.indices)
                add(group[i])
        }
    }

    fun document(data: String): Any {
        val text = data.trimStart().removePrefix("\uFEFF").trimStart()
        if (branches.any { it.json != null || it.url.isNotEmpty() }) {
            if (text.startsWith('[')) return JSONArray(text)
            if (text.startsWith('{')) return JSONObject(text)
            if (branches.none { it.html != null }) throw StudyError("未匹配到 JSON 数据")
        }
        return Jsoup.parse(data)
    }

    fun entries(data: String): List<Any> {
        val doc = document(data)
        return combine { branch ->
            if (doc is Element) branch.html?.nodes(doc).orEmpty() else branch.json?.select(doc, true).orEmpty()
        }
    }

    fun values(root: Any): List<String> = combine { branch ->
        branch.values(root).mapNotNull { raw ->
            removals.fold(raw) { value, remove -> value.replace(remove, replacement) }.trim().ifEmpty { null }
        }
    }

    fun first(root: Any): String = values(root).firstOrNull().orEmpty()

    fun text(root: Any): String = values(root).joinToString("\n")

    companion object {
        private val prefix = Regex("""^@(?:css|json):""", RegexOption.IGNORE_CASE)
        private val literal = Regex("""[\p{L}\p{N}_：:《》()（）【】、，。 -]{1,48}""")
        private val slot = Regex("""\{\{(\$(?:\.[\w-]+|\[-?\d{1,5}\])+)\}\}""")
        private val template = Regex("""/(?:[a-zA-Z0-9/_?&=.-]|${slot.pattern})+""")
    }
}
