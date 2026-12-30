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
class Build22ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun richReplyAndUsage() =
        with(compose) {
            val vm = home()
            val reply =
                "## 渡口的两条伏笔\n- **旧船票**：日期比离乡早了一天。\n- **缺口**：与第三章的木匣吻合。\n\n> 她合上木匣，听见了第二声汽笛。\n\n### 回收顺序\n| 线索 | 位置 | 处理方式 |\n|---|---|---|\n| 船票 | 第五章 | 对照班次 |\n| 木匣 | 第七章 | 补全来历 |"
            runOnIdle {
                vm.edit(
                    vm.book.withChat(
                        vm.book.chat.copy(
                            messages = listOf(Message(true, "核对这两条伏笔"), Message(false, reply)),
                            usage = TurnUsage(1_048_576, 32_768, 524_288, true, 1, 1, 3190, tokensPerSecond = 25.2),
                        )
                    )
                )
            }
            onNodeWithText("智能体").performClick()
            onNodeWithText("回收顺序").assertIsDisplayed()
            captureScreen("rich")
            onNodeWithContentDescription("上下文用量").performClick()
            val cells = listOf("累计输入" to "1.05M", "累计输出" to "32.8K", "缓存命中率" to "50%", "tokens/s" to "25.2")
                .map { (label, value) ->
                    onNode(hasText(label) and hasText(value)).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                }
            check(cells.zipWithNext().all { (a, b) -> a.top == b.top && a.right == b.left && kotlin.math.abs(a.width - b.width) <= 1f })
            onNodeWithText("上次输入").assertDoesNotExist()
            for (part in listOf("开启后只压缩", "次成功请求返回", "仅统计已回传"))
                onNodeWithText(part, substring = true).assertDoesNotExist()
            onNodeWithText("压缩对话历史").performClick()
            runOnIdle { check(vm.book.chat.compact && vm.book.chat.messages.last().text == reply) }
            captureScreen("usage", true)
        }

    @Test
    fun cancelBatchBeforeSendingDoesNotDiscardDraft() =
        with(compose) {
            val vm = home()
            val text = "风吹过渡口。".repeat(1300)
            runOnIdle {
                val provider =
                    Provider(
                        "demo",
                        "离线测试",
                        "https://example.org",
                        listOf(ModelOption("demo", contextLimit = 8192)),
                        key = "test-only",
                    )
                @Suppress("UNCHECKED_CAST")
                val models =
                    Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }.get(vm)
                        as androidx.compose.runtime.MutableState<ModelBook>
                models.value = ModelBook(listOf(provider))
                vm.edit(vm.book.copy(chapters = listOf(Chapter(title = "第一章", body = text))))
                vm.draft("核对全文")
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("发送").performClick()
            waitUntil(10000) { onAllNodesWithText("确认分批阅读").fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("首轮 ", substring = true) and hasText("批，另需汇总和回答，可能多次计费", substring = true)).assertIsDisplayed()
            onNodeWithText("取消").performClick()
            runOnIdle { check(!vm.busy && vm.book.chat.messages.isEmpty() && vm.book.chat.draft == "核对全文") }
        }

    @Test
    fun modelWindowPicker() =
        with(compose) {
            val vm = home()
            val options =
                listOf(
                    ModelOption("deepseek-v4-pro", "深度写作", 1_048_576),
                    ModelOption("deepseek-v4-flash", "快速校对"),
                    ModelOption("ink", "行文润色", 32768),
                    ModelOption("notes", "笔记助手"),
                )
            val book = ModelBook(listOf(Provider("demo", "创作模型", "https://example.org", options)))
            runOnIdle {
                Notebook::class
                    .java
                    .getDeclaredField("models\$delegate")
                    .apply { isAccessible = true }
                    .get(vm)
                    .let {
                        @Suppress("UNCHECKED_CAST")
                        (it as androidx.compose.runtime.MutableState<ModelBook>).value = book
                    }
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("选择模型").performClick()
            onNodeWithText("1.05M tokens", substring = true).assertIsDisplayed()
            onNodeWithText("1048576 tokens", substring = true).assertDoesNotExist()
            onNodeWithText("高").performClick()
            onNodeWithText("确认选择").assertExists()
            captureScreen("model-picker", true)
        }

    @Test
    fun editorAtmosphere() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("字体与氛围").assertDoesNotExist()
            val left = onNodeWithText("码字设置").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val right = onNodeWithText("工作区配置").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            check(left.top == right.top && left.bottom == right.bottom && left.height >= 96f)
            captureScreen("editor-actions", true)
            onNodeWithText("码字设置").performClick()
            onNodeWithText("排版设置").assert(hasText("段首缩进、空行、间距与编辑区域"))
            onNodeWithText("字体与氛围").assert(hasText("字体、动态效果与环境音"))
            onNodeWithText("页面背景").assert(hasText("纸张与自定义图片"))
            onNodeWithText("智能输入").assert(hasText("双换行与标点补全"))
            onNodeWithContentDescription("增大字号").performClick()
            captureScreen("writing-settings", true)
            onNodeWithText("字体与氛围").performScrollTo().performClick()
            onNodeWithText("跟随系统").performClick()
            onNodeWithText("减弱动态").performClick()
            onNodeWithText("飘雪").performClick()
            captureScreen("atmosphere", true)
        }

    @Test
    fun newMap() =
        with(compose) {
            home()
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("地图绘制").performClick()
            waitUntil(15000) { onAllNodesWithText("绘制第一幅地图").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("绘制第一幅地图").performClick()
            onNodeWithText("空白").performClick()
            onNode(hasSetTextAction() and hasText("图名")).performTextInput("云州水陆图")
            onNodeWithText("铺纸开绘").performClick()
            waitUntil(15000) { onAllNodesWithContentDescription("图纸与导出").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("全部工具与配色").performClick()
            onNodeWithText("绘图工具").assertIsDisplayed()
            captureScreen("atlas", true)
            onNodeWithText("格网与吸附").performScrollTo().performClick()
            onNodeWithText("六角格").performClick()
            onNodeWithText("吸附到格心").performScrollTo().performClick()
            captureScreen("atlas-grid", true)
            onNodeWithText("应用格网").performScrollTo().performClick()
            onNodeWithText("六角格").assertExists()
            Unit
        }

    @Test
    fun studyShelf() =
        with(compose) {
            val vm = home()
            runOnIdle {
                vm.edit(
                    vm.book.copy(
                        title = "春江夜航",
                        chapters =
                            listOf(Chapter(title = "第一章 渡口", body = "旧船票。"), Chapter(title = "第二章 松林", body = "汽笛又响了。")),
                    )
                )
            }
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("AI 拆书").performClick()
            waitUntil(10_000) { onAllNodesWithText("我的书架").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("我的书架").performClick()
            onNodeWithText("选用").performClick()
            onNodeWithText("全书").performClick()
            onNodeWithText("核对拆书用量").assertIsDisplayed()
            captureScreen("study")
        }
}
