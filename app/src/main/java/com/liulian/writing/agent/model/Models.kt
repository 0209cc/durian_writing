package com.liulian.writing

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject

internal enum class Thinking(val label: String) {
    Auto("自动识别"),
    None("不传参数"),
    DeepSeek("DeepSeek"),
    Effort("OpenAI"),
    Toggle("开关模式"),
}

internal enum class Depth(val title: String) {
    DEFAULT("默认"),
    OFF("不思考"),
    LOW("低"),
    MEDIUM("中"),
    HIGH("高"),
    XHIGH("超高"),
    MAX("最高"),
}

internal fun Thinking.levels(): Set<Depth> =
    when (this) {
        Thinking.DeepSeek -> setOf(Depth.HIGH, Depth.MAX)
        Thinking.Effort -> setOf(Depth.LOW, Depth.MEDIUM, Depth.HIGH, Depth.XHIGH)
        Thinking.Toggle -> setOf(Depth.HIGH)
        else -> emptySet()
    }

internal data class ModelOption(
    val id: String,
    val alias: String = "",
    val contextLimit: Int = 65536,
    val thinking: Thinking = Thinking.Auto,
    val maxOutput: Int = 0,
    val vision: Boolean = true,
    val levels: Set<Depth>? = null,
) {
    val protocol
        get() =
            if (thinking != Thinking.Auto) thinking
            else if (id.substringAfterLast('/').startsWith("deepseek-v4", true)) Thinking.DeepSeek else Thinking.None

    val title
        get() = alias.ifBlank { id }

    val supportsDepth
        get() = protocol != Thinking.None

    val choices
        get() =
            if (!supportsDepth) listOf(Depth.DEFAULT)
            else listOf(Depth.DEFAULT, Depth.OFF) + protocol.levels().filter { levels?.contains(it) != false }

    fun normalize(depth: Depth) = depth.takeIf { it in choices } ?: Depth.DEFAULT
}

internal data class Provider(
    val id: String,
    val name: String,
    val endpoint: String,
    val models: List<ModelOption>,
    val key: String = "",
    val extra: String = "",
    val account: AccountSession? = null,
) {
    fun route(model: ModelOption, depth: Depth) =
        Route(
            endpoint,
            model.id,
            key,
            extra,
            model.normalize(depth).name,
            model.contextLimit,
            model.protocol.name,
            model.maxOutput,
            model.vision,
            account,
        )

    override fun toString() = "Provider(id=$id, count=${models.size})"
}

// 只认旧版留下且从未改过的默认配置而不拿旧编号创建新配置
private fun Provider.isUnusedLegacyDefault(): Boolean {
    if (key.isNotBlank() || extra.isNotBlank()) return false
    return when (id) {
        "deepseek" ->
            name == "DeepSeek" &&
                endpoint == "https://api.deepseek.com" &&
                models == listOf(ModelOption("deepseek-v4-flash"), ModelOption("deepseek-v4-pro"))
        "openai" ->
            name == "OpenAI" &&
                endpoint == "https://api.openai.com/v1" &&
                models == listOf(ModelOption("gpt-4.1-mini", "GPT-4.1 mini"), ModelOption("gpt-4.1", "GPT-4.1"))
        "silicon" ->
            name == "硅基流动" &&
                endpoint == "https://api.siliconflow.cn/v1" &&
                models == listOf(ModelOption("Qwen/Qwen3-32B", "Qwen3 32B"))
        else -> false
    }
}

internal data class ModelBook(
    val providers: List<Provider> = emptyList(),
    val selected: String = providers.firstOrNull()?.id.orEmpty(),
    val model: String = providers.find { it.id == selected }?.models?.firstOrNull()?.id.orEmpty(),
    val depth: Depth = Depth.DEFAULT,
) {
    val current
        get() = providers.find { it.id == selected } ?: Provider("", "", "", emptyList())

    val option
        get() = current.models.find { it.id == model } ?: ModelOption("")

    val route
        get() = current.route(option, depth)

    fun update(p: Provider, activate: Boolean): ModelBook {
        require(p.models.isNotEmpty() && p.models.distinctBy { it.id }.size == p.models.size)
        val next =
            if (providers.none { it.id == p.id }) providers + p else providers.map { if (it.id == p.id) p else it }
        if (!activate && providers.isNotEmpty() && selected != p.id) return copy(providers = next)
        val chosen = if (selected == p.id) p.models.find { it.id == model } else null
        return ModelBook(next, p.id, (chosen ?: p.models.first()).id, chosen?.normalize(depth) ?: Depth.DEFAULT)
    }

    fun remove(id: String): ModelBook {
        require(providers.any { it.id == id })
        val rest = providers.filterNot { it.id == id }
        return if (selected == id) ModelBook(rest) else copy(providers = rest)
    }

    fun encode() =
        JSONObject()
            .put("version", 4)
            .put(
                "providers",
                JSONArray(
                    providers.map { p ->
                        JSONObject()
                            .put("id", p.id)
                            .put("name", p.name)
                            .put("endpoint", p.endpoint)
                            .put("key", p.key)
                            .put("extra", p.extra)
                            .put("login", p.account?.encode())
                            .put(
                                "models",
                                JSONArray(
                                    p.models.map {
                                        JSONObject()
                                            .put("id", it.id)
                                            .put("alias", it.alias)
                                            .put("window", it.contextLimit)
                                            .put("thinking", it.thinking.name)
                                            .put("output", it.maxOutput)
                                            .put("vision", it.vision)
                                            .put(
                                                "levels",
                                                it.levels?.let { levels -> JSONArray(levels.map { d -> d.name }) },
                                            )
                                    }
                                ),
                            )
                    }
                ),
            )
            .put("selected", selected)
            .put("model", model)
            .put("depth", depth.name)
            .toString()

    companion object {
        fun decode(data: JSONObject): ModelBook {
            val list = data.optJSONArray("providers")
            if (list == null) {
                // 旧地址要连同版本路径完整保留以免同域名下的不同服务误用密钥
                val endpoint = data.optString("endpoint")
                val model = data.optString("model")
                val key = data.optString("key")
                val extra = data.optString("extra")
                if (endpoint.isBlank() || model.isBlank()) return ModelBook()
                if (
                    key.isBlank() &&
                        extra.isBlank() &&
                        endpoint == "https://api.deepseek.com" &&
                        model == "deepseek-v4-flash"
                )
                    return ModelBook()
                val p = Provider("legacy", "原有渠道", endpoint, listOf(ModelOption(model)), key, extra)
                return ModelBook(listOf(p), depth = savedDepth(data))
            }
            val providers =
                List(list.length()) { i ->
                        val p = list.getJSONObject(i)
                        val models = p.getJSONArray("models")
                        Provider(
                            p.getString("id"),
                            p.getString("name"),
                            p.getString("endpoint"),
                            List(models.length()) { j ->
                                val m = models.getJSONObject(j)
                                val limit = m.optInt("window", 65536).coerceIn(8192, 2_000_000)
                                val option =
                                    ModelOption(
                                        m.getString("id"),
                                        m.optString("alias"),
                                        limit,
                                        Thinking.entries.firstOrNull { it.name == m.optString("thinking") }
                                            ?: Thinking.Auto,
                                        m.optInt("output").takeIf { it in 1 until limit } ?: 0,
                                        m.optBoolean("vision", true),
                                    )
                                val levels =
                                    m.optJSONArray("levels")?.let { array ->
                                        val names = List(array.length()) { array.optString(it) }
                                        option.protocol.levels().filter { it.name in names }.toSet().ifEmpty { null }
                                    }
                                option.copy(levels = levels)
                            },
                            p.optString("key"),
                            p.optString("extra"),
                            p.optJSONObject("login")?.let { AccountSession.decode(it) },
                        )
                    }
                    .filterNot { data.optInt("version") < 2 && it.isUnusedLegacyDefault() }
                    .filter { p -> p.account?.let { p.id == it.kind.id && p.endpoint == it.kind.endpoint &&
                        p.key.isEmpty() && p.extra.isEmpty() && p.models.isNotEmpty() } ?: true }
            if (providers.isEmpty()) return ModelBook()
            val selected = providers.find { it.id == data.optString("selected") }
            val model = selected?.models?.find { it.id == data.optString("model") }
            val book =
                when {
                    selected == null -> ModelBook(providers)
                    model == null -> ModelBook(providers, selected.id)
                    else -> {
                        // 旧版把这个接口的超高思考强度存成了最高档
                        val depth = savedDepth(data)
                        val migrated =
                            if (model.protocol == Thinking.Effort && depth == Depth.MAX) Depth.XHIGH else depth
                        ModelBook(providers, selected.id, model.id, model.normalize(migrated))
                    }
                }
            return book.also { it.route.url() }
        }

        private fun savedDepth(data: JSONObject) =
            Depth.entries.find { it.name == data.optString("depth") } ?: Depth.DEFAULT
    }
}

internal fun Route.headers(): Headers {
    require(account == null)
    val headers = Headers.Builder()
    if (key.isNotEmpty()) headers.add("Authorization", "Bearer $key")
    val reserved =
        setOf(
            "authorization",
            "x-dsh-auth-token",
            "host",
            "cookie",
            "connection",
            "content-type",
            "content-length",
            "transfer-encoding",
            "proxy-authorization",
            "upgrade",
            "accept-encoding",
        )
    for (line in extra.lines().filter { it.isNotBlank() }) {
        val name = line.substringBefore(':').trim()
        val value = line.substringAfter(':', "").trim()
        require(name.matches(Regex("[a-zA-Z0-9_-]+")) && name.lowercase() !in reserved && value.isNotEmpty())
        headers.add(name, value)
    }
    return headers.build()
}

internal fun Route.accepts(files: List<ChatFile>) = vision || files.none { it.visual && it.canSave }

internal fun Route.body(json: String): JSONObject {
    val body = JSONObject(json).put("stream", true)
    // 渠道设置不能放宽任务本身的输出上限
    if (maxOutput > 0) {
        val limit =
            minOf(maxOutput, body.optInt("max_tokens", maxOutput), body.optInt("max_completion_tokens", maxOutput))
        val modern =
            thinkingProtocol == Thinking.Effort.name ||
                body.has("max_completion_tokens") ||
                endpoint.substringAfter("://").substringBefore('/').equals("api.openai.com", true)
        body.remove(if (modern) "max_tokens" else "max_completion_tokens")
        body.put(if (modern) "max_completion_tokens" else "max_tokens", limit)
    }
    if (depth != Depth.DEFAULT.name) {
        val enabled = depth != Depth.OFF.name
        when (thinkingProtocol) {
            Thinking.DeepSeek.name -> {
                body.put("thinking", JSONObject().put("type", if (enabled) "enabled" else "disabled"))
                if (enabled) body.put("reasoning_effort", depth.lowercase())
            }
            Thinking.Effort.name ->
                body.put(
                    "reasoning_effort",
                    when (depth) {
                        "OFF" -> "none"
                        "MAX" -> "xhigh"
                        else -> depth.lowercase()
                    },
                )
            Thinking.Toggle.name -> body.put("enable_thinking", enabled)
        }
    }
    return body
}

internal fun Route.modelsUrl(): HttpUrl =
    url().let { url ->
        url.newBuilder().encodedPath(url.encodedPath.removeSuffix("/chat/completions") + "/models").build()
    }

internal fun parseModelList(text: String): List<ModelOption> {
    val data = JSONObject(text).getJSONArray("data")
    return (0 until data.length())
        .asSequence()
        .mapNotNull { data.optJSONObject(it)?.optString("id")?.trim() }
        .filter { it.length in 1..200 && it.none(Char::isISOControl) }
        .distinct()
        .take(2000)
        .sorted()
        .map(::ModelOption)
        .toList()
}

private val discovery by lazy {
    OkHttpClient.Builder().followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
}

internal suspend fun Route.fetchModels(): List<ModelOption> = suspendCancellableCoroutine { continuation ->
    val call = discovery.newCall(Request.Builder().url(modelsUrl()).headers(headers()).build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) =
                continuation.resumeWithException(IOException("无法连接，请检查网络与地址"))

            override fun onResponse(call: Call, response: Response) {
                val list =
                    try {
                        response.use {
                            if (!it.isSuccessful)
                                return continuation.resumeWithException(IOException("获取失败（HTTP ${it.code}），请检查地址与密钥"))
                            val source = checkNotNull(it.body).source()
                            check(!source.request(4L * 1024 * 1024))
                            parseModelList(source.readUtf8())
                        }
                    } catch (_: Exception) {
                        return continuation.resumeWithException(IOException("模型列表格式不兼容，请手动添加"))
                    }
                continuation.resume(list)
            }
        }
    )
}
