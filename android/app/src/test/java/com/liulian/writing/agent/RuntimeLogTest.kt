package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeLogTest {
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
        assertEquals("QuickJS · event #9 tool/call read_chapter", quickJsEventLine(event))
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
