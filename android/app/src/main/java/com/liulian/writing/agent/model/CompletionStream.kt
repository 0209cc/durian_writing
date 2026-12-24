package com.liulian.writing

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** 按编号拼回分段返回的工具调用并只为模型接下来的处理保留推理内容 */
internal class CompletionStream {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private val calls = sortedMapOf<Int, JSONObject>()
    private var finish = ""
    private var usage: JSONObject? = null

    fun push(data: String, progress: (String) -> Unit) {
        val packet = JSONObject(data)
        packet.optJSONObject("usage")?.let { usage = it }
        if (packet.has("error")) throw IOException("模型返回错误")
        val choice = packet.optJSONArray("choices")?.optJSONObject(0) ?: return
        if (!choice.isNull("finish_reason")) finish = choice.getString("finish_reason")
        val delta = choice.optJSONObject("delta") ?: return
        if (!delta.isNull("content")) {
            text.append(delta.getString("content"))
            progress(text.toString())
        }
        if (!delta.isNull("reasoning_content")) reasoning.append(delta.getString("reasoning_content"))
        val tools = delta.optJSONArray("tool_calls") ?: return
        for (i in 0 until tools.length()) {
            val chunk = tools.getJSONObject(i)
            val call =
                calls.getOrPut(chunk.optInt("index", i)) {
                    JSONObject().put("type", "function").put("function", JSONObject())
                }
            if (!chunk.isNull("id")) call.put("id", chunk.getString("id"))
            val fn = chunk.optJSONObject("function") ?: continue
            val target = call.getJSONObject("function")
            for (k in listOf("name", "arguments")) if (!fn.isNull(k))
                target.put(k, target.optString(k) + fn.getString(k))
        }
    }

    fun result(done: Boolean): String {
        check(done || finish.isNotEmpty()) { "连接中断" }
        check(finish != "length" && finish != "content_filter") { "回复未完成" }
        val m = JSONObject().put("role", "assistant").put("content", text.toString())
        if (reasoning.isNotEmpty()) m.put("reasoning_content", reasoning.toString())
        if (calls.isNotEmpty()) m.put("tool_calls", JSONArray(calls.values))
        return JSONObject()
            .put("usage", usage)
            .put("choices", JSONArray().put(JSONObject().put("message", m).put("finish_reason", finish)))
            .toString()
    }
}
