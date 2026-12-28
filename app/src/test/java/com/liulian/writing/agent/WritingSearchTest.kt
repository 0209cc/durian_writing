package com.liulian.writing

import java.net.Proxy
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WritingSearchTest {
    private val endpoint = "https://example.org/search"
    private val secret = "private-test-token"
    private val query = "唐代 &q=服饰 #?"

    private fun plugins(
        url: String = "",
        token: String = "",
        code: Int = 200,
        type: String = "application/json",
        response: (Request) -> String,
    ): WritingPlugins {
        val mock = writingSearchClient.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test").code(code)
                .body(response(request).toResponseBody(type.toMediaType())).build()
        }.build()
        return WritingPlugins(Book(), searchUrl = url, searchToken = token, client = mock)
    }

    private suspend fun WritingPlugins.search(
        text: String = query,
        confirm: suspend (McpApproval) -> Boolean = { true },
    ) = JSONObject(invoke("mcp_web_search", JSONObject().put("query", text), confirm))

    @Test
    fun validatesAddressAndTransportBeforeSending() {
        assertFalse(writingSearchClient.followRedirects)
        assertFalse(writingSearchClient.retryOnConnectionFailure)
        assertEquals(Proxy.NO_PROXY, writingSearchClient.proxy)
        assertTrue(writingSearchClient.callTimeoutMillis in 1..15000)
        assertTrue(validSearchService(endpoint, secret))
        for (url in listOf("", "http://example.org", "https://example.org:8080", "https://site.local",
            "https://user@example.org", "https://127.0.0.1", "https://[::1]", "$endpoint?key=x", "$endpoint#anchor")) {
            assertFalse(url, validSearchService(url, secret))
        }
        assertFalse(validSearchService(endpoint, "abc\nheader"))
    }

    @Test
    fun noNetworkBeforeApprovalOrOnInvalidInput() = runBlocking {
        var sent = false
        val plugin = plugins { sent = true; "{}" }
        assertTrue("拒绝" in plugin.search { false }.getString("error"))
        for (input in listOf(" ", "a\nb", "x".repeat(161), "abc\u202E")) {
            assertTrue(plugin.search(input) { fail(); true }.has("error"))
        }
        try {
            plugin.search { throw CancellationException() }
            fail()
        } catch (_: CancellationException) {}
        assertFalse(sent)
    }

    @Test
    fun defaultWikiEncodesQueryAndStripsHighlightMarkup() = runBlocking {
        lateinit var request: Request
        val plugin = plugins {
            request = it
            """{"query":{"search":[{"title":"唐朝","snippet":"<span>唐</span>代<script>secret</script>","pageid":123}]}}"""
        }
        val result = plugin.search { assertEquals(query, it.arguments); assertTrue("zh.wikipedia.org" in it.server); true }
        assertEquals("zh.wikipedia.org", request.url.host)
        assertEquals(query, request.url.queryParameter("srsearch"))
        assertNull(request.url.queryParameter("q"))
        assertNull(request.header("Authorization"))
        val text = result.getString("result")
        assertTrue("唐朝" in text && "唐代" in text && "https://zh.wikipedia.org/?curid=123" in text)
        assertFalse("secret" in text || "<span>" in text)
    }

    @Test
    fun retiredProviderIsNotACustomSearchEndpoint() = runBlocking {
        val old = "https://api.crossref.org/works"
        for (token in listOf("", secret)) {
            assertFalse(validSearchService(old, token))
            val plugin = plugins(old, token) { error("must not send") }
            assertTrue(plugin.search { fail(); true }.has("error"))
        }
    }

    @Test
    fun searxUsesConfiguredHostDeduplicatesAndFiltersSources() = runBlocking {
        lateinit var request: Request
        val plugin = plugins(endpoint, secret) {
            request = it
            """{"results":[{"title":"危险","url":"javascript:alert(1)"},
                {"title":"本机","url":"https://127.0.0.1/"},
                {"title":"资料","url":"https://news.example.org/abc","content":"<b>来源</b>"},
                {"title":"重复","url":"https://news.example.org/abc"}]}"""
        }
        assertFalse(secret in plugin.definitions.toString())
        val result = plugin.search {
            assertTrue("example.org" in it.server && query == it.arguments)
            assertFalse(secret in it.server + it.arguments + it.notice)
            true
        }.getString("result")
        assertEquals(query, request.url.queryParameter("q"))
        assertEquals("json", request.url.queryParameter("format"))
        assertEquals("Bearer $secret", request.header("Authorization"))
        assertTrue("资料" in result && "来源" in result && "https://news.example.org/abc" in result)
        assertFalse(listOf(secret, "危险", "本机", "重复").any { it in result })
    }

    @Test
    fun failuresDoNotLeakCredentialsOrServerBodies() = runBlocking {
        val errors = listOf(
            plugins(code = 302) { secret } to "重定向",
            plugins(code = 429) { secret } to "限流",
            plugins(type = "text/html") { secret } to "JSON",
            plugins { throw SocketTimeoutException(secret) } to "超时",
            plugins { "x".repeat(524289) } to "512",
            plugins { "{" } to "格式",
            plugins(endpoint, secret) { """{"results":[{"title":"$secret","url":"https://example.org"}]}""" } to "凭据",
        )
        for ((plugin, expected) in errors) {
            val message = plugin.search().getString("error")
            assertTrue(message, expected in message && secret !in message)
        }
        val empty = plugins(endpoint) { """{"results":[]}""" }
        assertTrue("未找到" in empty.search().getString("result"))
    }
}
