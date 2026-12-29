package com.liulian.writing

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CacheUsageTest {
    private fun report(fields: String) = JSONObject().put("usage", JSONObject(fields))

    private fun usage(fields: String) = TurnUsage().record(report(fields))

    @Test
    fun speedUsesOnlyTheLatestReportedOutputAndElapsedTime() {
        val earlier = usage("""{"prompt_tokens":50,"completion_tokens":500}""")
        val reply = report("""{"input_tokens":1200,"output_tokens":63}""")
        val stats = earlier.record(reply, elapsedNanos = 2_500_000_000L)
        assertEquals(563L, stats.output)
        assertEquals("25.2", stats.speedText())
        val book = Book(chats = listOf(Chat(usage = stats)))
        assertEquals(stats, parseBook(JSONObject(book.json(local = true).toString())).chat.usage)
        assertEquals("—", parseBook(book.json()).chat.usage.speedText())
        assertEquals("—", stats.record(JSONObject(), 100_000_000L).speedText())
        assertEquals("—", stats.record(report("""{"input_tokens":100}"""), 100_000_000L).speedText())
        assertEquals("—", stats.record(reply, 0L).speedText())
        assertEquals("—", earlier.json().usageStats().speedText())
    }

    @Test
    fun compactTokenUnitsAreConsistentAtWindowBoundaries() {
        assertEquals("999", 999.shortTokens())
        assertEquals("1K", 1_000.shortTokens())
        assertEquals("65.5K", 65_536.shortTokens())
        assertEquals("1M", 999_999.shortTokens())
        assertEquals("1M", 1_000_000.shortTokens())
        assertEquals("1.05M", 1_048_576.shortTokens())
        assertEquals("3.2M", 3_200_000L.shortTokens())
    }

    @Test
    fun compatibleStreamMergesUsageAfterFinishWithoutCountingSnapshotsTwice() {
        val sent = mutableListOf<JSONObject>()
        val sse =
            """
            data: {"usage":null,"choices":[{"delta":{"content":"风"}}]}
            data: {"usage":{"prompt_tokens":125,"completion_tokens":1,"prompt_tokens_details":{"cached_tokens":50}},"choices":[{"delta":{"content":"起"},"finish_reason":"stop"}]}
            data: {"choices":[],"usage":{"completion_tokens":2,"prompt_tokens_details":{"audio_tokens":0}}}
            data: {"usage":{}}
            data: [DONE]
            """.trimIndent()
        val response = request(sent, """{"stream_options":{"include_obfuscation":false}}""") { 200 to sse }
        val options = sent.single().getJSONObject("stream_options")
        assertTrue(options.getBoolean("include_usage"))
        assertFalse(options.getBoolean("include_obfuscation"))
        assertTrue("风起" in response.toString())
        val stats = TurnUsage().record(response)
        assertEquals(TurnUsage(125, 2, 50, true, 1, 1, 125), stats)
        assertEquals("40%", stats.cacheRateText())
    }

    @Test
    fun retryOnlyWhenTheUsageOptionIsRejectedBeforeStreaming() {
        val sent = mutableListOf<JSONObject>()
        val response = request(sent) { n ->
            if (n == 1) 422 to """{"error":{"message":"unknown parameter stream_options"}}"""
            else 200 to "data: {\"choices\":[{\"delta\":{\"content\":\"晴\"}}]}\n\ndata: [DONE]"
        }
        assertEquals(2, sent.size)
        assertTrue(sent.first().getJSONObject("stream_options").getBoolean("include_usage"))
        assertFalse(sent.last().has("stream_options"))
        assertTrue("晴" in response.toString())
        sent.clear()
        assertThrows(IOException::class.java) { request(sent) { 400 to "invalid model" } }
        assertEquals(1, sent.size)
        sent.clear()
        assertThrows(IOException::class.java) { request(sent) { 400 to "unsupported stream_options" } }
        assertEquals(2, sent.size)
    }

    // 经过真正的 ModelClient 请求构造、SSE 读取、[DONE] 和结果序列化，不访问网络。
    private fun request(sent: MutableList<JSONObject>, body: String = "{}", reply: (Int) -> Pair<Int, String>): JSONObject {
        val transport = modelTransport.newBuilder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            sent.add(JSONObject(buffer.readUtf8()))
            val (code, data) = reply(sent.size)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("test")
                .body(data.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }.build()
        val client = ModelClient(Route("https://example.org/v1", "writer"), transport)
        return runBlocking { JSONObject(client.request(body) {}) }
    }

    @Test
    fun providerFieldsUseTheirOwnInputDenominators() {
        val deepSeek = usage(
            """{"prompt_tokens":100,"completion_tokens":2,"prompt_tokens_details":{},"prompt_cache_hit_tokens":"72"}"""
        )
        assertEquals("72%", deepSeek.cacheRateText())
        val counts = usage("""{"prompt_cache_hit_tokens":72,"prompt_cache_miss_tokens":28,"completion_tokens":2}""")
        val misses = usage("""{"prompt_tokens":100,"prompt_cache_miss_tokens":28,"completion_tokens":2}""")
        assertEquals(deepSeek, counts)
        assertEquals(deepSeek, misses)
        val responses = usage("""{"input_tokens":100,"output_tokens":2,"input_tokens_details":{"cached_tokens":72}}""")
        assertEquals(deepSeek, responses)
        val anthropic = usage(
            """{"input_tokens":20,"cache_creation_input_tokens":8,"cache_read_input_tokens":72,"output_tokens":2}"""
        )
        assertEquals(deepSeek, anthropic)
        val gemini = JSONObject(
            """{"usageMetadata":{"promptTokenCount":100,"candidatesTokenCount":2,"cachedContentTokenCount":72}}"""
        )
        assertEquals(deepSeek, TurnUsage().record(gemini))
    }

    @Test
    fun inputAndCacheRemainUsableWhenNoOutputCountWasReported() {
        val stream = CompletionStream()
        stream.push("""{"choices":[{"delta":{"content":"风"},"usage":{"prompt_tokens":120,"cached_tokens":40}}]}""") {}
        stream.push("""{"choices":[],"usage":{"cached_tokens":null}}""") {}
        val stats = TurnUsage().record(JSONObject(stream.result(true)))
        assertEquals("33.3%", stats.cacheRateText())
        assertEquals(0, stats.outputReports)
        assertEquals(stats, stats.json().usageStats())
    }

    @Test
    fun unknownDoesNotMeanZeroAndSmallHitsAreNotRoundedToZero() {
        fun rate(value: String) = usage("""{"prompt_tokens":10000,"completion_tokens":1,"cached_tokens":$value}""").cacheRateText()
        for (value in listOf("null", "-1", "10001", "0.5", "true", "\"bad\"")) assertEquals("—", rate(value))
        assertEquals("—", usage("""{"prompt_tokens":10000,"completion_tokens":1}""").cacheRateText())
        assertEquals("—", usage("""{"prompt_tokens":0,"completion_tokens":1,"cached_tokens":0}""").cacheRateText())
        assertEquals("0%", rate("0"))
        assertEquals("<0.1%", rate("1"))
        assertEquals("0.5%", rate("50"))
        assertEquals(">99.9%", rate("9999"))
        assertEquals("100%", rate("10000"))
    }

    @Test
    fun onlyInputsWithCacheReportsAreWeightedAndSavedLocally() {
        val known = report("""{"prompt_tokens":100,"completion_tokens":2,"prompt_cache_hit_tokens":80}""")
        val unknown = report("""{"prompt_tokens":900,"completion_tokens":3}""")
        val mixed = TurnUsage().record(unknown).record(known).record(JSONObject())
        assertEquals("80%", mixed.cacheRateText())
        assertEquals(1000L, mixed.input)
        assertEquals(100L, mixed.cacheInput)
        assertEquals(2, mixed.reports)
        assertEquals(3, mixed.calls)
        val book = Book(chats = listOf(Chat(usage = mixed)))
        val saved = parseBook(JSONObject(book.json(local = true).toString())).chat.usage
        assertEquals(mixed, saved)
        assertEquals(TurnUsage(), parseBook(book.json()).chat.usage)
        val miss = report("""{"prompt_tokens":300,"completion_tokens":0,"cached_tokens":0}""")
        assertEquals("20%", saved.record(miss).cacheRateText())
        assertEquals("20%", TurnUsage().record(miss).record(known).record(unknown).cacheRateText())
    }

    @Test
    fun legacyMixedHistoryDoesNotInventADenominatorOrPoisonFutureReports() {
        val old = JSONObject("""{"in":1000,"out":8,"cache":600,"known":true,"reports":2,"calls":2,"last":100}""")
        assertEquals("60%", old.usageStats().cacheRateText())
        val mixed = old.put("known", false).usageStats()
        assertEquals("—", mixed.cacheRateText())
        assertEquals(1000L, mixed.input)
        val next = mixed.record(report("""{"prompt_tokens":40,"completion_tokens":2,"cached_tokens":30}"""))
        assertEquals("75%", next.json().usageStats().cacheRateText())
        assertEquals(1040L, next.input)
    }
}
