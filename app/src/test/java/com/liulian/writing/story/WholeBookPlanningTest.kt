package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class WholeBookPlanningTest {
    private val chapters = listOf(Chapter("a", "渡口", plan = "乘船"), Chapter("b", "长桥", plan = "下船"))
    private val story = Story(
        structure = "雾散天明",
        plot = "拿回密信",
        cast = listOf(CastChange("沈岚", text = "船夫"), CastChange("沈岚", "b", "弃船"),
            CastChange("沈岚", text = "同门", other = "阿青")),
        threads = listOf(ThreadNote("灯罩", dueChapter = 3), ThreadNote("旧钥匙", "b"), ThreadNote("暗号")),
    )
    private val book = Book(chapters = chapters, story = story)

    @Test
    fun bookPlanAndChapterPlansRemainIndependentAcrossEditingAndImport() {
        val changed = book.applyPlan("船底藏信", "保存情节").copy(current = 1)
        assertEquals(chapters, changed.chapters)
        assertEquals(story.copy(plot = "船底藏信"), changed.story)
        val edited = changed.applyPlan("留在船上", "保存蓝图")
        assertEquals(changed.story, edited.story)
        assertEquals("乘船", edited.chapters.first().plan)
        assertEquals("留在船上", edited.chapter.plan)
        assertEquals(edited, parseBook(edited.json()))
        val copy = parseBook(edited.json(), fresh = true)
        assertEquals("船底藏信", copy.story.plot)
        assertEquals(copy.chapter.id, copy.story.cast[1].chapterId)
        assertNull(copy.story.cast[0].chapterId)
        assertEquals(story.threads[0], copy.story.threads[0])
        assertEquals("", parseStory(story.json().apply { remove("plot") }, emptyMap()).plot)
    }

    @Test
    fun catalogShowsAllActiveRecordsWhileWritingUsesOnlyAvailableChanges() {
        val catalog = StoryView(book, wholeBook = true)
        assertEquals(3, catalog.history.size)
        assertEquals(story.threads, catalog.threads)
        assertEquals(2, book.castCount())
        assertEquals(3, catalog.target(story.threads.first()))
        assertNull(book.relations(0).single().index)
        val early = book.storyContext()
        for (s in listOf("船夫", "同门", "暗号")) assertTrue(s, s in early)
        for (s in listOf("弃船", "灯罩", "旧钥匙", "拿回密信", "雾散天明")) assertFalse(s, s in early)
        val late = book.copy(current = 1).storyContext()
        assertTrue("弃船" in late && "旧钥匙" in late && "船夫" !in late)
        val archived = book.removeChapter("b")
        assertEquals(2, StoryView(archived, wholeBook = true).history.size)
        assertEquals(2, StoryView(archived, wholeBook = true).threads.size)
        val session = EditorSession(archived) {}
        session.purge("b")
        session.delete("a")
        session.purge("a")
        val reloaded = parseBook(session.book.json())
        assertEquals(story.cast.filter { it.chapterId == null }, reloaded.story.cast)
        assertEquals(story.threads.filter { it.chapterId == null }, reloaded.story.threads)
        assertEquals(story.plot, reloaded.story.plot)
    }

    @Test
    fun futureChapterNumbersActivateWithoutCreatingChaptersAndTrackPositionNotId() {
        val future = book.copy(chapters = chapters + Chapter("c", "灯塔") + Chapter("d", "上岸"))
        assertEquals(listOf(0, 0, 1, 1), future.chapters.indices.map { future.copy(current = it).dueCount() })
        assertTrue("本章到期" in future.copy(current = 2).storyContext())
        assertTrue("已逾期 1 章" in future.copy(current = 3).storyContext())
        assertTrue("第3章·后文 计划回收：灯罩" in BookMemory(future, "续写").full)
        assertFalse("灯罩" in BookMemory(future, "检查本章", all = false).full)
        assertTrue("c" in future.laterMemoryIds("续写"))
        val numeric = story.threads.first()
        val linked = ThreadNote("锁", dueId = "c")
        val moved = future.removeChapter("a").chapters
        assertEquals("d", numeric.targetId(moved))
        assertEquals("c", linked.targetId(moved))
        val resolved = future.copy(story = story.copy(threads = listOf(numeric.copy(resolvedId = "d"))))
        assertEquals(1, resolved.copy(current = 2).dueCount())
        assertEquals(0, resolved.copy(current = 3).dueCount())
        assertTrue(StoryView(resolved, wholeBook = true).resolved(resolved.story.threads.single()))
    }
}
