package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChapterContextTest {
    private val origin =
        Book(
            title = "渡口",
            chapters =
                listOf(
                    Chapter("a", "信", "铜钱压着一封信。", finalized = true),
                    Chapter("b", "船", "船夫收走了铜钱。", finalized = true),
                    Chapter("c", "灯", "夜里灯亮了。"),
                    Chapter("d", "客", "归客带回一枚铜钱。", plan = "后文私密蓝图"),
                    Chapter("e", "秘密", "隐藏结局。"),
                ),
            current = 2,
        )
    private val book = origin.withLinkedChapters(listOf("d", "a", "missing", "b", "a", "c"))

    private fun Book.input() = JSONObject(agentInput(Route(model = "test"), "", "铜钱在哪里？"))

    @Test
    fun chaptersInCatalogOrderDedupedWithoutChangingToolsOrTarget() {
        assertEquals(listOf("a", "b", "c", "d"), book.chat.chapterIds)
        val input = book.input()
        val system = input.getString("system")
        var last = -1
        book.chapters.take(4).forEach {
            val pos = system.indexOf(it.body)
            assertTrue(pos > last)
            assertEquals(pos, system.lastIndexOf(it.body))
            last = pos
        }
        assertFalse("隐藏结局" in input.toString() || "后文私密蓝图" in input.toString())
        assertEquals(2, input.getInt("currentIndex"))
        assertEquals(3, input.getJSONArray("chapters").length())
        val written = book.applyAnswer("落笔", "追加正文")
        assertEquals("c", written.chapter.id)
        assertTrue(written.chapter.body.endsWith("落笔"))
        assertEquals(book.chapters[3], written.chapters[3])
        val updated = book.copy(chapters = book.chapters.map { if (it.id == "d") it.copy(body = "新正文") else it })
        assertTrue("新正文" in updated.input().getString("system"))
    }

    @Test
    fun persistsPerChatRemapsBackupAndRejectsDeletedOrStaleBindings() {
        val other = Chat(chapterIds = listOf("d"))
        val sent = book.withChat(other).withChat(book.chat.copy(draft = "继续")).submitted(emptyList())
        assertEquals(book.chat.chapterIds, sent.chat.chapterIds)
        assertEquals("c", sent.chat.messages.single().chapterId)
        assertEquals(book.chat.chapterIds, sent.chat.messages.single().contextIds)
        assertFalse(sent.chat.hasDraft)
        assertTrue(book.chat.canStartNew)
        val library = Library(books = listOf(sent))
        assertEquals(library, decodeLibrary(library.encode()))
        val backup = parseBook(sent.json(), fresh = true)
        assertEquals(backup.chapters.take(4).map { it.id }, backup.chat.chapterIds)
        assertEquals(backup.chat.chapterIds, backup.chat.messages.single().contextIds)
        assertTrue(backup.chat.chapterIds.none { it in book.chat.chapterIds })
        val deleted = sent.removeChapter("d")
        assertTrue(deleted.chats.none { "d" in it.chapterIds })
        assertFalse("d" in deleted.restoreChapter("d").chat.chapterIds)
        val old = sent.json()
        old.getJSONArray("chats").getJSONObject(0).remove("chapterIds")
        assertTrue(parseBook(old).chat.chapterIds.isEmpty())
        assertEquals(
            origin.input().getString("system"),
            book.withLinkedChapters(emptyList()).input().getString("system"),
        )
    }

    @Test
    fun clearingLaterChaptersAlsoHidesTurnsThatReliedOnThem() {
        val answer = Message(false, "后文推断", chapterId = "c", contextIds = listOf("d"))
        val withHistory = book.withChat(book.chat.copy(messages = listOf(answer)))
        assertTrue("后文推断" in withHistory.input().toString())
        assertFalse("后文推断" in withHistory.withLinkedChapters(emptyList()).input().toString())
        assertFalse("后文推断" in withHistory.removeChapter("d").input().toString())
    }

    @Test
    fun boundedEvenWhenAllLongAndEmptyChaptersShareTheBudget() {
        val chapters =
            List(18) { i ->
                Chapter(
                    "$i",
                    "章".repeat(300),
                    if (i == 1) "  \n" else "起点$i。" + "🍃".repeat(13000) + "终点$i。",
                )
            }
        val linked = Book(chapters = chapters).withLinkedChapters(chapters.map { it.id })
        val block = linked.chapterContext()
        assertEquals(MAX_LINKED_CHAPTERS, linked.chat.chapterIds.size)
        assertTrue(block.length <= CHAPTER_CONTEXT_LIMIT)
        assertEquals(block, block.encodeToByteArray().decodeToString())
        assertTrue("暂无正文" in block && "中段省略" in block)
        for (i in 0 until MAX_LINKED_CHAPTERS) if (i != 1) assertTrue("起点$i。" in block && "终点$i。" in block)
    }

    @Test
    fun realQuickJsRequestCarriesTheSelectedTextExactlyOnce() = runBlocking {
        val input = Extensions().forTurn().attach(book.input().toString())
        val result =
            runDsh(File("src/main/assets/agent.js").readText(), input, {}) { body ->
                val messages = JSONObject(body).getJSONArray("messages").toString()
                book.chapters.take(4).forEach { ch ->
                    assertTrue(ch.body in messages)
                    assertEquals(messages.indexOf(ch.body), messages.lastIndexOf(ch.body))
                }
                assertFalse("隐藏结局" in messages)
                """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"OK"}}]}"""
            }
        assertEquals("OK", result)
    }
}
