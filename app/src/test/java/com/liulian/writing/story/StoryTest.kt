package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StoryTest {
    private val chapters =
        listOf(
            Chapter("a", "初遇", plan = "同行"),
            Chapter("b", "雾港", body = "归港。", plan = "上岸"),
            Chapter("c", "灯塔", plan = "终局反转"),
            Chapter("d", "黎明"),
        )
    private val story =
        Story(
            setting = "航海冒险",
            structure = "结局藏在钟楼",
            cast =
                listOf(
                    CastChange("林岚", "c", "身世揭晓"),
                    CastChange("沈钰", "c", "决裂", "林岚"),
                    CastChange("林岚", "a", "在船上"),
                    CastChange("林岚", "a", "初识", "沈钰"),
                    CastChange("林岚", "b", "在岸边"),
                ),
            threads = listOf(ThreadNote("怀表", "a", "b", "d"), ThreadNote("钥匙", "c", "d")),
            knowledge = listOf(Knowledge("潮汐表", "涨潮"), Knowledge("账本", "船费", "b"), Knowledge("密信", "叛徒", "c")),
        )
    private val book = Book(chapters = chapters, current = 1, story = story)

    @Test
    fun snapshotIsPerChapterAndRelationshipIsUndirected() {
        val context = book.storyContext()
        listOf("航海冒险", "上岸", "在岸边", "初识", "本章到期", "怀表").forEach { assertTrue(it, it in context) }
        listOf("终局反转", "在船上", "身世揭晓", "决裂", "钥匙", "钟楼", "已回收", "涨潮", "船费").forEach { assertFalse(it, it in context) }
        assertEquals(2, story.castCount())
        val later = book.copy(current = 2).storyContext()
        assertTrue("决裂" in later && "身世揭晓" in later)
        assertFalse("初识" in later || "在岸边" in later)
        assertEquals(listOf("潮汐表", "账本"), book.visibleKnowledge().map { it.title })
    }

    @Test
    fun overdueUntilConfirmedEvenWhenRevisitingEarlierChapters() {
        assertEquals(listOf(0, 1, 1, 1), chapters.indices.map { book.copy(current = it).dueCount() })
        assertTrue("已逾期 1 章" in book.copy(current = 2).storyContext())
        assertTrue("已回收" in book.copy(current = 3).storyContext())
        val undone = book.copy(current = 3).removeChapter("d")
        assertEquals(1, undone.dueCount())
        assertFalse("已回收" in undone.storyContext())
        assertTrue("已回收" in undone.restoreChapter("d").storyContext())
    }

    @Test
    fun deletedChaptersStayHiddenAndRemappedOnFreshImport() {
        val archived = book.removeChapter("b")
        assertEquals(0, archived.dueCount())
        assertFalse("账本" in archived.visibleKnowledge().map { it.title })
        assertFalse(StoryView(archived).history.any { it.chapterId == "b" })
        assertEquals(archived, parseBook(archived.json()))
        val copy = parseBook(archived.json(), fresh = true)
        val restoredId = copy.removed.single().chapter.id
        assertNotEquals("b", restoredId)
        val restored = copy.restoreChapter(restoredId)
        assertEquals(book.storyContext(), restored.storyContext())
        assertEquals(restoredId, restored.story.threads.first().dueId)
        assertEquals(restored.chapters.last().id, restored.story.threads.first().resolvedId)
        assertEquals(restoredId, restored.visibleKnowledge().last().chapterId)
        assertEquals(restored.chapters.first().id, restored.story.threads.first().chapterId)
    }

    @Test
    fun missingAndPurgedReferencesNeverBecomeGlobal() {
        assertEquals(Story(), parseStory(null, emptyMap()))
        assertEquals(Story(), parseStory(JSONObject(), emptyMap()))
        val parsed = parseStory(story.json(), mapOf("a" to "a"))
        assertEquals(listOf("潮汐表"), parsed.knowledge.map { it.title })
        assertEquals(2, parsed.cast.size)
        assertNull(parsed.threads.single().dueId)
        assertNull(parsed.threads.single().resolvedId)
        assertEquals(0, book.removeChapter("a").removeChapter("b").removeChapter("c").castCount())
    }

    @Test
    fun applyingDraftTouchesOnlyTheRequestedTarget() {
        val updated = book.applyPlan("新设定", "保存设定").applyPlan("新架构", "保存架构").applyPlan("新蓝图", "保存蓝图")
        assertEquals(story.copy(setting = "新设定", structure = "新架构"), updated.story)
        assertEquals(chapters[1].copy(plan = "新蓝图"), updated.chapter)
        assertEquals(chapters[0], updated.chapters[0])
        assertEquals(chapters[2], updated.chapters[2])
        assertTrue(updated.story.hasSetting() && updated.story.hasStructure())
        assertFalse(Story().hasSetting() || Story().hasStructure())
    }

    @Test
    fun longPlanningDoesNotGrowWithTheEntireBook() {
        val big = "𠀀".repeat(10000)
        val longBook =
            book.copy(story = story.copy(setting = "序$big", cast = (1..60).map { CastChange("人$it", "a", big) }))
        val context = longBook.applyPlan("上岸$big", "保存蓝图").storyContext()
        assertTrue(context.length < 5700)
        assertTrue("上岸" in context && "怀表" in context)
        assertEquals(context, context.toByteArray().toString(Charsets.UTF_8))
    }
}
