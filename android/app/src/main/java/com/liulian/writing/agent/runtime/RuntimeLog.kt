package com.liulian.writing

import org.json.JSONException
import org.json.JSONObject

// 事件名来自内置循环。工具名可能由模型任意指定，不能仅凭字符集判断是否可分享。
private val eventTypes =
    setOf(
        "agent/inbox/spliced", "turn/start", "turn/end", "step/start", "step/end", "user/message",
        "request/header", "request/context", "assistant/attempt", "assistant/message", "tool/call", "tool/result",
    )
private val localTools =
    setOf(
        "list_chapters", "read_chapter", "read_notes", "search_book", "list_files", "read_file", "write_file",
        "edit_file", "skill",
    )
private val endReasons = setOf("completed", "error", "max-tokens", "interrupted", "aborted")

internal fun sessionLine(raw: String): String {
    val event = try {
        JSONObject(raw)
    } catch (_: JSONException) {
        return ""
    }
    val seq = event.optInt("seq", 0).takeIf { it > 0 } ?: return ""
    val kind = event.optString("type").takeIf { it in eventTypes } ?: return "#$seq"
    val detail = event.optString("detail")
    val safe = when (kind) {
        "turn/end" -> detail.takeIf { it in endReasons }
        "tool/call" -> if (detail.startsWith("mcp_")) "MCP" else detail.takeIf { it in localTools }
        else -> null
    }
    return "#$seq $kind ${safe.orEmpty()}".trimEnd()
}

internal fun quickJsEventLine(raw: String) = "QuickJS · event ${sessionLine(raw)}".trimEnd()

// stdout 是 JSON 行协议，不能直接输出 value（包括 trace、文件名、请求和回答）。
internal fun nodeStdoutLine(row: JSONObject): String {
    val type = row.optString("type")
    val summary = when (type) {
        "event" -> "event ${sessionLine(row.optString("value"))}".trimEnd()
        "ready", "failed" -> type
        "request", "answer", "trace", "file", "mcp" -> {
            val value = row.opt("value") as? String
            if (value == null) type else "$type · ${value.length} UTF-16"
        }
        else -> "未知消息"
    }
    return "Node.js stdout · $summary"
}

// 错误文本、路径、任意 ERR_* 后缀都可能带入私有数据，只提取已知诊断标识。
private val diagnostic =
    Regex(
        """\b(?:DSH turn failed|Error|ReferenceError|TypeError|SyntaxError|RangeError|Assertion|FATAL ERROR|""" +
            """ERR_MODULE_NOT_FOUND|ERR_DLOPEN_FAILED|ERR_INVALID_ARG_TYPE|MODULE_NOT_FOUND|""" +
            """EACCES|EPERM|ENOMEM|ENOSPC|ENOENT|EPIPE|SIGSEGV|SIGABRT|SIGILL|SIGBUS|SIGKILL|""" +
            """libnovel_(?:loader|node|c|m|dl|pthread|rt|resolv|gcc|stdcpp)\.so)\b"""
    )

internal fun nodeStderrLine(line: String): String {
    val codes = diagnostic.findAll(line.take(1024)).take(4).joinToString(" ") { it.value }
    return "Node.js stderr · ${codes.ifEmpty { "内容已隐藏" }}"
}
