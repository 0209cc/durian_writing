package com.liulian.writing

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
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w375dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeliveredFilesScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun assistantFilesAreGroupedWithSeparatePreviewAndActionTargets() = with(compose) {
        val vm = home()
        val outline = ChatFile("渡口初见.md", "第三章场景提纲\n江风吹散了薄雾。")
        val cast = ChatFile("渡口人物关系.csv", "姓名,身份,线索\n沈岚,船主,旧船票")
        val missing = ChatFile("旧稿.zip", "", "binary", 100)
        runOnIdle {
            val chat = Chat(messages = listOf(Message(false, "整理好了。", files = listOf(outline, cast, missing))))
            vm.edit(vm.book.withChat(chat))
        }
        onNodeWithText("智能体").performClick()
        onNodeWithText("交付了 3 个文件").assertIsDisplayed()
        onNodeWithText("第三章场景提纲").assertIsDisplayed()
        onNodeWithText(cast.name).assertIsDisplayed().assertHasClickAction()
        captureScreen("chat-delivered-files")
        onNodeWithText(outline.name).performClick()
        onNodeWithText("加入本轮").assertHasClickAction()
        onNodeWithText("另存为").assertHasClickAction()
        onNodeWithContentDescription("关闭面板").performClick()
        onNodeWithContentDescription("更多操作 ${cast.name}")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        for (action in listOf("打开", "用其他应用打开", "分享", "另存为", "复制临时内容 URI")) {
            onNodeWithText(action).assertHasClickAction()
        }
        onNodeWithText("已下载", substring = true).assertDoesNotExist()
        captureScreen("chat-delivered-actions", dialog = true)
    }
}
