package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class ChapterTrashTest {
    @Test
    fun trashTimeIsIndependentOfLastEditAndOptionalInOldBooks() {
        val chapter = Chapter("a", "夜渡", "风起。", modified = 123L)
        val book = Book(chapters = listOf(chapter)).removeChapter("a", now = 987L)
        assertEquals(987L, book.removed.single().trashedAt)
        assertEquals(book, decodeLibrary(Library(listOf(book)).encode()).book)
        val imported = parseBook(book.json(), fresh = true)
        assertEquals(987L, imported.removed.single().trashedAt)
        assertEquals(chapter, book.restoreChapter("a").chapter)

        val legacy = book.json()
        val entry = legacy.getJSONArray("removed").getJSONObject(0)
        entry.remove("trashedAt")
        assertEquals(0L, parseBook(legacy).removed.single().trashedAt)
        entry.put("trashedAt", -1L)
        assertEquals(0L, parseBook(legacy).removed.single().trashedAt)
        assertEquals(chapter, parseBook(legacy).restoreChapter("a").chapter)
    }

    @Test
    fun purgeClearsOnlyChapterSourcesAndRejectsChangedBin() {
        val global = CastChange("渔人", text = "船主")
        val reminder = ThreadNote("渡船失踪", dueChapter = 5)
        val linked = ThreadNote("遗信", dueId = "a", resolvedId = "b")
        val shared = Knowledge("河港", "潮汐")
        val story = Story(
            cast = listOf(global, CastChange("渔人", "a", "失踪")),
            threads = listOf(reminder, linked, ThreadNote("遗物", "b")),
            knowledge = listOf(shared, Knowledge("旧事", "暴雨", "a")),
        )
        val book = Book(chapters = listOf(Chapter("a", "一"), Chapter("b", "二"), Chapter("c", "三")), story = story)
        val first = book.removeChapter("a", 10L)
        val both = first.removeChapter("b", 20L)
        assertSame(both, both.purgeChapters(first.removed))
        val reentered = both.restoreChapter("b").removeChapter("b", 30L)
        assertSame(reentered, reentered.purgeChapters(both.removed, "b"))
        assertSame(both, both.purgeChapters(both.removed, "c"))
        val single = both.purgeChapters(both.removed, "a")
        assertEquals("b", single.removed.single().chapter.id)
        assertEquals(linked.copy(dueId = null), single.story.threads[1])
        val cleared = both.purgeChapters(both.removed)
        assertEquals(cleared, single.purgeChapters(single.removed, "b"))
        assertTrue(cleared.removed.isEmpty())
        assertEquals(book.chapters.last(), cleared.chapters.single())
        assertEquals(listOf(global), cleared.story.cast)
        assertEquals(listOf(reminder, linked.copy(dueId = null, resolvedId = null)), cleared.story.threads)
        assertEquals(listOf(shared), cleared.story.knowledge)
        assertEquals(cleared, parseBook(cleared.json()))
    }
}
