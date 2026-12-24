package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class EditorTextTest {
    @Test
    fun offsetsAndWrapping() {
        val hits = "灯灯灯灯𠀀灯灯".editorMatches("灯灯")
        assertArrayEquals(intArrayOf(0, 2, 6), hits)
        assertEquals(2, hits.editorMatchIndex(3))
        assertEquals(0, hits.editorMatchIndex(8))
        assertEquals(0, "海岛".editorMatches("").size)
        assertEquals(64, "潮".repeat(64).editorMatches("潮").size)
    }

    @Test
    fun formattingPreservesReversedSelectionAndBlankDrafts() {
        val source = " 海\r\n\n  船𠀀  "
        val at = source.indexOf('船')
        val after = TextFieldValue(source, TextRange(at + 3, at)).formattedChapter()
        assertEquals("　　海\n\n　　船𠀀", after.text)
        assertEquals(TextRange(10, 7), after.selection)
        assertEquals(after, after.formattedChapter())
        assertEquals(" \n", TextFieldValue(" \n").formattedChapter().text)
    }
}
