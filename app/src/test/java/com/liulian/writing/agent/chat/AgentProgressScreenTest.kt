package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = WritingApplication::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
class AgentProgressScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun showDetailsAndKeepTheSameNotebookAfterBackgroundRecreation(): Unit = with(compose) {
        waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
        for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
            onNodeWithText(tip).performClick()
        val vm = runOnIdle { (activity.application as WritingApplication).notebook }
        val draft = Book()
        val messages = listOf(Message(true, "续写", chapterId = draft.chapter.id),
            Message(false, "【小说正文】\n第一章 渡口\n船来了。", incomplete = true, chapterId = draft.chapter.id,
                details = listOf(AgentDetail(0, "思考", "核对线索\n检查时间"), AgentDetail(0, "修改",
                    "已写入 · 局部替换 · 第一章 渡口\n正文\n- 雨落在江面。\n- \n- 船没有回来。\n+ 雪落在江面。\n+ \n+ 远处的渡船亮起一盏灯，慢慢向岸边靠拢。", true)),
                interruption = "连接中断"))
        runOnIdle { vm.save(Library(books = listOf(draft.withChat(Chat(messages = messages))))) }
        onNodeWithText("智能体").performClick()
        for (theme in listOf(InkTheme.Ink, InkTheme.Paper)) {
            runOnIdle { vm.save(vm.library.copy(theme = theme.id)) }
            mainClock.advanceTimeBy(500)
            onNodeWithText("继续").assertIsDisplayed().assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val stroke = onNodeWithText("继续", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(stroke.right - stroke.left < 64.dp && stroke.bottom - stroke.top < 48.dp)
            captureScreen("chat-continue-${theme.name}")
        }
        for (label in listOf("思考", "修改")) {
            val row = onNode(hasText(label) and hasClickAction())
            row.assert(hasStateDescription("已收起")).performClick()
            row.assert(hasStateDescription("已展开"))
            onNodeWithText(if (label == "思考") "检查时间" else "雪落在江面。\n远处", substring = true).assertExists()
            if (label == "修改") {
                for (theme in listOf(InkTheme.Bamboo, InkTheme.Ink)) {
                    runOnIdle { vm.save(vm.library.copy(theme = theme.id)) }
                    mainClock.advanceTimeBy(500)
                    onNodeWithText("雨落在江面。\n船没有回来。").assertIsDisplayed()
                    captureScreen("chat-changes-${theme.name}")
                }
            }
            row.performClick()
        }
        activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        activityRule.scenario.recreate()
        runOnIdle {
            assertSame(vm, (activity.application as WritingApplication).notebook)
            assertEquals(messages.last(), vm.book.interruptedReply())
        }
        onNodeWithText("继续").assertIsDisplayed()
    }
}
