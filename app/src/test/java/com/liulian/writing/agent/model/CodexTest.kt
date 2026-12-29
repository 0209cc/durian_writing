package com.liulian.writing

import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CodexTest {
    private val endpoint = "https://api.openai.com/v1"
    private val issuer = "https://auth.openai.com"
    private val redirect = "http://127.0.0.1:45678/auth/callback"
    private val scope = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    private val route = Route(endpoint, "test-model", depth = "HIGH", thinkingProtocol = "Effort", maxOutput = 4096)
    private val json = """{"messages":[{"role":"user","content":"正文"}]}"""
    private fun grant() = JSONObject().put("access_token", "access").put("scope", scope).put("refresh_token", "refresh")
        .put("client_id", "issued").put("sub", "user").put("nonce", "nonce").put("expires_at", System.currentTimeMillis() + 300000)

    // All requests terminate in this interceptor, never on a network.
    private fun mock(reply: (Request) -> Pair<Int, String>) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val (code, body) = reply(request)
        val mime = if (body.startsWith("data:")) "text/event-stream" else "application/json"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("mock").code(code)
            .body(body.toResponseBody(mime.toMediaType())).build()
    }.build()

    private fun ByteArray.url64() = Base64.getUrlEncoder().withoutPadding().encodeToString(this)
    private fun Request.field(key: String): String {
        val form = body as FormBody
        return form.value((0 until form.size).single { form.name(it) == key })
    }

    @Test fun publicClientExchangesPkceChecksSignedIdentityAndListsOnlyVisibleModels() = runBlocking {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = keys.public as RSAPublicKey
        val jwk = JSONObject().put("kty", "RSA").put("kid", "test")
            .put("n", key.modulus.toByteArray().url64()).put("e", key.publicExponent.toByteArray().url64())
        var nonce = ""
        var challenge = ""
        var invalid = ""
        var lists = 0
        val auth = CodexOAuth(mock { request ->
            when (request.url.toString()) {
                "$issuer/api/accounts/oauth/token" -> {
                    assertEquals("issued", request.field("client_id"))
                    assertEquals("test-code", request.field("code"))
                    assertEquals(redirect, request.field("redirect_uri"))
                    assertEquals(endpoint, request.field("resource"))
                    assertEquals(challenge, MessageDigest.getInstance("SHA-256").digest(request.field("code_verifier").toByteArray()).url64())
                    val header = """{"alg":"RS256","kid":"test"}""".toByteArray().url64()
                    val now = System.currentTimeMillis() / 1000
                    val claims = JSONObject().put("iss", issuer).put("aud", "issued").put("sub", "user").put("iat", now)
                        .put("exp", now + 300).put("nonce", nonce).put("email", "test@example.invalid")
                    if (invalid.isNotEmpty()) claims.put(invalid, "wrong")
                    val data = "$header.${claims.toString().toByteArray().url64()}"
                    val sig = Signature.getInstance("SHA256withRSA").apply { initSign(keys.private); update(data.toByteArray()) }.sign()
                    if (invalid == "signature") sig[0] = sig[0].inc()
                    200 to grant().put("id_token", "$data.${sig.url64()}").put("token_type", "Bearer").put("expires_in", 300).toString()
                }
                "$issuer/.well-known/jwks.json" -> 200 to JSONObject().put("keys", JSONArray().put(jwk)).toString()
                "$endpoint/models" -> {
                    lists++
                    assertEquals("Bearer access", request.header("Authorization"))
                    200 to """{"models":[{"visibility":"hide","slug":"hidden"},{"visibility":"list","slug":"test-model",
                        "context_window":120000,"input_modalities":["text","image"],"supported_reasoning_levels":[{"effort":"high"}]}]}"""
                }
                else -> error("Unexpected endpoint")
            }
        })
        suspend fun login(previous: JSONObject? = null) = auth.authorize("test-host", previous) { state, build ->
            val url = build(redirect).toHttpUrl()
            assertEquals("$issuer/api/accounts/authorize", url.toString().substringBefore('?'))
            assertEquals(if (previous == null) "dynamic_agent_client" else "issued", url.queryParameter("client_id"))
            assertEquals("S256", url.queryParameter("code_challenge_method"))
            assertEquals(scope, url.queryParameter("scope"))
            assertEquals(state, url.queryParameter("state"))
            challenge = url.queryParameter("code_challenge")!!
            nonce = url.queryParameter("nonce")!!
            "$redirect?state=$state&code=test-code" + if (previous == null) "&client_id=issued" else ""
        }
        val result = login()
        assertEquals("test@example.invalid", result.name)
        assertEquals("user", result.grant.getString("sub"))
        assertFalse(result.grant.has("id_token"))
        val option = result.models.single()
        assertEquals("test-model", option.id)
        assertEquals(120000, option.contextLimit)
        assertEquals(setOf(Depth.HIGH), option.levels)
        assertTrue(option.vision)
        for (field in listOf("nonce", "aud", "signature", "sub", "at_hash", "iss", "exp")) {
            invalid = field
            assertTrue(runCatching { login(result.grant) }.exceptionOrNull() is CodexFailure)
        }
        assertEquals(1, lists)
    }

    @Test fun badCallbackCannotTriggerTokenExchange() = runBlocking {
        var sent = false
        val auth = CodexOAuth(mock { sent = true; 400 to "{}" })
        for (params in listOf("", "&client_id=dynamic_agent_client", "&client_id=a&client_id=b", "&client_id=a&error=denied", "&state=extra&client_id=c")) {
            val failure = runCatching { auth.authorize("test-host", null) { state, url ->
                url(redirect)
                "$redirect?code=sensitive&state=$state$params"
            } }.exceptionOrNull()
            assertTrue(failure is CodexFailure && !failure.message.orEmpty().contains("sensitive"))
        }
        assertFalse(sent)
    }

    @Test fun refreshRequiresRotationAndRevocationRequiresSameOrigin() = runBlocking {
        var calls = 0
        val auth = CodexOAuth(mock { request ->
            calls++
            when (request.url.toString()) {
                "$issuer/api/accounts/oauth/token" -> {
                    assertEquals("refresh", request.field("refresh_token"))
                    200 to """{"access_token":"new-access","refresh_token":"rotated","token_type":"bearer","expires_in":600}"""
                }
                "$issuer/.well-known/openid-configuration" -> 200 to """{"issuer":"$issuer","revocation_endpoint":"https://other.invalid/revoke"}"""
                else -> error("Unexpected request")
            }
        })
        val old = grant()
        assertSame(old, auth.refresh(old, false))
        assertEquals(0, calls)
        val rotated = auth.refresh(old, true)
        assertEquals("rotated", rotated.getString("refresh_token"))
        assertEquals("Bearer new-access", CodexAuth.bearer(rotated))
        val expired = grant().put("expires_at", 1)
        assertEquals("rotated", auth.refresh(expired, false).getString("refresh_token"))
        assertTrue(runCatching { auth.revoke(old) }.exceptionOrNull() is CodexFailure)
        assertEquals(3, calls)
        val stale = CodexOAuth(mock { 200 to grant().put("token_type", "bearer").put("expires_in", 600).toString() })
        assertTrue(runCatching { stale.refresh(old, true) }.exceptionOrNull() is CodexExpired)
    }

    @Test fun logoutRevokesOnlyRefreshTokenAtDiscoveredEndpoint() = runBlocking {
        var revoked = false
        val auth = CodexOAuth(mock { request ->
            when (request.url.toString()) {
                "$issuer/.well-known/openid-configuration" -> 200 to """{"issuer":"$issuer","revocation_endpoint":"$issuer/revoke"}"""
                "$issuer/revoke" -> {
                    assertEquals("POST", request.method)
                    assertEquals("refresh_token", request.field("token_type_hint"))
                    assertEquals("refresh", request.field("token"))
                    assertEquals("issued", request.field("client_id"))
                    assertNull(request.header("Authorization"))
                    revoked = true
                    200 to ""
                }
                else -> error("Unexpected request")
            }
        })
        auth.revoke(grant())
        assertTrue(revoked)
    }

    @Test fun transientFailureDoesNotDiscardGrantButInvalidGrantRequiresLogin() = runBlocking {
        var status = 503
        val auth = CodexOAuth(mock {
            if (status == 503) 503 to "service unavailable" else 400 to """{"error":"invalid_grant"}"""
        })
        val expired = grant().put("expires_at", 1)
        val retry = runCatching { auth.refresh(expired, false) }.exceptionOrNull()
        assertTrue(retry is CodexFailure && retry !is CodexExpired)
        status = 400
        assertTrue(runCatching { auth.refresh(expired, false) }.exceptionOrNull() is CodexExpired)
    }

    @Test fun chatToResponsesPreservesImagesAndToolHistory() {
        val body = CodexResponses.body(route, """{"max_tokens":3000,"messages":[
            {"role":"system","content":"指令"},
            {"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,YQ=="}}]},
            {"role":"assistant","tool_calls":[{"id":"call_1","function":{"name":"lookup","arguments":"{}"}}]},
            {"role":"tool","tool_call_id":"call_1","content":"材料"}],
            "tools":[{"type":"function","function":{"name":"lookup","parameters":{"type":"object"}}}]}""")
        assertFalse(body.has("tools"))
        assertFalse(body.getBoolean("store"))
        assertEquals("high", body.getJSONObject("reasoning").getString("effort"))
        assertEquals(3000, body.getInt("max_output_tokens"))
        val input = body.getJSONArray("input")
        assertEquals("developer", input.getJSONObject(0).getString("role"))
        assertEquals("additional_tools", input.getJSONObject(1).getString("type"))
        assertEquals("input_image", input.getJSONObject(2).getJSONArray("content").getJSONObject(0).getString("type"))
        assertEquals("call_1", input.getJSONObject(3).getString("call_id"))
        assertEquals("材料", input.getJSONObject(4).getString("output"))
    }

    @Test fun streamingHandlesReasoningToolDeltasSnapshotsAndUsage() = runBlocking {
        val frames = listOf(
            """{"type":"response.reasoning_summary_text.delta","output_index":0,"delta":"提纲"}""",
            """{"type":"response.output_text.delta","output_index":1,"delta":"第一章"}""",
            """{"type":"response.output_item.done","output_index":1,"item":{"type":"message","content":[{"text":"第一章"}]}}""",
            """{"type":"response.output_item.added","output_index":2,"item":{"type":"function_call","name":"lookup","call_id":"call_1"}}""",
            """{"type":"response.function_call_arguments.delta","output_index":2,"delta":"{"}""",
            """{"type":"response.function_call_arguments.delta","output_index":2,"delta":"}"}""",
            """{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":8,"output_tokens":3}}}""",
        )
        val http = mock { request ->
            assertEquals("$endpoint/responses", request.url.toString())
            assertEquals("Bearer access", request.header("Authorization"))
            200 to frames.joinToString("") { "data: $it\n\n" }
        }
        var thought = ""
        var text = ""
        val answer = JSONObject(CodexResponses.request(route, http, grant(), json, { thought = it }, { text = it }))
        assertEquals("提纲", thought)
        assertEquals("第一章", text)
        assertEquals(ModelUsage(8, 3, null), answer.modelUsage()?.tokenCounts())
        val choice = answer.getJSONArray("choices").getJSONObject(0)
        assertEquals("tool_calls", choice.getString("finish_reason"))
        val call = choice.getJSONObject("message").getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_1", call.getString("id"))
        assertEquals("{}", call.getJSONObject("function").getString("arguments"))
    }

    @Test fun interruptedOrFailedStreamNeverCompletes() {
        for (last in listOf("[DONE]", """{"type":"response.failed"}""", """{"type":"response.incomplete"}""")) {
            val data = Buffer().writeUtf8("""data: {"type":"response.output_text.delta","delta":"partial"}""" + "\n\ndata: $last\n\n")
            assertThrows(CodexFailure::class.java) { CodexResponses.read(data, {}, {}) }
        }
    }

    @Test fun onlyInvalidTokenBeforeGenerationIsRetryable() = runBlocking {
        var requests = 0
        var code = "expired_account"
        val http = mock { requests++; 401 to """{"error":{"code":"$code","message":"sensitive"}}""" }
        suspend fun failure(r: Route) = runCatching { CodexResponses.request(r, http, grant(), json, {}, {}) }.exceptionOrNull()
        assertTrue(failure(route.copy(endpoint = "https://other.invalid/v1")) is CodexFailure)
        assertTrue(failure(route.copy(extra = "X-Debug: x")) is CodexFailure)
        assertEquals(0, requests)
        val denied = failure(route)
        assertTrue(denied is CodexFailure && denied !is CodexUnauthorized && !denied.message.orEmpty().contains("sensitive"))
        code = "invalid_token"
        assertTrue(failure(route) is CodexUnauthorized)
        assertEquals(2, requests)
    }
}
