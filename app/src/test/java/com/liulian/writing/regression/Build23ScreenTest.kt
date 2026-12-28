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
class Build23ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun profileAndAbout() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithContentDescription("设置").assertIsDisplayed()
            captureScreen("mine")
            onNodeWithText("关于与更新").performScrollTo().performClick()
            onNodeWithText("检查更新").assertIsDisplayed()
            captureScreen("about", true)
            val repo = "https://github.com/0209cc/durian_writing"
            for ((label, url) in listOf("GitHub 项目" to repo, "查看发布页" to "$repo/releases", "去点 Star" to repo)) {
                onNodeWithText(label).performClick()
                runOnIdle {
                    val intent = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
                    org.junit.Assert.assertEquals(url, intent.dataString)
                }
            }
        }

    @Test
    fun customNames() =
        with(compose) {
            home()
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("自定义").performClick()
            onNodeWithText("女").performClick()
            onNode(hasSetTextAction() and hasText("姓氏")).performTextInput("上官")
            onNodeWithText("2 字").performClick()
            onNodeWithText("生成名字").assertIsNotEnabled()
            onNodeWithText("4 字").performClick()
            captureScreen("custom-names", true)
            onNodeWithText("生成名字").performClick()
            onNodeWithText("上官 · 女 · 4 字").assertIsDisplayed()
            onNodeWithText("换一批").performClick()
            onNodeWithText("上官 · 女 · 4 字").assertIsDisplayed()
            for (preset in listOf(NameStyle.Modern, NameStyle.AncientWoman, NameStyle.Compound)) {
                onNodeWithText(preset.label).performClick()
                onNodeWithText("自定义").performClick()
                onNodeWithText(preset.gender).assertIsSelected()
                onNodeWithText("${preset.defaultLength} 字").assertIsSelected()
                val surname = if (preset == NameStyle.Compound) "欧阳" else "林"
                onNode(hasSetTextAction() and hasText("姓氏")).performTextInput(surname)
                onNodeWithText("生成名字").performClick()
                onNodeWithText("$surname · ${preset.gender} · ${preset.defaultLength} 字").assertIsDisplayed()
                onNodeWithText(preset.label).assertIsSelected()
                if (preset == NameStyle.Modern) onAllNodesWithText("现代", substring = true).assertCountEquals(7)
            }
            onNodeWithText("随机功法").performClick()
            onNodeWithText("自定义").performClick()
            onNode(hasSetTextAction() and hasText("名称前缀")).performTextInput("沧澜")
            onNodeWithText("生成灵感").performClick()
            onAllNodesWithText("沧澜", substring = true).assertCountEquals(7)
            Unit
        }

    @Test
    fun revisitStudyWithoutNetwork() =
        with(compose) {
            val vm = home()
            activity.getSharedPreferences("study-sources", 0).edit().putInt("selected", 1).commit()
            val text =
                StudyTopic.entries.joinToString("\n") {
                    "【${it.title}】\n她能听出水下的钟声，却只能判断方向。每次靠近钟楼，她都要放弃一条回岸的路。\n证据：目录 1 · 雾里辨钟，船离开了最后一座浮标。\n借鉴：让能力解决眼前的问题，同时增加下一步的代价。"
                }
            val report = StudyReport("春江夜航", "全书 · 目录 1–1", 1, listOf(StudyPart("正文 1/1 · 1 · 夜行", text)))
            runOnIdle { vm.save(vm.library.copy(books = vm.library.books + report.toBook(vm.book))) }
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("AI 拆书").performClick()
            waitUntil(10_000) { onAllNodesWithText("我的书架").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("我的书架").performClick()
            onNodeWithText("回看").performClick()
            onNodeWithText("春江夜航").assertIsDisplayed()
            onNodeWithText("金手指").performClick()
            onNodeWithText("复制").assertIsDisplayed()
            captureScreen("study-cards")
            onNodeWithText("开篇钩子").performScrollTo().performClick()
            onAllNodesWithText("开篇钩子").assertCountEquals(2)
            onNodeWithText("黄金开篇").performScrollTo().performClick()
            onAllNodesWithText("黄金开篇").assertCountEquals(2)
            captureScreen("study-opening")
            onNodeWithText("世界观").performScrollTo().performClick()
            onAllNodesWithText("世界观").assertCountEquals(2)
            onNodeWithText("【总览】", substring = true).assertDoesNotExist()
            onNodeWithText("原始笔记").performClick()
            onNodeWithText("【总览】", substring = true).assertExists()
            onNodeWithText("分项解读").performClick()
            onNodeWithText("【总览】", substring = true).assertDoesNotExist()
            Unit
        }
}
