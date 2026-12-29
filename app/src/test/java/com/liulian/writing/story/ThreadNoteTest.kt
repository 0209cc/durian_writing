package com.liulian.writing

import androidx.compose.ui.text.TextRange
import org.junit.Assert.*
import org.junit.Test

class ThreadNoteTest {
    private val chapter = Chapter(title = "雨夜", body = "灯影 灯影。")
    private val note = requireNotNull(chapter.threadFromSelection(TextRange(5, 3)))
        .copy(text = "窗前人", remark = "留意灯下的脚印", createdAt = 1770000000000L)
    private val book = Book(chapters = listOf(chapter), story = Story(threads = listOf(note)))

    @Test fun sourceAndMetadataRoundTripAlongsideLegacyNotes() {
        val old = ThreadNote("只有旧线索", dueChapter = 7)
        val mixed = book.copy(story = Story(threads = listOf(old, note)))
        val loaded = parseBook(mixed.json()).story.threads
        assertEquals(listOf(old, note), loaded)
        assertFalse(loaded.first().locatedIn(chapter))
        assertTrue(loaded.last().locatedIn(chapter))
        assertEquals("灯影", loaded.last().source)
        assertNull(chapter.threadFromSelection(TextRange(0)))
        assertNull(chapter.threadFromSelection(TextRange(2, 3)))
    }

    @Test fun editsTrackSecondOccurrenceWithoutChangingSnapshot() {
        val session = EditorSession(book) {}
        fun edit(body: String, range: TextRange) = session.update(chapter.id, range) { it.copy(body = body) }
        fun current() = session.book.story.threads.single()
        edit("灯影灯影 灯影。", TextRange(0))
        assertEquals(note.copy(start = 5, end = 7), current())
        edit("灯影灯影 灯火影。", TextRange(6))
        assertEquals(note.copy(start = 5, end = 8), current())
        edit("灯影灯影 。", TextRange(5, 8))
        assertFalse(current().locatedIn(session.chapter))
        assertEquals("灯影", current().source)
        edit("灯影灯影 灯影。", TextRange(5))
        assertEquals(note.copy(start = 5, end = 7), current())
    }

    @Test fun batchUndoAndChapterIdentity() {
        val other = chapter.copy(id = uid())
        val original = book.copy(chapters = listOf(other, chapter))
        val batch = DraftBatch(listOf(other, chapter).associate { it.id to DraftChange(it.body, "🌙" + it.body, 0) })
        val changed = checkNotNull(batch.applyTo(original, forward = true))
        val moved = changed.story.threads.single()
        assertEquals(note.copy(start = 5, end = 7), moved)
        assertFalse(moved.locatedIn(changed.chapter))
        assertEquals(original.story, batch.applyTo(changed, forward = false)?.story)
    }
}
