package com.liulian.writing

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelPerformanceTest {
    @Test
    fun burstShowsFirstAndLastWithoutCopyingEveryPrefix() {
        var now = 0L
        val stream = CompletionStream { now }
        val previews = mutableListOf<String>()
        val show: (String) -> Unit = { previews.add(it) }
        repeat(1024) {
            stream.push("""{"choices":[{"delta":{"content":"舟"}}]}""", show)
            if (it == 0) assertEquals(listOf("舟"), previews)
            now += 1_000_000L
        }
        stream.push("""{"choices":[{"finish_reason":"stop"}]}""", show)
        stream.push("""{"choices":[],"usage":{"completion_tokens":1024}}""", show)
        stream.flush(show)
        val result = JSONObject(stream.result(false))
        assertEquals(33, previews.size)
        assertEquals(16928, previews.sumOf { it.length })
        assertEquals("舟".repeat(1024), previews.last())
        assertEquals(
            previews.last(),
            result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"),
        )
        assertEquals(1024, result.getJSONObject("usage").getInt("completion_tokens"))
    }

    @Test
    fun longInterleavedToolCallsKeepOrderAndReasoningOutOfPreviews() {
        val stream = CompletionStream { 0L }
        fun push(delta: String) = stream.push("""{"choices":[{"delta":$delta}]}""") { fail("不能把工具参数或思考内容当正文") }
        push(
            """{"reasoning_content":"推理","tool_calls":[{"index":1,"id":"b","function":{"name":"write_","arguments":"["}}]}"""
        )
        push("""{"tool_calls":[{"index":0,"id":"a","function":{"name":"read","arguments":"{}"}}]}""")
        repeat(2048) { push("""{"tool_calls":[{"index":1,"function":{"arguments":"12,"}}]}""") }
        push("""{"tool_calls":[{"index":1,"function":{"name":"chapter","arguments":"0]"}}]}""")
        val msg = JSONObject(stream.result(true)).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val tools = msg.getJSONArray("tool_calls")
        assertEquals("推理", msg.getString("reasoning_content"))
        assertEquals("a", tools.getJSONObject(0).getString("id"))
        assertEquals("b", tools.getJSONObject(1).getString("id"))
        val fn = tools.getJSONObject(1).getJSONObject("function")
        assertEquals("write_chapter", fn.getString("name"))
        assertEquals("[" + "12,".repeat(2048) + "0]", fn.getString("arguments"))
    }

    @Test
    fun escapedHistoryMatchesFullSerializationDownToOneToken() {
        fun request(start: Int): String {
            val rows = JSONArray()
            fun add(role: String, value: String) {
                rows.put(JSONObject().put("role", role).put("content", value))
            }
            add("system", "保持文风")
            for (i in start until 50) {
                add("user", "第 $i 轮")
                add("assistant", "潮水🌊\n\"</桥>\\\t".repeat(8))
            }
            add("user", "继续")
            return JSONObject().put("messages", rows).toString()
        }
        // 用整包重新算出正好装下后 20 对的窗口，少一个 token 就应只再去掉一对。
        val expected = request(30)
        val budget = tokensOf(expected) + 42 * 6 + 900
        val limit = (1800..65536).first { inputBudget(it) == budget }
        val raw = request(0)
        assertEquals(expected, fitWindow(raw, limit, 1) {})
        assertEquals(request(31), fitWindow(raw, limit - 1, 1) {})
        assertEquals(raw, fitWindow(raw, 65536, 1) { fail("窗口充足时不该裁剪") })
    }

    @Test
    fun doneWithoutFinishFlushesTailAndKeepsOriginalSettings() = runBlocking {
        val count = AtomicInteger()
        val route =
            Route("https://api.openai.com/v1", "author", depth = "HIGH", thinkingProtocol = "Effort", maxOutput = 5000)
        val raw = """{"model":"author","messages":[{"role":"user","content":"保留原文"}],"max_tokens":3210}"""
        val sent = Buffer()
        val transport =
            modelTransport
                .newBuilder()
                .addInterceptor { chain ->
                    count.incrementAndGet()
                    chain.request().body!!.writeTo(sent)
                    val data =
                        "data: {\"choices\":[{\"delta\":{\"content\":\"行\"}}]}\n\ndata:{\"choices\":[{\"delta\":{\"content\":\"舟\"}}]}\n\ndata: [DONE]\n\n"
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(data.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
                .build()
        val previews = mutableListOf<String>()
        val result = ModelClient(route, transport).request(raw) { previews.add(it) }
        val expected = route.body(raw).put("stream_options", JSONObject().put("include_usage", true))
        assertEquals(expected.toString(), sent.readUtf8())
        assertEquals(1, count.get())
        assertEquals(listOf("行", "行舟"), previews)
        assertTrue("行舟" in result)
    }

    @Test
    fun stoppingOneChannelDoesNotCancelAnotherOnSharedTransport() = runBlocking {
        val entered = CountDownLatch(2)
        val release = CountDownLatch(1)
        val calls = ConcurrentHashMap<String, Call>()
        val transport =
            modelTransport
                .newBuilder()
                .addInterceptor { chain ->
                    calls[chain.request().header("X-Channel")!!] = chain.call()
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        fun client(name: String) =
            ModelClient(Route("https://example.org", "author", extra = "X-Channel: $name"), transport)
        val a = client("a")
        val b = client("b")
        val first = async(Dispatchers.Default) { runCatching { a.request("{}") {} } }
        val second = async(Dispatchers.Default) { b.request("{}") {} }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            a.stop()
            assertTrue(calls.getValue("a").isCanceled())
            assertFalse(calls.getValue("b").isCanceled())
        } finally {
            release.countDown()
        }
        assertTrue(first.await().isFailure)
        assertEquals("{}", second.await())
    }
}
