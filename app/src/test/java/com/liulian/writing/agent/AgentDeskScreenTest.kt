package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentDeskScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String, sheet: Boolean = false) =
        with(compose) {
            waitForIdle()
            val image = (if (sheet) onNode(isDialog()) else onRoot()).captureToImage().asAndroidBitmap()
            File("build/screens")
                .apply { mkdirs() }
                .resolve("$name.png")
                .outputStream()
                .use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        }

    @Test
    fun openTaskListAndContinueAChildWithoutLosingParent() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
                onNodeWithText(tip).performClick()
            val vm = runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("任务清单").assertDoesNotExist()
            val tasks = listOf("查阅前两章的行程", "核对渡口和山寺的位置", "汇总修改建议").map { AgentTask(it, "completed") }
            val editor =
                AgentThread("核对渡口方位", listOf(AgentLine(true, "山寺在江北，沈舟从南岸出发。第二章的行程说得通吗？")), tasks = tasks.take(2))
                    .finish("山寺在北岸，沈舟必须先过江。建议把第二章的钟声放在渡船靠岸之后。")
            val chat =
                Chat(
                    messages =
                        listOf(
                            Message(true, "请检查前两章的行程，有没有前后矛盾？"),
                            Message(
                                false,
                                "**有一处需要调整。**\n\n第一章结尾，沈舟仍在南岸。第二章开头却直接写他在山寺门口听钟。\n\n可以补一句过渡：\n\n> 船头刚抵上石阶，山寺的晚钟就越过了江面。",
                                listOf("查阅第 1 章", "查阅第 2 章", "委派 · 核对渡口方位"),
                            ),
                        ),
                    tasks = tasks,
                    agents = listOf(editor, AgentThread("检查时间线", listOf(AgentLine(true, "核对时间")))),
                )
            runOnIdle { vm.edit(vm.book.copy(title = "雾江夜行").withChat(chat)) }
            onNodeWithText("全部完成").assertIsDisplayed()
            onNodeWithContentDescription("任务清单").performClick()
            onNodeWithText(tasks.first().content).assertIsDisplayed()
            shot("agent-tasks")
            onNodeWithContentDescription("子代理").performClick()
            onNodeWithText("运行中").assertExists()
            shot("agent-list", true)
            onNodeWithText(editor.name).performClick()
            onNodeWithText("山寺在北岸", substring = true).assertExists()
            shot("agent-child")
            onNode(hasSetTextAction()).performTextReplacement("这段怎么写？")
            onNodeWithContentDescription("发送给子代理").performClick()
            onNodeWithText("请先在「我的 → 模型管理」配置写作模型。").assertIsDisplayed()
            runOnIdle { check(!vm.busy && vm.book.chat == chat) }
            onNodeWithContentDescription("返回主对话").performClick()
            onNodeWithContentDescription("子代理").assertIsDisplayed()
            Unit
        }
}
