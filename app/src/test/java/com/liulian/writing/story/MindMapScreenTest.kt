package com.liulian.writing

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MindMapScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun layoutPreviewFullscreenAndBranchEdits() = with(compose) {
        home()
        val original = "雾中渡口\n  藏信\n  失约\n夜航\n  钟声\n重逢"
        var text by mutableStateOf(original)
        var layout by mutableIntStateOf(0)
        runOnIdle {
            activity.setContent {
                PaperInk(InkTheme.Paper) {
                    MindMapPanel("江上来信", text, layout, { layout = it }, { text = it }, Modifier.height(200.dp))
                }
            }
        }
        onNodeWithText("结构").performClick()
        onNodeWithText("向右逻辑图").assertIsSelected()
        captureScreen("mind-structures", dialog = true)
        onNodeWithText("思维导图").performClick()
        runOnIdle { assertEquals(4, layout); assertEquals(original, text) }
        onNodeWithContentDescription("全屏导图").performClick()
        val canvas = onNodeWithContentDescription("思维导图画布")
        canvas.performTouchInput { swipeLeft() }
        onNodeWithContentDescription("缩小导图").performClick()
        onNodeWithContentDescription("适配全图").performClick()
        captureScreen("mind-full", dialog = true)
        onNodeWithContentDescription("节点列表").performClick()
        onNodeWithText("藏信").performClick()
        onNodeWithText("添加子节点").performClick()
        onNode(hasSetTextAction()).performTextReplacement("夹层有字")
        onNodeWithText("保存节点").performClick()
        runOnIdle { assertEquals(original.replace("藏信", "藏信\n    夹层有字"), text) }
        onNodeWithContentDescription("退出全屏导图").performClick()
        onNodeWithContentDescription("节点列表").performClick()
        onNodeWithText("夹层有字").performClick()
        onNodeWithText("删除").performClick()
        onNodeWithText("确认删除").performClick()
        runOnIdle { assertEquals(original, text) }
    }

    @Test
    fun addAndEditInPlaceWithoutChangingOtherBranches() = with(compose) {
        home()
        var text by mutableStateOf("")
        var title by mutableStateOf("序")
        runOnIdle {
            activity.setContent {
                PaperInk(InkTheme.Paper) {
                    MindMapPanel(title, text, 0, {}, { text = it }, Modifier.height(320.dp), onTitle = { title = it })
                }
            }
        }
        val canvas = onNodeWithContentDescription("思维导图画布")
        val plus = onNodeWithContentDescription("添加子节点")
        fun editor() = onNodeWithContentDescription("导图节点内容")
        canvas.performTouchInput { click(center) }
        editor().assertIsFocused().performTextReplacement("序曲")
        runOnIdle { assertEquals("序曲", title) }
        plus.performTouchInput { click() }
        editor().assertIsFocused().performTextInput("夜航")
        val width = editor().fetchSemanticsNode().boundsInRoot.width
        editor().performTextInput("遇见故人")
        check(editor().fetchSemanticsNode().boundsInRoot.width > width)
        captureScreen("mind-inline")
        val point = editor().fetchSemanticsNode().boundsInRoot.center - canvas.fetchSemanticsNode().boundsInRoot.topLeft
        editor().performImeAction()
        editor().assertDoesNotExist()
        canvas.performTouchInput { click(point) }
        editor().assertIsFocused().performTextReplacement("夜航")
        plus.performClick()
        editor().performTextInput("钟声")
        plus.performClick()
        editor().performTextInput("渡船靠岸")
        runOnIdle { assertEquals("夜航\n  钟声\n    渡船靠岸", text) }
        plus.performClick()
        canvas.performTouchInput { click(topLeft) }
        runOnIdle {
            val tree = MindOutline(text)
            assertEquals("", tree.nodes[4].label)
            assertEquals("夜航\n  钟声\n    渡船靠岸", tree.remove(4))
        }
        onNodeWithContentDescription("添加一级节点").performClick()
        plus.performClick()
        editor().performTextInput("离岸")
        runOnIdle {
            val tree = MindOutline(text)
            assertEquals(listOf("", "夜航", "钟声", "渡船靠岸", "", "", "离岸"), tree.nodes.map { it.label })
            assertEquals(listOf(-1, 0, 1, 2, 3, 0, 5), tree.nodes.map { it.parent })
        }
    }

    @Test
    fun blankBoxesRemainEditableAfterDoneFullscreenAndListActions() = with(compose) {
        home()
        var text by mutableStateOf("")
        runOnIdle {
            activity.setContent {
                PaperInk(InkTheme.Paper) {
                    MindMapPanel("夜航", text, 3, {}, { text = it }, Modifier.height(320.dp))
                }
            }
        }
        val plus = onNodeWithContentDescription("添加子节点")
        val editor = onNodeWithContentDescription("导图节点内容")
        plus.performTouchInput { click() }
        editor.assertIsFocused()
        val field = editor.fetchSemanticsNode().boundsInRoot
        val button = plus.fetchSemanticsNode().boundsInRoot
        assertEquals(field.center.x, button.center.x, 1f)
        check(button.center.y < field.top)
        plus.performTouchInput { click() }
        editor.performTextInput("暂存")
        editor.performTextClearance()
        editor.performImeAction()
        runOnIdle {
            val nodes = MindOutline(text).nodes
            assertEquals(listOf(-1, 0, 1), nodes.map { it.parent })
            check(nodes.all { it.label.isEmpty() })
        }
        onNodeWithContentDescription("全屏导图").performClick()
        onNodeWithContentDescription("节点列表").performClick()
        onAllNodesWithText("空白节点").assertCountEquals(2)[1].performClick()
        onNodeWithText("添加同级节点").performClick()
        onNodeWithText("保存节点").assertIsEnabled().performClick()
        runOnIdle { assertEquals(listOf(-1, 0, 1, 1), MindOutline(text).nodes.map { it.parent }) }
        onNodeWithContentDescription("节点列表").performClick()
        onAllNodesWithText("空白节点")[0].performClick()
        onNode(hasSetTextAction()).performTextInput("渡船")
        onNodeWithText("保存节点").performClick()
        runOnIdle { assertEquals(listOf("", "渡船", "", ""), MindOutline(text).nodes.map { it.label }) }
    }

    @Test
    fun emptyRootIsTappableAndReadOnlyDisablesChanges() = with(compose) {
        home()
        var text by mutableStateOf("")
        var locked by mutableStateOf(false)
        runOnIdle {
            activity.setContent {
                PaperInk(InkTheme.Ink) {
                    MindMapPanel("第二章 夜航", text, 0, {}, { text = it }, Modifier.height(96.dp), readOnly = locked)
                }
            }
        }
        onNodeWithContentDescription("思维导图画布").performTouchInput { click(center) }
        onNode(hasSetTextAction()).performTextReplacement("北岸")
        runOnIdle { assertEquals("北岸", text); locked = true }
        onNodeWithContentDescription("添加子节点").assertDoesNotExist()
        onNodeWithContentDescription("添加一级节点").assertDoesNotExist()
        captureScreen("mind-compact-night")
        onNodeWithContentDescription("节点列表").performClick()
        onNodeWithText("北岸").performClick()
        onNodeWithText("节点内容").assertIsDisplayed()
        onNode(hasSetTextAction()).assertDoesNotExist()
    }
}
