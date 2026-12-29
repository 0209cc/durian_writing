package com.liulian.writing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject

internal object CodexResponses {
    suspend fun request(
        route: Route,
        http: OkHttpClient,
        grant: JSONObject,
        json: String,
        reasoning: (String) -> Unit,
        progress: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        if (route.endpoint != CodexAuth.ENDPOINT || route.key.isNotEmpty() || route.extra.isNotEmpty())
            throw CodexFailure("ChatGPT 登录只能用于官方接口")
        val payload = try {
            body(route, json).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        } catch (_: Exception) {
            throw CodexFailure("ChatGPT 请求格式不兼容，请检查工具和附件")
        }
        val request = Request.Builder().url("${CodexAuth.ENDPOINT}/responses")
            .header("Authorization", CodexAuth.bearer(grant)).header("Accept", "text/event-stream").post(payload).build()
        val call = http.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build().newCall(request)
        call.codexResult("ChatGPT 回复中断或格式不兼容，请重试") { response ->
            if (!response.isSuccessful) {
                val code = runCatching { response.codexJson().optJSONObject("error")?.optString("code") }.getOrNull()
                // 仅明确在请求准入时失效才可刷新后重试；已开始生成的内容不能重发。
                if (response.code == 401 && code == "invalid_token") throw CodexUnauthorized()
                fail(code, response.code)
            }
            val stream = checkNotNull(response.body)
            check(stream.contentType()?.subtype.let { it == null || it == "event-stream" })
            read(stream.source(), { if (!call.isCanceled()) reasoning(it) }, { if (!call.isCanceled()) progress(it) })
        }
    }

    private fun fail(code: String?, status: Int? = null): Nothing = throw CodexFailure(when {
        code == "subscription_sharing_usage_limit_exceeded" -> "ChatGPT 套餐用量已达上限，请在 ChatGPT 设置中查看用量"
        code == "subscription_sharing_invalid_user" || status == 401 -> "ChatGPT 授权已失效，请重新登录"
        code == "context_length_exceeded" || status == 413 -> "输入超出模型上下文，请减少附件或参考内容"
        code == "rate_limit_exceeded" || status == 429 -> "ChatGPT 请求过于频繁，请稍后再试"
        status == 403 -> "ChatGPT 拒绝访问，请检查套餐和模型权限"
        status != null -> "ChatGPT 请求失败（HTTP $status），请检查模型和工具支持"
        else -> "ChatGPT 回复未完成，请重试"
    })

    internal fun body(route: Route, json: String): JSONObject {
        val chat = route.body(json)
        val messages = chat.getJSONArray("messages")
        val input = JSONArray()
        val tools = chat.optJSONArray("tools")
        var toolsAdded = false
        for (i in 0 until messages.length()) {
            val message = messages.getJSONObject(i)
            val role = message.getString("role").let { if (it == "system") "developer" else it }
            // 直连套餐的函数声明是 developer 输入项，紧随开头的开发者指令。
            if (role != "developer" && !toolsAdded && tools != null && tools.length() > 0) {
                val functions = JSONArray()
                for (j in 0 until tools.length()) {
                    val tool = tools.getJSONObject(j)
                    check(tool.getString("type") == "function")
                    val fn = tool.getJSONObject("function")
                    functions.put(fn.put("type", "function").put("strict", fn.optBoolean("strict", false)))
                }
                input.put(JSONObject().put("type", "additional_tools").put("role", "developer").put("tools", functions))
                toolsAdded = true
            }
            when (role) {
                "user", "developer" -> input.put(JSONObject().put("role", role).put("content", content(message, route.vision && role == "user")))
                "tool" -> input.put(JSONObject().put("type", "function_call_output")
                    .put("call_id", message.getString("tool_call_id")).put("output", content(message, route.vision)))
                "assistant" -> {
                    val text = message.opt("content") as? String
                    if (!text.isNullOrEmpty()) {
                        val part = JSONObject().put("type", "output_text").put("text", text).put("annotations", JSONArray())
                        input.put(JSONObject().put("type", "message").put("role", role).put("status", "completed")
                            .put("content", JSONArray().put(part)))
                    }
                    val calls = message.optJSONArray("tool_calls") ?: continue
                    for (j in 0 until calls.length()) {
                        val call = calls.getJSONObject(j)
                        val fn = call.getJSONObject("function")
                        input.put(JSONObject().put("type", "function_call").put("status", "completed")
                            .put("call_id", call.getString("id")).put("name", fn.getString("name"))
                            .put("arguments", fn.getString("arguments")))
                    }
                }
                else -> error("未知消息类型")
            }
        }
        val result = JSONObject().put("model", route.model).put("stream", true).put("store", false).put("input", input)
        val effort = chat.optString("reasoning_effort")
        if (effort.isNotBlank()) result.put("reasoning", JSONObject().put("effort", effort))
        val limit = minOf(chat.optInt("max_tokens", Int.MAX_VALUE), chat.optInt("max_completion_tokens", Int.MAX_VALUE))
        if (limit in 1 until Int.MAX_VALUE) result.put("max_output_tokens", limit)
        return result
    }

    private fun content(message: JSONObject, images: Boolean): Any {
        val source = message.get("content")
        if (source is String) return source
        check(source is JSONArray)
        val parts = JSONArray()
        for (i in 0 until source.length()) {
            val part = source.getJSONObject(i)
            when (part.getString("type")) {
                "text" -> parts.put(JSONObject().put("type", "input_text").put("text", part.getString("text")))
                "image_url" -> {
                    val image = part.getJSONObject("image_url")
                    check(images)
                    parts.put(JSONObject().put("type", "input_image").put("image_url", image.getString("url"))
                        .put("detail", image.optString("detail", "auto")))
                }
                else -> error("未知附件类型")
            }
        }
        return parts
    }

    // 输出项编号可能不连续（同一响应还可能有 reasoning、message）。完成快照不能与增量重复拼接。
    private class FunctionCall {
        var id = ""
        var name = ""
        val args = StringBuilder()

        fun update(item: JSONObject) {
            id = item.optString("call_id", id)
            name = item.optString("name", name)
            (item.opt("arguments") as? String)?.takeIf { it.isNotEmpty() }?.let { args.clear().append(it) }
        }

        fun finish(): JSONObject {
            check(id.isNotBlank() && name.isNotBlank())
            val arguments = args.toString()
            JSONObject(arguments) // 不把截断参数作为工具调用交给运行时。
            val function = JSONObject().put("name", name).put("arguments", arguments)
            return JSONObject().put("type", "function").put("id", id).put("function", function)
        }
    }

    internal fun read(source: BufferedSource, reasoning: (String) -> Unit, progress: (String) -> Unit): String {
        val stream = CompletionStream().apply { onReasoning = reasoning }
        val calls = sortedMapOf<Int, FunctionCall>()
        val seen = mutableSetOf<Pair<Int, Int>>()
        fun delta(key: String, text: String) {
            val choice = JSONObject().put("delta", JSONObject().put(key, text))
            stream.push(JSONObject().put("choices", JSONArray().put(choice)).toString(), progress)
        }
        fun output(index: Int, item: JSONObject) {
            when (item.getString("type")) {
                "function_call" -> calls.getOrPut(index, ::FunctionCall).update(item)
                "message", "reasoning" -> {
                    val summary = item.optString("type") == "reasoning"
                    val parts = item.optJSONArray(if (summary) "summary" else "content") ?: return
                    for (j in 0 until parts.length()) {
                        val part = parts.getJSONObject(j)
                        val text = part.opt("text") as? String ?: part.opt("refusal") as? String ?: continue
                        if (text.isNotEmpty() && seen.add(index to j)) delta(if (summary) "reasoning_content" else "content", text)
                    }
                }
                else -> fail(null)
            }
        }
        var event = ""
        val data = StringBuilder()
        try {
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.startsWith("event:")) event = line.substring(6).trim()
                if (line.startsWith("data:")) data.append(line.substring(5).removePrefix(" ")).append('\n')
                if (line.isNotEmpty() || data.isEmpty()) continue
                val payload = data.toString().trim()
                data.clear()
                if (payload == "[DONE]") break
                val frame = JSONObject(payload)
                val type = frame.optString("type", event)
                event = ""
                val index = frame.optInt("output_index", 0)
                val response = frame.optJSONObject("response")
                when (type) {
                    "response.output_text.delta", "response.refusal.delta", "response.reasoning_summary_text.delta" -> {
                        val summary = type == "response.reasoning_summary_text.delta"
                        val text = frame.getString("delta")
                        if (text.isNotEmpty()) {
                            seen.add(index to frame.optInt(if (summary) "summary_index" else "content_index", 0))
                            delta(if (summary) "reasoning_content" else "content", text)
                        }
                    }
                    "response.output_item.added", "response.output_item.done" -> output(index, frame.getJSONObject("item"))
                    "response.function_call_arguments.delta" -> calls.getOrPut(index, ::FunctionCall).args.append(frame.getString("delta"))
                    "response.function_call_arguments.done" -> calls.getOrPut(index, ::FunctionCall).update(frame)
                    "response.failed", "response.cancelled", "response.incomplete", "error" ->
                        fail((response?.optJSONObject("error") ?: frame.optJSONObject("error") ?: frame).optString("code"))
                    "response.completed" -> {
                        checkNotNull(response)
                        val items = response.optJSONArray("output")
                        check(if (response.has("status")) response.optString("status") == "completed" else items != null)
                        if (items != null) for (i in 0 until items.length()) output(i, items.getJSONObject(i))
                        stream.flush(progress)
                        val result = JSONObject(stream.result(true)).put("usage", response.optJSONObject("usage"))
                        val choice = result.getJSONArray("choices").getJSONObject(0)
                        val message = choice.getJSONObject("message")
                        check(calls.isNotEmpty() || message.optString("content").isNotEmpty())
                        if (calls.isNotEmpty()) {
                            check(calls.values.distinctBy { it.id }.size == calls.size)
                            message.put("tool_calls", JSONArray(calls.values.map { it.finish() }))
                        }
                        choice.put("finish_reason", if (calls.isEmpty()) "stop" else "tool_calls")
                        return result.toString()
                    }
                }
            }
        } finally {
            stream.flush(progress)
        }
        throw CodexFailure("ChatGPT 回复中断，请重试")
    }
}
