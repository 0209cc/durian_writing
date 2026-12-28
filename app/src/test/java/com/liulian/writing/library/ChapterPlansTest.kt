package com.liulian.writing

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ChapterPlansTest {
    private val book = Book(
        title = "渡口",
        chapters = listOf(
            Chapter("a", "来信", body = "收到密信", plan = "发现指印", memo = "不发送的便签"),
            Chapter("b", "渡船", body = "船已靠岸", finalized = true, plan = " \n"),
            Chapter("c", "归家"),
            Chapter("d", "尾声", body = "后文秘密"),
        ),
        story = Story(setting = "海岛", structure = "寻访旧船主", plot = "找回失窃的钥匙"),
        chats = listOf(Chat(draft = "私人对话")),
    )

    @Test
    fun manualEditOnlyChangesPlanWithoutMovingEditorOrAlteringWritingStats() {
        val next = requireNotNull(book.editChapterPlan(book.id, 1, "b", "寻访船主"))
        val expected = book.chapters[1].copy(plan = "寻访船主")
        assertEquals(book.copy(chapters = book.chapters.toMutableList().apply { set(1, expected) }), next)
        assertEquals("寻访船主", Slip.Plan.text(next.chapters[1]))
        val library = Library(listOf(book)).recordEdit(next)
        assertEquals(next, library.book)
        assertTrue(library.daily.isEmpty())
        assertNull(book.editChapterPlan("another", 1, "b", "错书"))
        assertNull(book.editChapterPlan(book.id, 0, "b", "错章"))
        assertNull(book.editChapterPlan(book.id, 9, "b", "越界"))
    }

    @Test
    fun selectedRangeSkipsFilledPlansAndFeedsPreviousResultToNextRequest() = runBlocking {
        var live = book
        val targets = book.emptyPlanIndices(1, 3)
        assertEquals(listOf(1, 2), targets)
        assertTrue(book.emptyPlanIndices(1, 1).isEmpty())
        assertTrue(book.emptyPlanIndices(3, 2).isEmpty())
        assertTrue(book.emptyPlanIndices(0, 3).isEmpty())
        assertTrue(book.emptyPlanIndices(1, 5).isEmpty())
        val prompts = mutableListOf<String>()
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = generateChapterPlans(
            book, targets, true, "保留悬念", { live },
            request = { prompts += it; "草稿${prompts.size}" },
            progress = { pos, index -> progress += pos to index },
            save = { live = it },
        )
        assertNull(result)
        assertEquals(listOf(0 to 1, 1 to 2), progress)
        assertEquals(listOf("发现指印", "草稿1", "草稿2", ""), live.chapters.map { it.plan })
        assertTrue(listOf("海岛", "寻访旧船主", "找回失窃的钥匙", "船已靠岸", "发现指印", "保留悬念").all { it in prompts.first() })
        assertTrue("草稿1" in prompts.last())
        assertTrue(prompts.none { "不发送的便签" in it || "私人对话" in it || "后文秘密" in it })
    }

    @Test
    fun previewRequiresExplicitApplyAndRejectsStaleContentWhilePreservingUnrelatedEdits() = runBlocking {
        val draft = requireNotNull(generateChapterPlans(
            book, listOf(0), false, "", { book },
            request = { assertTrue("发现指印" in it); " 新章纲 " },
            progress = { _, _ -> },
            save = { fail("预览不能写入") },
        ))
        assertEquals("发现指印", book.chapter.plan)
        assertEquals("新章纲", draft.text)
        assertNull(draft.applyTo(book.copy(id = "other")))
        assertNull(draft.applyTo(book.copy(story = Story(structure = "新大纲"))))
        assertNull(draft.applyTo(book.removeChapter("a")))
        for (changed in listOf(book.chapter.copy(plan = "手改"), book.chapter.copy(body = "改稿"), book.chapter.copy(title = "改名"))) {
            assertNull(draft.applyTo(book.copy(chapters = listOf(changed) + book.chapters.drop(1))))
        }
        val live = book.copy(current = 2, notes = "最新资料")
        assertEquals(live.editChapterPlan(book.id, 0, "a", "新章纲"), draft.applyTo(live))
    }

    @Test
    fun changedBookOrManualInputDuringRequestCannotBeOverwritten() {
        for (changed in listOf(book.copy(id = uid()), book.removeChapter("b"), book.editChapterPlan(book.id, 1, "b", "作者已填")!!)) {
            var live = book
            var calls = 0
            assertThrows(CreationError::class.java) {
                runBlocking {
                    generateChapterPlans(book, listOf(1, 2), true, "", { live },
                        request = { calls++; live = changed; "过期结果" },
                        progress = { _, _ -> }, save = { fail("不应写入") })
                }
            }
            assertEquals(1, calls)
            assertEquals(changed, live)
        }
    }

    @Test
    fun failedBatchKeepsEarlierSuccessAndStopsBeforeNextBillableRequest() {
        var live = book
        var calls = 0
        assertThrows(CreationError::class.java) {
            runBlocking {
                generateChapterPlans(book, listOf(1, 2, 3), true, "", { live },
                    request = { if (++calls == 1) "成功" else "  " },
                    progress = { _, _ -> }, save = { live = it })
            }
        }
        assertEquals(2, calls)
        assertEquals(book.editChapterPlan(book.id, 1, "b", "成功"), live)
    }

    @Test
    fun cancellationEvenWithLateResponseDoesNotCommitOrRequestMore() = runBlocking {
        var calls = 0
        val job = launch {
            generateChapterPlans(book, listOf(1, 2), true, "", { book },
                request = { calls++; currentCoroutineContext().cancel(); "迟到的草稿" },
                progress = { _, _ -> }, save = { fail("已取消") })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, calls)
    }
}
