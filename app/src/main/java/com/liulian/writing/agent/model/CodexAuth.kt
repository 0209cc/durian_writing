package com.liulian.writing

import android.content.Context
import java.io.IOException
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

internal open class CodexFailure(message: String) : IOException(message)
internal class CodexUnauthorized : CodexFailure("ChatGPT 授权已失效，请重新登录")
internal class CodexExpired : CodexFailure("ChatGPT 登录已过期，请重新登录")

// 不把上游错误、JSON 解析异常、回调地址或网络异常传给界面；它们可能带有令牌或书稿。
internal suspend fun <T> Call.codexResult(fallback: String, read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) =
                continuation.resumeWithException(CodexFailure("无法连接 OpenAI，请检查网络后重试"))

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    Result.success(response.use(read))
                } catch (failure: Exception) {
                    Result.failure(failure as? CodexFailure ?: CodexFailure(fallback))
                }
                continuation.resumeWith(result)
            }
        })
    }

internal fun Response.codexJson(limit: Long = 256 * 1024): JSONObject {
    val stream = checkNotNull(body).source()
    check(!stream.request(limit + 1))
    return JSONObject(stream.readUtf8())
}

// Sign in with ChatGPT: https://developers.openai.com/siwc/token-sharing-open-source
internal object CodexAuth {
    const val ENDPOINT = "https://api.openai.com/v1"
    private val oauth by lazy {
        CodexOAuth(modelTransport.newBuilder().callTimeout(20, TimeUnit.SECONDS).build())
    }

    suspend fun signIn(context: Context, open: (String) -> Unit, previous: JSONObject? = null): LoginResult =
        withContext(Dispatchers.IO) {
            // 每个安装随机生成一个标识；不用设备号或帐号做标识。令牌只交由加密凭据库保存。
            val prefs = context.getSharedPreferences("codex-host", Context.MODE_PRIVATE)
            val host = synchronized(this@CodexAuth) {
                prefs.getString("id", null) ?: "urn:uuid:${UUID.randomUUID()}".also {
                    if (!prefs.edit().putString("id", it).commit()) throw CodexFailure("无法保存 ChatGPT 登录标识")
                }
            }
            oauth.authorize(host, previous) { state, build -> browserCode(open, "/auth/callback", state, build) }
        }

    suspend fun refresh(grant: JSONObject, force: Boolean = false) = oauth.refresh(grant, force)

    suspend fun revoke(grant: JSONObject) = oauth.revoke(grant)

    fun bearer(grant: JSONObject): String {
        val scopes = grant.optString("scope").split(' ')
        if ("resource.invoke" !in scopes || "chatgpt.tokens.use.direct" !in scopes)
            throw CodexFailure("未获得 ChatGPT 套餐使用权限，请重新授权")
        val token = grant.opt("access_token") as? String ?: throw CodexExpired()
        if (token.startsWith("sk-") || !token.matches(Regex("[a-zA-Z0-9._~+/\\-]+=*"))) throw CodexExpired()
        return "Bearer $token"
    }
}

private const val ISSUER = "https://auth.openai.com"
private const val DYNAMIC = "dynamic_agent_client"
private const val SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
private const val INVALID = "无法验证 ChatGPT 登录信息，请重试"
private const val REVOKE = "未能确认撤销授权，请在 ChatGPT 设置中断开连接"

private fun String.digest() = MessageDigest.getInstance("SHA-256").digest(toByteArray())
private fun ByteArray.base64() = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
private fun String.decode() = Base64.getUrlDecoder().decode(this)
private fun JSONObject.required(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() } ?: throw CodexFailure(INVALID)

internal class CodexOAuth(transport: OkHttpClient) {
    private val http = transport.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build()
    private val random = SecureRandom()
    private fun secret() = ByteArray(32).also(random::nextBytes).base64()

    suspend fun authorize(
        host: String,
        previous: JSONObject?,
        browser: suspend (state: String, url: (String) -> String) -> String,
    ): LoginResult {
        val state = secret()
        val nonce = secret()
        val verifier = secret()
        val existing = previous?.required("client_id")
        lateinit var redirect: String
        val callback = browser(state) { uri ->
            redirect = uri
            "$ISSUER/api/accounts/authorize".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", existing ?: DYNAMIC)
                .apply { if (existing == null) addQueryParameter("agent_name_hint", "Durian Writing") }
                .addQueryParameter("ext_agent_host_id", host)
                .addQueryParameter("response_type", "code")
                .addQueryParameter("redirect_uri", uri)
                .addQueryParameter("scope", SCOPE)
                .addQueryParameter("resource", CodexAuth.ENDPOINT)
                .addQueryParameter("state", state)
                .addQueryParameter("nonce", nonce)
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("code_challenge", verifier.digest().base64())
                .build().toString()
        }.toHttpUrl()
        val client = if ("client_id" in callback.queryParameterNames) callback.queryParameter("client_id") else existing
        val code = callback.queryParameter("code")
        if (callback.newBuilder().query(null).build().toString() != redirect ||
            callback.queryParameterValues("state") != listOf(state) || callback.queryParameterValues("code").size != 1 ||
            "error" in callback.queryParameterNames || code.isNullOrBlank() ||
            callback.queryParameterValues("client_id").size > 1 || client == null || client == DYNAMIC ||
            !client.matches(Regex("[a-zA-Z0-9._~-]{1,512}")) || (existing != null && client != existing))
            throw CodexFailure("ChatGPT 授权未完成，请重新登录")

        val response = exchange(client, FormBody.Builder().add("grant_type", "authorization_code")
            .add("code", code).add("code_verifier", verifier).add("redirect_uri", redirect))
        val grant = validate(response, client, nonce, previous, refreshing = false)
        val models = http.newCall(Request.Builder().url("${CodexAuth.ENDPOINT}/models")
            .header("Authorization", CodexAuth.bearer(grant)).header("Accept", "application/json").build())
            .codexResult("ChatGPT 模型列表格式不兼容") { reply ->
                if (!reply.isSuccessful) throw CodexFailure("未能获取 ChatGPT 模型（HTTP ${reply.code}），请检查套餐权限")
                codexModels(reply.codexJson(4L * 1024 * 1024))
            }
        if (models.isEmpty()) throw CodexFailure("当前 ChatGPT 帐号没有可用模型，请检查套餐和授权")
        return LoginResult(grant, models, name = grant.optString("email"))
    }

    private suspend fun exchange(client: String, form: FormBody.Builder, refreshing: Boolean = false): JSONObject {
        val body = form.add("resource", CodexAuth.ENDPOINT).add("client_id", client).build()
        val request = Request.Builder().url("$ISSUER/api/accounts/oauth/token").header("Accept", "application/json").post(body).build()
        return http.newCall(request).codexResult(INVALID) { reply ->
            if (reply.code == 200) {
                try {
                    reply.codexJson()
                } catch (_: Exception) {
                    if (refreshing) throw CodexExpired() else throw CodexFailure(INVALID)
                }
            } else {
                val error = runCatching { reply.codexJson().optString("error") }.getOrNull()
                if (refreshing && error in setOf("invalid_grant", "invalid_client", "invalid_refresh_token", "token_expired",
                        "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused")) throw CodexExpired()
                throw CodexFailure("ChatGPT 授权失败（HTTP ${reply.code}），请稍后重试")
            }
        }
    }

    suspend fun refresh(grant: JSONObject, force: Boolean): JSONObject {
        val refresh = grant.opt("refresh_token") as? String
        val remaining = grant.optLong("expires_at") - System.currentTimeMillis()
        if (!force && remaining > (if (refresh == null) 0L else 60_000L)) return grant
        if (refresh.isNullOrBlank()) throw CodexExpired()
        val client = grant.required("client_id")
        val reply = exchange(client, FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh), true)
        // 一旦轮换成功就不能重放旧 refresh_token；即使新凭据校验失败也必须要求重新登录。
        return try {
            validate(reply, client, grant.required("nonce"), grant, refreshing = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw CodexExpired()
        }
    }

    private suspend fun validate(body: JSONObject, client: String, nonce: String, previous: JSONObject?, refreshing: Boolean): JSONObject {
        val seconds = (body.opt("expires_in") as? Number)?.toString()?.toLongOrNull() ?: throw CodexFailure(INVALID)
        val now = System.currentTimeMillis()
        val scope = if (refreshing && !body.has("scope")) previous!!.required("scope") else body.required("scope")
        val refresh = if (body.has("refresh_token")) body.required("refresh_token") else null
        if (!body.required("token_type").equals("Bearer", true) || seconds !in 1..(Long.MAX_VALUE - now) / 1000 ||
            ("offline_access" in scope.split(' ') && refresh == null) ||
            (refreshing && (refresh == null || refresh == previous!!.required("refresh_token")))) throw CodexFailure(INVALID)
        val grant = JSONObject().put("access_token", body.required("access_token")).put("refresh_token", refresh)
            .put("client_id", client).put("nonce", nonce).put("scope", scope).put("expires_at", now + seconds * 1000)
        CodexAuth.bearer(grant)
        val identity = if (refreshing && !body.has("id_token")) previous!! else {
            val jwt = body.required("id_token")
            http.newCall(Request.Builder().url("$ISSUER/.well-known/jwks.json").build()).codexResult(INVALID) { reply ->
                check(reply.code == 200)
                verifyIdentity(jwt, reply.codexJson().getJSONArray("keys"), grant, refreshing)
            }
        }
        val subject = identity.required("sub")
        if (previous != null && subject != previous.required("sub")) throw CodexFailure(INVALID)
        return grant.put("sub", subject).put("email", identity.opt("email") as? String ?: previous?.optString("email"))
    }

    private fun verifyIdentity(jwt: String, keys: JSONArray, grant: JSONObject, refreshing: Boolean): JSONObject {
        val parts = jwt.split('.')
        check(parts.size == 3 && parts.all { it.matches(Regex("[a-zA-Z0-9_-]+")) })
        val header = JSONObject(String(parts[0].decode(), Charsets.UTF_8))
        check(header.required("alg") == "RS256" && !header.has("crit") && !header.has("b64"))
        val kid = header.required("kid")
        val key = (0 until keys.length()).map { keys.getJSONObject(it) }.single { it.optString("kid") == kid }
        check(key.required("kty") == "RSA" && key.optString("alg", "RS256") == "RS256" && key.optString("use", "sig") == "sig")
        if (key.has("key_ops")) {
            val ops = key.getJSONArray("key_ops")
            check((0 until ops.length()).any { ops.optString(it) == "verify" })
        }
        val spec = RSAPublicKeySpec(BigInteger(1, key.required("n").decode()), BigInteger(1, key.required("e").decode()))
        val signature = Signature.getInstance("SHA256withRSA")
        signature.initVerify(KeyFactory.getInstance("RSA").generatePublic(spec))
        signature.update("${parts[0]}.${parts[1]}".toByteArray())
        check(signature.verify(parts[2].decode()))
        val claims = JSONObject(String(parts[1].decode(), Charsets.UTF_8))
        val client = grant.required("client_id")
        val audience = claims.optJSONArray("aud")?.let { list -> List(list.length()) { list.get(it) as String } }
            ?: listOf(claims.required("aud"))
        check(claims.required("iss") == ISSUER && client in audience && audience.none(String::isBlank))
        if (audience.size > 1 || claims.has("azp")) check(claims.required("azp") == client)
        val now = System.currentTimeMillis() / 1000
        fun time(key: String) = (claims.get(key) as Number).toDouble().also { check(it.isFinite()) }
        check(time("exp") > now && time("iat") <= now + 5 && (!claims.has("nbf") || time("nbf") <= now + 5))
        if (!refreshing || claims.has("nonce")) check(claims.required("nonce") == grant.required("nonce"))
        if (claims.has("at_hash")) check(claims.required("at_hash") == grant.required("access_token").digest().copyOf(16).base64())
        return claims
    }

    suspend fun revoke(grant: JSONObject) {
        val refresh = grant.opt("refresh_token") as? String ?: return
        val discovery = Request.Builder().url("$ISSUER/.well-known/openid-configuration").build()
        val endpoint = http.newCall(discovery).codexResult(REVOKE) { response ->
            check(response.code == 200)
            val metadata = response.codexJson()
            check(metadata.optString("issuer") == ISSUER)
            metadata.getString("revocation_endpoint").toHttpUrl().also {
                check(it.isHttps && it.host == "auth.openai.com" && it.port == 443 && it.username.isEmpty() &&
                    it.password.isEmpty() && it.fragment == null)
            }
        }
        val form = FormBody.Builder().add("client_id", grant.required("client_id")).add("token", refresh)
            .add("token_type_hint", "refresh_token").build()
        http.newCall(Request.Builder().url(endpoint).post(form).build()).codexResult(REVOKE) { check(it.code == 200) }
    }
}

internal fun codexModels(catalog: JSONObject): List<ModelOption> {
    val rows = catalog.getJSONArray("models")
    return (0 until rows.length()).asSequence().mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val id = row.opt("slug") as? String ?: return@mapNotNull null
        if (row.optString("visibility") != "list" || id.isBlank() || id.length > 200 || id.any(Char::isISOControl))
            return@mapNotNull null
        val modalities = row.optJSONArray("input_modalities")
        val levels = row.optJSONArray("supported_reasoning_levels")?.let { list ->
            (0 until list.length()).mapNotNull { j ->
                val effort = list.optJSONObject(j)?.optString("effort")
                Thinking.Effort.levels().find { it.name.lowercase() == effort }
            }.toSet().ifEmpty { null }
        }
        ModelOption(id, alias = row.opt("display_name") as? String ?: "",
            contextLimit = row.optInt("context_window").takeIf { it in 8192..2_000_000 } ?: 65536,
            thinking = if (levels == null) Thinking.None else Thinking.Effort, levels = levels,
            vision = modalities != null && (0 until modalities.length()).any { modalities.optString(it) == "image" })
    }.distinctBy { it.id }.take(2000).toList()
}
