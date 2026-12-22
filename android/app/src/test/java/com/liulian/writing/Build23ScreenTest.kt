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
class Build23ScreenTest {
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
    @Test fun profileAndAbout() = with(compose) {
        home()
        onNodeWithText("我的").performClick()
        onNodeWithContentDescription("设置").assertIsDisplayed()
        shot("mine")
        onNodeWithText("关于与更新").performScrollTo().performClick()
        onNodeWithText("检查更新").assertIsDisplayed()
        shot("about", true)
    }
    @Test fun customNames() = with(compose) {
        home()
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("自定义").performClick()
        onNodeWithText("女").performClick()
        onNode(hasSetTextAction() and hasText("姓氏")).performTextInput("上官")
        onNodeWithText("2 字").performClick()
        onNodeWithText("生成名字").assertIsNotEnabled()
        onNodeWithText("4 字").performClick()
        shot("custom-names", true)
        onNodeWithText("生成名字").performClick()
        onNodeWithText("上官 · 女 · 4 字").assertIsDisplayed()
        onNodeWithText("换一批").performClick()
        onNodeWithText("上官 · 女 · 4 字").assertIsDisplayed()
        onNodeWithText("现代姓名").performClick()
        onNodeWithText("自定义").assertIsDisplayed()
        Unit
    }
    @Test fun revisitStudyWithoutNetwork() = with(compose) {
        val vm = home()
        val text = StudyTopic.entries.joinToString("\n") { "【${it.title}】\n她能听出水下的钟声，却只能判断方向。每次靠近钟楼，她都要放弃一条回岸的路。\n证据：目录 1 · 雾里辨钟，船离开了最后一座浮标。\n借鉴：让能力解决眼前的问题，同时增加下一步的代价。" }
        val report = StudyReport("春江夜航", "全书 · 目录 1–1", 1, listOf(StudyPart("正文 1/1 · 1 · 夜行", text)))
        runOnIdle { vm.save(vm.library.copy(books = vm.library.books + report.toBook(vm.book))) }
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("AI 拆书").performClick()
        onNodeWithText("我的书架").performClick()
        onNodeWithText("回看").performClick()
        onNodeWithText("春江夜航").assertIsDisplayed()
        onNodeWithText("金手指").performClick()
        onNodeWithText("复制").assertIsDisplayed()
        shot("study-cards")
        onNodeWithText("世界观").performScrollTo().performClick()
        onAllNodesWithText("世界观").assertCountEquals(2)
        Unit
    }
}
