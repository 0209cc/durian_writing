package com.liulian.writing

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class MemoTest {
    @Test
    fun changingPenFreezesLegacyInksAndRoundTripsMixedNotes() {
        val legacy = Book().let { book ->
            book.copy(chapters = listOf(book.chapter.copy(memo = "旧稿", memoInk = 1)),
                memos = listOf(LooseMemo(book.chapter.id, text = "旧稿")))
        }
        val id = legacy.chapter.id
        val switched = legacy.updateMemo(id, true, ink = 0).updateMemo(id, false, ink = 2)
        assertEquals(listOf(MemoInk(0, 2, 1)), switched.chapter.memoInks)
        assertEquals(listOf(MemoInk(0, 2, DEFAULT_MEMO_INK)), switched.memos.single().inks)
        val mixed = switched.updateMemo(id, true, text = "旧稿新章").updateMemo(id, false, text = "旧稿新章")
        val restored = parseBook(mixed.json())
        assertEquals(listOf(MemoInk(0, 2, 1), MemoInk(2, 4, 0)), restored.findMemo(id, true)?.inks)
        assertEquals(listOf(MemoInk(0, 2, -1), MemoInk(2, 4, 2)), restored.findMemo(id, false)?.inks)
        assertTrue(restored.updateMemo(id, true, text = "").chapter.memoInks.isEmpty())
    }

    @Test
    fun insertionDeletionReplacementAndComposingRespectActualCursor() {
        val old = TextFieldValue("雨雨", TextRange(1)).withMemoInks(listOf(MemoInk(0, 2, 0)))
        val inserted = old.typeMemo(TextFieldValue("雨雨雨", TextRange(2)), 2)
        assertEquals(listOf(MemoInk(0, 1, 0), MemoInk(1, 2, 2), MemoInk(2, 3, 0)), inserted.memoInks())
        assertEquals(old, inserted.typeMemo(TextFieldValue("雨雨", TextRange(1)), 3))
        val selected = inserted.copy(selection = TextRange(2, 0))
        val replacement = selected.typeMemo(TextFieldValue("雨过雨", TextRange(2)), 1)
        assertEquals(listOf(MemoInk(0, 2, 1), MemoInk(2, 3, 0)), replacement.memoInks())
        val composing = old.typeMemo(TextFieldValue("雨guo雨", TextRange(4), TextRange(1, 4)), 3)
        assertEquals(TextRange(1, 4), composing.composition)
        val committed = composing.typeMemo(TextFieldValue("雨过雨", TextRange(2)), 3)
        assertEquals(listOf(MemoInk(0, 1, 0), MemoInk(1, 2, 3), MemoInk(2, 3, 0)), committed.memoInks())
        val emoji = LooseMemo(text = "雨🌧", ink = 2).updateMemo("雨🌈", 1)
        assertEquals(listOf(MemoInk(0, 1, 2), MemoInk(1, 3, 1)), emoji.inks)
    }

    @Test
    fun multilineStyleAndPreviewCheckboxLeaveOriginalRunsInPlace() {
        val plain = TextFieldValue("晨光\n暮色", TextRange(5, 0))
            .withMemoInks(listOf(MemoInk(0, 3, 2), MemoInk(3, 5, 0)))
        val tasks = plain.styleMemo(MemoStyle.Task, 1).toggleMemoTask(0)
        assertEquals("☑ 晨光\n☐ 暮色", tasks.text)
        assertEquals(listOf(MemoInk(0, 2, 1), MemoInk(2, 5, 2), MemoInk(5, 7, 1), MemoInk(7, 9, 0)), tasks.memoInks())
        assertEquals(plain, tasks.styleMemo(MemoStyle.Task, 4))
        for (scheme in listOf(lightColorScheme(), darkColorScheme())) {
            val rendered = memoTransformation(scheme, 4, tasks.memoInks(), format = true)
                .filter(AnnotatedString(tasks.text)).text
            assertEquals(scheme.memoColor(2), rendered.subSequence(2, 4).spanStyles.last().item.color)
            assertEquals(scheme.memoColor(0), rendered.subSequence(7, 9).spanStyles.last().item.color)
        }
    }

    @Test
    fun listEditsPreserveSelectionAndContinueOrExitOnEnter() {
        val plain = TextFieldValue("开篇\n行舟\n上岸\n尾声", TextRange(9, 3))
        val numbered = plain.styleMemo(MemoStyle.Ordered)
        assertEquals("开篇\n1. 行舟\n2. 上岸\n尾声", numbered.text)
        assertTrue(numbered.selection.reversed)
        assertEquals(plain, numbered.styleMemo(MemoStyle.Ordered))
        val tasks = numbered.styleMemo(MemoStyle.Task).toggleMemoTask(3)
        assertEquals("开篇\n☑ 行舟\n☐ 上岸\n尾声", tasks.text)
        fun enter(line: String): String =
            TextFieldValue(line, TextRange(line.length))
                .continueMemo(TextFieldValue("$line\n", TextRange(line.length + 1)))
                .text
        assertEquals("9. 雨夜\n10. ", enter("9. 雨夜"))
        assertEquals("☑ 行舟\n☐ ", enter("☑ 行舟"))
        assertEquals("• 渡口\n", enter("• 渡口\n• "))
    }

    @Test
    fun notesRoundTripAndStayOutOfManuscriptAndPrompt() {
        val old =
            Book().json().apply {
                remove("memos")
                getJSONArray("chapters").getJSONObject(0).remove("memoTitle")
            }
        val legacy = parseBook(old)
        assertTrue(legacy.memos.isEmpty())
        assertTrue(legacy.chapter.memoTitle.isEmpty())
        val id = legacy.chapter.id
        val book =
            legacy
                .copy(memos = listOf(LooseMemo(id)))
                .updateMemo(id, true, "潮水标记", "☑ 岸上脚印")
                .updateMemo(id, false, "旧案标记", "### 另一把伞")
                .updateMemo(id, true, ink = 2)
                .updateMemo(id, false, ink = 4)
        assertEquals(DEFAULT_MEMO_INK, legacy.chapter.memoInk)
        assertEquals(2, book.findMemo(id, true)?.ink)
        assertEquals(4, book.findMemo(id, false)?.ink)
        val unknown = book.json().apply { getJSONArray("memos").getJSONObject(0).put("memoInk", 500) }
        assertEquals(DEFAULT_MEMO_INK, parseBook(unknown).memos.single().ink)
        val saved = decodeLibrary(Library(books = listOf(book)).encode()).book
        assertEquals(book, saved)
        val imported = parseBook(book.json(), fresh = true)
        assertNotEquals(id, imported.memos.single().id)
        assertEquals(2, imported.chapter.memoInk)
        assertEquals(4, imported.memos.single().ink)
        assertEquals("### 另一把伞", imported.memos.single().text)
        assertEquals("☑ 岸上脚印", imported.chapter.memo)
        for (text in listOf(saved.agentInput(ModelBook().route, "", "续写"), saved.txt(), saved.markdown())) {
            for (privateText in listOf("潮水标记", "岸上脚印", "旧案标记", "另一把伞")) assertFalse(text.contains(privateText))
        }
    }
}
