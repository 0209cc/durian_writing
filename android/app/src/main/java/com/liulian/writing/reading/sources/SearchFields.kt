package com.liulian.writing

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val jsonPrefix = Regex("^@json:", RegexOption.IGNORE_CASE)
private val jsonKey = Regex("""[\w-]+(?:\.[\w-]+)*""")
private val shortSlot = Regex("""(?<!\{)\{(\$\.[\w.-]+)\}(?!\})""")
private val postProcess = Regex("""@js\s*:|<js>""", RegexOption.IGNORE_CASE)
private val href = Regex("""(?:^|@)href$""")
private val xpathClass = Regex("""\[contains\(@class,\s*['"]([\w-]+)['"]\)]""")
private val putLink = Regex("""(.+?)@put:\{(\w+):["']([^"']+@href)["']\}""")
private val idLink =
    Regex("""(\$\.[\w.-]+)\s*@js:\s*(?:result\s*=\s*)?['"]([^'"\\\s]+)['"]\s*\+\s*(?:result|String\(result\))\s*;?""")

// 这里只整理搜索结果，不把宽松处理套到目录和正文上。
internal class SearchFields(private val origin: String, list: String, name: String, link: String) {
    // 阅读的 JSON 规则可省去 $.，只在有明确 JSON 路径或插槽时补，不能把普通 CSS 当字段名。
    private val json = list.replaceFirst(jsonPrefix, "").startsWith('$') || "{$." in link
    // 书名里直接给链接起了别名时，只有取用的名字也相同才展开，不读写任何变量。
    private val alias =
        name.takeIf { it.length <= 512 }?.let(putLink::matchEntire)?.groupValues?.takeIf { link == "@get:{${it[2]}}" }

    fun convert(key: String, input: String): String {
        val raw =
            when (key) {
                "name" -> alias?.get(1) ?: input
                "bookUrl" -> alias?.get(3) ?: input
                else -> input
            }
        if (raw.length > 8192) return ""
        val rule =
            when (key) {
                "bookUrl" -> linkRule(raw)
                "name",
                "author",
                "coverUrl",
                "intro" -> {
                    val start = postProcess.find(raw)?.range?.first ?: raw.length
                    staticField(key, raw.take(start).trim())
                }
                else -> raw
            }
        if (rule.length > 2048) return ""
        // 只有 || 表示互为备选；不把脚本内部的 || 拆成规则，也不拆拼接、交错或清理表达式。
        val alternatives =
            if ("##" !in rule && "&&" !in rule && "%%" !in rule && !postProcess.containsMatchIn(rule))
                rule.split("||", limit = 9)
            else listOf(rule)
        if (alternatives.size > 8) return ""
        return alternatives
            .mapNotNull { part ->
                var path = part.trim().replaceFirst(jsonPrefix, "")
                if (path.isEmpty()) return@mapNotNull null
                if (key == "bookUrl") path = localLink(path) ?: return@mapNotNull null
                if (json && jsonKey.matches(path)) path = "$.$path"
                if (path == "$.[*]") path = "$[*]"
                if (key != "bookUrl" || !path.startsWith('/') || "/@" in path) path = simpleXPath(path) ?: path
                if (key == "bookUrl" && path.startsWith('/') && "{{$." !in path) return@mapNotNull null
                path =
                    path
                        .replace(":nth-child(n+1)", "")
                        .replace(":nth-child(n)", "")
                        .replace(":not(:first-child)", ":gt(0)")
                try {
                    StaticReadingRule(path, rows = key == "bookList", link = key == "bookUrl")
                    path
                } catch (_: StudyError) {
                    null
                }
            }
            .joinToString("||")
            // 去掉失效分支或展开别名后，首项可能变成 a.0@href 等简写，首次使用与重启后必须一致。
            .let(::readingRule)
    }

    var droppedLinkTransform = false
        private set

    private fun linkRule(raw: String): String {
        // 已经取到 href 就用原始链接，跳过换域名、加参数等后处理。不能把一个裸 ID 当成网址。
        val end = minOf(postProcess.find(raw)?.range?.first ?: raw.length, raw.substringBefore("##").length)
        val plain = raw.take(end).trim()
        if (plain != raw && href.containsMatchIn(plain)) {
            droppedLinkTransform = true
            return plain
        }
        // 只翻译完整匹配的“固定前缀 + 字段”写法，剩下任何运算都不认。
        val id = idLink.matchEntire(raw) ?: return raw
        return id.groupValues[2] + "{{" + id.groupValues[1] + "}}"
    }

    private fun localLink(raw: String): String? {
        val path = shortSlot.replace(raw.removePrefix("{{source.bookSourceUrl}}")) { "{{" + it.groupValues[1] + "}}" }
        if (!path.startsWith("https://", true) && !path.startsWith("http://", true)) return path
        val slash = path.indexOf('/', path.indexOf("://") + 3)
        if (slash < 0 || "{{$." !in path) return null
        val base = origin.toHttpUrlOrNull() ?: return null
        val url = ("https://" + path.substring(0, slash).substringAfter("://")).toHttpUrlOrNull() ?: return null
        if (url != base.newBuilder().encodedPath("/").query(null).fragment(null).build()) return null
        return path.substring(slash)
    }
}

private val xpathStep =
    Regex("""(//?)([a-zA-Z][a-zA-Z0-9]*|\*)(?:\[@(class\*?|id)=['"]([\w -]+)['"]]|\[([1-9]\d{0,3})])?""")
private val xpathValue = Regex("""//?(?:text\(\)|@(href|title|src|alt|content))$""")

// 只把简单的标签、属性和序号翻译成已有的 CSS 规则，不运行外部 XPath 表达式。
private fun simpleXPath(raw: String): String? {
    val original = raw.removePrefix("@XPath:").removePrefix(".")
    if (!original.startsWith('/')) return null
    val path = xpathClass.replace(original) { "[@class*='${it.groupValues[1]}']" }
    val value = xpathValue.find(path)
    val end = value?.range?.first ?: path.length
    val css = StringBuilder()
    var index = 0
    while (index < end) {
        val step = xpathStep.matchAt(path, index) ?: return null
        val (axis, tag, attr, text, number) = step.destructured
        if (index > 0) css.append(if (axis == "/") " > " else " ")
        css.append(tag)
        if (attr.isNotEmpty()) css.append("[$attr='$text']")
        if (number.isNotEmpty()) css.append(":nth-of-type($number)")
        index += step.value.length
    }
    if (value != null) css.append('@').append(value.groupValues[1].ifEmpty { "text" })
    return css.toString().takeIf { it.isNotEmpty() }
}
