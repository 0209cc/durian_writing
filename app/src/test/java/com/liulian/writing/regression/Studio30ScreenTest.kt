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
class Studio30ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun start() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(tip).performClick()
            }
            runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
        }

    @Test
    fun toggleSeveralChaptersAndEditBeforeStarting() =
        with(compose) {
            val vm = start()
            runOnIdle {
                vm.edit(
                    vm.book.copy(
                        title = "雾江",
                        chapters =
                            listOf(
                                Chapter(title = "北山", body = "松岭"),
                                Chapter(title = "下游", body = "暗礁"),
                                Chapter(title = "河口", body = "沙洲"),
                            ),
                    )
                )
            }
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("书名生成器").performClick()
            onNodeWithText("选择小说章节").performClick()
            onNode(hasText("雾江") and hasAnyAncestor(isDialog())).performClick()
            onNodeWithText("3　河口").performClick().assertIsOn()
            onNodeWithText("1　北山").performClick().assertIsOn()
            onNode(hasSetTextAction() and hasText("松岭", substring = true) and hasText("沙洲", substring = true))
                .assertExists()
            onNodeWithText("暗礁", substring = true).assertDoesNotExist()
            val image = onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/screens")
                .apply { mkdirs() }
                .resolve("studio-multi.png")
                .outputStream()
                .use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            onNodeWithText("1　北山").performClick().assertIsOff()
            onNodeWithText("3　河口").assertIsOn()
            onNodeWithText("收起").performClick()
            onNode(hasSetTextAction() and hasText("沙洲", substring = true))
                .performScrollTo()
                .performTextReplacement("只发送渡口")
            onNodeWithText("生成五个书名").assertIsNotEnabled()
            onNodeWithContentDescription("关闭面板").performScrollTo().performClick()
            onNodeWithText("书名生成器").performClick()
            onNode(hasSetTextAction() and hasText("只发送渡口")).assertExists()
            runOnIdle {
                val state = ViewModelProvider(activity)["studio:false:${vm.book.id}", StudioDraft::class.java]
                check(state.reference == "只发送渡口" && vm.book.current == 0 && !vm.book.chat.isStudioChat)
            }
        }

    @Test
    fun proposalIsSavedOnlyAfterAuthorConfirmation() =
        with(compose) {
            val vm = start()
            val proposal = ChatFile("studio-atlas.json", exampleMap26)
            val chat =
                Chat(
                    studio = "atlas",
                    messages =
                        listOf(
                            Message(true, "请绘制地图"),
                            Message(false, "沿河有渡口。", files = listOf(proposal)),
                        ),
                )
            runOnIdle { vm.save(vm.library.select(vm.book.withChat(chat))) }
            onNodeWithText("智能体").performClick()
            onNodeWithText("地图工坊").assertExists()
            onNodeWithText("studio-atlas.json", substring = true).assertDoesNotExist()
            onNodeWithText("存为新图并编辑").assertExists()
            runOnIdle { check(AtlasStore(activity.filesDir, vm.book.id).list().maps.isEmpty()) }
            onNodeWithText("存为新图并编辑").performClick()
            waitUntil(15000) { onAllNodesWithContentDescription("图纸与导出").fetchSemanticsNodes().isNotEmpty() }
            runOnIdle {
                check(AtlasStore(activity.filesDir, vm.book.id).list().maps.single().marks.size == 12)
                check(vm.book.chat == chat)
            }
        }
}
