package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Build24ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun bookOptionsAndContext() =
        with(compose) {
            val vm = home()
            val title = runOnIdle { vm.book.title }
            onNodeWithContentDescription("${title}的更多操作").performClick()
            onNodeWithText("正文字数").assertIsDisplayed()
            onNodeWithText("修改书籍信息").assertIsDisplayed()
            captureScreen("book-actions", true)
            onNodeWithContentDescription("关闭面板").performClick()
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("上下文用量").performClick()
            onNodeWithText("写作目标：", substring = true).assertDoesNotExist()
            onNodeWithText("编辑本章与资料").assertDoesNotExist()
            onNodeWithText("本机引擎").assertDoesNotExist()
            onNodeWithText("压缩对话历史").assertIsDisplayed()
            Unit
        }

    @Test
    fun launchReviewPanelDoesNotSubmitDraft() =
        with(compose) {
            val vm = home()
            runOnIdle {
                vm.edit(vm.book.copy(chapters = listOf(Chapter(title = "第三章 · 雨夜来信", body = "她折起信，桌边的烛火晃了一下。"))))
                vm.draft("留到下一轮的草稿")
                @Suppress("UNCHECKED_CAST")
                val state =
                    Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm)
                        as androidx.compose.runtime.MutableState<ModelBook>
                state.value =
                    ModelBook(
                        listOf(Provider("local", "山海", "https://example.org", listOf(ModelOption("story-pro")), "mock"))
                    )
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("更多创作工具").performClick()
            onNodeWithText("子代理审稿").performClick()
            onNodeWithText("人物编辑").assertIsOn()
            onNodeWithText("文字编辑").performClick().assertIsOn()
            onNodeWithText("至少 4 次请求", substring = true).assertExists()
            onNodeWithText("开始审稿").assertIsEnabled()
            captureScreen("subagents", true)
            for (role in Reviewer.entries) onNodeWithText(role.title).performClick()
            onNodeWithText("开始审稿").assertIsNotEnabled()
            onNodeWithContentDescription("关闭面板").performClick()
            runOnIdle { check(!vm.busy && vm.book.chat.messages.isEmpty() && vm.book.chat.draft == "留到下一轮的草稿") }
        }

    @Test
    fun editModelSettings() =
        with(compose) {
            val vm = home()
            val provider =
                Provider(
                    "local",
                    "山海",
                    "https://example.org",
                    listOf(ModelOption("story-pro", "Story Pro", 131072, Thinking.Effort, 16384)),
                )
            runOnIdle {
                @Suppress("UNCHECKED_CAST")
                val models =
                    Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm)
                        as androidx.compose.runtime.MutableState<ModelBook>
                models.value = ModelBook(listOf(provider))
            }
            onNodeWithText("我的").performClick()
            onNodeWithText("模型管理").performScrollTo().performClick()
            onNodeWithText("山海").performClick()
            onNodeWithText("Story Pro").performScrollTo().performClick()
            onNodeWithContentDescription("名称").assertIsDisplayed()
            check(
                onAllNodesWithText("32K")[0].fetchSemanticsNode().boundsInRoot.top ==
                    onNodeWithText("1M").fetchSemanticsNode().boundsInRoot.top
            )
            captureScreen("model-editor")
            val save = onNodeWithText("保存")
            val pos = save.fetchSemanticsNode().boundsInRoot
            onNodeWithContentDescription("最大输出").performTextReplacement("131072")
            save.assertIsNotEnabled()
            onNodeWithText("8K").performScrollTo().performClick()
            onNodeWithText("文本").performScrollTo().performClick().assertIsSelected()
            onNodeWithText("超高").performScrollTo().performClick().assertIsOff()
            onNodeWithText("接口协议").performScrollTo()
            captureScreen("model-capabilities")
            check(save.fetchSemanticsNode().boundsInRoot == pos)
            save.performClick()
            onNodeWithText("编辑渠道").assertIsDisplayed()
            onNodeWithText("Story Pro").performScrollTo().performClick()
            onNodeWithContentDescription("最大输出").assertTextContains("8192")
            onNodeWithText("文本").assertIsSelected()
            onNodeWithText("超高").assertIsOff()
            Unit
        }
}
