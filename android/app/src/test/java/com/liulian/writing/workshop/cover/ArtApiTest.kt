package com.liulian.writing

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArtApiTest {
    private val route = ArtRoute("https://model.example/v1/", "painter", "test-only")

    private fun fake(block: (Request) -> Pair<Int, String>) =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val (code, text) = block(request)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body(text.toResponseBody())
                    .build()
            }
            .build()

    @Test
    fun requestAndInlineResponse() {
        val full = route.copy(size = "1024x1536", quality = "high", format = "b64_json")
        assertEquals(full, ArtRoute.decode(JSONObject(full.encode())))
        assertFalse(full.toString().contains(route.key))
        assertEquals(route.url(), route.copy(endpoint = "https://model.example/v1/images/generations/").url())
        val client = fake { request ->
            check(request.method == "POST" && request.header("Authorization") == "Bearer test-only")
            check(request.url.encodedPath == "/v1/images/generations")
            val json = JSONObject(Buffer().apply { request.body!!.writeTo(this) }.readUtf8())
            check(json.getInt("n") == 1 && json.getString("model") == "painter" && json.getString("prompt") == "山水")
            check(
                json.getString("quality") == "high" &&
                    json.getString("size") == full.size &&
                    json.getString("response_format") == "b64_json"
            )
            200 to """{"data":[{"b64_json":"data:image/png;base64,AQID"}]}"""
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), runBlocking { requestArt(full, "山水", client) })
    }

    @Test
    fun editSendsOnlyChosenImagesInOrderAndKeepsOriginalTypeInstructions() {
        val api = route.copy(endpoint = "https://model.example/v1/images/generations", quality = "high")
        val edits = api.copy(endpoint = "https://model.example/v1/images/edits/")
        assertEquals(route.url(), edits.url())
        assertEquals(route.url(true), edits.url(true))
        val change = CoverChanges("长夜", "青山", "雪夜", true)
        val prompt = change.prompt(false)
        val client = fake { req ->
            check(req.method == "POST" && req.url.encodedPath == "/v1/images/edits")
            check(req.header("Authorization") == "Bearer test-only")
            val form = req.body as MultipartBody
            val parts =
                form.parts.map { part ->
                    part.headers!!["Content-Disposition"] to Buffer().apply { part.body.writeTo(this) }.readUtf8()
                }
            val files = parts.filter { it.first!!.contains("filename=") }
            check(
                files.all { it.first!!.contains("name=\"image[]\"") } && files.map { it.second } == listOf("ref", "art")
            )
            check(parts.any { it.second == prompt } && parts.any { it.second == "high" })
            check(listOf("长夜", "青山", "雪夜", "字设", "描边", "第二张").all { it in prompt })
            200 to """{"data":[{"b64_json":"AQID"}]}"""
        }
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            runBlocking { requestArt(api, prompt, client, "ref".toByteArray(), "art".toByteArray()) },
        )
        val titleOnly = CoverChanges("故园", "", "", false).prompt(true)
        assertTrue("原作者名不变" in titleOnly && "9:16" in titleOnly && "第二张" !in titleOnly)
        val single =
            Buffer().apply { route.editRequest(titleOnly, byteArrayOf(1), null).body!!.writeTo(this) }.readUtf8()
        assertTrue("name=\"image\"" in single && "background.jpg" !in single)
        assertThrows(CreationError::class.java) { route.editRequest(titleOnly, byteArrayOf(), null) }
    }

    @Test
    fun layeredAndFlattenedLetteringDoNotDoublePrint() {
        val draft = CoverDesign.initial("旧书", "甲")
        val layer = draft.title.copy(visible = true, stroke = true, font = 2, size = 102, x = .45f)
        val layered = CoverChanges("新书", "", "", true).layered(draft.replace(false, layer))
        assertEquals(draft.author, layered.author)
        assertEquals(layer.copy(text = "新书"), layered.title)
        val flat = CoverChanges("长夜", "青山", "", false).flatten(layered)
        assertEquals(layer.copy(visible = false, text = "长夜"), flat.title)
        assertFalse(flat.author.shown)
        assertEquals("青山", flat.author.text)
        assertFalse(CoverChanges(" ", "", "", false).changed)
    }

    @Test
    fun linkedImageCarriesNoAuth() {
        val client = fake { req ->
            if (req.method == "POST") {
                check(JSONObject(Buffer().apply { req.body!!.writeTo(this) }.readUtf8()).length() == 3)
                200 to """{"data":[{"url":"https://cdn.example/a.png?sig=abc"}]}"""
            } else {
                check(req.method == "GET" && req.header("Authorization") == null && req.url.host == "cdn.example")
                200 to "image"
            }
        }
        assertEquals("image", runBlocking { requestArt(route, "海", client) }.decodeToString())
    }

    @Test
    fun rejectsUnsupportedRequestsAndRedactsErrors() {
        for (bad in
            listOf(
                "http://model.example",
                "https://user@model.example",
                "https://model.example/v1?key=abc",
                "https://model.example/chat/completions",
            )) {
            assertThrows(CreationError::class.java) { route.copy(endpoint = bad).validate() }
        }
        assertThrows(CreationError::class.java) { route.copy(size = "a").validate() }
        for (response in
            listOf(
                401 to "test-only",
                200 to """{"data":[{"url":"http://cdn.example/test-only"}]}""",
                200 to "bad test-only",
            )) {
            val e =
                assertThrows(CreationError::class.java) { runBlocking { requestArt(route, "风景", fake { response }) } }
            assertFalse(e.message!!.contains("test-only"))
        }
    }
}
