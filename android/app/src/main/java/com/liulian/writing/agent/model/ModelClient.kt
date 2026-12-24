package com.liulian.writing

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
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
) {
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
        return if (url.encodedPath.endsWith("/chat/completions")) url
        else url.newBuilder().addPathSegments("chat/completions").build()
    }
}

class ModelClient(private val route: Route) {
    private val http =
        OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.MINUTES)
            .build()
    @Volatile
    var failure: String? = null
        private set

    fun stop() = http.dispatcher.cancelAll()

    suspend fun request(json: String, progress: (String) -> Unit): String = suspendCancellableCoroutine { future ->
        val request = route.body(json)
        val url = route.url()
        if (url.host in setOf("api.openai.com", "api.deepseek.com"))
            request.put("stream_options", JSONObject().put("include_usage", true))
        val body = request.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val call = http.newCall(Request.Builder().url(url).headers(route.headers()).post(body).build())
        future.invokeOnCancellation { call.cancel() }
        fun fail(msg: String) {
            failure = msg
            future.resumeWithException(IOException(msg))
        }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = fail("无法连接模型，请检查网络和接口地址")

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!it.isSuccessful)
                            return fail(
                                when (it.code) {
                                    401,
                                    403 -> "授权失败，请检查 API Key 和模型权限"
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
                            if (stream.contentType()?.subtype == "json") return future.resume(stream.string())
                            val parts = CompletionStream()
                            val reader = stream.source()
                            var done = false
                            while (future.isActive) {
                                val line = reader.readUtf8Line() ?: break
                                if (!line.startsWith("data:")) continue
                                val data = line.substring(5).trim()
                                if (data == "[DONE]") {
                                    done = true
                                    break
                                }
                                if (data.isNotEmpty()) parts.push(data, progress)
                            }
                            future.resume(parts.result(done))
                        } catch (_: Exception) {
                            fail("回复中断或格式不兼容，请重试")
                        }
                    }
                }
            }
        )
    }
}
