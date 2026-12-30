package com.liulian.writing

import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

// 只接受由当前子进程打印的回环地址。令牌、Cookie 和完整 URL 不进日志或偏好设置。
internal fun webLaunch(line: String): HttpUrl? {
    if (!line.startsWith("dsh web: http://127.0.0.1:")) return null
    val url = line.removePrefix("dsh web: ").trim().toHttpUrlOrNull() ?: return null
    return url.takeIf {
        it.host == "127.0.0.1" && it.username.isEmpty() && it.password.isEmpty() && it.encodedPath == "/" &&
            it.fragment == null && it.querySize == 1 && !it.queryParameter("token").isNullOrEmpty()
    }
}

private val loopback = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
    .retryOnConnectionFailure(false).connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
    .pingInterval(25, TimeUnit.SECONDS).build()

private fun JSONObject.requireReady() {
    check(getString("type") == "ready" && getString("value") == dshVersion)
}

internal class WritingWeb private constructor(private val origin: String, private val cookie: String) {
    companion object {
        fun connect(url: HttpUrl): WritingWeb {
            val origin = "http://127.0.0.1:${url.port}"
            require(url.host == "127.0.0.1" && url.scheme == "http")
            val login = Request.Builder().url(url).build()
            val cookie = loopback.newCall(login).execute().use { response ->
                check(response.code == 303) { "DSH Web login: HTTP ${response.code}" }
                val session = Cookie.parseAll(url, response.headers).first { it.matches(url) }
                "${session.name}=${session.value}"
            }
            val web = WritingWeb(origin, cookie)
            val health = web.request("health").post(ByteArray(0).toRequestBody()).build()
            loopback.newCall(health).execute().use { response ->
                check(response.code == 200) { "DSH Web health: HTTP ${response.code}" }
                JSONObject(checkNotNull(response.body).string()).requireReady()
            }
            return web
        }
    }

    private fun request(path: String) = Request.Builder().url("$origin/api/writing/$path")
        .header("Origin", origin).header("Cookie", cookie)

    suspend fun turn(
        input: String, trace: (String) -> Unit, publish: (ChatFile) -> Unit,
        mcp: suspend (String) -> String, send: suspend (String) -> String, log: (String) -> Unit,
    ): String {
        val frames = Channel<String>(128)
        val socket = loopback.newWebSocket(request("turn").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (frames.trySend(text).isFailure) {
                    frames.close(IOException("DSH queue full"))
                    webSocket.cancel()
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                frames.close(IOException("DSH closed: $code"))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close(IOException("DSH disconnected", t))
            }
        })
        var complete = false
        try {
            withTimeout(15000) { JSONObject(frames.receive()).requireReady() }
            withTimeout(120000) {
                for (chunk in writingChunks(input)) {
                    while (socket.queueSize() > 8L * 1024 * 1024) delay(10)
                    check(socket.send(chunk))
                }
            }
            while (true) {
                currentCoroutineContext().ensureActive()
                val row = JSONObject(frames.receive())
                val value = row.getString("value")
                when (row.getString("type")) {
                    "event" -> log(webEventLine(row))
                    "mcp" -> check(socket.send(mcp(value)))
                    "trace" -> trace(value)
                    "file" -> publish(JSONObject(value).asChatFile())
                    "request" -> check(socket.send(JSONObject(send(value)).toString()))
                    "answer" -> {
                        check(value.isNotBlank())
                        complete = true
                        return value
                    }
                    else -> { log(webEventLine(row)); error("DSH failed") }
                }
            }
        } finally {
            if (complete) socket.close(1000, null) else socket.cancel()
            frames.cancel()
        }
    }
}

// 大书稿不挤占 OkHttp 的 16 MiB 写队列，也不拆开 UTF-16 代理对。
internal fun writingChunks(input: String, limit: Int = 1024 * 1024): Sequence<String> = sequence {
    require(limit >= 2)
    if (input.length <= limit) yield(input) else {
        var start = 0
        while (start < input.length) {
            var end = minOf(start + limit, input.length)
            if (end < input.length && input[end - 1].isHighSurrogate()) end--
            yield((if (end == input.length) "=" else "+") + input.substring(start, end))
            start = end
        }
    }
}
