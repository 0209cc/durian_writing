package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Build22ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private fun home() = with(compose) {
        waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
        for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(tip).performClick()
        runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
    }
    private fun shot(label: String, dialog: Boolean = false) = with(compose) {
        waitForIdle()
        val image = (if (dialog) onNode(isDialog()) else onRoot()).captureToImage().asAndroidBitmap()
        File("build/screens").apply { mkdirs() }.resolve("$label.png").outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
    }
    @Test fun richReplyAndUsage() = with(compose) {
        val vm = home()
        val reply = "## 渡口的两条伏笔\n- **旧船票**：日期比离乡早了一天。\n- **缺口**：与第三章的木匣吻合。\n\n> 她合上木匣，听见了第二声汽笛。\n\n### 回收顺序\n| 线索 | 位置 | 处理方式 |\n|---|---|---|\n| 船票 | 第五章 | 对照班次 |\n| 木匣 | 第七章 | 补全来历 |"
        runOnIdle { vm.edit(vm.book.withChat(vm.book.chat.copy(messages = listOf(Message(true,"核对这两条伏笔"), Message(false, reply)), usage = TurnUsage(3190,462,1800,true,1,1,3190)))) }
        onNodeWithText("智能体").performClick()
        onNodeWithText("回收顺序").assertIsDisplayed()
        shot("rich")
        onNodeWithContentDescription("上下文用量").performClick()
        onNodeWithText("累计输入").assertExists()
        onNodeWithText("压缩对话历史").performClick()
        runOnIdle { check(vm.book.chat.compact && vm.book.chat.messages.last().text == reply) }
        shot("usage", true)
    }
    @Test fun cancelBatchBeforeSendingDoesNotDiscardDraft() = with(compose) {
        val vm = home()
        val text = "风吹过渡口。".repeat(1300)
        runOnIdle {
            val provider = Provider("demo", "离线测试", "https://example.org", listOf(ModelOption("demo", contextLimit = 8192)), key = "test-only")
            @Suppress("UNCHECKED_CAST")
            val models = Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm) as androidx.compose.runtime.MutableState<ModelBook>
            models.value = ModelBook(listOf(provider))
            vm.edit(vm.book.copy(chapters = listOf(Chapter(title = "第一章", body = text))))
            vm.draft("核对全文")
        }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("发送").performClick()
        waitUntil(10000) { onAllNodesWithText("确认分批阅读").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("首轮阅读", substring = true).assertIsDisplayed()
        onNodeWithText("取消").performClick()
        runOnIdle { check(!vm.busy && vm.book.chat.messages.isEmpty() && vm.book.chat.draft == "核对全文") }
    }
    @Test fun modelWindowPicker() = with(compose) {
        val vm = home()
        val options = listOf(ModelOption("deepseek-v4-pro", "深度写作", 131072), ModelOption("deepseek-v4-flash", "快速校对"), ModelOption("ink", "行文润色", 32768), ModelOption("notes", "笔记助手"))
        val book = ModelBook(listOf(Provider("demo", "创作模型", "https://example.org", options)))
        runOnIdle { Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm).let {
            @Suppress("UNCHECKED_CAST")
            (it as androidx.compose.runtime.MutableState<ModelBook>).value = book
        } }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("选择模型").performClick()
        onNodeWithText("高").performClick()
        onNodeWithText("确认选择").assertExists()
        shot("model-picker",true)
    }
    @Test fun editorAtmosphere() = with(compose) {
        home()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        onNodeWithContentDescription("更多操作").performClick()
        onNodeWithText("字体与氛围").performClick()
        onNodeWithText("跟随系统").performClick()
        onNodeWithText("减弱动态").performClick()
        onNodeWithText("飘雪").performClick()
        shot("atmosphere", true)
    }
    @Test fun newMap() = with(compose) {
        home()
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("地图绘制").performClick()
        waitUntil(15000) { onAllNodesWithText("绘制第一幅地图").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("绘制第一幅地图").performClick()
        onNode(hasSetTextAction() and hasText("图名")).performTextInput("云州水陆图")
        onNodeWithText("铺纸开绘").performClick()
        waitUntil(15000) { onAllNodesWithContentDescription("图纸与导出").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("全部工具与配色").performClick()
        onNodeWithText("绘图工具").assertIsDisplayed()
        shot("atlas",true)
    }
    @Test fun studyShelf() = with(compose) {
        val vm = home()
        runOnIdle { vm.edit(vm.book.copy(title = "春江夜航", chapters = listOf(Chapter(title = "第一章 渡口", body = "旧船票。"), Chapter(title = "第二章 松林", body = "汽笛又响了。")))) }
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("AI 拆书").performClick()
        onNodeWithText("我的书架").performClick()
        onNodeWithText("选用").performClick()
        onNodeWithText("全书").performClick()
        onNodeWithText("核对拆书用量").assertIsDisplayed()
        shot("study")
    }
}
