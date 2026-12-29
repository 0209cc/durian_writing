package com.liulian.writing

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentToolsPanelTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun tool(label: String) = compose.onNode(hasAnyAncestor(isDialog()) and hasText(label))

    @Test
    fun showLastInputNotCumulativeUsageAndApplyBookPermission() = with(compose) {
        val vm = home()
        val chat = runOnIdle {
            val limit = vm.route.contextLimit
            Chat(
                messages = listOf(Message(true, "核对江岸方位。"), Message(false, "渡口在北岸，山寺在东边。")),
                draft = "继续核对第二章",
                usage = TurnUsage(input = limit * 3L, reports = 4, calls = 4, last = limit / 4),
            ).also { vm.edit(vm.book.withChat(it)) }
        }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("更多创作工具").performClick()
        val shortcuts = listOf("添加附件", "关联章节", "素材库", "子代理审稿").map {
            tool(it).assertIsDisplayed().assertHasClickAction().assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        }
        check(shortcuts.zipWithNext().all { (a, b) -> a.top == b.top && a.right <= b.left })
        for (label in listOf("提示词", "Skill 与 MCP", "导入作品", "导出当前作品", "本轮上下文", "本书权限"))
            tool(label).assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
        for (label in listOf("计划模式", "手机操控", "确认方式")) tool(label).assertDoesNotExist()
        tool("上次输入 / 当前窗口").assertIsDisplayed()
        tool("25%").assertIsDisplayed()
        onNode(
            hasAnyAncestor(isDialog()) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
            useUnmergedTree = true,
        ).assertRangeInfoEquals(ProgressBarRangeInfo(.25f, 0f..1f))
        tool("逐次确认").assertIsDisplayed()
        captureScreen("agent-plus", true)
        tool("本书权限").performClick()
        onNodeWithText("工作区设置").assertIsDisplayed()
        onNodeWithText("只读").performScrollTo().performClick()
        onNodeWithText("应用到本书").performScrollTo().performClick()
        runOnIdle {
            check(vm.workspace.options(vm.book.id).access == DraftAccess.Read)
            check(vm.workspace.options("其他作品").access == DraftAccess.Ask)
            check(vm.book.chat == chat)
        }
        onNodeWithContentDescription("更多创作工具").performClick()
        tool("只读").assertIsDisplayed()
        tool("本轮上下文").performClick()
        onNodeWithText("压缩对话历史").assertIsDisplayed()
        Unit
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun noRecentUsageFallsBackToAnExplicitEstimate() = with(compose) {
        val vm = home()
        runOnIdle {
            val usage = TurnUsage(calls = 2, reports = 1, input = 32768, last = 0)
            vm.edit(vm.book.withChat(Chat(draft = "雾里传来一声钟响。", usage = usage)))
        }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("更多创作工具").performClick()
        tool("下次输入估算").assertIsDisplayed()
        waitUntil(10000) { onAllNodesWithText("估算中…").fetchSemanticsNodes().isEmpty() }
        tool("上次输入 / 当前窗口").assertDoesNotExist()
        captureScreen("agent-plus-night", true)
        tool("本轮上下文").performScrollTo().performClick()
        val cells = listOf("累计输入", "累计输出", "缓存命中率", "tokens/s").map {
            tool(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        check(cells.zipWithNext().all { (left, right) -> left.top == right.top && left.right == right.left })
        tool("tokens/s").assert(hasText("—"))
        captureScreen("context-usage-night", true)
    }

    @Test
    fun studioRemainsIsolatedUntilNewChat() = with(compose) {
        val vm = home()
        runOnIdle { vm.edit(vm.book.withChat(Chat(draft = "想五个书名", studio = "titles"))) }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("更多创作工具").performClick()
        tool("本轮上下文").assertHasClickAction()
        tool("本书权限").assertDoesNotExist()
        tool("添加附件").assertDoesNotExist()
        tool("新建普通对话").performClick()
        runOnIdle { check(!vm.book.chat.isStudioChat) }
    }
}
