package com.liulian.writing

import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.Jsoup

private const val repository = "0209cc/durian_writing"
internal const val projectUrl = "https://github.com/$repository"
internal const val maxApkBytes = 512L * 1024 * 1024
private val tagFormat = Regex("""(?:build-|v\d+\.\d+\.\d+-build[.-])([0-9]+)""")
private val apkName = Regex("[a-zA-Z0-9_-][a-zA-Z0-9._-]{0,180}\\.apk")
private val checksum = Regex("sha256:([0-9a-fA-F]{64})")

internal fun releaseBuild(tag: String) = tagFormat.matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

internal fun releaseStatus(tag: String, current: Int): String {
    val build = releaseBuild(tag) ?: return "最新发布：${tag.take(48)}，请在发布页核对版本。"
    return when {
        build > current -> "发现新版本：构建 $build"
        build < current -> "已是最新版本，当前构建高于发布版 $build。"
        else -> "已是最新版本"
    }
}

internal data class AppUpdate(val tag: String, val name: String, val size: Long?, val sha256: String?) {
    val build = requireNotNull(releaseBuild(tag))
    val url = "$projectUrl/releases/download/$tag/$name"
    val sources get() = listOf("https://gh-proxy.com/$url", "https://ghfast.top/$url", url)

    init {
        require(apkName.matches(name) && !name.contains("..") && !name.contains("debug", true))
        require(size == null || size in 1..maxApkBytes)
        require(sha256 == null || checksum.matches("sha256:$sha256"))
        require(size != null || sha256 != null)
    }
}

internal data class ReleaseInfo(val tag: String, val apk: AppUpdate?)

internal fun parseUpdateApi(json: String): ReleaseInfo {
    val release = JSONObject(json)
    require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
    val tag = release.getString("tag_name")
    val assets = release.getJSONArray("assets")
    val apks = (0 until assets.length()).mapNotNull { i ->
        val item = assets.getJSONObject(i)
        if (item.optString("state") != "uploaded") return@mapNotNull null
        val digest = if (item.isNull("digest")) null else {
            checksum.matchEntire(item.getString("digest"))?.groupValues?.get(1) ?: return@mapNotNull null
        }
        val apk = runCatching { AppUpdate(tag, item.getString("name"), item.getLong("size"), digest) }.getOrNull()
        apk?.takeIf { it.url == item.optString("browser_download_url") }
    }
    return ReleaseInfo(tag, apks.singleOrNull())
}

internal fun redirectTag(location: String): String {
    val prefix = "/$repository/releases/tag/"
    val path = location.removePrefix("https://github.com")
    require(path.startsWith(prefix))
    return path.removePrefix(prefix).also { require(releaseBuild(it) != null) }
}

// GitHub 网页只提供四舍五入的体积，要求同一资产行内有完整摘要，不把近似值当作精确字节数。
internal fun parseUpdatePage(tag: String, html: String): ReleaseInfo {
    val prefix = "/$repository/releases/download/$tag/"
    val apks = Jsoup.parse(html).select("li").mapNotNull { row ->
        val path = row.selectFirst("a[href]")?.attr("href") ?: return@mapNotNull null
        if (!path.startsWith(prefix)) return@mapNotNull null
        val digest = row.selectFirst("clipboard-copy[value]")?.attr("value")
            ?: row.selectFirst(".Truncate-text")?.text() ?: return@mapNotNull null
        val hash = checksum.matchEntire(digest)?.groupValues?.get(1) ?: return@mapNotNull null
        runCatching { AppUpdate(tag, path.removePrefix(prefix), null, hash) }.getOrNull()
    }
    return ReleaseInfo(tag, apks.singleOrNull())
}

// 独立的无凭据客户端：不复用模型服务的令牌、Cookie、请求头或重定向策略。
private val updateClient by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
}

internal suspend fun <T> updateRequest(url: String, download: Boolean = false, read: (Response) -> T): T =
    withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { cont ->
            val call = updateClient.newCall(Request.Builder().url(url).header("Accept-Encoding", "identity").build())
            call.timeout().timeout(if (download) 900L else 15L, TimeUnit.SECONDS)
            cont.invokeOnCancellation { call.cancel() }
            try {
                cont.resumeWith(Result.success(call.execute().use(read)))
            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        }
    }

private fun metadata(response: Response): String {
    require(response.code == 200)
    val source = requireNotNull(response.body).source()
    require(!source.request(2_097_153L))
    return source.readUtf8()
}

internal suspend fun checkRelease(): ReleaseInfo = withContext(Dispatchers.IO) {
    val api = "https://api.github.com/repos/$repository/releases/latest"
    try {
        return@withContext parseUpdateApi(updateRequest(api, read = ::metadata))
    } catch (_: Exception) { ensureActive() }
    try {
        val tag = updateRequest("$projectUrl/releases/latest") {
            require(it.isRedirect)
            redirectTag(requireNotNull(it.header("Location")))
        }
        val html = updateRequest("$projectUrl/releases/expanded_assets/$tag", read = ::metadata)
        parseUpdatePage(tag, html)
    } catch (_: Exception) {
        ensureActive()
        // 两个官方入口都不可达时只接受指定仓库、规范标签和带摘要的镜像信息。
        // 镜像元数据不能替代 APK 同签名、同包名和构建号检查。
        val release = parseUpdateApi(updateRequest("https://gh-proxy.com/$api", read = ::metadata))
        require(release.apk?.sha256 != null)
        release
    }
}

// 镜像不得指定新的下载地址。仅 GitHub 本身可重定向至它的签名附件 CDN。
internal fun githubAssetRedirect(location: String): String {
    val url = location.toHttpUrl()
    require(url.isHttps && url.host == "release-assets.githubusercontent.com" && url.port == 443)
    // 0209cc/durian_writing 的 GitHub 仓库 ID（不同构建的附件 UUID 不同）。
    require(url.username.isEmpty() && url.password.isEmpty() && url.fragment == null)
    require(url.encodedPath.matches(Regex("/github-production-release-asset/1509523183/[a-zA-Z0-9-]+")))
    return url.toString()
}
