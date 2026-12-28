package com.liulian.writing

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
