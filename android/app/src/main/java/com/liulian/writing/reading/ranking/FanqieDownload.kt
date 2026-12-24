package com.liulian.writing

import android.graphics.Typeface
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.jsoup.Jsoup

// 榜单链接只走固定来源且不参与搜索也不用外部导入的规则
private const val origin = "https://fanqienovel.com"
internal val fanqieSource = StudySource("番茄小说", origin)
internal val StudyHit.fromRank
    get() = source == fanqieSource
internal val StudyHit.storageKey
    get() = if (fromRank) "fanqie-v1:$url" else url
private val detailUrl = Regex("https://fanqienovel\\.com/page/[0-9]{1,22}")
private val readerUrl = Regex("https://fanqienovel\\.com/reader/[0-9]{1,22}")

internal fun RankedBook.directHit() =
    StudyHit(fanqieSource, origin + entry.path, title, author, coverUrl, intro = abstract)

internal fun String.requiresWebFont() = any { it in '\uE000'..'\uF8FF' }

internal suspend fun StudyHit.fanqieDirectory(fetch: StudyFetch): StudyDirectory {
    if (!fromRank || !detailUrl.matches(url)) throw StudyError("无效的番茄作品地址")
    val doc = Jsoup.parse(fetch(url.toHttpUrl(), 8_000_000))
    val page = doc.bookPage(RankLink(0, url.removePrefix(origin), "")) ?: throw StudyError("无法核对番茄作品编号")
    val seen = hashSetOf<String>()
    val rows =
        doc.select(".chapter-item a.chapter-item-title[href]").map { a ->
            val address = source.resolve(a.attr("href")).toString()
            val name = a.text().trim().take(150)
            if (!readerUrl.matches(address) || !seen.add(address) || name.isBlank() || name.requiresWebFont())
                throw StudyError("番茄目录包含异常章节，请稍后刷新")
            StudyRow(name, address)
        }
    if (rows.isEmpty()) throw StudyError("番茄原页没有公开目录")
    val total = page.optInt("chapterTotal")
    if (total > 0 && total != rows.size) throw StudyError("官网目录不完整（${rows.size}/$total），请稍后刷新")
    return StudyDirectory(this, rows, setOf(url))
}

private const val webFont = "https://lf6-awef.bytetos.com/obj/awesome-font/c/dc027189e0ba4cd.otf"
private const val fontHash = "a0b14372a725ee4443dd1ec55a3f57a3d8a3b9c96454c7d01927b1e39e45192e"

internal suspend fun StudyDirectory.fanqieChapter(row: StudyRow, fetch: StudyFetch): Chapter {
    if (!detailUrl.matches(hit.url) || !readerUrl.matches(row.url)) throw StudyError("番茄章节地址异常")
    val html = fetch(row.url.toHttpUrl(), 1_000_000)
    val doc = Jsoup.parse(html)
    val data =
        doc.initialStates().mapNotNull { it.optJSONObject("reader")?.optJSONObject("chapterData") }.firstOrNull()
            ?: throw StudyError("此章暂未公开，请在番茄原页查看")
    if (
        data.optString("itemId") != row.url.substringAfterLast('/') ||
            data.optString("bookId") != hit.url.substringAfterLast('/')
    )
        throw StudyError("返回的作品或章节编号不匹配，请更新目录")
    if (
        data.optString("needPay") != "0" ||
            data.opt("isChapterLock") != false ||
            data.opt("isPaidStory") != false ||
            data.opt("isPaidPublication") != false ||
            data.optBoolean("isPreview")
    )
        throw StudyError("此章仅限平台阅读，请到番茄原页查看")
    val body =
        doc.select(".muye-reader-content p").map { it.text().trim() }.filter { it.isNotBlank() }.joinToString("\n")
    if (body.isBlank() || '\uFFFD' in body || '\u0000' in body) throw StudyError("未找到公开正文，请到番茄原页查看")
    if (body.requiresWebFont() && doc.select("style").none { webFont in it.data() })
        throw StudyError("番茄网页字体已变更，暂不支持离线阅读")
    return Chapter(title = row.title, body = body)
}

// 直接使用网站提供的显示字体而不替换字形或随应用打包第三方字体
internal class PageFont(root: File) {
    private val file = root.resolve("$fontHash.otf")
    private var face: Typeface? = null

    private fun valid(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == fontHash

    suspend fun ensure(): Typeface =
        withContext(Dispatchers.IO) {
            face?.let {
                return@withContext it
            }
            if (!file.isFile || file.length() != 74032L || !valid(file.readBytes())) {
                val bytes =
                    try {
                        readerHttp.boundedBytes(Request.Builder().url(webFont).build(), 100_000)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        throw StudyError("未能获取番茄阅读字体，请联网重试")
                    }
                if (!valid(bytes)) throw StudyError("番茄阅读字体版本不匹配")
                file.atomicBytes(bytes)
            }
            Typeface.Builder(file).build()?.also { face = it } ?: throw StudyError("设备不支持番茄阅读字体")
        }
}
