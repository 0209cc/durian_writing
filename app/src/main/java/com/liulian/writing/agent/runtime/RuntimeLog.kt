package com.liulian.writing

import androidx.compose.runtime.mutableStateListOf
import java.io.InputStream
import org.json.JSONException
import org.json.JSONObject

internal enum class LogTone { Command, Output, Info, Success, Warning, Error }
internal data class EngineLine(val id: Long, val text: String, val tone: LogTone)

// 保留完整行，不按终端宽度或旧的 300 行截断。防止故障进程无限刷屏耗尽内存。
internal class EngineConsole {
    private val history = mutableStateListOf<EngineLine>()
    private var serial = 0L
    private var chars = 0L
    val entries get() = history.toList()
    val rows get() = entries.map { it.text }

    @Synchronized fun append(line: String) {
        val text = cleanLog(line)
        val entry = EngineLine(++serial, text, logTone(text))
        chars += text.length
        history.add(entry)
        if (chars > 2_097_152 || history.size > 20_000) {
            var count = 0
            while (count < history.size - 1 && (chars > 1_900_000 || history.size - count > 19_000)) {
                chars -= history[count++].text.length
            }
            if (count > 0) history.removeRange(0, count)
        }
    }

    fun start(builder: ProcessBuilder): Process {
        append("$ " + builder.command().joinToString(" ") { arg ->
            if (simpleArgument.matches(arg)) arg else "'" + arg.replace("'", "'\\''") + "'"
        })
        return builder.start()
    }

    fun drain(stream: InputStream, stderr: Boolean, observe: (String) -> Unit = {}) {
        stream.bufferedReader().useLines { lines ->
            for (line in lines) {
                append((if (stderr) "stderr │ " else "stdout │ ") + line)
                observe(line)
            }
        }
    }

    // 书稿和模型回复不属于 CLI 输出。解析异常可能回显输入，保留异常类型和栈位置。
    @Synchronized fun failure(stage: String, error: Throwable, privateInput: Boolean = false) {
        val trace = if (privateInput || error is JSONException) {
            sequence {
                val seen = mutableSetOf<Throwable>()
                var current: Throwable? = error
                while (current != null && seen.add(current)) {
                    val prefix = if (current === error) "" else "Caused by: "
                    yield(prefix + current.javaClass.name)
                    for (frame in current.stackTrace) yield("    at $frame")
                    current = current.cause
                }
            }
        } else error.stackTraceToString().lineSequence()
        trace.filter { it.isNotEmpty() }.forEachIndexed { index, line ->
            append(if (index == 0) "error │ $stage: $line" else "error │ $line")
        }
    }
}

private val simpleArgument = Regex("""[a-zA-Z0-9_/.:=,+@-]+""")
private val fatal = Regex("""(?i)\b(?:\w*error|\w*exception|fatal|failed|failure|panic|denied|refused|ENOENT|EACCES|EPERM|ENOSPC|ENOMEM|ECONN\w+|ETIMEDOUT|SIG[A-Z]{3,6})\b|错误|失败|异常""")
private val warn = Regex("""(?i)\b(?:warn|\w*warning|deprecated|aborted|interrupted|max-tokens)\b|警告""")
internal fun logTone(text: String): LogTone = when {
    text.startsWith("$ ") -> LogTone.Command
    text.startsWith("[exit ") -> if (text == "[exit 0]") LogTone.Success else LogTone.Error
    text.startsWith("error │") || fatal.containsMatchIn(text) -> LogTone.Error
    warn.containsMatchIn(text) -> LogTone.Warning
    text.startsWith("stderr │") && !text.startsWith("stderr │ dsh web: ") -> LogTone.Error
    "turn/end completed" in text || "/api/writing/health 200" in text -> LogTone.Success
    text.startsWith("DSH Web ·") || "│ dsh web: " in text -> LogTone.Info
    else -> LogTone.Output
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

// 只记录已收到的 Web 事件摘要；不暴露用户内容和认证资料。
internal fun webEventLine(row: JSONObject): String {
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
    return "DSH Web · $summary"
}

// 脱敏发生在入队前。启动 URL 只留下本机地址，并保留原始错误说明、路径和堆栈缩进。
private val escape = Regex("""\x1B(?:\[[0-?]*[ -/]*[@-~]|\][^\x07\x1b]*(?:\x07|\x1b\\))|[\x00-\x08\x0b-\x1f\x7f]""")
private val loginQuery = Regex("""(?i)(https?://127\.0\.0\.1:\d+/?)[?#]\S*""")
private val userInfo = Regex("""(://)[^/\s@]+@""")
private val credential = Regex("""(?i)\b(?:[\w-]*(?:token|secret|password|passwd|api[_-]?key|authorization|cookie)|key|session[_-]?id|signature)["']?\s*[:=].*""")
private val standalone = Regex("""(?i)\b(?:(?:bearer|basic)\s+\S+|sk-[\w.-]+|eyJ[\w-]+\.[\w-]+\.[\w-]+)""")
private val payload = Regex("""(?i)DSH/1\s|["'](?:messages|prompt|history|content|chapters|args|body|reasoning_content)["']\s*:""")
private val eventLog = Regex("""^((?:std(?:err|out) │ )?dsh: #\d+ tool/call) (.*)$""")

internal fun cleanLog(raw: String): String {
    var line = escape.replace(raw, "")
    payload.find(line)?.let { line = line.take(it.range.first) + "[已省略会话数据]" }
    eventLog.matchEntire(line)?.let { if (it.groupValues[2] !in localTools) return it.groupValues[1] + " MCP" }
    line = loginQuery.replace(line) { it.groupValues[1] + "[已脱敏]" }
    line = userInfo.replace(line, "://[已脱敏]@")
    line = credential.replace(line, "[已脱敏]")
    return standalone.replace(line, "[已脱敏]")
}
