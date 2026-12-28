package com.liulian.writing

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal val sampleDelta =
    """{
    "events":["暮色里，沈砚在北渡口接到一封空信。"],
    "cast":[{"name":"沈砚","detail":"左手受伤，暂居北渡口"}],
    "clues":[{"name":"空信","detail":"信封有一枚鹤印，尚未解开"}],
    "world":[{"name":"雾江","detail":"夜间禁止渡船"}],
    "links":[{"name":"沈砚","other":"阿青","detail":"互为掩护"},{"name":"沈砚","other":"江鹤","detail":"旧日师徒"},{"name":"沈砚","other":"周衡","detail":"受托追查失信"}]
}"""

internal fun memoryExample(): Book {
    fun chapter(title: String, body: String, delta: String) =
        Chapter(title = title, body = body, memory = parseMemory(delta, body))
    return Book(
        title = "雾江夜行",
        current = 1,
        chapters =
            listOf(
                chapter("第一章　北渡口", "入夜，细雨落在甲板上。", sampleDelta),
                chapter(
                    "第二章　鹤印",
                    "江水无声。",
                    sampleDelta
                        .replace("暮色里，沈砚在北渡口接到一封空信。", "次晨，阿青认出印章属于失踪的旧船主。")
                        .replace("左手受伤，暂居北渡口", "已包扎，动身往南岸")
                        .replace("信封有一枚鹤印，尚未解开", "查明鹤印来历，寄件人不明")
                        .replace("互为掩护", "结伴寻访旧船主"),
                ),
                Chapter(title = "第三章　南岸"),
            ),
    )
}

class StoryMemoryTest {
    private val route = Route(model = "test", key = "test")

    @Test
    fun persistenceAndHistoricalCutoff() {
        val book = memoryExample().copy(autoMemory = false)
        val copy = decodeLibrary(Library(listOf(book)).encode()).book
        assertEquals(book, copy)
        assertEquals(book.memoryContext(), parseBook(book.json(), true).memoryContext())
        assertFalse(book.txt().contains("鹤印来历"))
        val first = copy.copy(current = 0)
        assertFalse(first.contextHeader("", "").contains("已包扎"))
        assertTrue(first.relations(0).any { it.fact.detail == "互为掩护" })
        assertEquals(3, copy.relations(1).size)
        assertTrue(copy.relations(1).all { it.index == 1 })
        val clean = copy.removeChapter(copy.chapter.id)
        assertFalse(clean.memoryContext().contains("已包扎"))
        assertEquals(copy.memoryContext(), clean.restoreChapter(copy.chapter.id).memoryContext())
        val old =
            book.json().apply {
                remove("autoMemory")
                getJSONArray("chapters").getJSONObject(0).put("memory", JSONObject())
            }
        assertNull(parseBook(old).chapters.first().memory)
        assertTrue(parseBook(old).autoMemory)
    }

    @Test
    fun nextChapterAutomaticallyUsesNewestFactsInBothWritingPaths() {
        val book = memoryExample().copy(current = 2)
        val flow = BookFlowDraft(id = book.id, target = book.chapter.id)
        for (text in
            listOf(
                JSONObject(book.agentInput(route, "", "续写")).getString("system"),
                flow.prompt(FlowPart.Body, book),
                flow.prompt(FlowPart.Beats, book),
            )) {
            for (fact in listOf("已包扎", "查明鹤印来历", "夜间禁止渡船", "结伴寻访旧船主")) assertTrue(fact, text.contains(fact))
            assertTrue(text.indexOf("左手受伤") >= 0 && text.indexOf("左手受伤") < text.indexOf("已包扎"))
        }
        assertFalse(Book().memoryContext().contains("已包扎"))
        assertNull(book.chapters[1].copy(body = "改稿").validMemory())
    }

    @Test
    fun pendingExtractionFinishesBeforeReadingAndDoesNotStealFocus() = runBlocking {
        val author = Book().applyAnswer("正文仅此一段", "新建章节")
        val other = Book(title = "另一卷")
        var library = Library(listOf(other, author))
        val tasks =
            MemoryTasks(this, { library }, { library = it }, { error(it) }) { _, prompt ->
                check("正文仅此一段" in prompt && "另一卷" !in prompt)
                sampleDelta
            }
        val job = tasks.start(author, author.chapter.id, route)
        tasks.awaitVisible(author)
        assertTrue(job.isCompleted && job.await())
        assertFalse(tasks.active(author, author.chapter))
        assertEquals(other, library.book)
        assertTrue("鹤印" in author.withLatestMemories(library).memoryContext())
    }

    @Test
    fun concurrentEditsCancellationAndBadResponseNeverOverwrite() = runBlocking {
        val b = memoryExample()
        var store = Library(listOf(b))
        val gate = CompletableDeferred<String>()
        var answer: String? = null
        val tasks = MemoryTasks(this, { store }, { store = it }, {}) { _, _ -> answer ?: gate.await() }
        val job = tasks.start(b, b.chapter.id, route)
        val edit = b.applyAnswer("这是新增的一段", "追加正文")
        store = store.select(edit)
        gate.complete(sampleDelta)
        assertFalse(job.await())
        assertEquals(edit, store.book)
        assertNull(edit.chapter.validMemory())
        answer = "{}"
        assertFalse(tasks.start(edit, edit.chapter.id, route).await())
        assertNotNull(tasks.error(edit, edit.chapter))
        assertEquals(edit, store.book)
        val retry = tasks.start(edit, edit.chapter.id, route)
        tasks.cancel(edit, edit.chapter)
        retry.join()
        assertTrue(retry.isCancelled)
        assertEquals(edit, store.book)
        answer = sampleDelta
        assertTrue(tasks.start(edit, edit.chapter.id, route).await())
        assertNull(tasks.error(edit, edit.chapter))
        assertNotNull(store.book.chapter.validMemory())
    }
}
