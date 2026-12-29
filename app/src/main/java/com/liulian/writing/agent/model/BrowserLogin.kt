package com.liulian.writing

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source

internal class LoginProblem(message: String) : IOException(message)

// Only the browser sends HTTP to this temporary listener. All outgoing requests use HTTPS.
internal suspend fun browserCode(
    open: (String) -> Unit, path: String, state: String, url: (String) -> String,
): String = withContext(Dispatchers.IO) {
    BrowserReturn(path, state).use { listener ->
        open(url(listener.redirect))
        listener.receive { callback -> callback to null }
    }
}

internal class BrowserReturn(private val path: String, private val state: String) : AutoCloseable {
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 400 }
    private val authority = "127.0.0.1:${server.localPort}"
    val redirect = "http://$authority$path"
    override fun close() = server.close()

    // Discard speculative connections, favicons and unrelated callbacks, not the pending login.
    suspend fun <T> receive(exchange: suspend (String) -> Pair<T, String?>): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            socket.use {
                it.soTimeout = 1500
                val target = runCatching { callback(it) }.getOrNull()
                if (target == null) {
                    reply(it, "400 Bad Request", "无效的登录回调")
                } else {
                    try {
                        currentCoroutineContext().ensureActive()
                        if (target.queryParameter("error") != null) throw LoginProblem("未授权，请返回后重新登录")
                        val (result, location) = exchange(target.toString())
                        reply(it, if (location == null) "200 OK" else "303 See Other", "已收到授权，请返回榴莲写作查看登录结果。", location)
                        return result
                    } catch (e: Exception) {
                        reply(it, "400 Bad Request", "授权未完成，请返回榴莲写作重试。")
                        throw e
                    }
                }
            }
        }
    }

    private fun callback(socket: Socket): okhttp3.HttpUrl? {
        val input = socket.source().buffer().apply { timeout().deadline(2, java.util.concurrent.TimeUnit.SECONDS) }
        val request = input.readUtf8LineStrict(16384).split(' ')
        if (request.size != 3 || request[0] != "GET" || request[1].substringBefore('?') != path) return null
        var budget = 32768L
        var host = false
        while (budget > 0) {
            val header = input.readUtf8LineStrict(budget)
            if (header.isEmpty()) break
            if (header.substringBefore(':').equals("Host", true)) {
                if (host || header.substringAfter(':').trim() != authority) return null
                host = true
            }
            budget -= header.length + 2
        }
        if (!host || budget <= 0) return null
        val target = ("http://$authority" + request[1]).toHttpUrlOrNull() ?: return null
        val returned = target.queryParameterValues("state").singleOrNull() ?: return null
        if (target.fragment != null || !MessageDigest.isEqual(returned.toByteArray(), state.toByteArray())) return null
        if (target.queryParameter("error") == null && target.queryParameterValues("code").singleOrNull().isNullOrBlank()) return null
        return target
    }

    private fun reply(socket: Socket, status: String, text: String, location: String? = null) {
        runCatching {
            val headers = "HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                (location?.let { "Location: $it\r\n" } ?: "")
            socket.getOutputStream().write("$headers\r\n$text".toByteArray())
        }
    }
}
