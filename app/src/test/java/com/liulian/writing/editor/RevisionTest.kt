package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RevisionTest {
    @Test
    fun insertionDoesNotShiftLaterChoices() {
        val text = "第一段\n第二段\n第三段\n第四段"
        val review = ParagraphReview(text, "序言\n第一段\n第二段\n第三段改\n第四段\n尾声")
        assertEquals(3, review.changes.size)
        assertEquals(text, review.preview(emptySet()))
        assertEquals("第一段\n第二段\n第三段改\n第四段", review.preview(setOf(review.changes[1])))
        assertEquals("序言\n第一段\n第二段\n第三段改\n第四段\n尾声", review.preview(review.changes.toSet()))
    }

    @Test
    fun deletionsAreExplicitAndDoNotCollapseDuplicateParagraphs() {
        val text = "旧序\n灯\n雨\n灯\n尾声"
        val review = ParagraphReview(text, "灯\n灯")
        assertEquals(3, review.changes.size)
        assertTrue(review.changes.all { review.rows[it].suggestion == null })
        assertEquals("旧序\n灯\n灯\n尾声", review.preview(setOf(review.changes[1])))
        assertEquals("灯\n灯", review.preview(review.changes.toSet()))
    }

    @Test
    fun partialAnswerCannotSilentlyReplaceChapter() {
        val body = "甲\n乙\n丙"
        val review = ParagraphReview(body, "只给了一点建议")
        val additions = review.changes.filter { review.rows[it].suggestion != null }.toSet()
        assertTrue(review.preview(additions).startsWith(body))
        assertEquals(body, ParagraphReview(body, "").preview(emptySet()))
        assertEquals("新章", ParagraphReview("", "新章").preview(setOf(0)))
    }

    @Test
    fun unchangedIndentationBlankLinesAndTailAreVerbatim() {
        val text = "\r\n　　山  \r\n \r\n　　水\r\n\r\n"
        val review = ParagraphReview(text, "山\n海")
        assertEquals(1, review.changes.size)
        assertEquals(text.replace("水", "海"), review.preview(review.changes.toSet()))
        assertEquals(text, ParagraphReview(text, "山\n水").preview(setOf(0, 1)))
    }

    @Test
    fun longChapterStillFindsMiddleInsertion() {
        val lines = List(3000) { "第 $it 段" }
        val text = lines.joinToString("\n")
        val answer = lines.toMutableList().apply { add(1500, "新增") }.joinToString("\n")
        val review = ParagraphReview(text, answer)
        assertEquals(listOf(1500), review.changes)
        assertEquals(answer, review.preview(setOf(1500)))
    }

    @Test
    fun restoreIsReversibleAndCannotOverwriteFinalizedText() {
        val chapter = Chapter(title = "序章", body = "原稿", summary = "摘要").snapshot("手稿")
        val merged = chapter.replaceDraft("修稿", "合稿前")
        assertEquals("原稿", merged.revision.versions.first().body)
        val restored = merged.replaceDraft(merged.revision.versions.first().body, "恢复前")
        assertEquals("原稿", restored.body)
        assertEquals("摘要", restored.summary)
        assertEquals(listOf("修稿", "原稿", "原稿"), restored.revision.versions.map { it.body })
        assertSame(restored, restored.replaceDraft("原稿", "无变化"))
        val locked = restored.copy(finalized = true)
        assertSame(locked, locked.replaceDraft("覆盖", "定稿"))
    }

    @Test
    fun annotationsAndHistorySurviveExport() {
        val notes = listOf(MarginNote("风", "已完成", true), MarginNote("雪", "去掉比喻"), MarginNote("雨", "加远景"))
        val ch = Chapter(title = "引", body = "风雪", revision = Revision(notes = notes)).snapshot("首版")
        assertEquals(Revision(), parseRevision(null))
        assertEquals(Revision(), parseRevision(JSONObject()))
        assertEquals(ch.revision, parseRevision(JSONObject(ch.revision.json().toString())))
        assertEquals(ch, parseBook(Book(chapters = listOf(ch)).json()).chapter)
        val prompt = ch.annotationPrompt()
        assertTrue(prompt.contains("原文已变"))
        assertTrue(prompt.contains("雪") && prompt.contains("去掉比喻"))
        assertFalse(prompt.contains("已完成"))
        assertTrue(ch.copy(revision = Revision(notes = notes.take(1))).annotationPrompt().isEmpty())
    }
}
