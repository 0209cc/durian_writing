package com.liulian.writing

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeepSeekSearchTest {
    private val key = "synthetic-search-key"
    private val query = "明代 \"瓷器\" &海外贸易?"
    private val requests = mutableListOf<Request>()

    private fun tools(token: String = key, status: Int = 200, reply: String = """{"results":[]}"""): WritingPlugins {
        val client = writingSearchClient.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("mock").code(status)
                .body(reply.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return WritingPlugins(Book(), searchUrl = DEEPSEEK_SEARCH_URL, searchToken = token, client = client)
    }

    private suspend fun WritingPlugins.lookup(text: String = query, confirm: suspend (McpApproval) -> Boolean = { true }) =
        JSONObject(invoke("mcp_web_search", JSONObject().put("query", text), confirm))

    @Test fun onlyApprovedKeywordsAreSentToTheFixedEndpoint() = runBlocking {
        val tools = tools(reply = """{"results":[
            {"url":"https://museum.example.org/1","title":"瓷器","snippet":"<b>展品</b>","date":"2025-01-01","content":"全文不可见"},
            {"url":"https://museum.example.org/2","title":"海运","summary":"贸易航线","date":null},
            {"url":"https://museum.example.org/1","title":"重复条目"},
            {"url":"http://museum.example.org/3","title":"非 HTTPS 条目"}]}""")
        assertTrue("DeepSeek 联网搜索" in tools.definitions.toString())
        assertFalse(key in tools.definitions.toString())
        var approvals = 0
        val result = tools.lookup {
            approvals++
            assertTrue(requests.isEmpty())
            assertEquals(query, it.arguments)
            assertTrue("api.deepseek.com" in it.server && "费用" in it.notice)
            assertFalse(key in it.arguments + it.server + it.notice)
            true
        }.getString("result")
        assertEquals(1, approvals)
        val sent = requests.single()
        assertEquals("POST", sent.method)
        assertEquals("https://api.deepseek.com/v1/tools/search", sent.url.toString())
        assertEquals("Bearer $key", sent.header("Authorization"))
        val body = requireNotNull(sent.body)
        assertTrue(body.isOneShot())
        assertEquals("application/json", body.contentType().toString().substringBefore(';'))
        val json = JSONObject(Buffer().also { body.writeTo(it) }.readUtf8())
        assertEquals(setOf("query", "count", "need_content"), json.keys().asSequence().toSet())
        assertEquals(query, json.getString("query"))
        assertEquals(5, json.getInt("count"))
        assertFalse(json.getBoolean("need_content"))
        assertTrue(listOf("展品", "2025-01-01", "贸易航线", "https://museum.example.org/1", "不可信").all { it in result })
        assertFalse(listOf(key, "<b>", "全文不可见", "重复条目", "非 HTTPS 条目").any { it in result })
    }

    @Test fun invalidConfigurationOrRefusalMakesNoRequest() = runBlocking {
        assertFalse(validSearchService(DEEPSEEK_SEARCH_URL, ""))
        assertFalse(validSearchService(DEEPSEEK_SEARCH_URL, "x\ny"))
        assertFalse(validSearchService("https://api.deepseek.com/other", key))
        assertTrue(tools(token = "").lookup { error("不能要求确认") }.has("error"))
        assertTrue(tools().lookup(key) { error("不能显示密钥") }.has("error"))
        assertTrue("拒绝" in tools().lookup { false }.getString("error"))
        assertTrue(requests.isEmpty())
    }

    @Test fun serviceErrorsDoNotEchoCredentialsOrRetry() = runBlocking {
        for (code in listOf(401, 402, 403, 429)) {
            val reason = tools(status = code, reply = "private-error-$key").lookup().getString("error")
            assertTrue("HTTP $code" in reason && key !in reason && "private-error" !in reason)
        }
        assertEquals(4, requests.size)
        val echoed = tools(reply = """{"results":[{"url":"https://example.org","title":"公开","snippet":"$key"}]}""")
        val reason = echoed.lookup().getString("error")
        assertTrue("凭据" in reason && key !in reason)
        assertTrue("未找到" in tools().lookup().getString("result"))
    }
}
