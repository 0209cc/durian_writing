package com.liulian.writing

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.HttpUrl
import org.json.JSONException
import org.json.JSONObject

// 同一条时间线供界面、复制、分享使用。仅写入已经过筛选的单行消息。
internal class EngineConsole(private val clock: () -> Long = android.os.SystemClock::elapsedRealtime) {
    var rows by mutableStateOf(emptyList<String>())
        private set
    @Synchronized fun appendApp(event: String) = append("[mono=${clock()}ms] [dsh-app] $event")
    @Synchronized fun append(line: String) {
        rows = (rows + line).takeLast(300)
    }
}

internal fun modelListingLine(url: HttpUrl, count: Int?): String {
    val source = when (url.toString()) {
        "https://api.deepseek.com/models", "https://api.deepseek.com/v1/models" -> url.toString()
        else -> "[custom endpoint]"
    }
    return "model listing from $source " + if (count == null) "failed" else "loaded $count model(s)"
}

// 事件名来自内置循环。工具名可能由模型任意指定，不能仅凭字符集判断是否可分享。
private val eventTypes =
    setOf(
        "agent/inbox/spliced", "turn/start", "turn/end", "step/start", "step/end", "user/message", "system/message",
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
    val seq = event.optInt("seq", -1).takeIf { it >= 0 } ?: return ""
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

// 只有确定不会携带输入的 CLI 行才原样展示。协议、任意异常正文和路径不能进入可分享日志。
private val cliBanner = Regex("""dsh \d+\.\d+\.\d+(?:-rc\.\d+)? · node v\d+\.\d+\.\d+ · (?:linux|win32)/(?:arm64|x64) · pid=\d+""")
private val cliEvent = Regex("""dsh: #\d+ ([a-z/-]+)(?: ([a-z-]+))?""")
private val cliError = Regex("""DSH turn failed: (?:Error|TypeError|ReferenceError|RangeError|SyntaxError)""")

internal fun cliLogLine(line: String, stderr: Boolean): String {
    val event = cliEvent.matchEntire(line)
    val safe = when {
        cliBanner.matches(line) || cliError.matches(line) -> line
        line == "dsh: writing ready · agent-loop + session-store + tool-registry-native" -> line
        event != null && event.groupValues[1] in eventTypes &&
            (event.groupValues[2].isEmpty() || event.groupValues[2] in endReasons) -> line
        else -> diagnostic.findAll(line.take(1024)).take(4).joinToString(" ") { it.value }.ifEmpty { "[内容已隐藏]" }
    }
    return (if (stderr) "stderr │ " else "stdout │ ") + safe
}
