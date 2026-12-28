package com.liulian.writing

import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EngineExtensionsTest {
    private val server =
        Connector(
            "资料馆",
            "https://example.org/mcp",
            "test-token",
            """[{"name":"index.find","description":"查资料","inputSchema":{"type":"object","properties":{}}}]""",
            true,
        )

    @Test
    fun installationFallsBackOnlyOnFailure() = runBlocking {
        val failures = mutableListOf<RuntimeMode>()
        try {
            selectRuntime(true, { if (it != RuntimeMode.Embedded) throw IOException() }) { mode, _ -> failures += mode }
            fail("不能把 QuickJS 作为官方 CLI 安装成功")
        } catch (_: IOException) {}
        assertEquals(listOf(RuntimeMode.Node, RuntimeMode.Interpreter), failures)
        assertEquals(
            RuntimeMode.Interpreter,
            selectRuntime(true, { if (it == RuntimeMode.Node) error("restricted") }) { _, _ -> },
        )
        assertEquals(RuntimeMode.Embedded, selectRuntime(false, {}) { _, _ -> fail() })
        try {
            selectRuntime(true, { throw CancellationException() }) { _, _ -> fail() }
            fail()
        } catch (_: CancellationException) {}
        try {
            selectRuntime(true, { throw IOException() }) { _, _ -> }
            fail()
        } catch (_: IOException) {}
    }

    @Test
    fun importAndConfirm() = runBlocking {
        val doc = importSkill("\uFEFF---\r\nname: 叙事\r\ndescription: 检查文稿\r\n---\r\n保留视角")
        assertEquals(SkillDoc("叙事", "检查文稿", "保留视角"), doc)
        val config = Extensions(listOf(doc), listOf(server))
        // 工具说明存取后字段顺序可能会变
        val restored = Extensions.decode(JSONObject(config.encode()))
        assertEquals(config.skills, restored.skills)
        val saved = restored.connectors.single()
        assertEquals(server, saved.copy(tools = server.tools))
        val schema = org.json.JSONArray(saved.tools).getJSONObject(0)
        assertEquals("index.find", schema.getString("name"))
        assertEquals("查资料", schema.getString("description"))
        assertEquals("object", schema.getJSONObject("inputSchema").getString("type"))
        assertEquals(0, schema.getJSONObject("inputSchema").getJSONObject("properties").length())
        val tools = config.forTurn()
        val input = tools.attach("""{"system":"test"}""")
        val offered = JSONObject(input).getJSONArray("skills")
        assertFalse((0 until offered.length()).any { offered.getJSONObject(it).getString("name") == doc.name })
        assertFalse(listOf(doc.body, "test-token", "example.org").any { it in input })
        val result =
            tools.invoke("""{"name":"mcp_0_0_index_find","args":{"title":"测试"}}""") {
                assertEquals("index.find", it.tool)
                assertTrue(it.server.endsWith("example.org"))
                assertTrue("测试" in it.arguments)
                false
            }
        assertTrue("拒绝" in result)
        assertTrue(
            "未启用" in
                tools.invoke("""{"name":"other"}""") {
                    fail()
                    true
                }
        )
        for (url in listOf("http://example.org", "https://secret@example.org", "https://example.org/?api=key")) {
            assertTrue(runCatching { server.copy(url = url).endpoint() }.isFailure)
        }
    }

    @Test
    fun mcpInitializationPagingAndEventStream() = runBlocking {
        val seen = mutableListOf<String>()
        val client =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val body = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
                    val method = body.getString("method")
                    seen.add(method)
                    val response =
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK").code(200)
                    check(request.header("Authorization") == "Bearer test-token")
                    if (method != "initialize")
                        check(
                            request.header("Mcp-Session-Id") == "session" &&
                                request.header("MCP-Protocol-Version") == "2025-06-18"
                        )
                    val result =
                        when (method) {
                            "initialize" -> {
                                response.header("Mcp-Session-Id", "session")
                                """{"protocolVersion":"2025-06-18"}"""
                            }
                            "notifications/initialized" -> {
                                check(!body.has("id"))
                                return@addInterceptor response.code(202).body("".toResponseBody()).build()
                            }
                            "tools/list" ->
                                if (body.getJSONObject("params").optString("cursor") == "more")
                                    """{"tools":${server.tools}}"""
                                else """{"tools":[],"nextCursor":"more"}"""
                            "tools/call" -> {
                                check(body.getJSONObject("params").getString("name") == "index.find")
                                """{"content":[{"type":"text","text":"归来"}]}"""
                            }
                            else -> error(method)
                        }
                    val data = """{"jsonrpc":"2.0","id":${body.getInt("id")},"result":$result}"""
                    response
                        .body(
                            if (method == "tools/call")
                                ("data: {\"method\":\"notifications/progress\"}\n\ndata: $data\n\n").toResponseBody(
                                    "text/event-stream".toMediaType()
                                )
                            else data.toResponseBody("application/json".toMediaType())
                        )
                        .build()
                }
                .build()
        assertTrue("index.find" in McpClient(server, client).discover())
        assertTrue("归来" in McpClient(server, client).call("index.find", JSONObject()).toString())
        assertEquals(
            listOf(
                "initialize",
                "notifications/initialized",
                "tools/list",
                "tools/list",
                "initialize",
                "notifications/initialized",
                "tools/call",
            ),
            seen,
        )
    }

    @Test
    fun dshLoadsSkillOnDemandAndCallsRemote() = runBlocking {
        val tools = Extensions(listOf(SkillDoc("叙事", "检查视角", "保留第三人称", true)), listOf(server)).forTurn()
        val input = tools.attach(Book().agentInput(Route(model = "test"), "", "执行检查"))
        val events = mutableListOf<String>()
        var calls = 0
        val result =
            runDsh(
                File("src/main/assets/agent.js").readText(),
                input,
                {},
                event = { events.add(sessionLine(it)) },
                mcp = {
                    assertEquals("mcp_0_0_index_find", JSONObject(it).getString("name"))
                    """{"result":"河堤"}"""
                },
            ) { body ->
                assertFalse("test-token" in body)
                when (++calls) {
                    1 -> {
                        assertFalse("保留第三人称" in body)
                        assertTrue("叙事" in body)
                        """{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[{"id":"t1","type":"function","function":{"name":"skill","arguments":"{\"name\":\"叙事\"}"}},{"id":"t2","type":"function","function":{"name":"mcp_0_0_index_find","arguments":"{}"}}]}}]}"""
                    }
                    else -> {
                        assertTrue("保留第三人称" in body && "河堤" in body)
                        """{"choices":[{"finish_reason":"stop","message":{"content":"OK"}}]}"""
                    }
                }
            }
        assertEquals("OK", result)
        assertEquals(2, calls)
        assertTrue(events.last().endsWith("turn/end completed"))
        assertTrue(events.any { it.endsWith("tool/call skill") })
        assertFalse(events.any { "河堤" in it || "叙事" in it || "执行检查" in it })
    }
}
