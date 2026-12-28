package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun field(text: String, at: Int = text.length) = TextFieldValue(text, TextRange(at))

class WritingInputTest {
    private val defaults = WritingInput()

    @Test
    fun softKeyboardAndToolbarShareParagraphAndDialogueRules() {
        val value = field("她说")
        val colon = value.smartCommit(field("她说："), defaults)
        assertEquals(field("她说：“”", 4), colon)
        assertEquals(colon, value.writingKey("：", defaults))
        val inside = field("她说：“早，”", 6)
        val expected = field("她说：“早。”\n\n")
        assertEquals(expected, inside.smartCommit(field("她说：“早，\n”", 7), defaults))
        assertEquals(expected, inside.writingKey("\n", defaults.copy(exitPair = false)))
        assertEquals(field("𠀀。\n\n"), field("𠀀").writingKey("\n", defaults))
        assertEquals(field("早！\n\n"), field("早！").writingKey("\n", defaults))
    }

    @Test
    fun switchesAreIndependent() {
        assertEquals(field("早，\n\n"), field("早，").writingKey("\n", defaults.copy(comma = false)))
        assertEquals(field("早\n"), field("早").writingKey("\n", defaults.copy(period = false, doubleBreak = false)))
        assertEquals(field("说："), field("说").writingKey("：", defaults.copy(dialogue = false)))
        assertEquals(field("《》", 1), field("").smartCommit(field("《"), defaults))
        assertEquals(field("《"), field("").smartCommit(field("《"), defaults.copy(complete = false)))
        assertEquals(field("《"), field("").writingKey("《》", defaults.copy(complete = false)))
        val inside = field("（好）", 2)
        assertEquals(field("（好。）\n\n"), inside.writingKey("\n", defaults))
        assertEquals(field("（好。\n\n）", 5), inside.writingKey("\n", defaults.copy(exitPair = false)))
    }

    @Test
    fun composingAndMultiCharacterCommitsAreNotRewritten() {
        val old = field("原")
        val composing = field("原：").copy(composition = TextRange(1, 2))
        assertSame(composing, old.smartCommit(composing, defaults))
        for (next in listOf(field("原：\n"), field("原“你好”\n再见，\n"), field("改\n"), field("原", 0))) {
            assertSame(next, old.smartCommit(next, defaults))
        }
        val selection = TextFieldValue("灯火", TextRange(2, 0))
        assertEquals(field("“灯火”"), selection.smartCommit(field("“"), defaults))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class BookReplaceTest {
    private val drafts =
        listOf(
            Chapter(title = "开篇", body = "灯灯灯"),
            Chapter(title = "尾声", body = "灯灯"),
            Chapter(title = "后记", body = "灯灯", finalized = true),
            Chapter(title = "灯灯", body = "未选灯灯"),
        )
    private val book = Book(chapters = drafts)

    @Test
    fun pasteAndUndoKeepSingleKeyAndWholeTransformSeparate() {
        val buffer = EditorBuffer("早", TextRange(1))
        buffer.type(field("早："), WritingInput(), pasted = true)
        assertEquals("早：", buffer.value.text)
        buffer.insertShortcut("\n")
        assertEquals("早：\n\n", buffer.value.text)
        buffer.step(false)
        assertEquals(field("早："), buffer.value)
        buffer.step(false)
        assertEquals(field("早"), buffer.value)
    }

    @Test
    fun selectedDraftsUndoAndRedoAsOneWithVersionBackups() = runBlocking {
        val hits = book.findInChapters("灯灯")
        assertEquals(listOf(1, 1, 1, 1), hits.map { it.count })
        assertNull(hits.replacementPlan("灯灯", "雪"))
        val batch = hits.take(2).replacementPlan("灯灯", "雪")!!
        val published = mutableListOf<Book>()
        val session = EditorSession(book) { published.add(it) }
        val buffer = EditorBuffer(drafts[0].body, TextRange(2, 0))
        val id = drafts[0].id
        assertTrue(session.replace(buffer, id, batch))
        assertEquals(1, published.size)
        assertEquals(listOf("雪灯", "雪", "灯灯", "未选灯灯"), session.book.chapters.map { it.body })
        assertEquals(listOf(1, 1, 0, 0), session.book.chapters.map { it.revision.versions.size })
        assertEquals("雪灯", buffer.value.text)
        assertTrue(session.history(buffer, id, false))
        assertEquals(drafts.map { it.body }, session.book.chapters.map { it.body })
        assertEquals(TextRange(2, 0), buffer.value.selection)
        assertTrue(session.history(buffer, id, true))
        assertEquals("雪", session.book.chapters[1].body)
        assertEquals(1, session.chapter.revision.versions.size)
    }

    @Test
    fun staleOrLockedTargetsAbortTheEntireOperation() = runBlocking {
        val hits = book.findInChapters("灯")
        assertTrue(book.findInChapters("").isEmpty())
        assertEquals(3, hits.first().count)
        val batch = hits.take(2).replacementPlan("灯", "")!!
        assertNull(batch.applyTo(book.copy(chapters = listOf(drafts[0])), true))
        assertNull(batch.applyTo(book.copy(chapters = listOf(drafts[0], drafts[1].copy(finalized = true))), true))
        assertNull(batch.applyTo(book.copy(chapters = listOf(drafts[0], drafts[1].copy(body = "改稿"))), true))
        val result = batch.applyTo(book, true)!!
        assertEquals("", result.chapter.body)
        assertEquals(drafts.last(), result.chapters.last())
    }
}
