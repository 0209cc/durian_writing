package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class CoverStudioTest {
    @Test
    fun editableDesignRoundTripsWithOptionalLayersAndBothCanvasRatios() {
        val bare = CoverDesign.initial("夜泊\n江岸", "远山")
        assertFalse(bare.title.shown)
        assertFalse(bare.author.shown)
        assertEquals(1440, bare.height)
        val styled =
            bare.copy(
                tall = true,
                prompt = "薄雾拢江",
                style = 3,
                tone = 2,
                title = bare.title.copy(visible = true, x = .35f, stroke = true, font = 2),
                author = bare.author.copy(visible = true, color = 0xff203044.toInt(), shadow = false),
            )
        assertEquals(1920, styled.height)
        assertEquals(styled, CoverDesign.decode(styled.encode()))
        assertFalse(styled.author.copy(text = "  ").shown)
    }

    @Test
    fun dragAndResizeAreBoundedAndDoNotChangeTheOtherLayer() {
        val original = CoverDesign.initial("一", "二")
        val moved = original.replace(false, original.title.copy(x = -1f, y = 1.9f, width = .4f, height = .2f))
        assertEquals(.2f, moved.title.x, .0001f)
        assertEquals(.9f, moved.title.y, .0001f)
        assertEquals(original.author, moved.author)
        val stretched = moved.replace(true, moved.author.copy(width = 2f, height = -1f, size = 900))
        assertEquals(moved.title, stretched.title)
        assertTrue(stretched.author.width <= 1f && stretched.author.height > 0)
        assertEquals(300, stretched.author.size)
    }

    @Test
    fun requestsUseOnlyTheSelectedDescriptionStyleAndTone() {
        val d = CoverDesign.initial("仅用于排版", "不传给模型").copy(prompt = "水墨玄幻，雁过长空", style = 1, tone = 2)
        assertEquals("水墨玄幻，雁过长空，色调：冷色", d.description())
        assertTrue(d.imagePrompt().contains("3:4"))
        assertTrue(d.copy(tall = true).imagePrompt().contains("9:16"))
        assertFalse(d.imagePrompt().contains("仅用于排版"))
        assertFalse(d.imagePrompt().contains("不传给模型"))
        assertTrue(d.polishPrompt("春江").contains("《春江》"))
        assertEquals("平𠮷", "平𠮷川".coverLimit(2))
    }

    @Test
    fun applyingRejectsSwitchedRemovedDuplicateOrTrashedBooksAndPreservesConcurrentEdits() {
        val origin = Book(title = "同名书")
        val other = Book(title = "同名书", coverImage = "other")
        val latest = origin.copy(notes = "异步保存期间新增笔记")
        val library = Library(books = listOf(latest, other))
        assertNull(library.select(other).withStudioCover(origin.id, "new"))
        assertNull(Library(listOf(other)).withStudioCover(origin.id, "new"))
        assertNull(Library(listOf(origin, latest)).withStudioCover(origin.id, "new"))
        assertNull(Library(listOf(origin.copy(trash = true))).withStudioCover(origin.id, "new"))
        val applied = requireNotNull(library.withStudioCover(origin.id, "new"))
        assertEquals(latest.copy(coverImage = "new"), applied.book)
        assertEquals(other, applied.books.last())
        assertEquals(library.daily, applied.daily)
    }
}
