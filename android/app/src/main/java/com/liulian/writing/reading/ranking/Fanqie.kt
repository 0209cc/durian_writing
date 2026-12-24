package com.liulian.writing

import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

// 榜单用了特殊字体所以不靠猜测补全缺字
// 只从公开的作品详情页读取网站提供的书名和简介
private const val site = "https://fanqienovel.com"
private val rankPath = Regex("/rank/[01]_[12]_[0-9]{1,8}")
private val bookPath = Regex("/page/[0-9]{1,22}")
private val privateGlyph = Regex("[\uE000-\uF8FF\uFFFD]")

private fun Element.clean(selector: String, limit: Int) =
    selectFirst(selector)?.text().orEmpty().takeUnless(privateGlyph::containsMatchIn).orEmpty().take(limit)

internal data class RankCategory(val channel: String, val genre: String, val path: String)

internal val firstCategory = RankCategory("男频阅读榜", "东方仙侠", "/rank/1_2_1140")

internal data class RankLink(val rank: Int, val path: String, val readers: String)

internal data class RankIndex(val categories: List<RankCategory>, val cutoff: String, val links: List<RankLink>)

internal data class RankedBook(
    val entry: RankLink,
    val title: String,
    val author: String,
    val tags: String,
    val abstract: String,
    val headings: List<String>,
    val words: String,
    val coverUrl: String = "",
    val chapterCount: Int = 0,
    val updated: String = "",
) {
    fun material(category: RankCategory, cutoff: String): Book {
        val credit = "番茄小说 · ${category.channel} · ${category.genre} · 第 ${entry.rank} 名\n$site${entry.path}"
        val text = buildString {
            appendLine("以下是公开作品资料，不含小说正文。")
            appendLine(credit)
            val total = if (chapterCount > 0) "共${chapterCount}章" else ""
            appendLine(
                listOf(cutoff, entry.readers, author, tags, words, total).filter(String::isNotBlank).joinToString(" · ")
            )
            if (abstract.isNotBlank()) appendLine("简介：$abstract")
            if (headings.isNotEmpty()) appendLine("公开章名（${headings.size} 条）：\n${headings.joinToString("\n")}")
        }
        return Book(
            title = "$title · 番茄榜单资料",
            notes = credit,
            blurb = abstract,
            chapters = listOf(Chapter(title = rankChapter, body = text)),
        )
    }
}

private const val rankChapter = "番茄小说 · 公开资料（非正文）"
internal val Book.isRankMaterial
    get() = chapters.singleOrNull()?.title == rankChapter

internal fun rankIndex(html: String): RankIndex {
    val doc = Jsoup.parse(html)
    val categories =
        doc.select(".arco-menu-inline")
            .flatMap { group ->
                val channel = group.clean(".arco-menu-inline-header", 16)
                group.select("a[href]").mapNotNull { a ->
                    val path = a.attr("href")
                    val genre = a.text().take(24)
                    if (channel.isBlank() || genre.isBlank() || !rankPath.matches(path)) null
                    else RankCategory(channel, genre, path)
                }
            }
            .distinctBy { it.path }
            .take(160)
    val links =
        doc.select(".rank-book-item")
            .mapNotNull { row ->
                val path = row.selectFirst(".title a[href]")?.attr("href") ?: return@mapNotNull null
                val rank = row.clean(".book-item-index h1", 5).toIntOrNull() ?: return@mapNotNull null
                if (!bookPath.matches(path) || rank !in 1..1000) null
                else RankLink(rank, path, row.clean(".book-item-count", 30))
            }
            .distinctBy { it.path }
            .take(10)
    return RankIndex(categories, doc.clean(".muye-rank-wrap-header p", 44), links)
}

// 仅读取网页公开赋值的数据而不运行网页脚本
private val pageAssignment = Regex("""window\.__INITIAL_STATE__\s*=\s*(?=\{)""")

private fun jsonObject(text: String): JSONObject? =
    try {
        JSONTokener(text).nextValue() as? JSONObject
    } catch (_: JSONException) {
        null
    }

private fun RankLink.matchesPage(address: String): Boolean {
    val target = site.toHttpUrl().resolve(address) ?: return false
    return target.host == site.toHttpUrl().host && target.encodedPath.trimEnd('/') == path
}

internal fun Element.initialStates(): Sequence<JSONObject> =
    select("script:not([src])").asSequence().mapNotNull { script ->
        val text = script.data()
        val match = pageAssignment.find(text) ?: return@mapNotNull null
        jsonObject(text.substring(match.range.last + 1))
    }

internal fun Element.bookPage(link: RankLink): JSONObject? {
    val canonical = selectFirst("link[rel=canonical]")?.attr("href").orEmpty()
    if (canonical.isNotBlank() && !link.matchesPage(canonical)) throw StudyError("作品详情与榜单编号不一致")
    for (state in initialStates()) {
        val page = state.optJSONObject("page") ?: continue
        val id = page.optString("bookId").trim()
        if (id.isEmpty()) continue
        if ("/page/$id" != link.path) throw StudyError("作品详情与榜单编号不一致")
        return page
    }
    return null
}

private fun JSONObject?.plain(key: String, limit: Int): String =
    (this?.opt(key) as? String)?.trim()?.takeUnless(privateGlyph::containsMatchIn).orEmpty().take(limit)

private fun Element.bookCover(page: JSONObject?, link: RankLink): String {
    fun resolve(raw: String?): String? {
        val path = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val url = site.toHttpUrl().resolve(path) ?: return null
        return studyCoverAddress(url.toString())?.toString()
    }
    // 图片后缀不一定代表真实格式所以保留完整的签名地址和原有转义写法
    for (key in listOf("thumbUrl", "thumbUri")) {
        val raw = page?.opt(key) as? String ?: continue
        if (raw.startsWith("https://") || raw.startsWith("//"))
            resolve(raw)?.let {
                return it
            }
    }
    for (script in select("script[type=application/ld+json]")) {
        val data = jsonObject(script.data()) ?: continue
        val id = data.optString("@id")
        if (id.isNotBlank() && !link.matchesPage(id)) continue
        for (key in listOf("image", "images")) {
            val image = data.opt(key) ?: continue
            val candidates = if (image is JSONArray) image else JSONArray().put(image)
            for (i in 0 until candidates.length()) {
                val value = candidates.opt(i)
                resolve(if (value is JSONObject) value.optString("url") else value as? String)?.let {
                    return it
                }
            }
        }
    }
    resolve(selectFirst("meta[property=og:image]")?.attr("content"))?.let {
        return it
    }
    val img = selectFirst("img.book-cover-img") ?: return ""
    return resolve(img.attr("data-src")) ?: resolve(img.attr("src")).orEmpty()
}

internal fun rankDetail(link: RankLink, html: String): RankedBook {
    if (!bookPath.matches(link.path)) throw StudyError("无效的作品地址")
    val doc = Jsoup.parse(html)
    val page = doc.bookPage(link)
    val title = page.plain("bookName", 110).ifBlank { doc.clean(".info-name h1", 110) }
    val abstract = page.plain("abstract", 2400).ifBlank { doc.clean(".page-abstract-content", 2400) }
    val headings =
        doc.select(".chapter-item a.chapter-item-title")
            .asSequence()
            .map { it.text().take(72) }
            .filter { it.isNotBlank() && !privateGlyph.containsMatchIn(it) }
            .take(60)
            .toList()
    if (title.isBlank() || (abstract.isBlank() && headings.isEmpty())) throw StudyError("作品暂无可读资料")
    val tags =
        doc.select(".info-label > span")
            .map { it.text() }
            .filter { it.isNotBlank() && !privateGlyph.containsMatchIn(it) }
            .distinct()
            .joinToString(" · ")
            .take(140)
    val author =
        page.plain("author", 60).ifBlank { page.plain("authorName", 60) }.ifBlank { doc.clean(".author-name-text", 60) }
    val words =
        page?.optString("wordNumber")?.toLongOrNull()?.takeIf { it > 0 }?.let { "${it}字" }
            ?: doc.clean(".info-count-word", 36)
    val chapters =
        page?.optString("chapterTotal")?.toIntOrNull()?.takeIf { it in 1..9_999_999 }
            ?: Regex("""(\d{1,7})\s*章""")
                .find(doc.clean(".page-directory-header", 64))
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
            ?: 0
    return RankedBook(
        link,
        title,
        author,
        tags.ifBlank { doc.clean(".info-label", 140) },
        abstract,
        headings,
        words,
        doc.bookCover(page, link),
        chapters,
        doc.clean(".info-last-time", 24),
    )
}

internal suspend fun readRanking(
    category: RankCategory,
    onIndex: (RankIndex) -> Unit,
    onBook: (RankedBook) -> Unit,
    fetch: suspend (HttpUrl, Int) -> String = ::fetchStudy,
) {
    if (!rankPath.matches(category.path)) throw StudyError("无效的榜单地址")
    val index = withContext(Dispatchers.IO) { rankIndex(fetch((site + category.path).toHttpUrl(), 1_000_000)) }
    onIndex(index)
    if (index.links.isEmpty()) throw StudyError("此分类暂无可读榜单，请换一个分类或稍后刷新")
    var missing = 0
    for (entry in index.links) {
        currentCoroutineContext().ensureActive()
        delay(400)
        val book =
            try {
                withContext(Dispatchers.IO) { rankDetail(entry, fetch((site + entry.path).toHttpUrl(), 4_000_000)) }
            } catch (e: StudyError) {
                if (e.message?.startsWith("书源返回 HTTP 4") == true && e.message != "书源返回 HTTP 404") throw e
                missing++
                if (missing == 3) throw StudyError("部分作品暂时无法读取，请稍后刷新")
                continue
            }
        onBook(book)
    }
    if (missing > 0) throw StudyError("有 $missing 部作品的资料暂不可用")
}
