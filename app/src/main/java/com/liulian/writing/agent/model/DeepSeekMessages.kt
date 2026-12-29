package com.liulian.writing

import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject

// DSH 的账号通道使用 Messages 协议。只在单次智能体任务内保留工具轮次的原生思考签名。
internal class DeepSeekMessages {
    private val signatures = mutableMapOf<String, String>()

    fun body(route: Route, json: String): JSONObject {
        val chat = route.body(json)
        val system = mutableListOf<String>()
        val messages = JSONArray()
        val history = chat.getJSONArray("messages")
        for (i in 0 until history.length()) {
            val item = history.getJSONObject(i)
            val role = item.getString("role")
            if (role == "system" || role == "developer") {
                for (part in parts(item, false)) system.add(part.getString("text"))
                continue
            }
            val blocks = when (role) {
                "assistant" -> assistant(item)
                "user" -> parts(item, route.vision)
                "tool" -> listOf(JSONObject().put("type", "tool_result").put("tool_use_id", item.getString("tool_call_id"))
                    .put("content", JSONArray(parts(item, route.vision))))
                else -> throw LoginProblem("DeepSeek 不支持当前消息类型")
            }
            if (blocks.isEmpty()) continue
            val wireRole = if (role == "tool") "user" else role
            val previous = messages.optJSONObject(messages.length() - 1)
            if (previous?.optString("role") == wireRole) blocks.forEach { previous.getJSONArray("content").put(it) }
            else messages.put(JSONObject().put("role", wireRole).put("content", JSONArray(blocks)))
        }
        val effort = if (route.depth == Depth.MAX.name) "max" else "high"
        val thinking = route.depth != Depth.OFF.name
        val limit = minOf(chat.optInt("max_tokens", 256000), chat.optInt("max_completion_tokens", 256000), route.contextLimit - 1)
        val body = JSONObject().put("model", route.model).put("messages", messages).put("stream", true)
            .put("max_tokens", limit).put("thinking", JSONObject().put("type", if (thinking) "enabled" else "disabled"))
        if (thinking) body.put("output_config", JSONObject().put("effort", effort))
        if (system.isNotEmpty()) body.put("system", system.joinToString("\n\n"))
        if (chat.has("temperature")) body.put("temperature", chat.get("temperature"))
        chat.optJSONArray("tools")?.let { functions ->
            val tools = JSONArray()
            for (i in 0 until functions.length()) {
                val fn = functions.getJSONObject(i).getJSONObject("function")
                tools.put(JSONObject().put("name", fn.getString("name")).put("description", fn.optString("description"))
                    .put("input_schema", fn.optJSONObject("parameters") ?: JSONObject().put("type", "object")))
            }
            if (tools.length() > 0) body.put("tools", tools)
        }
        return body
    }

    private fun parts(item: JSONObject, vision: Boolean) = buildList<JSONObject> {
        fun text(value: String) { if (value.isNotEmpty()) add(JSONObject().put("type", "text").put("text", value)) }
        when (val content = item.opt("content")) {
            is String -> text(content)
            is JSONArray -> for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                when (block.getString("type")) {
                    "text" -> text(block.getString("text"))
                    "image_url" -> {
                        val url = block.getJSONObject("image_url").getString("url")
                        val mime = url.substringBefore(";base64,").removePrefix("data:")
                        if (!vision || !url.startsWith("data:") || mime !in setOf("image/jpeg", "image/png", "image/webp", "image/gif"))
                            throw LoginProblem("当前模型不支持这张图片")
                        add(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
                            .put("media_type", mime).put("data", url.substringAfter(";base64,"))))
                    }
                    else -> throw LoginProblem("DeepSeek 不支持该附件格式")
                }
            }
        }
    }

    private fun assistant(item: JSONObject) = buildList {
        val calls = item.optJSONArray("tool_calls")
        val thought = item.opt("reasoning_content") as? String
        if (!thought.isNullOrBlank()) {
            val id = calls?.optJSONObject(0)?.optString("id")
            add(JSONObject().put("type", "thinking").put("thinking", thought).put("signature", signatures[id]))
        }
        addAll(parts(item, false))
        if (calls != null) for (i in 0 until calls.length()) {
            val call = calls.getJSONObject(i)
            val fn = call.getJSONObject("function")
            add(JSONObject().put("type", "tool_use").put("id", call.getString("id")).put("name", fn.getString("name"))
                .put("input", JSONObject(fn.getString("arguments"))))
        }
    }

    fun read(source: BufferedSource, reasoning: (String) -> Unit, progress: (String) -> Unit): String {
        val stream = CompletionStream().apply { onReasoning = reasoning }
        val open = mutableMapOf<Int, JSONObject>()
        val arguments = mutableMapOf<Int, StringBuilder>()
        val signature = StringBuilder()
        val toolIds = mutableSetOf<String>()
        var started = false
        var stop = ""
        fun emit(delta: JSONObject) {
            stream.push(JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta))).toString(), progress)
        }
        try {
            while (true) {
                val line = source.readUtf8Line() ?: throw LoginProblem("DeepSeek 回复中断，请重试")
                if (!line.startsWith("data:")) continue
                val event = JSONObject(line.substring(5).trim())
                val type = event.getString("type")
                if (type == "ping") continue
                if (type == "error") throw LoginProblem("DeepSeek 未完成本次请求，请稍后重试")
                if (type == "message_start") {
                    check(!started)
                    started = true
                    stream.push(event.getJSONObject("message").toString(), progress)
                    continue
                }
                check(started)
                val index = event.optInt("index", -1)
                when (type) {
                    "content_block_start" -> {
                        val block = event.getJSONObject("content_block")
                        check(index >= 0 && open.put(index, block) == null)
                        when (block.getString("type")) {
                            "text" -> emit(JSONObject().put("content", block.optString("text")))
                            "thinking" -> {
                                signature.append(block.optString("signature"))
                                emit(JSONObject().put("reasoning_content", block.optString("thinking")))
                            }
                            "tool_use" -> arguments[index] = StringBuilder()
                            else -> error("不支持的消息块")
                        }
                    }
                    "content_block_delta" -> {
                        val block = open.getValue(index).getString("type")
                        val delta = event.getJSONObject("delta")
                        when (block to delta.getString("type")) {
                            "text" to "text_delta" -> emit(JSONObject().put("content", delta.getString("text")))
                            "thinking" to "thinking_delta" -> emit(JSONObject().put("reasoning_content", delta.getString("thinking")))
                            "thinking" to "signature_delta" -> signature.append(delta.getString("signature"))
                            "tool_use" to "input_json_delta" -> arguments.getValue(index).append(delta.getString("partial_json"))
                            else -> error("消息块不匹配")
                        }
                    }
                    "content_block_stop" -> {
                        val block = checkNotNull(open.remove(index))
                        if (block.getString("type") == "tool_use") {
                            val id = block.getString("id")
                            check(id.isNotBlank() && toolIds.add(id))
                            val raw = arguments.remove(index).toString().ifBlank { block.getJSONObject("input").toString() }
                            val fn = JSONObject().put("name", block.getString("name")).put("arguments", JSONObject(raw).toString())
                            val call = JSONObject().put("index", index).put("id", id).put("function", fn)
                            emit(JSONObject().put("tool_calls", JSONArray().put(call)))
                        }
                    }
                    "message_delta" -> {
                        stream.push(event.toString(), progress)
                        val delta = event.getJSONObject("delta")
                        if (!delta.isNull("stop_reason")) stop = delta.getString("stop_reason")
                    }
                    "message_stop" -> {
                        check(open.isEmpty())
                        val finish = when (stop) {
                            "tool_use" -> { check(toolIds.isNotEmpty()); "tool_calls" }
                            "end_turn", "stop_sequence" -> { check(toolIds.isEmpty()); "stop" }
                            "max_tokens" -> throw LoginProblem("DeepSeek 回复达到输出上限，请缩短本次任务")
                            else -> throw LoginProblem("DeepSeek 未完成回复")
                        }
                        if (signature.isNotEmpty()) toolIds.forEach { signatures[it] = signature.toString() }
                        stream.push(JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", finish))).toString(), progress)
                        return stream.result(true)
                    }
                }
            }
        } finally { stream.flush(progress) }
    }
}
