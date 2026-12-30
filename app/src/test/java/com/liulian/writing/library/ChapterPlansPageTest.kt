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
class ChapterPlansPageTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun editAnotherChapterAndCheckEmptyRangeWithoutModel() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        val book = runOnIdle {
            val novel = vm.book.copy(
                title = "潮落时分",
                chapters = listOf(
                    Chapter("a", "旧港来信", plan = "沈岚拆开信封，发现一张没有落款的船票。"),
                    Chapter("b", "最后一班渡船", body = "薄雾里，一艘渡船靠岸。"),
                    Chapter("c", "沉没的灯塔"),
                    Chapter("d", "山海之间"),
                ),
                story = Story(plot = "寻找失踪的兄长"),
            )
            vm.save(vm.library.copy(books = listOf(novel), theme = 1))
            assertTrue(vm.route.key.isBlank())
            novel
        }
        onNodeWithText("章纲").performClick()
        onNodeWithContentDescription("第 2 章章纲").assertDoesNotExist()
        onNodeWithText("2　最后一班渡船").performClick()
        onNodeWithContentDescription("第 2 章章纲").performTextReplacement("船老大认出了船票，拒绝沈岚上船。")
        val edited = runOnIdle {
            val expected = book.editChapterPlan(book.id, 1, "b", "船老大认出了船票，拒绝沈岚上船。")
            assertEquals(expected, vm.book)
            vm.book
        }
        onNodeWithText("AI 填空").performClick()
        onNode(hasSetTextAction() and hasText("起始章") and hasText("1")).assertIsDisplayed()
        onNode(hasSetTextAction() and hasText("结束章") and hasText("4")).assertIsDisplayed()
        onNodeWithText("仅补全 2 个空白章纲，中断后保留已填内容。").assertIsDisplayed()
        onNodeWithText("请在模型管理中登录或配置文本模型").assertIsDisplayed()
        onNodeWithText("开始填空").assertDoesNotExist()
        captureScreen("chapter-plans-range", dialog = true)
        onNodeWithText("返回章纲").performClick()
        captureScreen("chapter-plans")
        runOnIdle { vm.save(vm.library.copy(theme = 2)) }
        captureScreen("chapter-plans-night")
        onNodeWithContentDescription("返回").performClick()
        onNodeWithContentDescription("作品选项").assertIsDisplayed()
        onNodeWithText("章纲").performClick()
        onNodeWithText("2　最后一班渡船").performClick()
        onNodeWithContentDescription("切换到思维导图").performClick()
        captureScreen("chapter-plans-map")
        onNodeWithContentDescription("切换到文字").performClick()
        onNodeWithContentDescription("第 2 章章纲").assertTextContains("船老大认出了船票，拒绝沈岚上船。")
        runOnIdle { assertEquals(edited, vm.book) }
    }
}
