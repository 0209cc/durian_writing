package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelsTest {
    @Test
    fun capabilitiesAndLimitsApplyToActualPayloads() {
        val option =
            ModelOption(
                "review",
                thinking = Thinking.Effort,
                maxOutput = 8192,
                vision = false,
                levels = setOf(Depth.LOW, Depth.MEDIUM),
            )
        val p = Provider("p", "模型", "https://example.org", listOf(option))
        val book = ModelBook(listOf(p), depth = Depth.MEDIUM)
        val restored = ModelBook.decode(JSONObject(book.encode()))
        assertEquals(book, restored)
        assertFalse(restored.route.accepts(listOf(ChatFile("雪.png", "", "image", 201, uid()))))
        assertTrue(restored.route.accepts(listOf(ChatFile("雪.txt", "白"))))
        val body = restored.route.body("{\"max_tokens\":1200}")
        assertEquals(1200, body.getInt("max_completion_tokens"))
        assertFalse(body.has("max_tokens"))
        assertEquals(8192, restored.route.body("{}").getInt("max_completion_tokens"))
        assertEquals("medium", body.getString("reasoning_effort"))
        assertEquals(Depth.DEFAULT.name, restored.copy(depth = Depth.HIGH).route.depth)
        assertEquals(8192, restored.route.copy(thinkingProtocol = Thinking.None.name).body("{}").getInt("max_tokens"))
    }

    @Test
    fun migrateOldOpenAiMaxWithoutChangingRequests() {
        val model = ModelOption("writer", thinking = Thinking.Effort)
        val old =
            JSONObject(ModelBook(listOf(Provider("p", "模型", "https://example.org", listOf(model)))).encode())
                .put("version", 2)
                .put("depth", "MAX")
        old.getJSONArray("providers").getJSONObject(0).getJSONArray("models").getJSONObject(0).apply {
            remove("output")
            remove("vision")
        }
        val restored = ModelBook.decode(old)
        assertTrue(restored.route.vision)
        assertEquals(Depth.XHIGH, restored.depth)
        assertEquals("xhigh", restored.route.body("{}").getString("reasoning_effort"))
        assertFalse(restored.route.body("{}").has("max_completion_tokens"))
    }

    @Test
    fun emptyBookHasNoImplicitRouteOrModel() {
        val empty = ModelBook()
        assertTrue(empty.providers.isEmpty())
        assertEquals("", empty.current.name)
        assertEquals("", empty.option.title)
        assertEquals("", empty.route.endpoint)
        assertEquals("", empty.route.model)
        assertEquals(Depth.DEFAULT, empty.depth)
        assertEquals(empty, ModelBook.decode(JSONObject(empty.encode())))
        val old =
            JSONObject().put("endpoint", "https://api.deepseek.com").put("model", "deepseek-v4-flash").put("key", "")
        assertEquals(empty, ModelBook.decode(old))
        assertEquals("deepseek-v4-flash", ModelBook.decode(old.put("key", "configured")).current.models.single().title)
    }

    @Test
    fun onlyUnmodifiedOldDefaultsAreRemoved() {
        val unused =
            Provider(
                "deepseek",
                "DeepSeek",
                "https://api.deepseek.com",
                listOf(ModelOption("deepseek-v4-flash"), ModelOption("deepseek-v4-pro")),
            )
        val custom = Provider("custom", "远山", "https://example.org", listOf(ModelOption("a")))
        fun migrate(book: ModelBook) = ModelBook.decode(JSONObject(book.encode()).apply { remove("version") })
        assertEquals(ModelBook(), migrate(ModelBook(listOf(unused))))
        assertEquals(ModelBook(listOf(custom)), migrate(ModelBook(listOf(unused, custom), depth = Depth.MAX)))
        for (p in
            listOf(
                unused.copy(key = "test"),
                unused.copy(extra = "X-Test: test"),
                unused.copy(models = unused.models + ModelOption("b")),
                unused.copy(models = unused.models.map { it.copy(alias = "我的模型") }),
            )) {
            val book = ModelBook(listOf(p), model = p.models[1].id, depth = Depth.HIGH)
            assertEquals(book, migrate(book))
            assertEquals(ModelBook(), migrate(book).remove(p.id))
        }
        val saved = ModelBook(listOf(unused))
        assertEquals(saved, ModelBook.decode(JSONObject(saved.encode())))
    }

    @Test
    fun previousSingleProviderKeepsExactVersionAndSecret() {
        val old =
            JSONObject().put("endpoint", "https://api.deepseek.com/v1").put("key", "old-key").put("model", "old-model")
        val book = ModelBook.decode(old)
        assertEquals("old-model", book.model)
        assertEquals("https://api.deepseek.com/v1/chat/completions", book.route.url().toString())
        assertEquals("old-key", book.route.key)
        assertEquals("https://api.deepseek.com/v1", book.providers.single().endpoint)
        assertEquals("old-model", book.current.models.single().id)
        assertTrue(book.providers.none { it.endpoint == "https://api.deepseek.com" })
        assertEquals(book, ModelBook.decode(JSONObject(book.encode())))
        assertFalse(book.toString().contains("old-key"))
        assertFalse(book.route.toString().contains("old-key"))
    }

    @Test
    fun preserveSelectedModelAcrossEditsAndRevertOnDeletion() {
        val p =
            Provider(
                "custom",
                "远山",
                "https://example.org/v1/chat/completions",
                listOf(ModelOption("a"), ModelOption("b", "备用")),
                "abc",
                "X-Client: test",
            )
        val first = p.copy(id = "first", name = "首选")
        val initial = ModelBook().update(first, false).update(p, false)
        assertEquals("first", initial.selected)
        val activated = initial.update(p, true).copy(model = "b")
        assertEquals(ModelBook(listOf(first)), activated.remove(p.id))
        val selected = activated.remove(first.id)
        assertEquals("备用", selected.option.title)
        val route = selected.route
        assertEquals("Bearer abc", route.headers()["Authorization"])
        assertEquals("test", route.headers()["X-Client"])
        assertEquals("https://example.org/v1/models", route.modelsUrl().toString())
        assertEquals(selected, ModelBook.decode(JSONObject(selected.encode())))
        assertEquals("b", selected.update(p.copy(name = "林海"), false).model)
        assertEquals("a", selected.update(p.copy(models = p.models.take(1)), false).model)
        assertEquals(ModelBook(), selected.remove(p.id))
        assertThrows(IllegalArgumentException::class.java) { selected.remove("deepseek") }
    }

    @Test
    fun noOverridingRequestCredentialsOrTransportHeaders() {
        listOf(
                "Authorization: something",
                "Host: invalid",
                "Cookie: a",
                "Content-Length: 4",
                "Connection: close",
                "X-Missing",
                "X-Blank: ",
            )
            .forEach { text ->
                assertThrows(IllegalArgumentException::class.java) { Route(extra = text).headers() }
            }
        assertThrows(IllegalArgumentException::class.java) { Route(endpoint = "http://example.org").modelsUrl() }
    }

    @Test
    fun onlySendExplicitSupportedDepth() {
        val json = """{"messages":[],"model":"deepseek-v4-pro"}"""
        val p = Provider("custom", "远山", "https://example.org", listOf(ModelOption("deepseek-v4-pro")))
        val book = ModelBook(listOf(p))
        assertFalse(book.route.body(json).has("thinking"))
        assertFalse(Route(model = "other", depth = "HIGH").body(json).has("reasoning_effort"))
        val off = book.copy(depth = Depth.OFF).route.body(json)
        assertEquals("disabled", off.getJSONObject("thinking").getString("type"))
        assertFalse(off.has("reasoning_effort"))
        val high = book.copy(depth = Depth.MAX).route.body(json)
        assertTrue(high.getBoolean("stream"))
        assertEquals("max", high.getString("reasoning_effort"))
        assertEquals("enabled", high.getJSONObject("thinking").getString("type"))
    }

    @Test
    fun modelDiscoveryDeduplicatesAndSkipsBadIds() {
        val text = """{"data":[{"id":"z"},{"id":"a"},{"id":""},{"id":"a"},{},{"id":"bad\nid"}]}"""
        assertEquals(listOf("a", "z"), parseModelList(text).map { it.id })
    }
}
