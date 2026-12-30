package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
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
class PublishingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    // 菜单有独立窗口所以只截主页面会漏掉所有选项
    private fun shot(name: String, menu: Boolean = false) =
        with(compose) {
            waitForIdle()
            val image = runOnIdle {
                val decor = activity.window.decorView
                Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888).also { bitmap ->
                    val canvas = Canvas(bitmap)
                    decor.draw(canvas)
                    if (menu) {
                        val popup =
                            WindowInspector.getGlobalWindowViews().last {
                                (it.layoutParams as? WindowManager.LayoutParams)?.type ==
                                    WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL
                            }
                        val params = popup.layoutParams as WindowManager.LayoutParams
                        canvas.translate(params.x.toFloat(), params.y.toFloat())
                        popup.draw(canvas)
                    }
                }
            }
            val dir = File("build/screens").apply { mkdirs() }
            dir.resolve("$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }

    @Test
    fun choosePlatformEditStyleAndOpenModelConfirmation() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("工作流建书").performClick()
            waitUntil(20000) { onAllNodesWithText("故事灵感").fetchSemanticsNodes().isNotEmpty() }
            onNode(hasSetTextAction() and hasText("故事灵感")).performTextInput("渡口突然多出了一封旧信。")
            onNodeWithText("下一步 · 参数").performScrollTo().performClick()
            onNode(hasSetTextAction() and hasText("题材")).performTextInput("悬疑推理")
            val session = runOnIdle { ViewModelProvider(activity)[BookFlowSession::class.java] }
            fun openMenu() {
                onNodeWithTag("publishing-platform").performScrollTo().performTouchInput { click() }
                mainClock.advanceTimeBy(500)
            }
            fun choose(title: String) {
                onNode(hasText(title) and hasAnyAncestor(isPopup())).performScrollTo().performClick()
                mainClock.advanceTimeBy(500)
            }
            openMenu()
            choose("番茄免费小说")
            onNodeWithText(PublishingPlatform.Fanqie.suggestion).assertExists()
            openMenu()
            onNode(hasText("番茄免费小说") and hasAnyAncestor(isPopup())).assertIsSelected()
            onNodeWithText("起点中文网").assertIsNotSelected()
            shot("publishing-menu", menu = true)
            choose("起点中文网")
            onNodeWithText("生成文风").performScrollTo()
            onNodeWithText(PublishingPlatform.Qidian.suggestion).assertIsDisplayed()
            shot("publishing-style")
            onNode(hasSetTextAction() and hasText("文风")).performTextReplacement("只用第一人称短句。")
            openMenu()
            choose("晋江文学城")
            onNodeWithText("只用第一人称短句。").assertExists()
            onNodeWithText("恢复平台推荐").performScrollTo().performClick()
            onNodeWithText(PublishingPlatform.Jinjiang.suggestion).assertExists()
            openMenu()
            choose("自定义平台")
            onNode(hasSetTextAction() and hasText("平台名称")).performTextInput("渡口文学社")
            onNodeWithText("确定").performClick()
            onNodeWithText("渡口文学社").assertExists()
            openMenu()
            choose("自定义平台")
            onNode(hasSetTextAction() and hasText("平台名称")).performTextReplacement("不保存的修改")
            onNodeWithText("取消").performScrollTo().performClick()
            onNodeWithText("渡口文学社").assertExists()
            onNodeWithText("生成文风").performScrollTo().performClick()
            onNodeWithText("平台、题材和故事素材将发给当前文本模型，可能收费。").assertIsDisplayed()
            onNodeWithText("取消").performClick()
            runOnIdle {
                assertFalse(session.running)
                assertNull(session.draft.proposal)
                assertEquals("渡口文学社", session.draft.platform)
                assertTrue(session.draft.style.isEmpty())
            }
        }
}
