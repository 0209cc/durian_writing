package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class StudyError(message: String) : Exception(message)
internal enum class StudySource(val label: String, val hint: String) {
    Gutenberg("古腾堡", "搜书名或作者，如红楼梦、西游记。仅下载标明在美国属公版的版本。"),
    Wiki("维基文库", "搜单篇标题，如狂人日记、孔乙己。仅支持有公版标记的校对页，不追踪子页面。")
}
internal data class StudyHit(val source: StudySource, val number: Int, val title: String, val detail: String)
private const val LIMIT = 4_000_000
private val studyHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(35, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build()
}

// Use only the two fixed API hosts. Never resolve response-supplied links or send model credentials.
private suspend fun fetchStudy(url: HttpUrl, mime: String, limit: Int): String = suspendCancellableCoroutine { wait ->
    val request = Request.Builder().url(url).header("User-Agent", "LiulianWriting/1.0 (Android; public domain reader)").build()
    val call = studyHttp.newCall(request)
    wait.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = wait.resumeWithException(StudyError("书源连接失败，请检查网络或换源重试"))
        override fun onResponse(call: Call, response: Response) {
            val text = try {
                response.use { r ->
                    if (r.code != 200) throw StudyError("书源返回 HTTP ${r.code}，请稍后重试或换源")
                    val body = checkNotNull(r.body)
                    if (body.contentType()?.toString()?.substringBefore(';') != mime) throw StudyError("书源未返回所需格式")
                    val source = body.source()
                    if (body.contentLength() > limit || source.request(limit + 1L)) throw StudyError("书源内容过大，请换一本书")
                    source.readByteArray().decodeToString(throwOnInvalidSequence = true)
                }
            } catch (e: Exception) {
                return wait.resumeWithException(e as? StudyError ?: StudyError("下载中断或编码不兼容，请重试"))
            }
            wait.resume(text)
        }
    })
}

private const val PG = "https://www.gutenberg.org"
private const val WIKI = "https://zh.wikisource.org/w/api.php"
// Common titles are indexed in traditional characters. Keep arbitrary author names intact.
private val aliases = mapOf("红楼梦" to "紅樓夢", "西游记" to "西遊記", "三国演义" to "三國演義", "水浒传" to "水滸傳",
    "聊斋志异" to "聊齋志異", "封神演义" to "封神演義", "镜花缘" to "鏡花緣",
    "狂人日记" to "狂人日記", "故乡" to "故鄉", "阿Q正传" to "阿Q正傳", "鲁迅" to "魯迅", "呐喊" to "吶喊")

internal fun studySearchUrl(source: StudySource, input: String): HttpUrl {
    val query = input.trim().removeSurrounding("《", "》").trim()
    if (query.length !in 1..80 || query.any { it.isISOControl() }) throw StudyError("请输入 1 至 80 字的书名或作者")
    val term = aliases[query] ?: query
    return when (source) {
        StudySource.Gutenberg -> "$PG/ebooks/search/".toHttpUrl().newBuilder().addQueryParameter("query", term).addQueryParameter("format", "json").build()
        StudySource.Wiki -> "$WIKI?action=query&format=json&list=search".toHttpUrl().newBuilder()
            .addQueryParameter("srsearch", "intitle:$term").addQueryParameter("srlimit", "20").addQueryParameter("srprop", "wordcount").build()
    }
}

internal fun studySearchResults(source: StudySource, json: String): List<StudyHit> {
    val hits = when (source) {
        StudySource.Gutenberg -> {
            val data = JSONArray(json)
            val titles = data.getJSONArray(1); val authors = data.getJSONArray(2); val paths = data.getJSONArray(3)
            val path = Regex("/ebooks/([1-9][0-9]{0,7})\\.json")
            (0 until minOf(40, paths.length())).mapNotNull { i ->
                val id = path.matchEntire(paths.optString(i))?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
                val title = (titles.opt(i) as? String)?.trim()?.removeSuffix(" (Chinese)") ?: return@mapNotNull null
                StudyHit(source, id, title.take(160), (authors.opt(i) as? String)?.take(90) ?: "古腾堡 #$id")
            }
        }
        StudySource.Wiki -> {
            val rows = JSONObject(json).getJSONObject("query").getJSONArray("search")
            (0 until minOf(20, rows.length())).mapNotNull { i ->
                val row = rows.getJSONObject(i)
                if (row.optInt("ns", -1) != 0) return@mapNotNull null
                StudyHit(source, row.getInt("pageid"), row.getString("title").take(160), "单页 · ${row.optInt("wordcount")} 词")
            }
        }
    }
    return hits.filter { it.number > 0 && it.title.isNotBlank() }.distinctBy { it.number }
}

internal suspend fun searchStudyBooks(source: StudySource, term: String) = withContext(Dispatchers.IO) {
    studySearchResults(source, fetchStudy(studySearchUrl(source, term), "application/json", 512_000))
}

internal fun checkStudyRights(id: Int, rdf: String) {
    if (!rdf.contains("<pgterms:ebook rdf:about=\"ebooks/$id\">") ||
        !rdf.contains("<dcterms:rights>Public domain in the USA.</dcterms:rights>")) throw StudyError("未核实此版本的公版声明，已停止下载")
}

internal fun studyGutenbergText(text: String): String {
    val start = Regex("(?im)^\\*{3} START OF (?:THE|THIS) PROJECT GUTENBERG EBOOK [^\\r\\n]*\\*{3}").find(text)
        ?: throw StudyError("没有找到电子书正文起点")
    val end = Regex("(?im)^\\*{3} END OF (?:THE|THIS) PROJECT GUTENBERG EBOOK [^\\r\\n]*\\*{3}").find(text, start.range.last + 1)
        ?: throw StudyError("未找到电子书结束标记，请重试")
    return text.substring(start.range.last + 1, end.range.first).trim().removePrefix("Language: Chinese").trim()
}

// Only accept proofread-page transclusions. A table of contents is not the book.
internal fun studyWikiHtml(id: Int, page: JSONObject): String {
    val categories = page.getJSONArray("categories")
    val tags = List(categories.length()) { categories.getJSONObject(it).optString("*") }
    if (page.getInt("pageid") != id || tags.none { it.startsWith("PD-old-") } || "中华人民共和国公有领域" !in tags)
        throw StudyError("该页缺少公版标记，请换一篇已校对的公版作品")
    val html = page.getJSONObject("text").getString("*")
    val start = html.indexOf("<div class=\"prp-pages-output\"")
    val end = html.indexOf("<div class=\"licenseContainer", start.coerceAtLeast(0))
    if (start < 0 || end <= start || html.indexOf("<div class=\"prp-pages-output\"", end) >= 0)
        throw StudyError("此页不是支持的校对正文，可能是目录，请选择具体篇目")
    return html.substring(start, end).replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), "")
        .replace(Regex("(?i)<h[1-6]\\b[^>]*>"), "<br>## ").replace(Regex("(?i)</h[1-6]>"), "<br>")
}

internal suspend fun downloadStudyBook(hit: StudyHit, stage: suspend (String) -> Unit): Book = withContext(Dispatchers.IO) {
    val id = hit.number
    require(id > 0)
    when (hit.source) {
        StudySource.Gutenberg -> {
            val path = "$PG/cache/epub/$id/pg$id"
            checkStudyRights(id, fetchStudy("$path.rdf".toHttpUrl(), "application/rdf+xml", 512_000))
            stage("正在下载《${hit.title}》")
            val text = fetchStudy("$path.txt".toHttpUrl(), "text/plain", 12_000_000)
            stage("正在核对正文边界与章节")
            studyTextBook(hit.title, studyGutenbergText(text)).copy(notes = "${hit.detail}\nProject Gutenberg #$id · 美国公版\n$PG/ebooks/$id")
        }
        StudySource.Wiki -> {
            val url = "$WIKI?action=parse&format=json&prop=text%7Ccategories%7Crevid&pageid=$id".toHttpUrl()
            val page = JSONObject(fetchStudy(url, "application/json", 6_000_000)).getJSONObject("parse")
            stage("正在核对公版标记与校对页")
            val html = studyWikiHtml(id, page)
            val text = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().replace("\u200B", "").replace("\uFFFC", "")
            val revision = page.getLong("revid")
            studyTextBook("${hit.title}（文库单页）", text).copy(notes = "维基文库贡献者 · 公版原文，页面整理遵循 CC BY-SA 4.0\nhttps://zh.wikisource.org/w/index.php?oldid=$revision\nhttps://creativecommons.org/licenses/by-sa/4.0/")
        }
    }
}

private val studyHeading = Regex("^(?:第[零〇一二三四五六七八九十百千万萬两兩0-9０-９]+[章节節回卷部篇]|楔子|序章|尾声|尾聲|番外|chapter\\s+[0-9ivxlcdm]+)(?:[\\s　:：.、—-].*)?$", RegexOption.IGNORE_CASE)
internal fun studyTextBook(title: String, text: String): Book {
    if (text.length > LIMIT || '\u0000' in text) throw StudyError("仅支持 400 万字符以内的纯文本")
    val chapters = mutableListOf<Chapter>()
    val body = StringBuilder()
    var heading = ""
    fun finish() {
        if (heading.isNotEmpty() || body.isNotBlank()) {
            if (chapters.size >= 5000) throw StudyError("目录超过 5000 项，请分卷导入")
            chapters += Chapter(title = heading.ifBlank { "正文" }, body = body.toString().trim('\n'))
        }
        body.clear()
    }
    for (line in text.removePrefix("\uFEFF").lineSequence()) {
        val s = line.trim()
        val label = when {
            s.length !in 1..150 -> null
            s.startsWith("## ") || s.startsWith("# ") -> s.trimStart('#').trim().ifBlank { null }
            studyHeading.matches(s) -> s
            else -> null
        }
        if (label != null && label != heading) { finish(); heading = label }
        else if (!(body.isEmpty() && heading.isNotEmpty() && s.length >= 10 && s.all { it == '-' })) body.appendLine(line)
    }
    finish()
    if (chapters.none { it.body.isNotBlank() }) throw StudyError("未找到可分析的正文")
    return Book(title = title.take(180).ifBlank { "本地作品" }, chapters = chapters)
}

private fun InputStream.studyText(): String = java.io.InputStreamReader(this, Charsets.UTF_8.newDecoder()).buffered().use { reader ->
    val buffer = CharArray(8192)
    buildString {
        while (true) {
            val n = reader.read(buffer); if (n < 0) break
            if (length + n > LIMIT) throw StudyError("文本超过 400 万字符，请分卷导入")
            append(buffer, 0, n)
        }
    }
}

internal suspend fun ContentResolver.studyLocalBook(uri: Uri): Book = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val name = query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "本地作品.txt"
    checkNotNull(openInputStream(uri)).use { stream ->
        if (name.endsWith(".epub", true)) epub(stream, name)
        else {
            val text = stream.studyText()
            if (text.take(500).lineSequence().elementAtOrNull(1) == "==============================" && text.count { it == '\n' } < 100_000)
                importBook(text, "本地作品.txt")
            else studyTextBook(name.substringBeforeLast('.'), text)
        }
    }
}
