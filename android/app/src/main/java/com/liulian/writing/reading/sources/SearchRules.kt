package com.liulian.writing

import java.net.URLEncoder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private val pageChoice = Regex("""<([^<>]*,[^<>]*)>""")
private val optionStart = Regex(""",\s*(?=\{[^{])""")
private val fieldName = Regex("[a-zA-Z0-9_.-]{1,64}")
private val unsafeField =
    Regex(
        "(?i)(?:cookie|set-cookie|authorization|proxy-authorization|token|access_token|api[-_]?key|password|headers?)"
    )
private val script = Regex("""(?i)@js\s*:|<\s*/?js\b|javascript\s*:""")
// 有些接口从第 0 页开始，或者按每页条数传起点。只算固定的整数偏移，不解析表达式。
private val pageOffset = Regex("""\{\{(?:page([+-])1|\(page-1\)\*([1-9]\d{0,3}))\}\}""")
internal val StudySource.hasSearchPage
    get() = "{{page}}" in search || pageChoice.containsMatchIn(search) || pageOffset.containsMatchIn(search)

private fun invalidSearch(): Nothing = throw StudyError("仅支持静态 GET、表单或 JSON POST 搜索")

// 旧版书源用分隔符区分表单和编码而不是把选项写在末尾的数据块里
internal fun legacySearchUrl(raw: String): String {
    if (raw.length > 2048 || script.containsMatchIn(raw)) invalidSearch()
    val parts = raw.split('|')
    if (parts.size > 2) invalidSearch()
    val options = JSONObject()
    parts.getOrNull(1)?.let { suffix ->
        if (!suffix.startsWith("charset=", ignoreCase = true)) invalidSearch()
        options.put("charset", suffix.substringAfter('=').trim())
    }
    val fields = parts[0].split('@')
    if (fields.size > 2 || fields[0].isBlank()) invalidSearch()
    fun translate(value: String): String {
        if ("searchPage+" in value || "searchPage-" in value) invalidSearch()
        return value
            .replace(Regex("""(?<!\{)\{([^{}]*,[^{}]*)\}(?!\})"""), "<$1>")
            .replace("searchKey", "{{key}}")
            .replace("searchPage", "{{page}}")
    }
    if (fields.size == 2) options.put("method", "POST").put("body", translate(fields[1]))
    return translate(fields.first()) + if (options.length() == 0) "" else ",$options"
}

private fun checkField(name: String) {
    if (!fieldName.matches(name) || unsafeField.matches(name)) invalidSearch()
}

// 在系统递归解析外来规则之前先限制嵌套深度
private fun searchJson(raw: String): Any {
    if (raw.count { it == '{' || it == '[' } > 96) invalidSearch()
    try {
        val parser = JSONTokener(raw)
        val result = parser.nextValue()
        if (parser.nextClean() != '\u0000') invalidSearch()
        return result
    } catch (_: Exception) {
        invalidSearch()
    }
}

private fun checkTemplate(raw: String) {
    if (script.containsMatchIn(raw) || "{{" in raw.replace("{{key}}", "").replace("{{page}}", "")) invalidSearch()
}

/** 只替换字段里的文字以免搜索词改变数据结构或添加选项 */
private fun jsonSearchBody(root: Any, term: String): String {
    var keyed = false
    fun fill(value: Any): Any =
        when (value) {
            is JSONObject ->
                JSONObject().also { out ->
                    value.keys().forEach { name ->
                        checkField(name)
                        out.put(name, fill(value.get(name)))
                    }
                }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until value.length()) out.put(fill(value.get(i))) }
            is String -> {
                checkTemplate(value)
                if ("{{key}}" in value) keyed = true
                value.replace("{{key}}", term)
            }
            else -> value
        }
    val result = fill(root)
    if (!keyed) invalidSearch()
    return result.toString()
}

internal fun StudySource.request(term: String, page: Int = 1): Request {
    val query = term.trim()
    if (query.length !in 1..80) throw StudyError("请输入书名或作者")
    if (page < 1 || search.length > 2048) invalidSearch()
    val paged = pageOffset.replace(search) { match ->
        when (match.groupValues[1]) {
            "+" -> page + 1L
            "-" -> page - 1L
            else -> (page - 1L) * match.groupValues[2].toInt()
        }.toString()
    }
    checkTemplate(paged)
    // 先按首页或后续页选定对应写法再解析末尾的选项
    val rule =
        pageChoice
            .replace(paged) { match ->
                val choices = match.groupValues[1].split(',')
                choices[minOf(page, choices.size) - 1].trim()
            }
            .replace("{{page}}", page.toString())
    val split = optionStart.find(rule)
    val path = split?.let { rule.take(it.range.first).trim() } ?: rule.trim()
    if (path.any { it.isISOControl() } || '<' in path || '>' in path) invalidSearch()
    val options =
        if (split == null) JSONObject()
        else searchJson(rule.substring(split.range.last + 1)) as? JSONObject ?: invalidSearch()
    if (options.keys().asSequence().any { it !in setOf("method", "charset", "body") }) invalidSearch()
    val method = options.optString("method", "GET").uppercase()
    val encoding = options.optString("charset", "UTF-8").uppercase()
    if (encoding !in setOf("UTF-8", "UTF8", "GBK", "GB2312", "GB18030")) throw StudyError("不支持的书源编码")
    fun fill(raw: String) = raw.replace("{{key}}", URLEncoder.encode(query, encoding).replace("+", "%20"))
    val dest = resolve(fill(path))
    dest.queryParameterNames.forEach { if (unsafeField.matches(it)) invalidSearch() }
    val request = Request.Builder().url(dest).tag(String::class.java, encoding)
    val body = options.opt("body") ?: ""
    if (method == "GET" && body == "" && "{{key}}" in path) return request.build()
    if (method != "POST") invalidSearch()
    val data =
        if (body is String && body.trimStart().let { it.startsWith('{') || it.startsWith('[') }) searchJson(body)
        else body
    if (data is JSONObject || data is JSONArray) {
        if (encoding !in setOf("UTF-8", "UTF8")) invalidSearch()
        return request
            .post(jsonSearchBody(data, query).toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }
    if (data !is String || "{{key}}" !in data || data.any { it.isISOControl() }) invalidSearch()
    checkTemplate(data)
    data.split('&').filter { it.isNotEmpty() }.forEach { checkField(it.substringBefore('=')) }
    return request
        .post(
            fill(data)
                .toByteArray(charset(encoding))
                .toRequestBody("application/x-www-form-urlencoded; charset=$encoding".toMediaType())
        )
        .build()
}

internal fun coverLink(base: String, path: String): String {
    if (path.isBlank() || path.length > 2048) return ""
    val url = base.toHttpUrlOrNull()?.resolve(path.trim()) ?: return ""
    return studyCoverAddress(url.toString())?.toString().orEmpty()
}

// 部分旧书源把作品路径直接写在点击事件里而不是放在链接中
// 只提取已知格式的路径而不执行点击脚本或外部正则表达式
private const val literalClickRule = """@onclick@js:result.match(/\('(.*?)', '', ''\)/)[1]"""
internal const val clickPath = "@first-link-argument"
internal val clickLiteral = Regex("""[\w.]+\(\s*'([^'\\\s]{1,2048})'\s*,\s*''\s*,\s*''\s*\);?""")

internal fun readingRule(raw: String): String {
    // 标签简写只允许提取写明的跳转地址而不能执行脚本或外部正则表达式
    val rule = raw.trim().removePrefix("@css:").replaceFirst(Regex("^(a|img|span|p|td)\\.(-?\\d{1,4})@"), "tag.$1.$2@")
    if (rule.startsWith("tag.a.") && "@text##" in rule && ".*" in rule) return rule.substringBefore("##")
    return when (rule) {
        literalClickRule -> clickPath
        ".v-author@text##\\s" -> ".v-author@text"
        "#author@tbody@tr!0" -> "#author tbody tr:gt(0)"
        ".odd.0@text" -> "class.odd.0@text"
        ".odd.1@text" -> "class.odd.1@text"
        // 保留原链接而不允许规则把域名换成其他网站
        "tag.a.0@href##.com/##.la/" -> "tag.a.0@href"
        ".newrap a.0@href" -> ".newrap a@href"
        "#ccontent@textNodes" -> "#ccontent@text"
        "#pages .gr:not([href='#'])@href" -> "#pages .gr[href]@href"
        "//div[@class='prenext']/span/a[text()='下一页']/@href" -> "class.prenext.0@text.下一页.0@href"
        "//div[@id=\"lbks\"]/dl/dt[last()]/following-sibling::dd/a" -> "#lbks dl dt:last-of-type ~ dd a"
        "//meta[@property='og:image']/@content" -> "meta[property=og:image]@content"
        "//meta[@name='og:image']/@content" -> "meta[name=og:image]@content"
        "//meta[@property='og:description']/@content" -> "meta[property=og:description]@content"
        "//meta[@name='og:description']/@content" -> "meta[name=og:description]@content"
        else -> rule
    }
}
