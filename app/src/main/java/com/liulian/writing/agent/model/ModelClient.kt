package com.liulian.writing

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class Route(
    val endpoint: String = "",
    val model: String = "",
    val key: String = "",
    val extra: String = "",
    val depth: String = "DEFAULT",
    val contextLimit: Int = 65536,
    val thinkingProtocol: String = ModelOption(model).protocol.name,
    val maxOutput: Int = 0,
    val vision: Boolean = true,
    val account: AccountSession? = null,
) {
    val configured get() = model.isNotBlank() && (account?.active ?: key.isNotBlank())
    override fun toString() = "Route(redacted)"

    fun url(): HttpUrl {
        val url = endpoint.trimEnd('/').toHttpUrlOrNull()
        require(
            url != null &&
                url.isHttps &&
                url.username.isEmpty() &&
                url.password.isEmpty() &&
                url.query == null &&
                url.fragment == null
        ) {
            "请填写 HTTPS 接口地址，不含查询参数或凭据"
        }
        if (account != null) {
            require(endpoint == account.kind.endpoint)
            when (account.kind) {
                LoginKind.DeepSeek -> return url.newBuilder().addPathSegments("anthropic/v1/messages").build()
                LoginKind.Codex -> return url.newBuilder().addPathSegment("responses").build()
                LoginKind.Go -> Unit
            }
        }
        return if (url.encodedPath.endsWith("/chat/completions")) url
        else url.newBuilder().addPathSegments("chat/completions").build()
    }
}

// 下一轮可以沿用已有连接，不必每次都重新握手。密钥和自定义请求头仍按本轮渠道填写。
internal val modelTransport by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.MINUTES)
        .build()
}

class ModelClient internal constructor(private val route: Route, transport: OkHttpClient, conversation: String? = null) {
    constructor(route: Route) : this(route, modelTransport)

    // 共用连接池和工作线程，但每轮单独排队。停止一轮不能取消别的写作或校对请求。
    private val http = transport.newBuilder().dispatcher(Dispatcher(transport.dispatcher.executorService)).build()
    private val url by lazy { route.url() }
    // 每轮会重建客户端。只发送固定长度的会话标识，不直接使用从备份导入的对话 ID。
    private val session = conversation?.let {
        java.util.UUID.nameUUIDFromBytes("durian:go:$it".toByteArray()).toString()
    } ?: java.util.UUID.randomUUID().toString()
    private val messages = if (route.account?.kind == LoginKind.DeepSeek) DeepSeekMessages() else null
    @Volatile
    var failure: String? = null
        private set

    fun stop() = http.dispatcher.cancelAll()

    @Volatile private var usageRejected = false

    suspend fun request(json: String, progress: (String) -> Unit): String = request(json, {}, progress)

    internal suspend fun request(json: String, reasoning: (String) -> Unit, progress: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            val login = route.account
            if (login == null) return@withContext chat(json, route.headers(), reasoning, progress)
            try {
                login.authorized(route) { grant ->
                    if (login.kind == LoginKind.Codex) CodexResponses.request(route, http, grant, json, reasoning, progress)
                    else chat(json, login.headers(grant, session), reasoning, progress)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.loginMessage() ?: failure ?: "账号请求失败，请检查网络或重新登录"
                failure = message
                throw IOException(message)
            }
        }

    private suspend fun chat(json: String, headers: Headers, reasoning: (String) -> Unit, progress: (String) -> Unit): String {
        val request = messages?.body(route, json) ?: route.body(json)
        if (route.account != null) request.put("model", route.model)
        val options = request.optJSONObject("stream_options") ?: JSONObject()
        val askUsage = messages == null && !usageRejected && !options.has("include_usage")
        if (askUsage) request.put("stream_options", options.put("include_usage", true))
        suspend fun send(canFallback: Boolean): String? {
            val body = request.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val call = http.newCall(Request.Builder().url(url).headers(headers).post(body).build())
            return awaitReply(call, json, progress, reasoning, canFallback)
        }
        return send(askUsage) ?: run {
            // 只撤回本次自动添加的参数。成功但无用量、网络失败或中途断流都不重发。
            usageRejected = true
            options.remove("include_usage")
            if (options.length() == 0) request.remove("stream_options")
            checkNotNull(send(false))
        }
    }

    private suspend fun awaitReply(
        call: Call,
        json: String,
        progress: (String) -> Unit,
        reasoning: (String) -> Unit,
        canFallback: Boolean,
    ): String? = suspendCancellableCoroutine { future ->
        future.invokeOnCancellation { call.cancel() }
        if (!future.isActive) return@suspendCancellableCoroutine
        fun fail(msg: String) {
            failure = msg
            future.resumeWithException(IOException(msg))
        }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = fail("无法连接模型，请检查网络和接口地址")

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (canFallback && (it.code == 400 || it.code == 422)) {
                            val reason = runCatching { response.peekBody(4096).string().lowercase() }.getOrNull().orEmpty()
                            if ("stream_options" in reason || "include_usage" in reason) return future.resume(null)
                        }
                        if (route.account != null && it.code == 401) return future.resumeWithException(AccountRejected())
                        if (!it.isSuccessful)
                            return fail(
                                when (it.code) {
                                    401,
                                    403 -> if (route.account == null) "授权失败，请检查 API Key 和模型权限" else "请检查账号套餐和模型权限"
                                    402 -> "模型账户余额不足"
                                    429 -> "请求过于频繁，请稍后再试"
                                    413 -> "模型请求过大，请减少附件或参考内容"
                                    400,
                                    415,
                                    422 ->
                                        if ("jpeg;base64," in json) "模型拒绝图片请求（HTTP ${it.code}），请检查视觉与工具调用支持，或移除附件"
                                        else "请求失败（HTTP ${it.code}），请检查模型名称和工具调用支持"
                                    else -> "请求失败（HTTP ${it.code}），请检查模型名称和工具调用支持"
                                }
                            )
                        try {
                            val stream = it.body ?: error("响应为空")
                            if (messages != null) {
                                val result = messages.read(stream.source(), { if (future.isActive) reasoning(it) },
                                    { if (future.isActive) progress(it) })
                                return future.resume(result)
                            }
                            if (stream.contentType()?.subtype == "json") {
                                val raw = stream.string()
                                val choice = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                                val message = choice?.optJSONObject("message")
                                ((message?.opt("reasoning_content") as? String) ?: (message?.opt("reasoning") as? String))
                                    ?.let { reasoning(it.extractEnds(16000)) }
                                (message?.opt("content") as? String)?.let(progress)
                                check(choice?.optString("finish_reason") !in setOf("length", "content_filter"))
                                return future.resume(raw)
                            }
                            val parts = CompletionStream().apply { onReasoning = reasoning }
                            val reader = stream.source()
                            var done = false
                            try {
                                // finish_reason 后面可能还有用量，收到 [DONE] 就结束，不等服务端关连接。
                                while (future.isActive) {
                                    val line = reader.readUtf8Line() ?: break
                                    if (!line.startsWith("data:")) continue
                                    val data = line.substring(if (line.startsWith("data: ")) 6 else 5).trim()
                                    if (data == "[DONE]") {
                                        done = true
                                        break
                                    }
                                    if (data.isNotEmpty()) parts.push(data, progress)
                                }
                            } finally {
                                // 也照顾只发 [DONE] 的渠道和中途断线的草稿，取消后不再推送。
                                if (future.isActive) parts.flush(progress)
                            }
                            if (future.isActive) future.resume(parts.result(done))
                        } catch (e: LoginProblem) {
                            fail(e.message ?: "DeepSeek 未完成回复")
                        } catch (_: Exception) {
                            fail("回复中断或格式不兼容，请重试")
                        }
                    }
                }
            }
        )
    }
}
