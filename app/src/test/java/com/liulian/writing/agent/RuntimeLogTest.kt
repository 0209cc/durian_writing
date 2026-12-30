package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeLogTest {
    @Test fun npmDiagnosticsRetainMirrorButHideProxyAndQuery() {
        val line = "npm http fetch GET https://registry.npmmirror.com/@deepseek-ai%2fdsh"
        assertEquals(line, installOutput("$line?token=private"))
        assertFalse(installOutput("npm http fetch GET https://registry.npmmirror.com.private/test").contains("private"))
        assertEquals("Node.js stderr · getaddrinfo EBUSY", installOutput("npm error getaddrinfo EBUSY private"))
    }
    @Test fun consoleStartsEmptyAndOnlyKeepsRecentOutput() {
        val console = EngineConsole()
        assertTrue(console.rows.isEmpty())
        repeat(301) { console.append("line $it") }
        assertEquals(300, console.rows.size)
        assertEquals("line 1", console.rows.first())
    }

    @Test
    fun cliKeepsPublicOutputButNotPayloads() {
        val banner = "dsh 0.3.0-rc.3 · node v24.22.3 · linux/arm64 · pid=992"
        assertEquals("stderr │ $banner", cliLogLine(banner, true))
        assertEquals("stdout │ dsh: #14 turn/end completed", cliLogLine("dsh: #14 turn/end completed", false))
        for (s in listOf("DSH/1 {\"value\":\"private\"}", "dsh: #1 tool/call private", "Error sk-private", "${banner}private")) {
            assertFalse(cliLogLine(s, false).contains("private"))
            assertFalse(cliLogLine(s, true).contains("private"))
        }
    }

    private fun stdout(type: String, value: String) =
        nodeStdoutLine(JSONObject().put("type", type).put("value", value).put("session", "private-session"))

    @Test
    fun nodeReportsOnlyFrameTypeAndLength() {
        val payload = """{"key":"sk-private","args":{"content":"私人正文"},"session":"abc"}"""
        for (type in listOf("request", "answer", "mcp", "trace", "file")) {
            assertEquals("Node.js stdout · $type · ${payload.length} UTF-16", stdout(type, payload))
        }
        for (type in listOf("ready", "failed")) assertEquals("Node.js stdout · $type", stdout(type, payload))
        assertEquals("Node.js stdout · 未知消息", stdout("sk-private", payload))
        assertEquals("Node.js stdout · event", stdout("event", "invalid sk-private"))
    }

    @Test
    fun eventsKeepSequenceAndSourceButNeverArbitraryDetails() {
        val event = """{"seq":9,"type":"tool/call","detail":"read_chapter","args":"正文"}"""
        assertEquals("Node.js stdout · event #9 tool/call read_chapter", stdout("event", event))
        assertEquals("#9 tool/call", sessionLine(event.replace("read_chapter", "sk-secret")))
        assertEquals("#9 tool/call MCP", sessionLine(event.replace("read_chapter", "mcp_0_0_private")))
        assertEquals("#9", sessionLine(event.replace("tool/call", "private/session")))
        assertEquals("#9 user/message", sessionLine(event.replace("tool/call", "user/message")))
        assertEquals("#10 turn/end completed", sessionLine("""{"seq":10,"type":"turn/end","detail":"completed"}"""))
    }

    @Test
    fun stderrRetainsOnlyRecognizedDiagnostics() {
        assertEquals("Node.js stderr · DSH turn failed TypeError", nodeStderrLine("DSH turn failed: TypeError sk-secret"))
        assertEquals("Node.js stderr · EACCES libnovel_node.so", nodeStderrLine("EACCES /private/libnovel_node.so"))
        assertEquals("Node.js stderr · 内容已隐藏", nodeStderrLine("ERR_PRIVATE SIGSECRET libprivate.so 书稿"))
        assertEquals("Node.js stderr · 内容已隐藏", nodeStderrLine("Authorization: Bearer sk-secret"))
    }
}
