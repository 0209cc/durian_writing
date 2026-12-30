package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WholeBookPlanningScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun catalogRecordsDoNotDependOnSelectedChapter() = with(compose) {
        val vm = home()
        runOnIdle {
            vm.edit(vm.book.copy(story = vm.book.story.copy(threads = listOf(ThreadNote("灯罩")))))
        }
        onNodeWithText("1 章 · 0 字").performClick()
        for (tab in listOf("大纲", "情节", "角色", "伏笔")) {
            onNodeWithText(tab).performScrollTo().performClick()
            onNodeWithContentDescription("选择写作章节").assertDoesNotExist()
            onNodeWithContentDescription("章节目录").assertDoesNotExist()
            if (tab != "伏笔") onAllNodesWithText("全书共用").onFirst().assertIsDisplayed()
            if (tab == "大纲" || tab == "情节") onNodeWithText("全书$tab").assertIsDisplayed()
            if (tab == "情节") onNode(hasSetTextAction()).performTextInput("船底藏信")
            if (tab == "角色") {
                onNodeWithText("记录变化").performClick()
                onNode(hasAnyAncestor(isDialog()) and hasText("全书共用")).assertIsDisplayed()
                onNode(hasSetTextAction() and hasText("人物姓名")).performTextInput("阿青")
                onNode(hasSetTextAction() and hasText("人物状态")).performTextInput("船夫")
                onNodeWithText("保存").performScrollTo().performClick()
            }
        }
        onNodeWithText("埋下伏笔").assertDoesNotExist()
        onNodeWithText("新建伏笔卡").assertDoesNotExist()
        onNodeWithText("灯罩").performClick()
        val target = onNode(hasSetTextAction() and hasText("目标章节（选填）"))
        target.performTextInput("0")
        onNodeWithText("保存").assertIsNotEnabled()
        target.performTextReplacement("30")
        captureScreen("future-chapter")
        onNodeWithText("保存").performScrollTo().performClick()
        onNodeWithText("计划第 30 章回收").assertExists()
        runOnIdle {
            assertEquals("船底藏信", vm.book.story.plot)
            assertTrue(vm.book.chapters.single().plan.isEmpty())
            assertNull(vm.book.story.cast.single().chapterId)
            val note = vm.book.story.threads.single()
            assertEquals(30, note.dueChapter)
            assertNull(note.dueId)
            assertNull(note.chapterId)
            assertEquals(0L, note.createdAt)
        }
    }
}
