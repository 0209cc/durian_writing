package com.liulian.writing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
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
class ChapterSwipeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val first = Chapter(title = "第一章　雾中的渡口与迟来的信", body = "江水退了。", modified = 1797804000000L)
    private val second = Chapter(title = "第二章　桥下的灯", body = "天色渐晚，渡船靠了岸。")

    private fun catalog(): Notebook = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        runOnIdle { vm.save(vm.library.select(vm.book.copy(title = "渡口来信", chapters = listOf(first, second)))) }
        vm
    }

    @Test fun catalogMovesEveryElementWithoutReflowAndKeepsRecycleFixed() = with(compose) {
        val vm = catalog()
        val row = onNodeWithText(first.title)
        val button = onNodeWithText("回收")
        val parts = listOf(
            row,
            onNodeWithText(first.title, useUnmergedTree = true),
            onNodeWithText("5 字", useUnmergedTree = true),
            onNodeWithText("2026.", substring = true, useUnmergedTree = true),
            onNodeWithText("最新编辑", useUnmergedTree = true),
            onNodeWithContentDescription("${first.title}的操作"),
        )
        // 按原始坐标比较，标题和字数即使部分或全部滑出可见范围也必须等距移动。
        val before = parts.map { it.getUnclippedBoundsInRoot() }
        fun assertShift(dx: Float) {
            parts.forEachIndexed { i, node ->
                val after = node.getUnclippedBoundsInRoot()
                assertEquals(dx, (before[i].left - after.left).value, .5f)
                assertEquals(dx, (before[i].right - after.right).value, .5f)
                assertEquals(before[i].top, after.top)
                assertEquals(before[i].bottom, after.bottom)
            }
        }
        captureScreen("swipe-catalog-before")
        row.performTouchInput {
            down(center)
            moveBy(Offset(-64.dp.toPx(), 0f))
        }
        val distance = (before.first().left - row.getUnclippedBoundsInRoot().left).value
        assertTrue(distance in 36f..64f)
        assertShift(distance)
        val underlay = button.assertIsNotEnabled().getUnclippedBoundsInRoot()
        captureScreen("swipe-catalog-drag")
        row.performTouchInput { up() }
        assertShift(88f)
        assertEquals(underlay, button.assertIsEnabled().getUnclippedBoundsInRoot())
        runOnIdle { assertTrue(vm.book.removed.isEmpty()) }
        captureScreen("swipe-catalog-open")

        button.performTouchInput { swipeRight() }
        button.assertDoesNotExist()
        assertShift(0f)
        row.performTouchInput { swipeLeft() }
        row.performTouchInput { click() }
        button.assertDoesNotExist()
        assertShift(0f)
        runOnIdle { assertTrue(vm.book.removed.isEmpty()) }
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun drawerCancelsDragAndRecyclesOnlyTheTappedChapter() = with(compose) {
        val vm = catalog()
        onNodeWithContentDescription("章节目录").performClick()
        val row = onNodeWithText(first.title)
        val menu = onNodeWithContentDescription("${first.title}的操作")
        val button = onNodeWithText("回收")
        val before = listOf(row, menu).map { it.getUnclippedBoundsInRoot() }
        row.performTouchInput {
            down(center)
            moveBy(Offset(-72.dp.toPx(), 0f))
            cancel()
        }
        button.assertDoesNotExist()
        row.performTouchInput { swipeLeft() }
        listOf(row, menu).forEachIndexed { i, node ->
            val after = node.getUnclippedBoundsInRoot()
            assertEquals(88.dp, before[i].left - after.left)
            assertEquals(88.dp, before[i].right - after.right)
        }
        captureScreen("swipe-drawer-open")
        onNodeWithText(second.title).performTouchInput { swipeLeft() }
        assertEquals(before.first(), row.getUnclippedBoundsInRoot())
        runOnIdle { assertTrue(vm.book.removed.isEmpty()) }
        button.assertIsDisplayed().performTouchInput { click() }
        runOnIdle {
            assertEquals(first.id, vm.book.chapters.single().id)
            assertEquals(second.id, vm.book.removed.single().chapter.id)
        }
    }
}
