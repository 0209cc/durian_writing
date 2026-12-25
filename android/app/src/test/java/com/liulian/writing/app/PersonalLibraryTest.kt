package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PersonalLibraryTest {
    @Test
    fun profileSurvivesReloadAndOldLibrariesHaveDefaults() {
        val saved = Library(author = "山川", avatar = "aGVsbG8=", gender = "女", birthday = "2000-02-29")
        assertEquals(saved, decodeLibrary(saved.encode()))
        val legacy =
            JSONObject(saved.encode()).apply {
                remove("avatar")
                remove("gender")
                remove("birthday")
            }
        assertEquals(saved.copy(avatar = "", gender = "", birthday = ""), decodeLibrary(legacy.toString()))
        assertFalse(saved.book.json().has("birthday"))
    }

    @Test
    fun recyclingOnlyChapterPreservesManuscriptAndDoesNotCountAsWriting() {
        val ch = Chapter(title = "归舟", body = "明月入怀。", plan = "夜行", finalized = true).snapshot("定稿")
        val book = Book(chapters = listOf(ch))
        val original = Library(listOf(book), daily = mapOf("2026-04-01" to 5L))
        val saved = original.recordEdit(book.removeChapter(ch.id))
        assertEquals(original.daily, saved.daily)
        assertNotEquals(ch.id, saved.book.chapter.id)
        assertEquals(ch, saved.book.removed.single().chapter)
        val reloaded = decodeLibrary(saved.encode())
        assertEquals(original, reloaded.updateRecycled(book.id, ch.id, false))
        val imported = parseBook(saved.book.json(), fresh = true)
        val restored = imported.restoreChapter(imported.removed.single().chapter.id)
        assertEquals(ch.body, restored.chapters.single().body)
        val edited = saved.book.applyAnswer("新稿", "追加正文")
        assertEquals(listOf(ch.body, "新稿"), edited.restoreChapter(ch.id).chapters.map { it.body })
        val linked = saved.book.copy(story = Story(threads = listOf(ThreadNote("伏笔", saved.book.chapter.id))))
        assertEquals(2, linked.restoreChapter(ch.id).chapters.size)
    }

    @Test
    fun bookBinPersistsTimeAndRejectsStaleConfirmation() {
        val keep = Book(chapters = listOf(Chapter("a", "保留"))).removeChapter("a")
        val book = Book(title = "旧书", coverImage = "cover")
        val legacy = Book(title = "旧版回收", trash = true)
        val original = Library(listOf(keep, book, legacy))
        val saved = decodeLibrary(original.moveToTrash(book).encode())
        val snapshot = saved.books.filter { it.trash }
        assertEquals(0L, snapshot.first().trashedAt)
        val deleted = snapshot.last()
        assertTrue(deleted.trashedAt > 0)
        assertEquals(book, deleted.copy(trash = false, trashedAt = 0L))
        assertEquals(0L, parseBook(deleted.json(local = true), fresh = true).trashedAt)
        assertEquals(original, saved.changeShelf(setOf(book.id), restore = true))
        val restored = saved.updateRecycled(book.id, null, false)
        assertSame(restored, restored.emptyBookBin(snapshot))
        val more = saved.moveToTrash(keep)
        assertSame(more, more.emptyBookBin(snapshot))
        val cleared = more.emptyBookBin(more.books.filter { it.trash })
        assertTrue(decodeLibrary(cleared.encode()).books.single().isShelfWorkspace)
        assertEquals(original.copy(books = listOf(keep)), saved.emptyBookBin(snapshot))
    }

    @Test
    fun purgingArchivedChapterCleansStoryWithoutSwitchingBooks() {
        val current = Book()
        val book =
            Book(
                chapters = listOf(Chapter("a", "一"), Chapter("b", "二")),
                story =
                    Story(
                        cast = listOf(CastChange("甲", "a", "出场")),
                        threads = listOf(ThreadNote("预告", "b", dueId = "a")),
                        knowledge = listOf(Knowledge("知识", "旧稿", chapterId = "a")),
                    ),
            )
        val library = Library(listOf(current, book.removeChapter("a")))
        assertSame(library, library.updateRecycled(book.id, "b", true))
        val purged = library.updateRecycled(book.id, "a", true)
        assertEquals(current, purged.book)
        val other = purged.books.last()
        assertTrue(other.removed.isEmpty())
        assertTrue(other.story.cast.isEmpty())
        assertTrue(other.story.knowledge.isEmpty())
        assertNull(other.story.threads.single().dueId)
        assertSame(purged, purged.updateRecycled(book.id, "a", false))
        assertSame(purged, purged.updateRecycled(current.id, null, true))
        val trashed = purged.moveToTrash(other)
        assertEquals(purged, trashed.updateRecycled(other.id, null, false))
        assertEquals(listOf(current), trashed.updateRecycled(other.id, null, true).books)
    }
}
