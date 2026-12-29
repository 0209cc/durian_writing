package com.liulian.writing

import java.io.IOException
import java.net.URL
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccountSessionTest {
    private val token = "fake-for-tests"
    private val grant = JSONObject().put("issuer", "https://platform.deepseek.com").put("token", token)
    private val deep = LoginResult(grant, listOf(ModelOption("deepseek-flash", thinking = Thinking.DeepSeek)), "测试作者", "https://example.org/icon").provider(LoginKind.DeepSeek)
    private val route = ModelBook(listOf(deep)).route
    private val chat = """{"model":"other","messages":[{"role":"system","content":"设定"},{"role":"user","content":"续写"}]}"""
    private fun fake(status: Int, data: String, inspect: (Request) -> Unit) = OkHttpClient.Builder().addInterceptor {
        inspect(it.request())
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(status).message("test")
            .body(data.toResponseBody("text/event-stream".toMediaType())).build()
    }.build()

    @Test fun profileAndWalletData() {
        val result = ModelBook.decode(JSONObject(ModelBook(listOf(deep)).encode())).current
        assertEquals("测试作者", result.account!!.name)
        assertEquals("https://example.org/icon", result.account.avatar)
        assertTrue(result.key.isEmpty())
        assertFalse(result.toString().contains(token))
        val wallets = JSONObject("""{"normal_wallets":[{"currency":"CNY","balance":"50.004000"},{"currency":"USD","balance":"0E-16"}],"bonus_wallets":[{"currency":"CNY","balance":".50"}]}""")
        assertEquals("余额 ¥50.00 / $0.00 · 赠金 ¥0.50", DeepSeekLogin.wallets(wallets))
        val bonus = JSONObject("""{"bonus_wallets":[{"currency":"USD","balance":"1.005"}]}""")
        assertEquals("赠金 $1.01", DeepSeekLogin.wallets(bonus))
        assertEquals("", DeepSeekLogin.wallets(JSONObject()))
        assertEquals("", DeepSeekLogin.wallets(JSONObject("""{"normal_wallets":[{"currency":"CNY","balance":"1E10000000"}]}""")))
    }

    @Test fun fixedOriginsAndModelCatalog() {
        val path = "/dsh/authorize"
        assertEquals("platform.deepseek.com", DeepSeekLogin.platformPage("https://platform.deepseek.com$path?test=1", path).host)
        for (host in listOf("platform.deepseek.com.example.org", "platform.deepseek.com:8888", "user@platform.deepseek.com"))
            assertTrue(runCatching { DeepSeekLogin.platformPage("https://$host$path", path) }.isFailure)
        val models = DeepSeekLogin.catalog(JSONObject("""{"data":[{"id":"other"},{"id":"new-model","api_capabilities":{"anthropic_messages":{}},"max_output_tokens":16000,"input_modalities":["text","image"]},{"id":"deepseek-v4-pro"}]}"""))
        assertEquals(listOf("new-model", "deepseek-v4-pro"), models.map { it.id })
        assertEquals(16000, models.first().maxOutput)
        assertTrue(models.first().vision)
        assertFalse(models.last().vision)
    }

    @Test fun noCredentialForChangedEndpointOrDetachedRoute() = runBlocking {
        val vault = AccountStore { }
        vault.attach(ModelBook(listOf(deep)))
        assertTrue(route.configured)
        val session = route.account!!
        for (tampered in listOf(route.copy(endpoint = "https://example.org"), route.copy(extra = "X-Other: 1"), route.copy(key = "a"))) {
            assertTrue(runCatching { session.authorized(tampered) { fail() } }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { route.headers() }.isFailure)
        vault.commit(ModelBook())
        assertFalse(route.configured)
        assertTrue(runCatching { session.authorized(route) { fail() } }.exceptionOrNull() is AccountRejected)
    }

    @Test fun rejectedLoginCannotBeReused() = runBlocking {
        var saved = ""
        AccountStore { saved = it.encode() }.attach(ModelBook(listOf(deep)))
        val api = ModelClient(route, fake(401, "sensitive") { })
        val failure = runCatching { api.request(chat) {} }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(failure!!.message!!.contains("sensitive"))
        assertFalse(route.configured)
        assertFalse(ModelBook.decode(JSONObject(saved)).route.configured)
    }

    private fun events(vararg lines: String) = lines.joinToString("\n\n", postfix = "\n\n") { "data: $it" }
    @Test fun deepSeekMessagesStreamAndUsage() = runBlocking {
        var sent: Request? = null
        val sse = events(
            """{"type":"message_start","message":{"usage":{"input_tokens":12}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"风停了。"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":4}}""",
            """{"type":"message_stop"}""",
        )
        var shown = ""
        val reply = JSONObject(ModelClient(route, fake(200, sse) { sent = it }).request(chat) { shown = it })
        assertEquals("风停了。", shown)
        assertEquals(ModelUsage(12, 4, null), reply.getJSONObject("usage").tokenCounts())
        val request = sent!!
        assertEquals("https://api.deepseek.com/anthropic/v1/messages", request.url.toString())
        assertNull(request.header("Authorization"))
        assertEquals(token, request.header("x-dsh-auth-token"))
        val raw = Buffer().apply { request.body!!.writeTo(this) }.readUtf8()
        assertFalse(raw.contains(token))
        val body = JSONObject(raw)
        assertFalse(body.has("stream_options"))
        assertEquals("deepseek-flash", body.getString("model"))
        assertEquals("设定", body.getString("system"))
        val cut = sse.substringBeforeLast("data:")
        assertTrue(runCatching { ModelClient(route, fake(200, cut) {}).request(chat) {} }.isFailure)
    }

    @Test fun toolsAndNativeThinkingReplay() {
        val codec = DeepSeekMessages()
        val data = events(
            """{"type":"message_start","message":{}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"思路"}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"read","input":{}}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"chapter\":1}"}}""",
            """{"type":"content_block_stop","index":1}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"}}""",
            """{"type":"message_stop"}""",
        )
        val choice = JSONObject(codec.read(Buffer().writeUtf8(data), {}, {})).getJSONArray("choices").getJSONObject(0)
        assertEquals("tool_calls", choice.getString("finish_reason"))
        val follow = JSONObject(chat)
        follow.getJSONArray("messages").put(choice.getJSONObject("message"))
            .put(JSONObject().put("role", "tool").put("tool_call_id", "t1").put("content", "第一章"))
        val turns = codec.body(route, follow.toString()).getJSONArray("messages")
        val blocks = turns.getJSONObject(1).getJSONArray("content")
        assertEquals("sig", blocks.getJSONObject(0).getString("signature"))
        assertEquals(1, blocks.getJSONObject(1).getJSONObject("input").getInt("chapter"))
        assertEquals("tool_result", turns.getJSONObject(2).getJSONArray("content").getJSONObject(0).getString("type"))
    }

    @Test fun goUsesSubscriptionAndSessionNotApiKey() = runBlocking {
        val creds = JSONObject().put("access_token", token).put("expires_at", System.currentTimeMillis() + 3600000)
        val go = LoginResult(creds, listOf(ModelOption("example"))).provider(LoginKind.Go)
        val requests = mutableListOf<Request>()
        val transport = fake(200, "data: [DONE]\n\n") { requests.add(it) }
        for (conversation in listOf("同一对话", "同一对话", "另一对话")) {
            ModelClient(ModelBook(listOf(go)).route, transport, conversation).request(chat) {}
        }
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", requests.first().url.toString())
        assertEquals("Bearer $token", requests.first().header("Authorization"))
        assertNull(requests.first().header("x-dsh-auth-token"))
        val sessions = requests.map { it.header("x-opencode-session")!! }
        assertEquals(sessions[0], sessions[1])
        assertNotEquals(sessions[0], sessions[2])
    }

    @Test fun browserOnlyAcceptsItsOwnReturn() = runBlocking {
        withTimeout(5000) {
            BrowserReturn("/oauth/callback", "test-state").use { listener ->
                val pending = async(Dispatchers.IO) { listener.receive { it to null } }
                withContext(Dispatchers.IO) {
                    fun send(query: String) = (URL(listener.redirect + query).openConnection() as java.net.HttpURLConnection).run {
                        try { responseCode } finally { disconnect() }
                    }
                    assertEquals(400, send("?code=c&state=other"))
                    assertEquals(400, send("?code=c&state=test-state&state=test-state"))
                    assertEquals(200, send("?code=c&state=test-state"))
                }
                assertEquals(listener.redirect + "?code=c&state=test-state", pending.await())
            }
        }
    }
}
