package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class ShelfTest {
    @Test
    fun illustrationAndBlurbSurviveBackup() {
        val book = Book(blurb = "故事简介", coverImage = "aGVsbG8=", images = listOf(Illustration("封面.jpg", "cGFwZXI=")))
        val saved = Library(listOf(book), author = "溪山")
        assertEquals(saved, decodeLibrary(saved.encode()))
        val copy = parseBook(book.json(), fresh = true)
        assertEquals(book.blurb, copy.blurb)
        assertEquals(book.coverImage, copy.coverImage)
        assertEquals(book.images.first().image, copy.images.first().image)
        assertNotEquals(book.images.first().id, copy.images.first().id)
    }

    @Test
    fun countOnlyNetManuscriptChanges() {
        val book = Book(chapters = listOf(Chapter(title = "第一章"), Chapter(title = "第二章", body = "旧稿")))
        val changed = Library(listOf(book)).recordEdit(book.applyAnswer("一 二\n🌸", "追加正文"), 1000L)
        assertEquals(3L, changed.daily.values.single())
        assertEquals(1000L, changed.book.chapter.modified)
        val selected = changed.recordEdit(changed.book.copy(current = 1), 2000L)
        val removed = selected.recordEdit(selected.book.removeChapter(book.chapters[1].id), 3000L)
        val restored = removed.recordEdit(removed.book.restoreChapter(book.chapters[1].id), 4000L)
        assertEquals(changed.daily, restored.daily)
        assertEquals(0L, restored.book.chapter.modified)
        assertEquals(restored, decodeLibrary(restored.encode()))
    }
}
