package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.liulian.writing.DeskKey.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
class DeskStripTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun openEditor(layout: DeskLayout) =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
            DeskStore(activity).write(layout)
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
        }

    @Test
    fun removingAMarkClosesTheGapInPreviewAndEditor() =
        with(compose) {
            openEditor(DeskLayout(emptyList(), listOf(Format, Quotes, Pause, Colon), false))
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("工作区配置").performClick()
            val pause = onNodeWithContentDescription("键盘工具栏：顿号")
            val slot = pause.fetchSemanticsNode().boundsInRoot.left
            pause.performClick()
            onNodeWithContentDescription("移除按钮").performClick()
            assertEquals(slot, onNodeWithContentDescription("键盘工具栏：冒号").fetchSemanticsNode().boundsInRoot.left, 1f)
            onNodeWithText("保存").performClick()
            assertEquals(listOf(Format, Quotes, Colon), DeskStore(activity).read().keyboard)
            val format = onNodeWithText("排版").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val quotes = onNodeWithContentDescription("双引号").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val colon = onNodeWithContentDescription("冒号").assertIsDisplayed()
            val bounds = quotes.fetchSemanticsNode().boundsInRoot
            assertEquals(format.right, bounds.left, 1f)
            assertEquals(bounds.right, colon.fetchSemanticsNode().boundsInRoot.left, 1f)
            colon.performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("：")
            Unit
        }

    @Test
    fun topToolsStayGroupedAndLeaveSpaceForBack() =
        with(compose) {
            openEditor(DeskLayout.default)
            fun pos(label: String) = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.center
            val gap = pos("复制").x - pos("章节目录").x
            check(pos("章节目录").x - pos("返回").x > gap * 1.5f)
            assertEquals(80f, gap, 1f)
            assertEquals(72f, pos("返回").y, 1f)
        }

    @Test
    fun topNavigationRemainsFixedWhenCustomToolsOverflow() =
        with(compose) {
            openEditor(DeskLayout.default.copy(top = DeskKey.entries.take(16)))
            val back = onNodeWithContentDescription("返回")
            val more = onNodeWithContentDescription("更多操作")
            val before = listOf(back, more).map { it.fetchSemanticsNode().boundsInRoot }
            onNodeWithContentDescription(DeskKey.entries[15].label)
                .assertIsNotDisplayed()
                .performScrollTo()
                .assertIsDisplayed()
            assertEquals(before, listOf(back, more).map { it.fetchSemanticsNode().boundsInRoot })
            back.performClick()
            onNodeWithText("新建章节").assertIsDisplayed()
            Unit
        }

    @Test
    fun overflowScrollsWithoutMovingEitherEnd() =
        with(compose) {
            openEditor(DeskLayout.default.copy(phrases = false))
            val start = onNodeWithText("排版")
            val end = onNodeWithContentDescription("AI 写作")
            val left = start.fetchSemanticsNode().boundsInRoot.left
            val right = end.fetchSemanticsNode().boundsInRoot.right
            val lastMark = onNodeWithContentDescription("单引号")
            lastMark.assertIsNotDisplayed().performScrollTo().assertIsDisplayed()
            assertEquals(left, start.fetchSemanticsNode().boundsInRoot.left, 1f)
            assertEquals(right, end.fetchSemanticsNode().boundsInRoot.right, 1f)
            onNodeWithContentDescription("双引号").performScrollTo().assertIsDisplayed()
            Unit
        }
}
