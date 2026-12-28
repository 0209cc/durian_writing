package com.liulian.writing

import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TextMarkTest {
    @Test fun mixedSelectionPreservesOtherStylesAndMergesAfterClearing() {
        val marks = listOf(TextMark(1, 3, ink = 1), TextMark(3, 5, ink = 2))
        val selection = TextRange(6, 0)
        val underlined = marks.restyle(selection, TextMark(underline = true))
        assertEquals(listOf(0, 1, 2, 0), underlined.map { it.ink })
        assertTrue(underlined.activeMark(selection).underline)
        assertEquals(marks, underlined.restyle(selection, TextMark()))
        assertEquals(listOf(TextMark(1, 2, ink = 1), TextMark(4, 5, ink = 2)), marks.restyle(TextRange(2, 4), null))
    }

    @Test fun marksFollowTheSelectedOccurrenceAndParagraphFormatting() {
        val mark = listOf(TextMark(1, 3, bold = true))
        assertEquals(listOf(TextMark(2, 4, bold = true)), mark.afterEdit("哈哈哈", "哈哈哈哈", TextRange(1)))
        assertEquals(listOf(TextMark(1, 4, bold = true)), mark.afterEdit("哈哈哈", "哈哈哈哈", TextRange(2)))
        val before = "风\n\n  渡口\n船"
        val after = "　　风\n　　渡口\n　　船"
        val result = listOf(TextMark(5, 7, bold = true)).afterFormat(before, after).single()
        assertEquals("渡口", after.substring(result.start, result.end))
    }

    @Test fun versionAndLayoutsSurviveJsonAndBulkReplacement() = runBlocking {
        val chapter = Chapter(title = "夜航", body = "风起🌙风停", planLayout = 4, marks = listOf(TextMark(2, 4, highlight = 2)))
        val book = Book(title = "渡口", chapters = listOf(chapter), story = Story(structureLayout = 3))
        val batch = book.findInChapters("风").replacementPlan("风", "晚风")!!
        val changed = batch.applyTo(book, true, backup = true)!!
        val loaded = parseBook(changed.json())
        assertEquals(3, loaded.story.structureLayout)
        assertEquals(4, loaded.chapter.planLayout)
        assertEquals(listOf(TextMark(3, 5, highlight = 2)), loaded.chapter.marks)
        assertEquals(chapter.marks, loaded.chapter.revision.versions.single().marks)
        assertEquals(chapter.marks, batch.applyTo(loaded, false)!!.chapter.marks)
    }
}
