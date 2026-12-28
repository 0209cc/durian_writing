package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.liulian.writing.DeskBar.*
import com.liulian.writing.DeskKey.*
import org.junit.Assert.*
import org.junit.Test

class DeskLayoutTest {
    private val blank = DeskLayout(emptyList(), emptyList(), false)

    @Test
    fun reorderSwapReplaceAndTransferWithoutDuplicateKeys() {
        val start = blank.place(Top, Undo).place(Top, Copy).place(Top, Redo)
        assertEquals(start, start.place(Top, Copy))
        assertEquals(listOf(Redo, Copy, Undo), start.place(Top, Redo, Undo).top)
        assertEquals(listOf(Undo, Left, Redo), start.place(Top, Left, Copy).top)
        assertEquals(listOf(Copy, Redo, Undo), start.move(Top, Undo, 50).top)
        assertEquals(listOf(Copy, Undo, Redo), start.move(Top, Copy, -1).top)
        val both = start.place(Keyboard, Copy).transfer(Top, Copy)
        assertEquals(listOf(Undo, Redo), both.top)
        assertEquals(listOf(Copy), both.keyboard)
        assertEquals(both, both.transfer(Top, Copy))
        assertEquals(blank, both.remove(Keyboard, Copy).remove(Top, Undo).remove(Top, Redo))
    }

    @Test
    fun emptyAndFullLayoutsSurviveSerializationAndIgnoreUnknownIds() {
        val full = DeskLayout(DeskKey.entries, DeskKey.entries.reversed(), true)
        for (layout in listOf(blank, full, DeskLayout.default)) assertEquals(layout, DeskLayout.decode(layout.encode()))
        assertEquals(DeskLayout.default, DeskLayout.decode("{"))
        assertEquals(DeskLayout.default, DeskLayout.decode(null))
        assertEquals(
            DeskLayout.default.copy(top = listOf(Left)),
            DeskLayout.decode("""{"top":["Left","Left","Unknown"]}"""),
        )
    }

    @Test
    fun oldWorkspaceIdsKeepTheirOrderAndCloseGapsAfterRemoval() {
        val old =
            DeskLayout.decode(
                """{"top":["Undo","Copy","Redo"],"keyboard":["Format","Quotes","Pause","Colon"],"phrases":false}"""
            )
        val compact = old.remove(Top, Copy).remove(Keyboard, Pause)
        assertEquals(DeskLayout(listOf(Undo, Redo), listOf(Format, Quotes, Colon), false), compact)
        assertEquals("排版", compact.keyboard.first().description)
        assertEquals(listOf("“”", "："), compact.keyboard.mapNotNull { it.inserts })
        assertEquals(compact, DeskLayout.decode(compact.encode()))
        assertEquals(listOf(Quotes), compact.remove(Keyboard, Format).remove(Keyboard, Colon).keyboard)
    }

    @Test
    fun cursorAndBackspaceRespectSelectionsParagraphsAndSupplementaryHan() {
        val input = TextFieldValue("风\n𠮷野\n海", TextRange(4))
        assertEquals(2, input.deskEdit(Left).selection.start)
        assertEquals(input, input.deskEdit(Left).deskEdit(Right))
        assertEquals(2, input.deskEdit(Start).selection.start)
        assertEquals(5, input.deskEdit(End).selection.start)
        assertEquals("风\n野\n海", input.deskEdit(Erase).text)
        val selection = input.copy(selection = TextRange(5, 2))
        assertEquals(2, selection.deskEdit(Left).selection.start)
        assertEquals(5, selection.deskEdit(Right).selection.start)
        assertEquals("风\n\n海", selection.deskEdit(Erase).text)
        assertEquals("", input.deskEdit(SelectAll).deskEdit(Erase).text)
        assertEquals(input.text, input.deskEdit(First).deskEdit(Erase).text)
        assertEquals(input.text.length, input.deskEdit(Last).deskEdit(Right).selection.start)
    }
}
