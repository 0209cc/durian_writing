package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FanqieTextTest {
    @Test
    fun plainTextIsUnchanged() = runBlocking {
        val chapter = Chapter(title = "渡口", body = "晚风。🌿\n原文_2026")
        assertSame(chapter, chapter.forFanqieStudy())
    }

    @Test
    fun publicChapterIsTranscribedForStudyOnly() = runBlocking {
        val hit = RankedBook(RankLink(1, "/page/123", ""), "雾江夜行", "远帆", "", "", emptyList(), "").directHit()
        val toc = hit.fanqieDirectory { _, _ -> rankFixture() }
        val font = "https://lf6-awef.bytetos.com/obj/awesome-font/c/dc027189e0ba4cd.otf"
        val body = "呼啸\uE4F3寒\uE516\uE554，\uE4DE\uE449\uE508\uE409\uE4CE。"
        val page = "<style>@font-face{src:url($font)}</style>" + readerFixture("1").replace("江上有雾。", body)
        val chapter = toc.fanqieChapter(toc.rows.first()) { _, _ -> page }
        val text = chapter.forFanqieStudy()
        assertEquals(chapter.copy(body = "呼啸的寒风中，一个小男孩。\n第1艘船。"), text)
        assertEquals("$body\n第1艘船。", chapter.body)
        assertSame(text, text.forFanqieStudy())
    }

    @Test
    fun handlesBoundaryGlyphsAndRejectsHolesOrOtherFonts() = runBlocking {
        val chapter = Chapter(title = "渡口", body = "\uE3E8\uE3F1\uE45F\uE55B")
        assertEquals("D4I任", chapter.forFanqieStudy().body)
        for (unknown in listOf("\uE3E7", "\uE3F6", "\uE55C", "\uF8FF", "\uDB80\uDC00")) {
            val bad = chapter.copy(body = chapter.body + unknown)
            assertTrue(runCatching { bad.forFanqieStudy() }.exceptionOrNull() is StudyError)
        }
    }
}
