package com.liulian.writing

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GoLoginTest {
    private val device = """{"device_code":"private","user_code":"AB-CD","verification_uri":"/console/device",
        "verification_uri_complete":"/console/device?user_code=AB-CD","expires_in":600,"interval":5}"""
    private val tokens = """{"access_token":"new-access","refresh_token":"new-refresh","expires_in":1800}"""
    private val catalog = """{"opencode":{"models":{"paid":{}}},"opencode-go":{"name":"Studio / Go","models":{
        "text":{"type":"chat","name":"Text","limit":{"context":100000,"output":2000}},
        "image-chat":{"type":"chat","modalities":{"input":["text","image/png"]}},
        "other":{"type":"decision"},"vector":{"type":"embedding"}}}}"""
    private val requests = mutableListOf<Request>()
    private var time = 1_000_000L
    private val sleeps = mutableListOf<Long>()

    private fun flow(vararg responses: Pair<Int, String>, cancel: Boolean = false): GoDeviceFlow {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (status, text) = responses.getOrNull(requests.size) ?: (500 to "{}")
            requests += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("response").body(text.toResponseBody()).build()
        }.build()
        return GoDeviceFlow(client, { time }) {
            if (cancel) throw CancellationException()
            sleeps += it
            time += it
        }
    }

    private fun Request.json(): JSONObject = JSONObject(Buffer().also { body!!.writeTo(it) }.readUtf8())

    @Test
    fun confirmsCodeSlowsPollingAndOnlyUsesSubscribedWorkspaceChatModels() = runBlocking {
        val flow = flow(
            200 to device,
            400 to """{"error":"authorization_pending"}""",
            400 to """{"error":"slow_down"}""",
            200 to tokens,
            200 to catalog,
        )
        val events = mutableListOf<String>()
        val login = flow.signIn({ events += it }, { events += it })
        assertEquals(listOf("AB-CD", "https://opencode.ai/console/device?user_code=AB-CD"), events)
        assertEquals(listOf(5000L, 5000L, 10000L), sleeps)
        assertEquals("/console/auth/device/code", requests.first().url.encodedPath)
        assertTrue(requests.first().json().getBoolean("supports_org_scope"))
        for (request in requests.dropLast(1)) {
            assertEquals("durian-writing", request.json().getString("client_id"))
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertEquals("opencode.ai", request.url.host)
        }
        assertEquals("/console/auth/device/token", requests[1].url.encodedPath)
        assertEquals("private", requests[1].json().getString("device_code"))
        assertEquals("/console/api/v1/models", requests.last().url.encodedPath)
        assertEquals("Bearer new-access", requests.last().header("Authorization"))
        assertEquals("Studio / Go", login.name)
        assertEquals(listOf("image-chat", "text"), login.models.map { it.id })
        assertTrue(login.models.first().vision)
        assertEquals(ModelOption("text", "Text", 100000, maxOutput = 2000, vision = false), login.models.last())
        assertEquals(time + TimeUnit.SECONDS.toMillis(1800), login.grant.getLong("expires_at"))
    }

    @Test
    fun rejectsLinksOutsideConsoleBeforeOpeningBrowser() {
        for (url in listOf("https://opencode.ai.example/console/device", "//attacker.com/console/device",
            "http://opencode.ai/console/device", "https://name@opencode.ai/console/device", "/console/other")) {
            requests.clear()
            val invalid = JSONObject(device).put("verification_uri_complete", url)
            assertThrows(GoLoginError::class.java) {
                runBlocking { flow(200 to invalid.toString()).signIn({ fail() }, { fail() }) }
            }
            assertEquals(1, requests.size)
        }
    }

    @Test
    fun expiresOrCancelsBeforePolling() {
        val short = JSONObject(device).put("expires_in", 3)
        val expired = assertThrows(GoLoginError::class.java) {
            runBlocking { flow(200 to short.toString()).signIn({}, {}) }
        }
        assertTrue(expired.message!!.contains("过期"))
        assertEquals(listOf(3000L), sleeps)
        assertEquals(1, requests.size)
        requests.clear()
        assertThrows(CancellationException::class.java) {
            runBlocking { flow(200 to device, cancel = true).signIn({}, {}) }
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun deniedAndUnsubscribedAccountsDoNotBecomeProviders() {
        val denied = assertThrows(GoLoginError::class.java) {
            runBlocking { flow(200 to device, 400 to """{"error":"access_denied"}""").signIn({}, {}) }
        }
        assertTrue(denied.message!!.contains("拒绝"))
        requests.clear()
        val noGo = assertThrows(GoLoginError::class.java) {
            runBlocking { flow(200 to device, 200 to tokens, 200 to """{"opencode":{}}""").signIn({}, {}) }
        }
        assertTrue(noGo.message!!.contains("未开通"))
    }

    @Test
    fun reusesValidGrantButRotatesBothTokensWhenForced() = runBlocking {
        val flow = flow(200 to tokens)
        val grant = JSONObject().put("access_token", "old").put("refresh_token", "refresh").put("expires_at", time + 120000)
        assertSame(grant, flow.refresh(grant, false))
        assertTrue(requests.isEmpty())
        val renewed = flow.refresh(grant, true)
        assertEquals("new-access", renewed.getString("access_token"))
        assertEquals("new-refresh", renewed.getString("refresh_token"))
        val json = requests.single().json()
        assertEquals("refresh_token", json.getString("grant_type"))
        assertEquals("refresh", json.getString("refresh_token"))
        assertFalse(json.has("access_token"))
    }

    @Test
    fun distinguishesRevocationFromTransientErrorsWithoutLeakingSecrets() {
        val expired = JSONObject().put("refresh_token", "refresh-secret").put("expires_at", time - 1)
        val flow = flow(400 to """{"error":"invalid_grant"}""", 500 to "refresh-secret", 200 to "bad-json-secret")
        assertThrows(GoExpired::class.java) { runBlocking { flow.refresh(expired, false) } }
        repeat(2) {
            val error = assertThrows(GoLoginError::class.java) { runBlocking { flow.refresh(expired, false) } }
            assertFalse(error.toString().contains("secret"))
        }
    }
}
