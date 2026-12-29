package com.liulian.writing

import androidx.compose.runtime.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import org.json.JSONObject

internal enum class LoginKind(val id: String, val title: String, val endpoint: String, val hint: String) {
    DeepSeek("login:deepseek", "DeepSeek", DeepSeekLogin.ENDPOINT, "开放平台账号"),
    Codex("login:codex", "OpenAI Codex", CodexAuth.ENDPOINT, "ChatGPT 官方订阅"),
    Go("login:go", "OpenCode Go", GoLogin.ENDPOINT, "OpenCode 工作区订阅"),
}

internal data class LoginResult(
    val grant: JSONObject, val models: List<ModelOption>, val name: String = "", val avatar: String = "", val balance: String = "",
) {
    override fun toString() = "LoginResult(redacted)"
    fun provider(kind: LoginKind) = Provider(kind.id, kind.title, kind.endpoint, models,
        account = AccountSession(kind, grant, name, avatar))
}

internal class AccountRejected : IOException("账号授权已失效，请重新登录")
internal fun Exception.loginMessage(): String? = when (this) {
    is AccountRejected, is GoExpired, is GoLoginError, is CodexFailure, is LoginProblem -> message
    is TimeoutCancellationException -> "登录超时，请重新登录"
    else -> null
}

// 只有加密模型库保存授权。Route 持有原会话的引用，注销或换号后旧任务不能借用新账号。
class AccountSession internal constructor(
    internal val kind: LoginKind, private var grant: JSONObject, internal val name: String, internal val avatar: String,
) {
    internal var active by mutableStateOf(true)
        private set
    private val refreshLock = Mutex()
    internal var persist: (suspend () -> Unit)? = null
    internal fun detach() { active = false; persist = null }
    internal fun encode() = JSONObject().put("kind", kind.id).put("grant", grant).put("name", name).put("avatar", avatar)
        .put("active", active)
    internal companion object {
        fun decode(data: JSONObject) = AccountSession(LoginKind.entries.first { it.id == data.getString("kind") },
            data.getJSONObject("grant"), data.optString("name"), data.optString("avatar")).apply {
            active = data.optBoolean("active", true)
        }
    }

    internal suspend fun details(models: List<ModelOption>): LoginResult {
        check(kind == LoginKind.DeepSeek && active)
        return try {
            DeepSeekLogin.details(LoginResult(grant, models, name, avatar))
        } catch (e: AccountRejected) {
            refreshLock.withLock { invalidate(grant) }
            throw e
        }
    }

    internal suspend fun revoke() = refreshLock.withLock {
        when (kind) {
            LoginKind.DeepSeek -> DeepSeekLogin.revoke(grant)
            LoginKind.Codex -> CodexAuth.revoke(grant)
            LoginKind.Go -> Unit // Console 设备授权在工作区管理，本机只移除凭据。
        }
    }

    private suspend fun invalidate(rejected: JSONObject) {
        if (grant !== rejected || !active) return
        active = false
        persist?.invoke()
    }

    private suspend fun credential(rejected: JSONObject? = null): JSONObject = refreshLock.withLock {
        if (!active) throw AccountRejected()
        if (rejected != null && rejected !== grant) return@withLock grant
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                val next = when (kind) {
                    LoginKind.DeepSeek -> if (rejected == null) grant else throw AccountRejected()
                    LoginKind.Codex -> CodexAuth.refresh(grant, rejected != null)
                    LoginKind.Go -> GoLogin.refresh(grant, rejected != null)
                }
                if (next !== grant) {
                    if (next.optString("access_token") == grant.optString("access_token")) throw AccountRejected()
                    if (kind == LoginKind.Codex && listOf("client_id", "sub").any { next.getString(it) != grant.getString(it) })
                        throw CodexExpired()
                    grant = next
                    (persist ?: throw AccountRejected()).invoke()
                }
                if (!active) throw AccountRejected()
                grant
            } catch (e: Exception) {
                if (e is CodexExpired || e is GoExpired || e is AccountRejected) invalidate(grant)
                throw e
            }
        }
    }

    internal suspend fun <T> authorized(route: Route, send: suspend (JSONObject) -> T): T {
        require(route.account === this && route.endpoint == kind.endpoint && route.key.isEmpty() && route.extra.isEmpty())
        var current = credential()
        repeat(2) { attempt ->
            currentCoroutineContext().ensureActive()
            if (!active) throw AccountRejected()
            try {
                return send(current)
            } catch (e: Exception) {
                if (e !is AccountRejected && e !is CodexUnauthorized) throw e
                if (attempt == 1 || kind == LoginKind.DeepSeek) {
                    refreshLock.withLock { invalidate(current) }
                    throw e
                }
                current = credential(current)
            }
        }
        throw AccountRejected()
    }

    internal fun headers(value: JSONObject, session: String): Headers = when (kind) {
        LoginKind.DeepSeek -> DeepSeekLogin.headers(value).newBuilder().add("anthropic-version", "2023-06-01")
            .add("Accept", "text/event-stream").build()
        LoginKind.Go -> Headers.headersOf("Authorization", "Bearer ${value.getString("access_token")}",
            "User-Agent", "DurianWriting/${BuildConfig.VERSION_NAME}", "x-opencode-session", session)
        LoginKind.Codex -> error("Codex 使用 Responses 接口")
    }
}

// 所有模型变更共用同一写锁，切换模型不能覆盖刚轮换的令牌。
internal class AccountStore(private val save: (ModelBook) -> Unit) {
    private val lock = Mutex()
    private var current = ModelBook()
    fun attach(book: ModelBook) {
        current.providers.mapNotNull { it.account }.filter { old -> book.providers.none { it.account === old } }
            .forEach { it.detach() }
        current = book
        book.providers.mapNotNull { it.account }.forEach { session ->
            session.persist = {
                withContext(Dispatchers.IO) {
                    lock.withLock {
                        if (current.providers.none { it.account === session }) throw AccountRejected()
                        try { save(current) } catch (_: Exception) { throw LoginProblem("授权保存失败，请重新登录") }
                    }
                }
            }
        }
    }
    suspend fun commit(book: ModelBook) = withContext(Dispatchers.IO) {
        lock.withLock { save(book); attach(book) }
    }
}
