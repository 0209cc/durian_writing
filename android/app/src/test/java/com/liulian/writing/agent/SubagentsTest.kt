package com.liulian.writing

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SubagentsTest {
    private val route = Route("https://example.org", "writer", "not-in-prompt", contextLimit = 8192)
    private val ch = Chapter(title = "小渡口", body = "江面上驶来一艘小船。", memo = "私密便签")

    private fun response(text: String) =
        """{"choices":[{"message":{"content":"$text"},"finish_reason":"stop"}],"usage":{"prompt_tokens":30,"completion_tokens":6}}"""

    @Test
    fun isolatedParallelReviewsFeedOneSummary() = runBlocking {
        val task = ReviewTask(ch, route, Reviewer.entries.toSet(), "核对时间")
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var calls = 0
        var usage = TurnUsage()
        val result =
            withTimeout(5000) {
                task.run({ events += it }) { json ->
                    val body = JSONObject(json)
                    assertFalse(body.has("tools"))
                    assertFalse(json.contains(ch.memo) || json.contains(route.key))
                    assertEquals(2, body.getJSONArray("messages").length())
                    assertTrue("核对时间" in json)
                    val i = ++calls
                    val reply =
                        if (i <= 3) {
                            assertTrue(ch.body in json)
                            assertFalse("结论" in json)
                            if (i == 3) gate.complete(Unit)
                            gate.await()
                            response("结论$i")
                        } else {
                            assertEquals(4, i)
                            (1..3).forEach { assertTrue("结论$it" in json) }
                            response("汇总回复")
                        }
                    usage = usage.record(JSONObject(reply))
                    reply
                }
            }
        assertEquals(4, calls)
        assertEquals(120L, usage.input)
        assertEquals(24L, usage.output)
        assertTrue(result.startsWith("## 主编建议\n汇总回复"))
        assertTrue(result.indexOf("结论1") < result.indexOf("结论3"))
        assertTrue(events.last().contains("汇总"))
    }

    @Test
    fun cancellationStopsChildrenAndPreventsSummary() = runBlocking {
        var active = 0
        var calls = 0
        val gate = CompletableDeferred<Unit>()
        val run = launch {
            ReviewTask(ch, route, Reviewer.entries.toSet(), "").run({}) {
                calls++
                if (++active == 3) gate.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    active--
                }
            }
        }
        withTimeout(5000) { gate.await() }
        run.cancelAndJoin()
        assertEquals(0, active)
        assertEquals(3, calls)
    }

    @Test
    fun longChapterBatchesOnceForAllReviewers() = runBlocking {
        val task = ReviewTask(ch.copy(body = "江水。".repeat(4000)), route, setOf(Reviewer.Plot, Reviewer.Cast), "")
        assertTrue(task.batches > 1)
        var batches = 0
        var reviews = 0
        task.run({}) { raw ->
            assertTrue(tokensOf(raw) <= inputBudget(route.contextLimit))
            when {
                "分批阅读 " in raw -> {
                    batches++
                    response("摘录")
                }
                "独立担任" in raw -> {
                    assertTrue("摘录" in raw)
                    reviews++
                    response("意见")
                }
                else -> response("总结")
            }
        }
        assertEquals(task.batches, batches)
        assertEquals(2, reviews)
    }

    @Test
    fun failedReviewNeverBecomesSummary() = runBlocking {
        var count = 0
        try {
            ReviewTask(ch, route, setOf(Reviewer.Style), "").run({}) {
                count++
                response("截断").replace("stop", "length")
            }
            fail("incomplete review")
        } catch (_: ContextTooLarge) {
            assertEquals(1, count)
        }
    }
}
