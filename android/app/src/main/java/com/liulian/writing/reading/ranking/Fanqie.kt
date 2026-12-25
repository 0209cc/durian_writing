package com.liulian.writing

import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

// 榜单用了特殊字体所以不靠猜测补全缺字
// 只从公开的作品详情页读取网站提供的书名和简介
private const val site = "https://fanqienovel.com"
private val rankPath = Regex("/rank/([01])_([12])_([0-9]{1,8})")
private const val pageSize = 10
private const val rankLimit = 30
private val bookPath = Regex("/page/[0-9]{1,22}")
private val privateGlyph = Regex("[\uE000-\uF8FF\uFFFD]")

private fun Element.clean(selector: String, limit: Int) =
    selectFirst(selector)?.text().orEmpty().takeUnless(privateGlyph::containsMatchIn).orEmpty().take(limit)

internal data class RankCategory(val channel: String, val genre: String, val path: String)

internal val firstCategory = RankCategory("男频阅读榜", "东方仙侠", "/rank/1_2_1140")

internal data class RankLink(val rank: Int, val path: String, val readers: String, val rankCover: String = "")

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

// 榜单和详情页给的都是带签名的完整地址，不拿图片编号拼网址，也不改签名。
private fun coverAddress(raw: String?): String? {
    val address = raw?.trim() ?: return null
    if (!address.startsWith("https://") && !address.startsWith("//")) return null
    return studyCoverAddress(if (address.startsWith("//")) "https:$address" else address)?.toString()
}

private fun JSONObject.cover(): String? =
    coverAddress(opt("thumbUrl") as? String) ?: coverAddress(opt("thumbUri") as? String)

private fun String.picturePath() = toHttpUrl().encodedPath.substringBefore('~')

// 页面上 50.1 万是约数，榜单的 read_count 才是完整人数。readCount 是另一个字段，可能为零。
private fun RankLink.withRankData(rows: List<JSONObject>, category: RankCategory?): RankLink {
    val item = rows.singleOrNull { "/page/${it.optString("bookId")}" == path } ?: return this
    if (rows.singleOrNull { it.optString("currentPos").toIntOrNull() == rank } !== item) return this
    if (category != null) {
        val genreId = category.path.substringAfterLast('_')
        // curent 是官网字段的原拼法。
        if (listOf("curent_category_id", "pos_category_id").any { item.has(it) && item.optString(it) != genreId })
            throw StudyError("番茄返回的榜单与所选分类不一致")
    }
    // 官网的“万”保留一位小数，整万会省去 .0。超出这一档就不替换，免得换榜时混入另一批数据。
    val shown = readers.readingCount()
    val unit = when {
        '亿' in readers -> 10_000_000L
        '万' in readers -> 1_000L
        else -> 1L
    }
    val exact = item.optString("read_count").toLongOrNull()?.takeIf {
        it in 1..10_000_000_000L && (shown == null || kotlin.math.abs(shown - it) < unit)
    }
    return copy(readers = exact?.let { "在读：$it" } ?: readers, rankCover = item.cover().orEmpty())
}

private data class RankStart(val index: RankIndex, val total: Int, val version: String)

internal fun rankIndex(html: String): RankIndex = rankStart(html, null).index

private fun incomplete(): Nothing = throw StudyError("番茄榜单不完整或已更新，请稍后刷新")

private fun rankStart(html: String, category: RankCategory?): RankStart {
    val doc = Jsoup.parse(html)
    val state = doc.initialStates().mapNotNull { it.optJSONObject("rank") }.singleOrNull()
    val data = state?.optJSONArray("book_list")
    val rows = if (data == null) emptyList() else (0 until data.length()).mapNotNull { data.optJSONObject(it) }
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
    val cards = doc.select(".rank-book-item").take(rankLimit)
    val links = cards.mapNotNull { row ->
        val path = row.selectFirst(".title a[href]")?.attr("href") ?: return@mapNotNull null
        val rank = row.clean(".book-item-index h1", 5).toIntOrNull() ?: return@mapNotNull null
        if (!bookPath.matches(path) || rank !in 1..rankLimit) return@mapNotNull null
        RankLink(rank, path, row.clean(".book-item-count", 30)).withRankData(rows, category)
    }
    if (links.distinctBy { it.path }.size != links.size || links.distinctBy { it.rank }.size != links.size) incomplete()
    if (category != null && (links.size != cards.size || links.indices.any { links[it].rank != it + 1 })) incomplete()
    val total = state?.optString("total_num")?.toIntOrNull() ?: run {
        // 旧版短榜无分页信息；首屏满十条不能据此断定榜单只有十本。
        if (category != null && (links.size in pageSize until rankLimit || state?.has("total_num") == true)) incomplete()
        links.size
    }
    val index = RankIndex(categories, doc.clean(".muye-rank-wrap-header p", 44), links)
    return RankStart(index, total, state?.optString("rankVersion").orEmpty())
}

// 官网滚动加载使用同一个 rankVersion，每次向后取十条。不能把不同时段的名次拼成一榜。
private suspend fun completeRank(
    category: RankCategory,
    fetch: suspend (HttpUrl, Int) -> String,
): RankIndex {
    val (gender, mold, genre) = rankPath.matchEntire(category.path)?.destructured ?: throw StudyError("无效的榜单地址")
    val (index, total, version) = rankStart(fetch((site + category.path).toHttpUrl(), 1_000_000), category)
    val target = minOf(rankLimit, total)
    val links = index.links.toMutableList()
    if (links.size == target) return index
    if (links.size != pageSize || target < pageSize || !version.matches(Regex("[0-9]{1,20}"))) incomplete()
    val paths = links.mapTo(mutableSetOf()) { it.path }
    while (links.size < target) {
        currentCoroutineContext().ensureActive()
        val url = ("$site/api/rank/category/list?app_id=2503&rank_list_type=3&offset=${links.size}" +
            "&limit=$pageSize&category_id=$genre&rank_version=$version&gender=$gender&rankMold=$mold").toHttpUrl()
        val response = jsonObject(fetch(url, 1_000_000)) ?: incomplete()
        if (response.optString("code") != "0") {
            if (response.optString("code") == "429" || "频繁" in response.optString("message"))
                throw StudyError("书源访问频繁，请稍后继续")
            incomplete()
        }
        val page = response.optJSONObject("data") ?: incomplete()
        if (page.optString("rankVersion") != version || page.optString("total_num").toIntOrNull() != total) incomplete()
        val data = page.optJSONArray("book_list") ?: incomplete()
        if (data.length() != minOf(pageSize, target - links.size)) incomplete()
        val rows = List(data.length()) { data.optJSONObject(it) ?: incomplete() }
        for (row in rows) {
            val path = "/page/${row.optString("bookId")}"
            val rank = row.optString("currentPos").toIntOrNull() ?: incomplete()
            if (!bookPath.matches(path) || !paths.add(path) || rank != links.size + 1) incomplete()
            if (!row.has("curent_category_id") && !row.has("pos_category_id")) incomplete()
            links += RankLink(rank, path, "").withRankData(rows, category)
        }
    }
    return index.copy(links = links)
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
    return target.isHttps && target.host == site.toHttpUrl().host && target.port == 443 &&
        target.username.isEmpty() && target.password.isEmpty() && target.encodedPath.trimEnd('/') == path
}

internal fun Element.initialStates(): Sequence<JSONObject> =
    select("script:not([src])").asSequence().mapNotNull { script ->
        val text = script.data()
        val match = pageAssignment.find(text) ?: return@mapNotNull null
        jsonObject(text.substring(match.range.last + 1))
    }

internal fun Element.bookPage(link: RankLink): JSONObject? {
    val addresses = select("link[rel=canonical], meta[property=og:url]")
        .map { it.attr(if (it.tagName() == "link") "href" else "content").trim() }
        .filter(String::isNotEmpty)
    if (addresses.any { !link.matchesPage(it) }) throw StudyError("作品详情与榜单编号不一致")
    var matched: JSONObject? = null
    for (state in initialStates()) {
        val page = state.optJSONObject("page") ?: continue
        val id = page.optString("bookId").trim()
        if (id.isEmpty()) continue
        if ("/page/$id" != link.path) throw StudyError("作品详情与榜单编号不一致")
        matched = page
    }
    // 不能把已核过编号的榜单封面，和一张无法核对编号的详情页拼在一起。
    if (matched == null && addresses.isEmpty() && link.rankCover.isNotBlank()) throw StudyError("无法核对番茄作品编号")
    return matched
}

private fun JSONObject?.plain(key: String, limit: Int): String =
    (this?.opt(key) as? String)?.trim()?.takeUnless(privateGlyph::containsMatchIn).orEmpty().take(limit)

private fun Element.bookCover(page: JSONObject?, link: RankLink, title: String): String {
    // 榜单给的图通常有效期更长。两处图片编号不同，可能是刚换了封面，以详情页为准。
    val ranked = coverAddress(link.rankCover)
    val detail = page?.cover()
    if (ranked != null && detail != null) {
        fun expiry(url: String) = url.toHttpUrl().queryParameter("x-expires")?.toLongOrNull() ?: 0L
        return if (ranked.picturePath() == detail.picturePath() && expiry(ranked) > expiry(detail)) ranked else detail
    }
    if (detail != null) return detail
    if (ranked != null) return ranked

    // 网页里还有作者头像和推荐书，只看本书的结构化资料，优先选能核对编号的那一条。
    var fallback: String? = null
    for (script in select("script[type=application/ld+json]")) {
        val data = jsonObject(script.data()) ?: continue
        if (data.optString("@type") !in listOf("", "Book", "NewsArticle", "Article")) continue
        val ids = listOf(data.optString("@id"), data.optString("url")).filter(String::isNotBlank)
        if (ids.any { !link.matchesPage(it) }) continue
        val label = data.optString("headline").ifBlank { data.optString("title") }.ifBlank { data.optString("name") }
        if (label.isNotBlank() && label != title && !label.startsWith("${title}完整版在线免费阅读")) continue
        for (key in listOf("image", "images")) {
            val image = data.opt(key) ?: continue
            val candidates = if (image is JSONArray) image else JSONArray().put(image)
            for (i in 0 until candidates.length()) {
                val value = candidates.opt(i)
                val url = coverAddress(if (value is JSONObject) value.optString("url") else value as? String) ?: continue
                if (ids.isNotEmpty()) return url
                if (fallback == null) fallback = url
            }
        }
    }
    val header = selectFirst(".page-header-info") ?: this
    val img = header.select("img.book-cover-img").singleOrNull()
    if (img != null && (img.attr("alt").isBlank() || img.attr("alt") == title)) {
        coverAddress(img.attr("data-src"))?.let { return it }
        coverAddress(img.attr("src"))?.let { return it }
    }
    if (fallback != null) return fallback
    return coverAddress(selectFirst("meta[property=og:image]")?.attr("content")).orEmpty()
}

internal fun rankDetail(link: RankLink, html: String): RankedBook {
    if (!bookPath.matches(link.path)) throw StudyError("无效的作品地址")
    val doc = Jsoup.parse(html)
    val page = doc.bookPage(link)
    val header = doc.selectFirst(".page-header-info") ?: doc
    val title = page.plain("bookName", 110).ifBlank { header.clean(".info-name h1", 110) }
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
        header.select(".info-label > span")
            .map { it.text() }
            .filter { it.isNotBlank() && !privateGlyph.containsMatchIn(it) }
            .distinct()
            .joinToString(" · ")
            .take(140)
    val author =
        page.plain("author", 60).ifBlank { page.plain("authorName", 60) }.ifBlank { header.clean(".author-name-text", 60) }
    val words =
        page?.optString("wordNumber")?.toLongOrNull()?.takeIf { it > 0 }?.let { "${it}字" }
            ?: header.clean(".info-count-word", 36)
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
        tags.ifBlank { header.clean(".info-label", 140) },
        abstract,
        headings,
        words,
        doc.bookCover(page, link, title),
        chapters,
        header.clean(".info-last-time", 24),
    )
}

private suspend fun fetchRankPage(url: HttpUrl, limit: Int): String {
    val response = readingResponse(Request.Builder().url(url).build(), limit)
    if (response.base != url) throw StudyError("番茄返回了其他页面，请到官网核对")
    return response.text
}

internal suspend fun readRanking(
    category: RankCategory,
    onIndex: (RankIndex) -> Unit,
    onBook: (RankedBook) -> Unit,
    fetch: suspend (HttpUrl, Int) -> String = ::fetchRankPage,
) {
    val index = withContext(Dispatchers.IO) { completeRank(category, fetch) }
    onIndex(index)
    if (index.links.isEmpty()) throw StudyError("此分类暂无可读榜单，请换一个分类或稍后刷新")
    // 先单独核验首本，若已限流不发起并发请求。后续每批全成功才按榜单顺序回调。
    suspend fun detail(entry: RankLink): RankedBook {
        currentCoroutineContext().ensureActive()
        return rankDetail(entry, fetch((site + entry.path).toHttpUrl(), 4_000_000))
    }
    onBook(withContext(Dispatchers.IO) { detail(index.links.first()) })
    for (batch in index.links.drop(1).chunked(3)) {
        delay(400)
        val books = coroutineScope { batch.map { async(Dispatchers.IO) { detail(it) } }.awaitAll() }
        for (book in books) {
            currentCoroutineContext().ensureActive()
            onBook(book)
        }
    }
}
