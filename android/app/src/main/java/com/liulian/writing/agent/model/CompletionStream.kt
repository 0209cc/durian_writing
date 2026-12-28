package com.liulian.writing

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/** 工具调用按编号合并。模型公开返回的思考单独刷新，不混入正文。 */
internal class CompletionStream(private val nanoTime: () -> Long = System::nanoTime) {
    private val text = StringBuilder()
    private val reasoning = StringBuilder()
    private val calls = sortedMapOf<Int, ToolCall>()
    private var finish = ""
    private var usage: JSONObject? = null
    private var shown = ""
    private var lastUpdate = 0L
    var onReasoning: (String) -> Unit = {}
    private var shownReasoning = 0
    private var lastReasoning = 0L

    // 写文件时参数可能是一整章。先把各片接起来，最后一次性转成字符串。
    private class ToolCall {
        var id: String? = null
        var name: StringBuilder? = null
        var arguments: StringBuilder? = null

        fun append(chunk: JSONObject) {
            if (!chunk.isNull("id")) id = chunk.getString("id")
            val fn = chunk.optJSONObject("function") ?: return
            if (!fn.isNull("name")) name = (name ?: StringBuilder()).append(fn.getString("name"))
            if (!fn.isNull("arguments")) arguments = (arguments ?: StringBuilder()).append(fn.getString("arguments"))
        }

        fun json(): JSONObject {
            val fn = JSONObject().put("name", name?.toString()).put("arguments", arguments?.toString())
            return JSONObject().put("type", "function").put("function", fn).put("id", id)
        }
    }

    fun push(data: String, progress: (String) -> Unit) {
        val packet = JSONObject(data)
        packet.modelUsage()?.let { update ->
            val previous = usage
            if (previous == null) usage = update else previous.mergeUsage(update)
        }
        if (packet.has("error")) throw IOException("模型返回错误")
        val choice = packet.optJSONArray("choices")?.optJSONObject(0) ?: return
        if (!choice.isNull("finish_reason")) finish = choice.getString("finish_reason")
        val delta = choice.optJSONObject("delta")
        if (delta != null && !delta.isNull("content")) text.append(delta.getString("content"))
        // 首字马上显示。密集到达的片段合并刷新，不让每个字都复制全文、排一次主线程任务。
        if (text.length != shown.length) {
            val now = nanoTime()
            if (shown.isEmpty() || finish.isNotEmpty() || now - lastUpdate >= 32_000_000L) {
                lastUpdate = now
                flush(progress)
            }
        }
        if (delta == null) return
        val thought = (delta.opt("reasoning_content") as? String) ?: (delta.opt("reasoning") as? String)
        if (!thought.isNullOrEmpty()) {
            reasoning.append(thought)
            val now = nanoTime()
            if (shownReasoning == 0 || now - lastReasoning >= 100_000_000L) {
                lastReasoning = now
                flushReasoning()
            }
        }
        val tools = delta.optJSONArray("tool_calls") ?: return
        for (i in 0 until tools.length()) {
            val chunk = tools.getJSONObject(i)
            calls.getOrPut(chunk.optInt("index", i)) { ToolCall() }.append(chunk)
        }
    }

    private fun flushReasoning() {
        val end = minOf(16000, reasoning.length)
        if (shownReasoning == end) return
        shownReasoning = end
        onReasoning(reasoning.substring(0, end) + if (end == 16000) "…" else "")
    }

    fun flush(progress: (String) -> Unit) {
        flushReasoning()
        if (text.length == shown.length) return
        shown = text.toString()
        progress(shown)
    }

    fun result(done: Boolean): String {
        check(done || finish.isNotEmpty()) { "连接中断" }
        check(finish != "length" && finish != "content_filter") { "回复未完成" }
        val content = if (shown.length == text.length) shown else text.toString()
        val m = JSONObject().put("role", "assistant").put("content", content)
        if (reasoning.isNotEmpty()) m.put("reasoning_content", reasoning.toString())
        if (calls.isNotEmpty()) m.put("tool_calls", JSONArray(calls.values.map { it.json() }))
        return JSONObject()
            .put("usage", usage)
            .put("choices", JSONArray().put(JSONObject().put("message", m).put("finish_reason", finish)))
            .toString()
    }
}
