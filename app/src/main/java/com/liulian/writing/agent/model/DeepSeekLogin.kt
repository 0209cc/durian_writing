package com.liulian.writing

import android.content.Context
import android.os.Build
import java.io.IOException
import java.math.RoundingMode
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Native DSH account adapter. Platform grants are never API keys or browser cookies. */
internal object DeepSeekLogin {
    const val ENDPOINT = "https://api.deepseek.com"
    const val HARNESS_VERSION = "0.3.0-rc.3"
    private const val PLATFORM = "https://platform.deepseek.com"
    private const val AUTH = "/auth-api/v0/dsh/"
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS).build()
    private val models = listOf(
        ModelOption("deepseek-flash", "DeepSeek-V4.1-Flash", 1_048_576, Thinking.DeepSeek),
        ModelOption("deepseek-v4-pro", "DeepSeek-V4-Pro", 1_048_576, Thinking.DeepSeek, vision = false),
    )

    internal fun headers(grant: JSONObject) = Headers.headersOf("x-dsh-auth-token", token(grant),
        "x-client-platform", "web", "x-client-version", HARNESS_VERSION, "User-Agent", "DurianWriting/${BuildConfig.VERSION_NAME}")

    internal fun catalog(data: JSONObject): List<ModelOption> {
        val list = data.getJSONArray("data")
        return (0 until list.length()).mapNotNull { index ->
            val row = list.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").takeIf { it.length in 1..200 && it.none(Char::isISOControl) } ?: return@mapNotNull null
            val known = models.find { it.id == id }
            if (row.optJSONObject("api_capabilities")?.optJSONObject("anthropic_messages") == null && known == null)
                return@mapNotNull null
            val output = row.optJSONArray("output_modalities")
            if (output != null && (0 until output.length()).none { output.optString(it) == "text" }) return@mapNotNull null
            val inputs = row.optJSONArray("input_modalities")
            val vision = inputs?.let { (0 until it.length()).any { pos -> it.optString(pos) == "image" } } ?: known?.vision ?: false
            val limit = row.optInt("context_window", known?.contextLimit ?: 1_000_000).coerceIn(8192, 2_000_000)
            ModelOption(id, (row.opt("name") as? String)?.take(120) ?: known?.title.orEmpty(), limit, Thinking.DeepSeek,
                row.optInt("max_output_tokens").takeIf { it in 1 until limit } ?: 0, vision)
        }.distinctBy { it.id }
    }

    private fun availableModels(grant: JSONObject): List<ModelOption> = try {
        val request = Request.Builder().url("$ENDPOINT/models").headers(headers(grant)).build()
        client.newCall(request).execute().use {
            if (it.code == 401) throw AccountRejected()
            check(it.isSuccessful)
            val source = checkNotNull(it.body).source()
            check(!source.request(1024L * 1024 + 1))
            catalog(JSONObject(source.readUtf8())).ifEmpty { models }
        }
    } catch (e: AccountRejected) { throw e } catch (_: Exception) { models }

    private fun request(path: String, payload: JSONObject? = null, token: String? = null): JSONObject {
        val request = Request.Builder().url(PLATFORM + path)
            .header("User-Agent", "DurianWriting/${BuildConfig.VERSION_NAME}")
            .header("x-client-platform", "web").header("x-client-version", HARNESS_VERSION)
            .header("x-client-bundle-id", "").header("x-client-locale", "zh_CN")
            .header("x-client-timezone-offset", (TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000).toString())
        if (token != null) request.header("x-dsh-auth-token", token)
        if (payload != null) request.post(payload.toString().toRequestBody("application/json".toMediaType()))
        client.newCall(request.build()).execute().use { response ->
            if (response.code == 401 && token != null) throw AccountRejected()
            if (!response.isSuccessful) throw LoginProblem("DeepSeek 服务暂不可用（HTTP ${response.code}）")
            val source = checkNotNull(response.body).source()
            check(!source.request(65537L))
            val envelope = JSONObject(source.readUtf8())
            if (token != null && envelope.optInt("code") == 40003) throw AccountRejected()
            val data = envelope.optJSONObject("data")
            if (envelope.optInt("code", -1) != 0 || data == null || data.optInt("biz_code", -1) != 0)
                throw LoginProblem("DeepSeek 未接受请求，请稍后重新登录")
            return data.optJSONObject("biz_data") ?: JSONObject()
        }
    }

    internal fun platformPage(value: String, path: String): HttpUrl = value.toHttpUrl().also {
        require(it.isHttps && it.host == "platform.deepseek.com" && it.port == 443 && it.encodedPath == path &&
            it.username.isEmpty() && it.password.isEmpty() && it.fragment == null)
    }

    suspend fun signIn(context: Context, open: (String) -> Unit): LoginResult = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("dsh-install", Context.MODE_PRIVATE)
        val device = prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("id", it).commit())
        }
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val random = SecureRandom()
        fun nonce() = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
        val verifier = nonce()
        val state = nonce()
        val challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        BrowserReturn("/oauth/callback", state).use { listener ->
            val init = request(AUTH + "auth_init", JSONObject().put("code_challenge", challenge)
                .put("code_challenge_method", "S256").put("state", state).put("redirect_uri", listener.redirect)
                .put("locale", "zh_CN").put("login_source", "web"))
            val id = init.getString("authorize_id")
            try {
                val signedIn = withTimeout(init.getLong("expires_in").coerceAtMost(600) * 1000L) {
                    ensureActive()
                    open(platformPage(init.getString("authorize_url"), "/dsh/authorize").toString())
                    listener.receive { callback ->
                        val result = request(AUTH + "auth_exchange", JSONObject()
                            .put("code", callback.toHttpUrl().queryParameter("code"))
                            .put("code_verifier", verifier).put("redirect_uri", listener.redirect)
                            .put("device_id", device).put("device_model", "android-${Build.SUPPORTED_ABIS.first()}")
                            .put("os_version", "Android ${Build.VERSION.RELEASE}"))
                        val complete = platformPage(result.getString("authorized_url"), "/dsh/authorized")
                            .newBuilder().setQueryParameter("login_source", "web").build()
                        val grant = JSONObject().put("issuer", PLATFORM).put("token", result.getString("token"))
                        token(grant)
                        ensureActive()
                        profile(result.optJSONObject("user"), LoginResult(grant, models)) to complete.toString()
                    }
                }
                listener.close()
                signedIn.copy(models = availableModels(signedIn.grant))
            } catch (e: Exception) {
                val body = JSONObject().put("authorize_id", id).put("code_verifier", verifier)
                runCatching { request(AUTH + "auth_cancel", body) }
                throw e
            }
        }
    }

    internal fun token(grant: JSONObject): String {
        require(grant.getString("issuer") == PLATFORM)
        return grant.getString("token").also { value ->
            require(value.isNotEmpty() && !value.startsWith("dsh_mock_") && value.all { it.code in 33..126 })
        }
    }

    private fun profile(user: JSONObject?, previous: LoginResult): LoginResult {
        if (user == null) return previous
        val id = user.optJSONObject("id_profile")
        return previous.copy(name = (id?.opt("name") as? String).orEmpty().take(80),
            avatar = (id?.opt("picture") as? String).orEmpty().take(4096))
    }

    internal fun wallets(data: JSONObject): String {
        fun amounts(key: String): String {
            val list = data.optJSONArray(key) ?: return ""
            return (0 until list.length()).mapNotNull { i ->
                val wallet = list.optJSONObject(i) ?: return@mapNotNull null
                val symbol = when (wallet.optString("currency")) {
                    "CNY" -> "¥"
                    "USD" -> "$"
                    else -> return@mapNotNull null
                }
                val value = wallet.optString("balance").takeIf { it.length <= 64 }?.toBigDecimalOrNull()
                    ?.takeIf { it.scale() in -32..64 } ?: return@mapNotNull null
                symbol + value.setScale(2, RoundingMode.HALF_UP).toPlainString()
            }.joinToString(" / ")
        }
        return listOfNotNull(amounts("normal_wallets").takeIf { it.isNotBlank() }?.let { "余额 $it" },
            amounts("bonus_wallets").takeIf { it.isNotBlank() }?.let { "赠金 $it" }).joinToString(" · ")
    }

    suspend fun details(previous: LoginResult): LoginResult = withContext(Dispatchers.IO) {
        val token = token(previous.grant)
        fun query(path: String): JSONObject? = try { request(path, token = token) }
            catch (e: AccountRejected) { throw e } catch (_: Exception) { null }
        val user = async { query("/auth-api/v0/users/current") }
        val summary = async { query("/api/v0/users/get_user_summary") }
        profile(user.await(), previous).copy(balance = summary.await()?.let(::wallets).orEmpty())
    }

    suspend fun revoke(grant: JSONObject) = withContext(Dispatchers.IO) {
        request("/auth-api/v0/users/logout", JSONObject(), token(grant))
    }
}
