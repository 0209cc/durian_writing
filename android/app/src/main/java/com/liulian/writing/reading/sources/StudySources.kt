package com.liulian.writing

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

// 只支持部分书源规则并把它们当成数据而不当成脚本执行
internal data class StudySource(
    val label: String = "",
    val url: String = "",
    val search: String = "",
    val list: String = "",
    val name: String = "",
    val author: String = "",
    val link: String = "",
    val toc: String = "",
    val chapterName: String = "",
    val chapterLink: String = "",
    val content: String = "",
    val enabled: Boolean = true,
    val tocUrl: String = "",
    val nextTocUrl: String = "",
    val nextContentUrl: String = "",
    val cover: String = "",
    val detailCover: String = "",
    val searchOnly: Boolean = false,
    val intro: String = "",
    val detailIntro: String = "",
) {
    fun json() =
        JSONObject()
            .put("bookSourceName", label)
            .put("bookSourceUrl", url)
            .put("searchUrl", search)
            .put("enabled", enabled)
            .put(
                "ruleSearch",
                JSONObject()
                    .put("bookList", list)
                    .put("name", name)
                    .put("author", author)
                    .put("bookUrl", link)
                    .put("coverUrl", cover)
                    .put("intro", intro),
            )
            .put("searchOnly", searchOnly)
            .put(
                "ruleBookInfo",
                JSONObject().put("tocUrl", tocUrl).put("coverUrl", detailCover).put("intro", detailIntro),
            )
            .put(
                "ruleToc",
                JSONObject()
                    .put("chapterList", toc)
                    .put("chapterName", chapterName)
                    .put("chapterUrl", chapterLink)
                    .put("nextTocUrl", nextTocUrl),
            )
            .put("ruleContent", JSONObject().put("content", content).put("nextContentUrl", nextContentUrl))

    fun resolve(path: String, relativeTo: String = url): HttpUrl {
        val origin = url.toHttpUrlOrNull() ?: throw StudyError("请填写 HTTPS 站点地址")
        val dest = relativeTo.toHttpUrlOrNull()?.resolve(path.trim()) ?: throw StudyError("链接格式不正确")
        if (
            !origin.isHttps ||
                origin.host != dest.host ||
                origin.port != dest.port ||
                !dest.isHttps ||
                listOf(origin, dest).any {
                    it.username.isNotEmpty() || it.password.isNotEmpty() || it.fragment != null
                } ||
                !isPublicStudyHost(dest.host) ||
                path.isBlank() ||
                path.length > 4096
        )
            throw StudyError("仅支持同站 HTTPS 链接")
        return dest
    }

    fun searchUrl(term: String): HttpUrl = request(term).url

    fun checked(): StudySource {
        if (label.isBlank() || label.length > 48) throw StudyError("请填写书源名称，最多 48 字")
        if (list.isBlank() || name.isBlank() || link.isBlank()) throw StudyError("请补全搜索列表、书名和链接")
        if (
            listOf(toc, chapterName, chapterLink).count { it.isNotBlank() } !in listOf(0, 3) ||
                (toc.isBlank() && listOf(tocUrl, nextTocUrl, nextContentUrl).any(String::isNotBlank))
        )
            throw StudyError("请补全目录的三项规则")
        if (url.length > 2048 || search.length > 2048) throw StudyError("地址过长")
        searchUrl("书")
        listOf(list, toc).forEach { StaticReadingRule(it, rows = true) }
        listOf(link, chapterLink, tocUrl, nextTocUrl, nextContentUrl).forEach { StaticReadingRule(it, link = true) }
        listOf(name, author, chapterName, content, cover, detailCover, intro, detailIntro).forEach {
            StaticReadingRule(it)
        }
        return this
    }
}

internal data class StudyHit(
    val source: StudySource,
    val url: String,
    val title: String,
    val detail: String,
    val coverUrl: String = "",
    val directory: String = "",
    val intro: String = "",
)

internal fun parseStudySource(o: JSONObject, saved: Boolean = o.has("searchOnly")): StudySource {
    try {
        fun JSONObject.str(key: String) = (opt(key) as? String).orEmpty().trim()
        fun group(key: String) =
            o.optJSONObject(key) ?: o.str(key).let {
                if (!it.startsWith('{')) JSONObject()
                else {
                    if (it.count { c -> c == '{' || c == '[' } > 512) throw StudyError("书源规则嵌套过深")
                    JSONObject(it)
                }
            }
        val search = group("ruleSearch")
        // 只读取指定的公开字段而不导入浏览记录或登录设置或脚本
        fun JSONObject.field(key: String, vararg legacy: String): String {
            val raw =
                str(key).ifBlank {
                    val old = legacy.firstNotNullOfOrNull { o.str(it).takeIf(String::isNotEmpty) }.orEmpty()
                    legacyReadingField(
                        if (key == "content" && old.startsWith('$') && !old.startsWith("$.") && !old.startsWith("$["))
                            old.drop(1)
                        else old
                    )
                }
            return if (saved) readingRule(raw) else staticField(key, raw)
        }
        fun optional(rule: String): String =
            try {
                StaticReadingRule(rule)
                rule
            } catch (e: StudyError) {
                if (saved) throw e else ""
            }
        fun picture(rule: String) = optional(rule.substringBefore("@js:"))
        val http = Regex("^http://", RegexOption.IGNORE_CASE)
        val address = o.str("bookSourceUrl").replaceFirst(http, "https://")
        val template =
            o.str("searchUrl")
                .ifBlank { o.str("ruleSearchUrl").takeIf { it.isNotBlank() }?.let(::legacySearchUrl).orEmpty() }
                .replaceFirst(http, "https://")
                .let { raw ->
                    if ("{{key}}" in raw) raw else raw.replace("searchKey", "{{key}}").replace("searchPage", "{{page}}")
                }
        val (origin, query) = if (saved) address to template else staticSearch(template, address.substringBefore('#'))
        if (query.contains("@js:", true) || query.contains("<js>", true)) throw StudyError("不执行书源脚本")
        // 先单独校验搜索。详情、目录或正文哪怕连 JSON 都读不出来，也不能带走能用的搜索。
        val list = search.field("bookList", "ruleSearchList")
        val link = search.field("bookUrl", "ruleSearchNoteUrl", "ruleSearchBookUrl")
        val name = search.field("name", "ruleSearchName")
        val rules = SearchFields(origin, list, name, link)
        fun field(key: String, raw: String) = if (saved) raw else rules.convert(key, raw)
        val basic =
            StudySource(
                o.str("bookSourceName"),
                origin,
                query,
                field("bookList", list),
                field("name", name),
                optional(field("author", search.field("author", "ruleSearchAuthor"))),
                field("bookUrl", link),
                enabled = o.optBoolean("enabled", o.optBoolean("enable", true)),
                cover = picture(field("coverUrl", search.field("coverUrl", "ruleSearchCoverUrl"))),
                searchOnly = true,
                intro = optional(field("intro", search.field("intro", "ruleSearchIntroduce", "ruleSearchIntro"))),
            ).checked()
        // 略过了改写链接的脚本，原链接能复制，但不能假定目录或正文还能照原样打开。
        if (o.optBoolean("searchOnly", false) || rules.droppedLinkTransform) return basic
        return try {
            val toc = group("ruleToc")
            val body = group("ruleContent")
            val info = group("ruleBookInfo")
            val chapter = toc.field("chapterName", "ruleChapterName")
            val full = basic.copy(
                searchOnly = false,
                detailCover = picture(info.field("coverUrl", "ruleCoverUrl")),
                detailIntro = optional(info.field("intro", "ruleIntroduce", "ruleBookIntroduce")),
                toc = toc.field("chapterList", "ruleChapterList"),
                chapterName = if (!saved && chapter.startsWith("$.")) chapter.substringBefore("##") else chapter,
                chapterLink = toc.field("chapterUrl", "ruleContentUrl"),
                content =
                    body.field("content", "ruleBookContent").ifBlank {
                        if (o.str("ruleContent").startsWith('{')) "" else readingRule(o.str("ruleContent"))
                    },
                tocUrl = info.field("tocUrl", "ruleChapterUrl", "ruleTocUrl"),
                nextTocUrl = toc.field("nextTocUrl", "ruleChapterUrlNext", "ruleChapterListNext"),
                nextContentUrl = body.field("nextContentUrl", "ruleContentUrlNext", "ruleBookContentNext"),
            )
            // 旧存档允许直链纯文本；外部书源没提供正文规则时不假定详情页就是正文。
            if (!saved && full.content.isBlank()) basic else full.checked()
        } catch (e: Exception) {
            if (saved) throw e
            basic
        }
    } catch (_: StackOverflowError) {
        throw StudyError("书源规则嵌套过深")
    } catch (e: StudyError) {
        throw e
    } catch (_: Exception) {
        throw StudyError("请检查书源 JSON 格式")
    }
}

internal fun StudySource.hits(data: String, base: String): List<StudyHit> {
    val results = StaticReadingRule(list, rows = true)
    val names = StaticReadingRule(name)
    val authors = StaticReadingRule(author)
    val links = StaticReadingRule(link, link = true)
    val covers = StaticReadingRule(cover)
    val introductions = StaticReadingRule(intro)
    val directory = if (tocUrl.startsWith('/')) StaticReadingRule(tocUrl, link = true) else null
    val rows = results.entries(data)
    return (if (results.reversed) rows.asReversed() else rows)
        .take(50)
        .mapNotNull { row ->
            val title = names.text(row).take(160)
            val target =
                try {
                    resolve(links.first(row), base).toString()
                } catch (_: StudyError) {
                    return@mapNotNull null
                }
            val image =
                covers.first(row).ifBlank {
                    (row as? Element)
                        ?.selectFirst("img,amp-img")
                        ?.let { it.attr("data-src").ifBlank { it.attr("src") } }
                        .orEmpty()
                }
            val index = if (row is JSONObject) directory?.first(row).orEmpty() else ""
            if (title.isBlank()) null
            else
                StudyHit(
                    this,
                    target,
                    title,
                    authors.text(row).take(90),
                    coverLink(base, image),
                    index,
                    introductions.text(row).take(2000),
                )
        }
        .distinctBy { it.url }
}

internal fun publicBookAddress(address: InetAddress): Boolean {
    if (
        address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isSiteLocalAddress ||
            address.isLinkLocalAddress ||
            address.isMulticastAddress
    )
        return false
    val b = address.address.map { it.toInt() and 255 }
    return if (b.size == 16) b[0] in 32..63 && !(b[0] == 32 && (b[1] == 2 || (b[1] == 1 && b[2] == 0)))
    else b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) && !(b[0] == 198 && b[1] in 18..19)
}

// 直接填写数字地址时可能不会经过域名解析所以发请求前也要检查
internal fun isPublicStudyHost(host: String): Boolean {
    val name = host.trimEnd('.')
    if (name == "localhost" || name.endsWith(".localhost")) return false
    if (':' !in name && !name.all { it in '0'..'9' || it == '.' }) return true
    return try {
        publicBookAddress(InetAddress.getByName(name))
    } catch (_: UnknownHostException) {
        false
    }
}

internal val readerHttp by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .proxy(java.net.Proxy.NO_PROXY)
        .dns(
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).filter(::publicBookAddress).ifEmpty { throw UnknownHostException() }
            }
        )
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
}

internal suspend fun fetchStudy(url: HttpUrl, limit: Int): String =
    readingResponse(Request.Builder().url(url).build(), limit).text

internal suspend fun searchStudyBooks(source: StudySource, term: String) = searchStudyPage(source, term, 1)

internal suspend fun searchStudyPage(source: StudySource, term: String, page: Int) =
    withContext(Dispatchers.IO) {
        val request = source.checked().request(term, page)
        val response = readingResponse(request, 2_000_000)
        source.hits(response.text, response.base.toString())
    }

internal typealias StudyFetch = suspend (HttpUrl, Int) -> String

internal data class StudyRow(val title: String, val url: String)

internal class StudyDirectory(
    val hit: StudyHit,
    val rows: List<StudyRow>,
    val pages: Set<String>,
    val direct: List<Chapter> = emptyList(),
) {
    // 分页规则可能误选下一章的首页或返回目录的链接
    val boundaries by lazy { rows.mapTo(pages.toMutableSet()) { it.url } }
}

private fun StudySource.body(text: String): String {
    val value =
        if (content.isNotBlank()) {
            val rule = StaticReadingRule(content)
            val doc = rule.document(text)
            if (doc is Element) doc.select("p,div,li").forEach { it.appendText("\n") }
            rule.text(doc)
        } else {
            if (text.trimStart().startsWith('<')) throw StudyError("网页需要填写正文规则")
            text
        }
    if (value.isBlank() || '\u0000' in value) throw StudyError("未匹配到正文，请检查书源")
    return value
}

private fun StudySource.links(data: String, rule: String, base: HttpUrl): List<HttpUrl> {
    if (rule.isBlank()) return emptyList()
    val path = StaticReadingRule(rule, link = true)
    return path.values(path.document(data)).map { resolve(it, base.toString()) }.distinct()
}

internal suspend fun studyDirectory(hit: StudyHit, fetch: StudyFetch): StudyDirectory {
    val s = hit.source.checked()
    if (s.searchOnly) throw StudyError("该书源仅支持搜索，不支持正文下载")
    val detail = s.resolve(hit.url)
    // 每次接收数据都限制内存占用但不累计限制整本书的页数和章数或字数
    val page = if (hit.directory.isNotBlank()) "" else fetch(detail, if (s.toc.isBlank()) 32_000_000 else 2_000_000)
    val info = hit.withStudyInfo(page)
    if (s.toc.isBlank()) {
        val chapters = studyTextBook(hit.title, s.body(page), local = false).chapters
        return StudyDirectory(info, chapters.map { StudyRow(it.title, "") }, emptySet(), chapters)
    }
    var index =
        when {
            hit.directory.isNotBlank() -> s.resolve(hit.directory)
            s.tocUrl.isBlank() -> detail
            else -> s.links(page, s.tocUrl, detail).firstOrNull() ?: throw StudyError("未找到目录地址")
        }
    val visited = hashSetOf<String>()
    val rows = linkedMapOf<String, String>()
    val chapters = StaticReadingRule(s.toc, rows = true)
    val links = StaticReadingRule(s.chapterLink, link = true)
    val labels = StaticReadingRule(s.chapterName)
    while (visited.add(index.toString())) {
        currentCoroutineContext().ensureActive()
        val data = if (index == detail && page.isNotEmpty()) page else fetch(index, 2_000_000)
        for (row in chapters.entries(data)) {
            val url = s.resolve(links.first(row), index.toString()).toString()
            val label = labels.text(row).take(150)
            if (label.isBlank() || rows.put(url, label) != null) throw StudyError("目录缺少章名或链接重复")
        }
        index = s.links(data, s.nextTocUrl, index).firstOrNull { it.toString() !in visited } ?: break
    }
    if (rows.isEmpty()) throw StudyError("未找到目录")
    visited.add(detail.toString())
    val ordered = rows.map { (url, title) -> StudyRow(title, url) }
    return StudyDirectory(info, if (chapters.reversed) ordered.asReversed() else ordered, visited)
}

internal suspend fun StudyDirectory.chapter(index: Int, fetch: StudyFetch): Chapter {
    if (direct.isNotEmpty()) return direct[index]
    val row = rows[index]
    val s = hit.source
    val parts = mutableListOf<String>()
    val pending = linkedSetOf(s.resolve(row.url))
    val visited = hashSetOf<HttpUrl>()
    while (pending.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val part = pending.first().also { pending.remove(it) }
        visited.add(part)
        val data = fetch(part, 512_000)
        parts += s.body(data)
        pending += s.links(data, s.nextContentUrl, part).filterNot { it in visited || it.toString() in boundaries }
    }
    return Chapter(title = row.title, body = parts.joinToString("\n"))
}

private fun StudyHit.withStudyInfo(page: String): StudyHit {
    if (page.isBlank()) return this
    val hit = this
    val s = source
    val detail = if (page.trimStart().startsWith('<')) Jsoup.parse(page) else null
    fun field(rule: String, image: Boolean = false): String =
        if (rule.isBlank()) ""
        else
            runCatching {
                    val path = StaticReadingRule(rule)
                    val doc = detail ?: path.document(page)
                    if (image) path.first(doc) else path.text(doc)
                }
                .getOrDefault("")
    val art =
        hit.coverUrl.ifBlank {
            coverLink(
                hit.url,
                field(s.detailCover, true).ifBlank {
                    detail?.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
                },
            )
        }
    val synopsis =
        field(s.detailIntro)
            .ifBlank { hit.intro }
            .ifBlank {
                detail?.selectFirst("meta[property=og:description],meta[name=description]")?.attr("content").orEmpty()
            }
            .take(2000)
    return copy(coverUrl = art, intro = synopsis)
}

internal suspend fun downloadStudyBook(
    hit: StudyHit,
    stage: suspend (String) -> Unit,
    fetch: suspend (HttpUrl, Int) -> String = ::fetchStudy,
): Book =
    withContext(Dispatchers.IO) {
        val directory = studyDirectory(hit, fetch)
        val chapters =
            directory.direct.ifEmpty {
                directory.rows.indices.map { i ->
                    ensureActive()
                    stage("正在下载 ${i + 1} / ${directory.rows.size} 章")
                    directory.chapter(i, fetch)
                }
            }
        Book(
            title = hit.title,
            chapters = chapters,
            notes = listOf(hit.detail, hit.source.label, hit.url).filter(String::isNotBlank).joinToString("\n"),
            coverImage = fetchStudyCover(directory.hit.coverUrl),
            blurb = directory.hit.intro,
        )
    }
