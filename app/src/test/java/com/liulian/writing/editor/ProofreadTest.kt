package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProofreadTest {
    private fun book(text: String) =
        Book(
            title = "不发送书名",
            notes = "不发送笔记",
            chapters = listOf(Chapter(title = "不发送章名", body = text)),
        )

    private fun issue(original: String, replacement: String) =
        JSONObject().put("original", original).put("replacement", replacement).put("reason", "错别字")

    private fun response(content: String, finish: String = "stop") =
        JSONObject()
            .put(
                "choices",
                JSONArray()
                    .put(
                        JSONObject().put("finish_reason", finish).put("message", JSONObject().put("content", content))
                    ),
            )
            .toString()

    private fun answer(vararg items: JSONObject) =
        response(JSONObject().put("issues", JSONArray(items.toList())).toString())

    @Test
    fun contextReservesReplySpaceAndCapsLongPassages() {
        val text = "文".repeat(2200)
        val book = book(text)
        val editor = TextFieldValue(text)
        val small = ProofreadSource(book, editor, false, 8192)
        val large = ProofreadSource(book, editor, false, 2_000_000)
        assertEquals(2, small.parts.size)
        assertTrue(small.parts.all { it.length * 3 + 4096 <= 8192 })
        assertEquals(listOf(TextRange(0, text.length)), large.parts)
        assertEquals(2400, proofreadPartLimit(2_000_000))
    }

    @Test
    fun splitsOnParagraphsWithoutTearingSurrogatesOrCrLf() {
        val text = "甲乙丙\r\n🙂丁戊己庚"
        val range = TextRange(text.length, 0)
        for (limit in 2..8) {
            val parts = proofreadParts(text, range, limit)
            assertTrue(parts.all { it.length <= limit && !text[it.min].isLowSurrogate() && text[it.min] != '\n' })
            assertEquals(
                text.filterNot { it.isWhitespace() },
                parts.joinToString("") { text.substring(it.min, it.max) }.filterNot { it.isWhitespace() },
            )
        }
        assertEquals(5, proofreadParts(text, range, 7).first().max)
        assertTrue(proofreadParts(text, TextRange(6, 9), 10).isEmpty())
        assertTrue(proofreadParts(text, TextRange(3, 5), 10).isEmpty())
        assertTrue(proofreadParts(text, TextRange(1), 10).isEmpty())
    }

    @Test
    fun sendsOnlyReversedSelectionAndUsesAbsoluteUtf16Offsets() = runBlocking {
        val passage = "🙂他以经来了。" + "文".repeat(1500) + "走拉。"
        val prefix = "隐藏🙂他以经来了。"
        val text = prefix + passage + "隐藏结尾"
        val editor = TextFieldValue(text, TextRange(prefix.length + passage.length, prefix.length))
        val book = book(text)
        val source = ProofreadSource(book, editor, true, 8192)
        val sent = mutableListOf<String>()
        val result =
            source.checkParts("test") { index, request ->
                assertFalse(request.contains("隐藏") || request.contains("不发送"))
                val messages = JSONObject(request).getJSONArray("messages")
                assertEquals(2, messages.length())
                sent += messages.getJSONObject(1).getString("content")
                if (index == 1) answer(issue("他以经", "他已经")) else answer(issue("走拉", "走啦"))
            }
        assertEquals(passage, sent.joinToString(""))
        assertEquals(listOf(prefix.length + 2, text.indexOf("走拉")), result.changes.map { it.start })
        val next = source.revise(book, editor, listOf(result.changes.last()))!!
        assertEquals(text.replace("走拉", "走啦"), next.text)
        assertEquals(editor.selection, next.selection)
    }

    @Test
    fun rejectsInventedOffsetsAmbiguityConflictsAndMalformedChanges() {
        val reply =
            answer(
                issue("哈哈", "哈"),
                issue("错", "措").put("start", 3),
                issue("不存在", "错"),
                issue("小学", "大学"),
                issue("学生", "老师"),
                issue("甲", "甲"),
                issue("乙", ""),
                issue("丙", "丁\n戊"),
                issue("丁", "戊").put("replacement", 1),
                issue("字", "子"),
            )
        val result = proofreadReply(reply, "哈哈哈错小学生甲乙丙丁字", 12)
        assertEquals(9, result.rejected)
        assertEquals("字", result.changes.single().original)
        assertEquals(23, result.changes.single().start)
        val duplicate = issue("字", "子")
        assertEquals(2, proofreadReply(answer(duplicate, duplicate), "字", 0).rejected)
    }

    @Test
    fun malformedOrTruncatedDoesNotMeanNoErrors() {
        val empty = """{"issues":[]}"""
        for (reply in listOf("bad response", response("{}"), response("$empty trailing"), response(empty, "length"))) {
            assertThrows(ProofreadFailure::class.java) { proofreadReply(reply, "原文", 0) }
        }
        assertEquals(ProofreadResult(emptyList(), 0), proofreadReply(response("```json\n$empty\n```"), "原文", 0))
    }

    @Test
    fun editsAreAtomicAndRemapReversedSelection() {
        val text = "前多多文尾后"
        val editor = TextFieldValue(text, TextRange(5, 1))
        val book = book(text)
        val source = ProofreadSource(book, editor, true, 8192)
        val a = ProofreadChange(1, "多多", "多", "重复")
        val b = ProofreadChange(4, "尾", "的结尾", "漏字")
        val value = source.revise(book, editor, listOf(b, a))!!
        assertEquals("前多文的结尾后", value.text)
        assertEquals(TextRange(6, 1), value.selection)
        assertNull(source.revise(book, editor, emptyList()))
        for (bad in
            listOf(
                a,
                a.copy(start = 2),
                b.copy(original = "尾后"),
                b.copy(start = 0, original = "前"),
                b.copy(start = Int.MAX_VALUE),
                b.copy(original = "错"),
                b.copy(replacement = "\uD800"),
            )) {
            assertNull(source.revise(book, editor, listOf(a, bad)))
        }
    }

    @Test
    fun refusesChangedDraftChapterBookAndFinalizedText() {
        val text = "甲错乙"
        val editor = TextFieldValue(text, TextRange(1, 2))
        val book = book(text)
        val chapter = book.chapter
        val source = ProofreadSource(book, editor, true, 8192)
        val changes = listOf(ProofreadChange(1, "错", "措", "误用"))
        val stale =
            listOf(
                    chapter.copy(body = "甲错丙"),
                    chapter.copy(finalized = true),
                    chapter.copy(id = "other"),
                    chapter.copy(modified = 10),
                )
                .map { book.copy(chapters = listOf(it)) }
        for (other in stale + book.copy(id = "other") + book.copy(trash = true)) {
            assertNull(source.revise(other, editor, changes))
        }
        assertNull(source.revise(book, TextFieldValue("甲错丙"), changes))
    }

    @Test
    fun cancellationStopsBeforeNextRequestAndDropsPartialResults() = runBlocking {
        val text = "文".repeat(5000)
        val source = ProofreadSource(book(text), TextFieldValue(text), false, 8192)
        var calls = 0
        var result: ProofreadResult? = null
        val task = launch {
            result =
                source.checkParts("test") { _, _ ->
                    calls++
                    cancel()
                    answer()
                }
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(1, calls)
        assertNull(result)
    }
}
