package com.liulian.writing

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*

internal data class ReadingResponse(val base: HttpUrl, val text: String)

private val metaCharset = Regex("""(?i)<meta\b[^>]{0,256}?charset\s*=\s*["']?([\w-]+)""")

internal fun decodeReading(bytes: ByteArray, declared: Charset?, fallback: String?): String {
    val meta = metaCharset.find(String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1)
    val encoding =
        when (meta?.lowercase()) {
            "gbk",
            "gb2312",
            "gb18030" -> charset("GB18030")
            "utf-8",
            "utf8" -> Charsets.UTF_8
            else -> null
        }
    val candidates =
        listOfNotNull(declared, encoding, Charsets.UTF_8, fallback?.let { charset(it) }, charset("GB18030")).distinct()
    for (candidate in candidates) try {
        return candidate.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        /* 解码失败就换个候选编码再试 */
    }
    throw StudyError("无法识别书源编码，请检查正文格式")
}

internal fun readingRedirect(request: Request, location: String, code: Int): Request {
    val url = StudySource(url = request.url.toString()).resolve(location)
    val next = request.newBuilder().url(url)
    if (code == 303 || (code in 301..302 && request.method == "POST")) next.get()
    return next.build()
}

internal suspend fun <T> readBody(request: Request, consume: (ResponseBody) -> T): T =
    suspendCancellableCoroutine { wait ->
        val call = readerHttp.newCall(request)
        wait.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = wait.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    wait.resumeWith(
                        runCatching {
                            response.use { r ->
                                if (r.isRedirect)
                                    throw Redirect(r.code, r.header("Location") ?: throw StudyError("书源跳转缺少地址"))
                                if (r.code in listOf(408, 502, 503, 504)) throw TemporaryHttp(r.code)
                                if (r.code != 200)
                                    throw StudyError(if (r.code == 429) "书源访问频繁，请稍后继续" else "书源返回 HTTP ${r.code}")
                                val body = r.body ?: throw StudyError("书源未返回内容")
                                consume(body)
                            }
                        }
                    )
                }
            }
        )
    }

private class Redirect(val code: Int, val location: String) : Exception()

private class TemporaryHttp(val code: Int) : IOException()

internal suspend fun readingResponse(
    initial: Request,
    limit: Int,
    attempt: suspend (Request, Int) -> ReadingResponse = ::readOnce,
): ReadingResponse = readingRequest(initial, limit, attempt)

private suspend fun readOnce(request: Request, limit: Int): ReadingResponse =
    readBody(request) { body ->
        val source = body.source()
        if (body.contentLength() > limit || source.request(limit + 1L)) throw StudyError("书源响应过大")
        ReadingResponse(
            request.url,
            decodeReading(source.readByteArray(), body.contentType()?.charset(), request.tag(String::class.java)),
        )
    }

internal suspend fun <T> readingRequest(
    initial: Request,
    limit: Int,
    attempt: suspend (Request, Int) -> T,
): T {
    var request = initial
    var redirects = 0
    var retries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return attempt(request, limit)
        } catch (r: Redirect) {
            if (++redirects > 4) throw StudyError("书源跳转次数过多")
            request = readingRedirect(request, r.location, r.code)
        } catch (_: SSLException) {
            throw StudyError("书源 HTTPS 连接异常，请检查站点证书")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (initial.method != "GET" || retries >= 2)
                throw StudyError(
                    when (e) {
                        is TemporaryHttp -> "书源暂不可用（HTTP ${e.code}）"
                        is UnknownHostException -> "书源域名无法解析或不可访问"
                        is SocketTimeoutException -> "书源响应超时"
                        else -> "书源连接中断"
                    }
                )
            delay(if (retries++ == 0) 450L else 1350L)
        }
    }
}
