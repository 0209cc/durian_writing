package com.liulian.writing

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Test

class SpacingTest {
    @Test
    fun chapterSeparatorIsOneSpaceOnlyForNumberedHeadings() {
        for (input in listOf("第四章归来", "第四章   归来", "第四章　归来")) {
            assertEquals("第四章 归来", input.spacedHeading())
            assertEquals("第四章 归来", headingSpacing.filter(AnnotatedString(input)).text.text)
        }
        assertEquals("第12章", "第12章".spacedHeading())
        assertEquals("第12章 ", headingSpacing.filter(AnnotatedString("第12章")).text.text)
        assertEquals("雨后  初晴", "雨后  初晴".spacedHeading())
    }

    @Test
    fun normalizeParagraphStartsWithoutAddingIndentToWrapsOrChangingOffsets() {
        val raw = "风𠮷\n　　雨\n \t 夜\n\n潮水\n"
        val out = raw.indentedText()
        assertEquals("　　风𠮷\n　　雨\n　　夜\n　　\n　　潮水\n　　", out.text.text)
        assertEquals(out.text.text, out.text.text.indentedText().text.text)
        assertEquals("续行\n　　新段", "续行\n新段".indentedText(false).text.text)
        val map = out.offsetMapping
        val forward = (0..raw.length).map(map::originalToTransformed)
        val reverse = (0..out.text.length).map(map::transformedToOriginal)
        assertEquals(forward.sorted(), forward)
        assertEquals(reverse.sorted(), reverse)
        for (i in raw.indices.filterNot { raw[it].isWhitespace() }) {
            assertEquals(raw[i], out.text[forward[i]])
            assertEquals(i, reverse[forward[i]])
        }
        assertEquals(raw.length, reverse.last())
        assertEquals(2, "".indentedText().offsetMapping.originalToTransformed(0))
        assertEquals(0, "".indentedText().offsetMapping.transformedToOriginal(2))
    }
}
