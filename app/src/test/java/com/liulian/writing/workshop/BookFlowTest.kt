package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class BookFlowTest {
    private val old = Book(id = "old", title = "灯塔", chapters = listOf(Chapter("old-1", "第1章", body = "旧书内容")))
    private val original = Library(books = listOf(old), author = "作者", daily = mapOf("2026-01-01" to 100L))
    private val draft =
        BookFlowDraft(id = "flow", stage = FlowStage.Build, length = "3", genre = "悬疑", words = "1600")
            .edit(FlowPart.Idea, "一个消失的渡口")
            .response(FlowPart.Arc, "书名：《灯塔》\n简介：海上追凶\n终章破案", false)
            .edit(FlowPart.Volumes, "渡口重现")
            .edit(FlowPart.Plans, "电报｜捡到一封信\n靠岸｜钟声")
            .edit(FlowPart.Cast, "叶舟｜守塔人\n唐泠｜调查员")
            .edit(FlowPart.World, "海岛｜两年没有来船")
            .edit(FlowPart.System, "日落封港")
            .edit(FlowPart.Threads, "信上的邮戳")
            .edit(FlowPart.Rules, "避免旁白")

    @Test
    fun creationMapsNativeStoryAndPreservesNamesakes() {
        val library = draft.create(original)
        assertEquals(2, library.books.size)
        assertEquals(old, library.books.last())
        assertEquals(original.daily, library.daily)
        val book = library.book
        assertEquals("flow", book.id)
        assertEquals("海上追凶", book.blurb)
        assertEquals(old.title, book.title)
        assertEquals(listOf("第1章 电报", "第2章 靠岸", "第3章"), book.chapters.map { it.title })
        assertEquals("捡到一封信", book.chapter.plan)
        assertTrue(book.chapters.all { it.body.isEmpty() })
        assertTrue("日落封港" in book.story.setting && "渡口重现" in book.story.structure)
        assertEquals("海岛", book.story.knowledge.single().title)
        assertEquals("信上的邮戳", book.story.threads.single().text)
        assertEquals(2, book.castCount())
        assertTrue(book.story.cast.all { it.chapterId == null })
        assertNull(book.story.threads.single().chapterId)
        assertEquals(book, parseBook(book.json()))
        assertThrows(IllegalArgumentException::class.java) { draft.create(library) }
        assertThrows(IllegalArgumentException::class.java) { draft.create(library.moveToTrash(book)) }
    }

    @Test
    fun draftsKeepCandidatesAndOriginalUntilAccepted() {
        val before = draft.copy(instruction = "换背景", continuous = true, proof = false)
        val proposed = before.response(FlowPart.Arc, "新的故事", false).copy(paused = "待确认")
        val history = listOf(proposed, BookFlowDraft(id = "second"))
        val restored = decodeFlows(history.encodeFlows())
        assertEquals(history, restored)
        assertEquals(before[FlowPart.Arc], restored.first()[FlowPart.Arc])
        val accepted = restored.first().applyProposal()
        assertEquals("新的故事", accepted[FlowPart.Arc])
        assertNull(accepted.proposal)
        assertEquals(before[FlowPart.World], accepted[FlowPart.World])
        assertFalse(draft.copy(length = "301").canBuild)
        assertFalse(draft.copy(words = "29").canBuild)
        assertThrows(IllegalArgumentException::class.java) { draft.response(FlowPart.World, "   ", false) }
    }

    @Test
    fun writesOnlyThePinnedChapterAcrossBookSwitches() {
        val created = draft.create(original)
        val writing = draft.reconcile(created).edit(FlowPart.Beats, "细纲").edit(FlowPart.Body, "风雨骤起。")
        val latest = created.select(old.copy(notes = "刚添加的笔记"))
        val result = writing.publish(latest, now = 42L)
        assertEquals(latest.book, result.books.last())
        assertEquals("风雨骤起。", result.book.chapter.body)
        assertEquals(42L, result.book.chapter.modified)
        assertEquals("捡到一封信", result.book.chapter.plan)
        assertEquals(original.daily, result.daily)
        assertThrows(IllegalArgumentException::class.java) { writing.publish(result) }
        val next = writing.afterPublish(result)
        assertEquals(result.book.chapters[1].id, next.target)
        assertTrue(next[FlowPart.Body].isEmpty())
        assertTrue(next[FlowPart.Beats].isEmpty())
        val crash = decodeFlows(listOf(next).encodeFlows()).first().reconcile(created)
        assertEquals(writing.target, crash.target)
        assertEquals(writing[FlowPart.Body], crash[FlowPart.Body])
    }

    @Test
    fun neverRetargetsAStaleDraftOrOverwritesWhitespaceOrFinals() {
        val created = draft.create(original)
        val writing = draft.reconcile(created).edit(FlowPart.Body, "待写入")
        val b = created.book
        for (changed in
            listOf(
                b.copy(trash = true),
                b.removeChapter(b.chapter.id),
                b.copy(chapters = b.chapters.reversed()),
                b.copy(chapters = listOf(b.chapter.copy(finalized = true)) + b.chapters.drop(1)),
                b.copy(chapters = listOf(b.chapter.copy(body = " ")) + b.chapters.drop(1)),
            )) {
            val latest = created.select(changed)
            assertThrows(IllegalArgumentException::class.java) { writing.publish(latest) }
            assertEquals(writing, writing.reconcile(latest))
        }
        assertThrows(IllegalArgumentException::class.java) { writing.publish(original) }
        val handwritten = Chapter("manual", "手动新增")
        val updated = b.copy(chapters = listOf(handwritten, b.chapter.copy(finalized = true)) + b.chapters.drop(1))
        assertEquals(b.chapters[1].id, writing.pending(updated).first().id)
    }

    @Test
    fun promptsAreScopedToTheRightBookAndChapter() {
        val b = draft.create(original).book
        val updated =
            b.copy(chapters = listOf(b.chapter.copy(body = "先到港口"), b.chapters[1], b.chapters[2].copy(body = "未来章节原文")))
        val running = draft.reconcile(original.select(updated))
        val prompt = running.prompt(FlowPart.Body, updated, "多一点对白")
        listOf("先到港口", "1600", "多一点对白", "钟声", "日落封港", "避免旁白").forEach { assertTrue(it, it in prompt) }
        listOf("未来章节原文", "旧书内容").forEach { assertFalse(it, it in prompt) }
        assertThrows(IllegalArgumentException::class.java) { running.prompt(FlowPart.Body, old) }
        val reviewed = running.edit(FlowPart.Body, "初稿").edit(FlowPart.Check, "通过")
        assertEquals("", reviewed.edit(FlowPart.Body, "新稿")[FlowPart.Check])
    }
}
