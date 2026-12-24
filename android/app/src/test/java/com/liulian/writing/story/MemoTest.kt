package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class MemoTest {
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
