package com.liulian.writing

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private val assignment = Regex("""^@js:\s*(?:var\s+)?url\s*=\s*(?:baseUrl\s*\+\s*)?"([^"\\]+)"\s*;""")
private val searchOptions = Regex(""",\s*(?=\{[^{])""")
private val cleanupTargets = setOf("name", "author", "chapterName", "content", "intro")

// 有些阅读书源先写固定请求，再附上网页交互。只读固定部分，仍由应用检查请求和站点
internal fun staticSearch(raw: String, origin: String): Pair<String, String> {
    if (raw.length > 8192) throw StudyError("搜索地址需要动态生成")
    val value =
        when {
            raw.startsWith("@js:") -> assignment.find(raw)?.groupValues?.get(1) ?: throw StudyError("搜索地址需要动态生成")
            raw.startsWith("<js>") && raw.endsWith(";result='';result;</js>") ->
                raw.removePrefix("<js>").removeSuffix(";result='';result;</js>")
            raw.startsWith("<js>") ->
                raw.substringAfterLast("</js>", "").trim().takeIf { it.startsWith('/') }
                    ?: throw StudyError("搜索地址需要动态生成")
            else -> raw
        }.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
    val split = searchOptions.find(value)
    val path = split?.let { value.take(it.range.first) } ?: value
    var site = origin
    val host = origin.toHttpUrlOrNull()?.host
    val endpoint = path.toHttpUrlOrNull()
    if (
        host != null &&
            host.startsWith("www.") &&
            endpoint != null &&
            endpoint.host == "m." + host.drop(4) &&
            endpoint.port == 443 &&
            endpoint.isHttps &&
            endpoint.username.isEmpty() &&
            endpoint.password.isEmpty()
    ) {
        site = "https://${endpoint.host}"
    }
    if (split == null) return site to path
    val options = value.substring(split.range.last + 1).trim()
    if (options.count { it == '{' || it == '[' } > 96) throw StudyError("搜索参数嵌套过深")
    val parsed = JSONObject(options)
    // 不继承外来请求头和浏览器选项
    for (key in listOf("headers", "header", "webView", "retry", "type", "webViewDelayTime")) parsed.remove(key)
    return site to "$path,$parsed"
}

internal fun staticField(key: String, raw: String): String {
    val value =
        when {
            raw == """@onclick@js:result.match(/\('(.*?)', '', ''\)/)[1]""" -> return readingRule(raw)
            key == "bookList" && raw.startsWith("<js>") && "path='class.res-book-item';" in raw -> "class.res-book-item"
            key == "bookUrl" && raw == "a[data-bid]@data-bid@js:'https://m.qidian.com/book/'+result+'/'" ->
                "@book-id-path"
            key == "bookUrl" && raw == "$.index##m\\.##www." -> "$.index"
            raw.startsWith("<js>") && "</js>" in raw -> raw.substringAfterLast("</js>").trim().ifBlank { raw }
            raw.endsWith("@js:result=book.origin+result;result;") -> raw.substringBefore("@js:")
            else -> raw
        }
    val rule = readingRule(value.replace(".!", "!"))
    if (key in cleanupTargets && "##" in rule && !rule.contains("@js:", true) && !rule.contains("<js", true)) {
        // 无法支持的正则清理可以省略，但必须保留可验证的正文路径
        if (runCatching { StaticReadingRule(rule) }.isFailure) return rule.substringBefore("##").trim().ifEmpty { rule }
    }
    return when (rule) {
        "//div[@id=\"list\"]/dl/dt[last()]/following-sibling::dd/a" -> "#list dl dt:last-of-type ~ dd a"
        else -> rule
    }
}
