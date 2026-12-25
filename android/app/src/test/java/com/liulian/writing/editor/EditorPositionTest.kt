package com.liulian.writing

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorPositionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    // Robolectric 没有放大镜所需的 Surface，只替换放大镜绘制，不替换菜单或剪贴板。
    @org.robolectric.annotation.Implements(android.widget.Magnifier::class)
    class TestMagnifier {
        @org.robolectric.annotation.Implementation fun show(x: Float, y: Float) = Unit
        @org.robolectric.annotation.Implementation fun show(x: Float, y: Float, cx: Float, cy: Float) = Unit
    }

    @Test
    @Config(shadows = [TestMagnifier::class])
    fun touchSelectionAndPasteUseAndroidClipboard() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        runOnIdle {
            activity.getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(ClipData.newPlainText("文本", "："))
        }
        val body = onNodeWithContentDescription("章节正文")
        body.performTouchInput { doubleClick(Offset(100f, 25f)) }
        body.performTextInput("天边起了一阵风")
        body.performTouchInput { longClick(Offset(110f, 25f)) }
        body.assertIsFocused()
        body.performTextInputSelection(TextRange(7))
        body.performSemanticsAction(SemanticsActions.PasteText)
        runOnIdle { assertEquals("天边起了一阵风：", vm.book.chapter.body) }
    }

    @Test
    fun headingScrollsAndReopeningResumesInTheMiddleWithoutFocus() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        val before = "风吹过了渡口。\n".repeat(55)
        val after = "一只白鹭掠过江面。\n".repeat(42)
        runOnIdle { vm.edit(vm.book.copy(chapters = listOf(vm.book.chapter.copy(body = before + after)))) }
        onNodeWithText("第一章").performClick()
        val body = onNodeWithContentDescription("章节正文")
        val title = onNodeWithContentDescription("章节标题")
        title.assertIsDisplayed()
        body.performTouchInput { swipeUp() }
        title.assertIsNotDisplayed()
        body.performTextInputSelection(TextRange(before.length))
        body.performTextInput("渡船")
        runOnIdle { assertEquals(before + "渡船" + after, vm.book.chapter.body) }
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("新建章节").performClick()
        title.assertIsDisplayed()
        body.performTextInput("另一章")
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("第一章").performClick()
        body.assertIsNotFocused()
        title.assertIsNotDisplayed()
        captureScreen("editor-resume")
        body.performTextInput("来了。")
        runOnIdle { assertEquals(before + "渡船来了。" + after, vm.book.chapter.body) }
    }

    @Test
    fun stalePositionsStayWithinTextAndOutsideSurrogatePairs() {
        assertEquals(TextRange(1), "江𠮷".caretAt(2))
        assertEquals(TextRange(1), "江".caretAt(99))
        assertEquals(TextRange.Zero, "".caretAt(-1))
    }
}
