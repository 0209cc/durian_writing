package com.liulian.writing

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MemoPaperScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun looseMemoKeepsOldColorsThroughUndoRedoPreviewAndReopening() = with(compose) {
        val vm = home()
        val initial = LooseMemo(title = "渡口的伏笔", text = "雨停之前，", ink = 1)
        runOnIdle { vm.edit(vm.book.copy(memos = listOf(initial))) }
        onNode(hasText("素材库") and hasClickAction()).performClick()
        onNodeWithText(initial.title).performClick()
        fun pen(name: String) {
            onNodeWithContentDescription("字体颜色").performClick()
            onNodeWithText(name).performClick()
        }
        val field = onNodeWithContentDescription("便签内容")
        pen("朱砂")
        runOnIdle { assertEquals(listOf(MemoInk(0, 5, 1)), vm.book.memos.single().inks) }
        field.performTextInput("船靠岸。")
        pen("松绿")
        field.performTextInput("\n谁在等最后一班船？")
        val mixed = runOnIdle { vm.book.memos.single() }
        assertEquals(listOf(MemoInk(0, 5, 1), MemoInk(5, 9, 0), MemoInk(9, mixed.text.length, 2)), mixed.inks)
        onNodeWithContentDescription("撤销便签内容").performClick()
        runOnIdle { assertEquals(mixed.inks.take(2), vm.book.memos.single().inks) }
        onNodeWithContentDescription("重做便签内容").performClick()
        runOnIdle { assertEquals(mixed, vm.book.memos.single()) }
        onNodeWithContentDescription("字体颜色").performClick()
        captureScreen("memo-mixed-edit")
        onNodeWithText("预览").performClick()
        onNodeWithText("雨停之前，船靠岸。").assertIsDisplayed()
        captureScreen("memo-mixed-preview")
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText(initial.title).performClick()
        field.assertTextContains(mixed.text)
        runOnIdle { assertEquals(mixed, vm.book.memos.single()) }
    }

    @Test
    fun memoKeepsTheMaterialsPaperAcrossHeaderAndBody() = with(compose) {
        val vm = home()

        // 取左侧无文字的窄条，覆盖状态栏、工具栏、页眉山景和正文，避开底部导航。
        fun paperMargin(): Bitmap {
            val screen = onRoot().captureToImage().asAndroidBitmap()
            return Bitmap.createBitmap(screen, 0, 0, screen.width / 100, screen.height * 4 / 5)
        }

        onNode(hasText("素材库") and hasClickAction()).performClick()
        for (theme in listOf(InkTheme.Ink, InkTheme.Paper)) {
            runOnIdle { vm.save(vm.library.copy(theme = theme.id)) }
            mainClock.advanceTimeBy(500)
            val paper = paperMargin()
            onNodeWithText("灵感便签").performClick()
            onNodeWithContentDescription("便签内容").assertIsDisplayed()
            onNodeWithContentDescription("字体颜色").assertIsDisplayed()
            assertTrue("$theme 编辑页遮住了纸面", paper.sameAs(paperMargin()))
            captureScreen("memo-paper-${theme.name}")
            onNodeWithText("预览").performClick()
            onNodeWithText("编辑").assertIsDisplayed()
            assertTrue("$theme 预览页遮住了纸面", paper.sameAs(paperMargin()))
            onNodeWithContentDescription("返回").performClick()
        }
    }
}
