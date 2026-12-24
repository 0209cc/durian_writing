package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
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
class PersonalScreenTest {
    private fun shot(name: String) =
        with(compose) {
            waitForIdle()
            val folder = java.io.File("build/screens").apply { mkdirs() }
            val bitmap = onRoot().captureToImage().asAndroidBitmap()
            folder.resolve("$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun home() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
        }

    @Test
    fun swipeOnlyRevealsAndPurgeNeedsConfirmation() =
        with(compose) {
            home()
            org.junit.Assert.assertSame(
                activity.application,
                androidx.lifecycle
                    .ViewModelProvider(activity)[Notebook::class.java]
                    .getApplication<android.app.Application>(),
            )
            fun recycle(capture: Boolean = false) {
                onNodeWithText("1 章 · 0 字").performClick()
                val chapter = onNodeWithText("第一章")
                chapter.performTouchInput { swipeLeft() }
                onNodeWithText("第一章", useUnmergedTree = true).assertIsDisplayed()
                if (capture) shot("chapter-swipe")
                onNodeWithText("回收").assertIsDisplayed().performClick()
                onNodeWithText("第一章").assertIsDisplayed()
                onNodeWithText("回收").assertDoesNotExist()
                onNodeWithContentDescription("返回").performClick()
                onNodeWithContentDescription("回收站").performClick()
                onNodeWithText("第一章").assertExists()
            }
            recycle(capture = true)
            onNodeWithText("恢复").performClick()
            onNodeWithContentDescription("返回").performClick()
            recycle()
            onNodeWithText("彻底删除").performClick()
            onNodeWithText("取消").performClick()
            onNodeWithText("彻底删除").performClick()
            onNodeWithText("确认删除").performClick()
            onNodeWithText("回收站是空的").assertIsDisplayed()
            Unit
        }

    @Test
    fun customizeOverviewAndOpenReport() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithText("详细数据").performClick()
            onNodeWithText("码字日历").assertExists()
            shot("writing-stats")
            onNodeWithContentDescription("自定义码字数据").performClick()
            shot("writing-options")
            onNode(hasText("摸鱼次数") and isToggleable()).assertIsOn().performClick()
            onNodeWithText("突出未码字日期").performScrollTo().performClick()
            onNodeWithText("完成").performScrollTo().performClick()
            onNodeWithText("摸鱼次数").assertDoesNotExist()
            val options = WritingOptions.load(activity)
            check(!options.markMissing && WritingMetric.IdleCount in options.hidden)
            onNodeWithText("周报").performClick()
            onNodeWithText("本周概览").assertIsDisplayed()
            Unit
        }

    @Test
    fun openPromptsFromProfileAndMaterials() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithText("提示词").assertIsDisplayed()
            shot("mine-213")
            onNodeWithText("提示词").performClick()
            onNodeWithText("卡片库").assertIsDisplayed()
            onNodeWithContentDescription("关闭卡片库").performClick()
            onNodeWithText("素材库").performClick()
            val title = onNodeWithText("素材库").fetchSemanticsNode().boundsInRoot
            check(title.top > onNodeWithContentDescription("返回").fetchSemanticsNode().boundsInRoot.bottom)
            check(onNodeWithText("知识库").fetchSemanticsNode().boundsInRoot.top > title.bottom)
            shot("materials-213")
            onNodeWithText("提示词").performClick()
            onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("续写本章")
            onNode(hasText("续写本章") and hasClickAction() and !hasSetTextAction()).performClick()
            onNodeWithText("提示词 · 续写本章").assertIsDisplayed()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("素材库").assertIsDisplayed()
            Unit
        }

    @Test
    fun knowledgeAndSettingsShareHeaderAndCardsCanBeRemoved() =
        with(compose) {
            home()
            onNodeWithText("智能体").performClick()
            onNodeWithText("续写本章").performClick()
            shot("agent-tag")
            onNodeWithText("提示词 · 续写本章").performClick().assertDoesNotExist()
            onNodeWithText("我的").performClick()
            onNodeWithText("素材库").performScrollTo().performClick()
            fun capture(name: String) {
                val bmp = onNode(isDialog()).captureToImage().asAndroidBitmap()
                java.io.File("build/screens/$name.png").outputStream().use {
                    check(bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            onNodeWithText("作品设定").performClick()
            val y = onNodeWithContentDescription("关闭作品设定").fetchSemanticsNode().boundsInRoot.center.y
            capture("setting")
            onNodeWithContentDescription("关闭作品设定").performClick()
            onNodeWithText("知识库").performClick()
            check(y == onNodeWithContentDescription("关闭知识库").fetchSemanticsNode().boundsInRoot.center.y)
            onNodeWithText("新增资料").performClick()
            onNode(hasText("资料标题") and hasSetTextAction()).performTextInput("南渡口")
            onNode(hasText("资料正文") and hasSetTextAction()).performTextInput("入冬以后，渡船只在清晨和黄昏各开一趟。")
            onNodeWithText("保存").performScrollTo().performClick()
            onNode(hasText("南渡口") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            capture("knowledge")
            onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("长街")
            onNodeWithText("查看全部资料").performClick()
            onNode(hasText("南渡口") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            Unit
        }

    @Test
    fun editNicknameAndGenderFromCard() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithText("详细数据").assertHasClickAction()
            onNodeWithText("本地作者").performClick()
            onNodeWithText("更换头像").assertIsDisplayed()
            onNodeWithText("生日").assertHasClickAction()
            onNodeWithText("女").performClick()
            onNode(hasSetTextAction() and hasText("昵称")).performTextReplacement("山中月")
            onNodeWithText("保存").performClick()
            onNodeWithText("山中月").performClick()
            onNodeWithText("女").assertIsSelected()
            shot("profile")
            Unit
        }
}
