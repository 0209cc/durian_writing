package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeLogTest {
    @Test fun rejectForeignHostsAndRedactLaunchSecrets() {
        val line = "dsh web: http://127.0.0.1:49888/?token=private"
        assertEquals(49888, webLaunch(line)?.port)
        for (bad in listOf("127.0.0.1.example", "127.0.0.1:22@example.org", "localhost", "0.0.0.0"))
            assertNull(webLaunch(line.replace("127.0.0.1", bad)))
        assertNull(webLaunch(line.substringBefore('?')))
        assertEquals("dsh web: http://127.0.0.1:49888/[已脱敏]", cleanLog(line))
    }
    @Test fun consoleStartsEmptyAndOnlyKeepsRecentOutput() {
        val console = EngineConsole()
        assertTrue(console.rows.isEmpty())
        repeat(301) { console.append("line $it") }
        assertEquals(301, console.rows.size)
        assertEquals("line 0", console.rows.first())
        val snapshot = console.entries
        repeat(2200) { console.append("x".repeat(1000)) }
        assertTrue(console.entries.size < 2200)
        assertEquals(301, snapshot.size)
        assertEquals(2501L, console.entries.last().id)
    }

    @Test
    fun cliKeepsPublicOutputButNotPayloads() {
        val banner = "dsh 0.3.0-rc.3 · node v24.22.3 · linux/arm64 · pid=992"
        val console = EngineConsole()
        console.drain("$banner\n    at foo (/root/app.js:56:1)\n".byteInputStream(), true)
        console.drain("dsh: #14 turn/end completed".byteInputStream(), false)
        assertEquals(listOf("stderr │ $banner", "stderr │     at foo (/root/app.js:56:1)",
            "stdout │ dsh: #14 turn/end completed"), console.rows)
        for (s in listOf("DSH/1 {\"value\":\"private\"}", "dsh: #1 tool/call private", "Error sk-private",
            "Authorization: Bearer private", "Cookie: session=private", "https://me:private@host/path",
            "{\"api_key\":\"private\"}", "[auth] token=private", "content: {\"messages\":[\"private\"]}")) {
            assertFalse(s, cleanLog(s).contains("private"))
        }
    }

    private fun stdout(type: String, value: String) =
        webEventLine(JSONObject().put("type", type).put("value", value).put("session", "private-session"))

    @Test
    fun nodeReportsOnlyFrameTypeAndLength() {
        val payload = """{"key":"sk-private","args":{"content":"私人正文"},"session":"abc"}"""
        for (type in listOf("request", "answer", "mcp", "trace", "file")) {
            assertEquals("DSH Web · $type · ${payload.length} UTF-16", stdout(type, payload))
        }
        for (type in listOf("ready", "failed")) assertEquals("DSH Web · $type", stdout(type, payload))
        assertEquals("DSH Web · 未知消息", stdout("sk-private", payload))
        assertEquals("DSH Web · event", stdout("event", "invalid sk-private"))
    }

    @Test
    fun eventsKeepSequenceAndSourceButNeverArbitraryDetails() {
        val event = """{"seq":9,"type":"tool/call","detail":"read_chapter","args":"正文"}"""
        assertEquals("DSH Web · event #9 tool/call read_chapter", stdout("event", event))
        assertEquals("#9 tool/call", sessionLine(event.replace("read_chapter", "sk-secret")))
        assertEquals("#9 tool/call MCP", sessionLine(event.replace("read_chapter", "mcp_0_0_private")))
        assertEquals("#9", sessionLine(event.replace("tool/call", "private/session")))
        assertEquals("#9 user/message", sessionLine(event.replace("tool/call", "user/message")))
        assertEquals("#10 turn/end completed", sessionLine("""{"seq":10,"type":"turn/end","detail":"completed"}"""))
    }

    @Test
    fun diagnosticsKeepLongLinesAndDistinguishWarningsFromErrors() {
        val text = "路径".repeat(1800) + " ERR_NEW_CODE: invalid option"
        assertEquals(text, cleanLog("\u001b[31m$text\u001b[0m"))
        assertEquals(LogTone.Command, logTone("$ /bin/bash -ec 'echo ok'"))
        assertEquals(LogTone.Output, logTone("stdout │ v24.22.3"))
        assertEquals(LogTone.Info, logTone("DSH Web · event #1 turn/start"))
        assertEquals(LogTone.Success, logTone("[exit 0]"))
        assertEquals(LogTone.Warning, logTone("stderr │ (node:123) ExperimentalWarning: SQLite"))
        for (s in listOf("[exit 159]", "stderr │     at node:fs:56", "stdout │ TypeError: invalid", "DSH Web · failed"))
            assertEquals(LogTone.Error, logTone(s))
        val console = EngineConsole()
        console.failure("启动", IllegalStateException("EACCES /root/run.js", java.io.IOException("sk-private")))
        assertTrue(console.rows.any { "EACCES /root/run.js" in it })
        assertTrue(console.rows.any { "Caused by: java.io.IOException" in it })
        assertTrue(console.rows.any { "RuntimeLogTest.kt:" in it })
        console.failure("模型", IllegalArgumentException("private manuscript"), privateInput = true)
        assertTrue(console.entries.all { it.tone == LogTone.Error && "private" !in it.text })
    }
}
