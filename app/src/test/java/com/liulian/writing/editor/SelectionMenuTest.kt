package com.liulian.writing

import android.content.ClipboardManager
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class SelectionPositionTest {
    private fun position(rect: Rect?) =
        SelectionPosition(rect, IntRect(16, 48, 304, 440), gap = 8, handles = 32)
            .calculatePosition(IntRect.Zero, IntSize(320, 700), LayoutDirection.Ltr, IntSize(240, 100))

    @Test
    fun staysInVisibleWindowAndLeavesRoomForHandles() {
        assertEquals(IntOffset(16, 192), position(Rect(16f, 300f, 54f, 320f)))
        assertEquals(IntOffset(64, 112), position(Rect(264f, 60f, 304f, 80f)))
        assertEquals(IntOffset(40, 340), position(Rect(16f, 40f, 304f, 420f)))
        assertEquals(IntOffset(40, 48), position(null))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectionMenuTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val body get() = compose.onNodeWithContentDescription("章节正文")

    private fun open() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        body.performTextInput("雨后青山如黛")
        body.performTextInputSelection(TextRange(2, 4))
        vm
    }

    @Test
    fun editorShowsTheSameChapterPlanInBothModes() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        onNodeWithText("章纲").performClick()
        val plan = "旧港来信\n  木匣里的船票\n启程\n  失约"
        val original = runOnIdle { vm.book.chapter.planLayout }
        onNodeWithContentDescription("章纲内容").performTextReplacement(plan)
        onNodeWithContentDescription("切换到思维导图").performClick()
        onNodeWithContentDescription("思维导图画布").assertIsDisplayed()
        onNodeWithText("结构").performClick()
        onNodeWithText("思维导图").performClick()
        captureScreen("editor-plan-map")
        onNodeWithContentDescription("切换到文字").performClick()
        onNodeWithContentDescription("章纲内容").assertTextContains(plan)
        runOnIdle { assertEquals(original, vm.book.chapter.planLayout) }
    }

    @Test
    fun stylesCombineWithoutTakingFocusOrChangingText() = with(compose) {
        val vm = open()
        onNodeWithText("选中 2 字", substring = true).assertExists()
        onNodeWithContentDescription("粗体").assertDoesNotExist()
        onNodeWithText("标记").assertHeightIsAtLeast(48.dp).performClick()
        onNodeWithContentDescription("文字色：朱砂").performClick().assertIsSelected()
        onNodeWithText("高亮色").performClick()
        onNodeWithContentDescription("高亮色：松绿").performClick().assertIsSelected()
        val toggles = listOf("粗体", "斜体", "下划线", "删除线")
        toggles.forEach { onNodeWithContentDescription(it).assertIsOff().performClick().assertIsOn() }
        body.assertIsFocused().assertTextContains("雨后青山如黛")
        runOnIdle {
            assertEquals(
                listOf(TextMark(2, 4, ink = 1, highlight = 3, bold = true, italic = true, underline = true, strike = true)),
                vm.book.chapter.marks,
            )
        }
        onNodeWithContentDescription("高亮色：松绿").performClick().assertIsNotSelected()
        onNodeWithText("文字色").performClick()
        onNodeWithContentDescription("文字色：朱砂").assertIsSelected()
        onNodeWithText("清除").performClick()
        runOnIdle { assertEquals(emptyList<TextMark>(), vm.book.chapter.marks) }
        body.performTextInputSelection(TextRange(4))
        onNodeWithText("标记").assertDoesNotExist()
        body.assertTextContains("雨后青山如黛")
        Unit
    }

    @Test
    fun threadExcerptReturnsToOriginalChapterWithoutSelectingText() = with(compose) {
        val vm = open()
        onNodeWithText("新建伏笔").performClick()
        onNode(hasSetTextAction() and hasText("青山") and hasAnyAncestor(isDialog())).performTextReplacement("故乡的轮廓")
        onNode(hasSetTextAction() and hasText("备注（选填）")).performTextInput("次章写雨")
        onNodeWithText("保存").performScrollTo().performClick()
        onNodeWithContentDescription("章节目录").performClick()
        onNodeWithText("新建章节").performClick()
        onNodeWithText("第二章").assertIsDisplayed()
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("伏笔").performScrollTo().performClick()
        onNodeWithText("故乡的轮廓").assertIsDisplayed()
        onNodeWithText("次章写雨").assertIsDisplayed()
        captureScreen("thread-list")
        onNodeWithText("青山").performClick()
        body.assertTextContains("雨后青山如黛").assertIsNotFocused()
        body.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange, TextRange(2)))
        runOnIdle { assertEquals(null, vm.pendingThreadId) }
        captureScreen("thread-location")
        Unit
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h560dp-night-xhdpi")
    fun compactMenuEditsOnlySelectedTextAndSeedsClue() = with(compose) {
        val vm = open()
        for (label in listOf("剪切", "复制", "粘贴", "全选", "新建伏笔", "标记")) {
            onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
        }
        onNodeWithText("复制").performClick()
        runOnIdle {
            val clipboard = checkNotNull(activity.getSystemService(ClipboardManager::class.java))
            assertEquals("青山", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
        body.performTextInputSelection(TextRange(0, 2))
        onNodeWithText("粘贴").performClick()
        body.assertTextContains("青山青山如黛")
        body.performTextInputSelection(TextRange(2, 4))
        onNodeWithText("剪切").performClick()
        body.assertTextContains("青山如黛")
        body.performTextInputSelection(TextRange(0, 2))
        onNodeWithText("全选").performClick()
        onNodeWithText("选中 4 字", substring = true).assertExists()
        onNodeWithText("新建伏笔").performClick()
        onNodeWithText("标记").assertDoesNotExist()
        onNode(hasSetTextAction() and hasText("青山如黛") and hasAnyAncestor(isDialog())).performTextReplacement("山色")
        onNode(hasSetTextAction() and hasText("备注（选填）")).performTextInput("次章写雨")
        onNodeWithText("保存").performScrollTo().performClick()
        runOnIdle {
            val note = vm.book.story.threads.single()
            assertEquals("山色", note.text)
            assertEquals("青山如黛", note.source)
            assertEquals("次章写雨", note.remark)
            assertEquals(0, note.start)
            assertEquals(4, note.end)
            assertEquals(true, note.createdAt > 0L)
        }
        Unit
    }
}
