package com.liulian.writing

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class MarketResult(val entries: List<MarketEntry>, val notice: String = "")
internal data class MarketFile(val bytes: ByteArray, val tag: String = "")

private const val maxIndex = 32 * 1024 * 1024
private const val maxListing = 4 * 1024 * 1024
private const val freshMillis = 6 * 60 * 60 * 1000L
private val marketHttp by lazy {
    OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).callTimeout(18, TimeUnit.SECONDS)
        .followSslRedirects(false).build()
}

private fun downloadMarket(url: String, previous: MarketFile?, limit: Int): MarketFile {
    val request = Request.Builder().url(url).header("Accept", "application/json")
    if (previous != null && previous.tag.isNotEmpty()) request.header("If-None-Match", previous.tag)
    marketHttp.newCall(request.build()).execute().use { response ->
        if (response.code == 304 && previous != null) return previous
        if (response.code != 200) throw IOException("HTTP ${response.code}")
        val body = response.body ?: throw IOException()
        if (body.contentLength() > limit || body.source().request(limit + 1L)) throw IOException("目录过大")
        return MarketFile(body.bytes(), response.header("ETag").orEmpty())
    }
}

// 目录和校验表只按同一次成功读取成对替换。不同镜像不共用 ETag。
private data class MarketCopy(val url: String, val index: MarketFile, val listing: MarketFile?) {
    fun parse(source: MarketSource) = parseMarket(source, index.bytes, listing?.bytes)

    fun save(cache: File) {
        val tmp = File.createTempFile("dsh-market-", ".tmp", cache.parentFile)
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { output ->
                output.writeUTF(url)
                for (part in listOfNotNull(index, listing)) {
                    output.writeUTF(part.tag)
                    output.writeInt(part.bytes.size)
                    output.write(part.bytes)
                }
            }
            Files.move(tmp.toPath(), cache.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}

private fun cachedMarket(cache: File, source: MarketSource): MarketCopy? = try {
    DataInputStream(cache.inputStream().buffered()).use { input ->
        fun file(limit: Int): MarketFile {
            val tag = input.readUTF()
            val length = input.readInt()
            require(length in 1..limit && length <= input.available())
            return MarketFile(ByteArray(length).also { input.readFully(it) }, tag)
        }
        val url = input.readUTF()
        require(url in source.urls)
        MarketCopy(url, file(maxIndex), if (source == MarketSource.Market) file(maxListing) else null)
    }
} catch (_: Exception) {
    null
}

internal suspend fun loadMarket(
    directory: File,
    source: MarketSource,
    refresh: Boolean = false,
    fetch: (String, MarketFile?, Int) -> MarketFile = ::downloadMarket,
): MarketResult = withContext(Dispatchers.IO) {
    val cache = File(directory, "plugins-${source.name}-v1.bin")
    val copy = cachedMarket(cache, source)
    val saved = copy?.let { runCatching { it.parse(source) }.getOrNull() }
    if (!refresh && saved != null && System.currentTimeMillis() - cache.lastModified() in 0 until freshMillis) {
        return@withContext MarketResult(saved)
    }
    var problem = "网络连接失败"
    for (url in source.urls) {
        ensureActive()
        try {
            val old = copy?.takeIf { saved != null && it.url == url }
            val index = fetch(url, old?.index, maxIndex)
            ensureActive()
            val listing = if (source == MarketSource.Market) {
                fetch(url.removeSuffix("index.json") + "dsh-go.json", old?.listing, maxListing)
            } else null
            ensureActive()
            val next = MarketCopy(url, index, listing)
            val entries = if (saved != null && index === old?.index && listing === old.listing) saved else next.parse(source)
            ensureActive()
            runCatching { next.save(cache) }
            return@withContext MarketResult(entries)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            problem = if (error !is IOException) "目录格式或版本校验失败"
                else error.message?.takeIf { it.startsWith("HTTP ") || it == "目录过大" } ?: "网络连接失败"
        }
    }
    if (saved != null) MarketResult(saved, "$problem，正在显示上次缓存")
    else MarketResult(emptyList(), "$problem，请检查网络后刷新")
}
