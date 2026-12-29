package com.liulian.writing

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal class GoExpired : IOException("OpenCode Go 登录已失效，请重新登录")

internal class GoLoginError(message: String) : IOException(message)

internal object GoLogin {
    const val ENDPOINT = "https://opencode.ai/inference/go/openai/v1"
    private val flow by lazy { GoDeviceFlow(modelTransport) }

    suspend fun signIn(open: (String) -> Unit, showCode: (String) -> Unit): LoginResult = flow.signIn(open, showCode)

    suspend fun refresh(grant: JSONObject, force: Boolean = false): JSONObject = flow.refresh(grant, force)
}

// OpenCode Console Device Flow：https://github.com/anomalyco/opencode-console-cli/blob/dev/src/console-client.ts
internal class GoDeviceFlow(
    transport: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val http = transport.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS).build()
    private val console = "https://opencode.ai/console/".toHttpUrl()

    suspend fun signIn(open: (String) -> Unit, showCode: (String) -> Unit): LoginResult {
        val device = post("code", JSONObject().put("supports_org_scope", true))
        val deviceCode = device.required("device_code")
        val userCode = device.required("user_code")
        val deadline = now() + device.lifetime()
        var interval = device.optLong("interval", 5).takeIf { it in 1L..3600L }?.times(1000) ?: invalid()
        val basic = verificationUrl(device.required("verification_uri"))
        val link = if (device.isNull("verification_uri_complete")) basic
            else verificationUrl(device.required("verification_uri_complete"))
        showCode(userCode)
        open(link)
        val fields = JSONObject().put("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .put("device_code", deviceCode)
        while (true) {
            pause(minOf(interval, (deadline - now()).coerceAtLeast(0)))
            currentCoroutineContext().ensureActive()
            if (now() >= deadline) expiredCode()
            val result = post("token", fields)
            when (result.optString("error")) {
                "authorization_pending" -> continue
                "slow_down" -> interval += 5000
                "access_denied" -> throw GoLoginError("已拒绝 OpenCode Go 登录授权")
                "expired_token" -> expiredCode()
                "" -> return account(credentials(result))
                else -> throw GoLoginError("OpenCode Go 授权失败，请重新登录")
            }
        }
    }

    private fun verificationUrl(value: String): String {
        val url = console.resolve(value) ?: invalid()
        if (!url.isHttps || url.host != console.host || url.port != console.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.encodedPath != "/console/device") invalid()
        return url.toString()
    }

    // 刷新令牌只可使用一次，调用方持锁刷新并保存轮换后的整份凭据。
    suspend fun refresh(grant: JSONObject, force: Boolean): JSONObject {
        if (!force && grant.optLong("expires_at") > now() + 60_000 && grant.text("access_token").isNotEmpty()) return grant
        val refresh = grant.text("refresh_token").ifEmpty { throw GoExpired() }
        val result = post("token", JSONObject().put("grant_type", "refresh_token").put("refresh_token", refresh))
        return when (result.optString("error")) {
            "" -> credentials(result)
            "invalid_grant", "invalid_token", "expired_token", "access_denied" -> throw GoExpired()
            else -> throw GoLoginError("暂时无法刷新 OpenCode Go 登录，请稍后再试")
        }
    }

    private fun credentials(result: JSONObject) = JSONObject()
        .put("access_token", result.required("access_token"))
        .put("refresh_token", result.required("refresh_token"))
        .put("expires_at", now() + result.lifetime())

    // 公共推理目录也会列出未订阅的模型，这里只取登录工作区实际开放的 Go 模型。
    private suspend fun account(grant: JSONObject): LoginResult {
        val request = Request.Builder().url("${console}api/v1/models")
            .header("Authorization", "Bearer ${grant.required("access_token")}")
        val catalog = send(request, catalog = true)
        val go = catalog.optJSONObject("opencode-go") ?: throw GoLoginError("此工作区未开通 OpenCode Go，请选择已订阅的工作区")
        val models = go.optJSONObject("models") ?: invalid()
        val options = models.keys().asSequence().mapNotNull { key ->
            val item = models.optJSONObject(key) ?: return@mapNotNull null
            val id = item.text("id").ifEmpty { key }
            if (item.text("type") != "chat" || id.length !in 1..200 || id.any(Char::isISOControl)) return@mapNotNull null
            val input = item.optJSONObject("modalities")?.optJSONArray("input")
            val limit = item.optJSONObject("limit")
            val context = limit?.optInt("context")?.takeIf { it > 0 }?.coerceIn(8192, 2_000_000) ?: 65536
            ModelOption(
                id = id,
                alias = item.text("name"),
                contextLimit = context,
                maxOutput = limit?.optInt("output")?.takeIf { it in 1 until context } ?: 0,
                vision = input != null && (0 until input.length()).any { input.optString(it).startsWith("image/") },
            )
        }.distinctBy { it.id }.sortedBy { it.id }.toList()
        if (options.isEmpty()) throw GoLoginError("此工作区没有可用的 OpenCode Go 对话模型")
        return LoginResult(grant, options, name = go.text("name"))
    }

    private suspend fun post(path: String, fields: JSONObject): JSONObject {
        val json = fields.put("client_id", "durian-writing").toString()
        return send(Request.Builder().url("${console}auth/device/$path").post(json.toRequestBody("application/json".toMediaType())))
    }

    private suspend fun send(request: Request.Builder, catalog: Boolean = false): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request.header("Accept", "application/json").header("User-Agent", "DurianWriting/1.0").build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    continuation.resumeWithException(GoLoginError("无法连接 OpenCode Go，请检查网络后重试"))

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { read(it, catalog) }
                    } catch (e: Exception) {
                        // 不把响应正文、解析异常或凭据带入提示和日志。
                        return continuation.resumeWithException(
                            if (e is GoExpired || e is GoLoginError) e else GoLoginError("OpenCode Go 返回的数据无效，请稍后重试")
                        )
                    }
                    continuation.resumeWith(Result.success(result))
                }
            })
        }

    private fun read(response: Response, catalog: Boolean): JSONObject {
        if (response.code == 401) throw GoExpired()
        if (response.code == 403 && catalog) throw GoLoginError("当前账户没有读取 OpenCode Go 模型的权限")
        if (!response.isSuccessful && (catalog || response.code != 400)) {
            throw GoLoginError("OpenCode Go 请求失败（HTTP ${response.code}），请稍后重试")
        }
        val source = response.body?.source() ?: invalid()
        if (source.request(if (catalog) 4L * 1024 * 1024 else 64L * 1024)) invalid()
        val json = JSONObject(source.readUtf8())
        if (!response.isSuccessful && json.text("error").isEmpty()) invalid()
        return json
    }

    private fun JSONObject.text(key: String) = (opt(key) as? String)?.trim().orEmpty()
    private fun JSONObject.required(key: String) = text(key).takeIf { it.isNotEmpty() && it.none(Char::isISOControl) } ?: invalid()
    private fun JSONObject.lifetime() = optLong("expires_in").takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.times(1000) ?: invalid()
    private fun invalid(): Nothing = throw GoLoginError("OpenCode Go 返回的数据无效，请稍后重试")
    private fun expiredCode(): Nothing = throw GoLoginError("OpenCode Go 授权码已过期，请重新登录")
}
