package com.liulian.writing

import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class ContextWindowTest {
    @Test
    fun modelProtocolsAndLimitsSurviveRoundTrip() {
        val models =
            listOf(
                ModelOption("author", "作者", 131072, Thinking.Effort),
                ModelOption("editor", "校对", 8192, Thinking.Toggle),
            )
        val p = Provider("p", "本地测试", "https://example.org", models)
        val original = ModelBook(listOf(p), depth = Depth.HIGH)
        val saved = ModelBook.decode(JSONObject(original.encode()))
        assertEquals(original, saved)
        assertEquals(131072, saved.route.contextLimit)
        assertEquals("high", saved.route.body("{}").getString("reasoning_effort"))
        val toggle = saved.copy(model = "editor", depth = Depth.OFF).route
        assertEquals(8192, toggle.contextLimit)
        assertFalse(toggle.body("{}").getBoolean("enable_thinking"))
        assertFalse(saved.copy(depth = Depth.DEFAULT).route.body("{}").has("reasoning_effort"))
    }

    @Test
    fun streamUsageChunkCanArriveAfterFinish() {
        val stream = CompletionStream()
        stream.push("""{"choices":[{"delta":{"content":"雨停了。"},"finish_reason":"stop"}]}""") {}
        stream.push(
            """{"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":9,"prompt_tokens_details":{"cached_tokens":62}}}"""
        ) {}
        val known = TurnUsage().record(JSONObject(stream.result(true)))
        assertEquals(TurnUsage(100, 9, 62, true, 1, 1, 100), known)
        assertEquals(known, known.json().usageStats())
        val next = known.record(JSONObject())
        assertEquals(1, next.reports)
        assertEquals(2, next.calls)
        assertEquals(0, next.last)
    }

    @Test
    fun compressPreservesFinalInstructionAndToolPair() {
        val rows = JSONArray()
        fun add(role: String, text: String) = JSONObject().put("role", role).put("content", text).also { rows.put(it) }
        add("system", "按作者要求" + "素材".repeat(3000))
        add("user", "旧问题")
        add("assistant", "旧答案".repeat(1000))
        add("user", "分析月亮意象")
        add("assistant", "").put("tool_calls", JSONArray("""[{"id":"test"}]"""))
        add("tool", "月亮".repeat(3000)).put("tool_call_id", "test")
        val raw = JSONObject().put("messages", rows).toString()
        var times = 0
        val fitted = fitWindow(raw, 8192, 0) { times++ }
        val kept = JSONObject(fitted).getJSONArray("messages")
        assertEquals(1, times)
        assertEquals(4, kept.length())
        assertTrue(tokensOf(fitted) < inputBudget(8192))
        assertEquals("分析月亮意象", kept.getJSONObject(1).getString("content"))
        assertEquals("test", kept.getJSONObject(3).getString("tool_call_id"))
        assertThrows(ContextTooLarge::class.java) { fitWindow(raw, 8192, 8) {} }
    }

    @Test
    fun fullReadingIncludesMiddleAndNeverUnlinkedFuture() = runBlocking {
        val body = "潮水🌊".repeat(6000) + "桥下埋着旧印" + "明月。".repeat(8000)
        val book = Book(chapters = listOf(Chapter(title = "第一章", body = body), Chapter(title = "第二章", body = "不可见")))
        val plan = book.readingPlan("分析", 8192)
        val parts = splitArticle(plan.text, plan.chunkSize)
        assertTrue(parts.size > 2)
        assertEquals(plan.text, parts.joinToString(""))
        assertFalse(parts.any { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        val sent = mutableListOf<String>()
        val result =
            plan.digest("test", {}) { req ->
                assertTrue(tokensOf(req) < inputBudget(8192))
                sent.add(req)
                """{"choices":[{"finish_reason":"stop","message":{"content":"核对旧印"}}]}"""
            }
        assertTrue(sent.any { "桥下埋着旧印" in it })
        assertFalse(sent.any { "不可见" in it })
        assertTrue("旧印" in result)
    }

    @Test
    fun linkedHeadersAndCombinedPromptAreCountedWhenPlanning() {
        val long = Chapter(title = "长文", body = "雨".repeat(CHAPTER_CONTEXT_LIMIT - 4))
        val book = Book(chapters = listOf(long)).withLinkedChapters(listOf(long.id))
        assertTrue(book.readingPlan("拆解", 65536).text.contains(long.body))
        val short = Book(chapters = listOf(Chapter(title = "短文", body = "云".repeat(1700))))
        assertFalse(short.readingPlan("拆解", 8192).active)
        assertTrue(short.readingPlan("长".repeat(700), 8192).active)
    }

    @Test
    fun manualCompactionDoesNotChangeHistory() {
        val msg = Message(true, "云".repeat(3000))
        val book = Book(chats = listOf(Chat(messages = listOf(msg), compact = true)))
        assertTrue(book.eligibleHistory("继续").single().second.length <= 1000)
        assertEquals(3000, book.chat.messages.single().text.length)
    }

    @Test
    fun localActionsRequireValidInputAndSkillsStartDisabled() {
        assertThrows(IllegalArgumentException::class.java) { terminalArgs("head /secret") }
        assertEquals(listOf("/system/bin/toybox", "wc", "-l"), terminalArgs("wc -l"))
        assertFalse(publicAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(publicAddress(InetAddress.getByName("192.168.0.1")))
        assertThrows(IllegalArgumentException::class.java) { articleAddress("https://user:password@example.com") }
        assertTrue(Extensions().addDraft(SkillDoc("节奏", "阅读后评估节奏", "按章节顺序分析人物关系与节奏。", true)).skills.none { it.enabled })
        assertThrows(IllegalArgumentException::class.java) { Extensions().addDraft(studySkill) }
    }

    @Test
    fun markdownParsesStreamingCodeAndTable() {
        val text = "## 伏笔\n- **玉牌**\n> 古井边\n| 线索 | 位置 |\n|---|---|\n|玉|桥|\n```txt\n**保留**"
        val parts = replyParts(text)
        assertEquals(
            listOf(ReplyKind.Heading, ReplyKind.ListItem, ReplyKind.Quote, ReplyKind.Table, ReplyKind.Code),
            parts.map { it.kind },
        )
        assertEquals("**保留**", parts.last().body)
    }
}
