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
class Build25ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun manageSourcesFromEmptyLibrary() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
                onNodeWithText(tip).performClick()
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("AI 拆书").performClick()
            // 首次进入要先从磁盘异步加载书源，不能把加载帧当成空书库。
            waitUntil(10000) { onAllNodesWithText("还没有书源").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("还没有书源").assertIsDisplayed()
            captureScreen("study-empty")
            onNodeWithText("书源管理").performClick()
            onNodeWithText("新建书源").performClick()
            onNodeWithText("保存").performClick()
            onNodeWithText("请填写书源名称", substring = true).assertIsDisplayed()
            fun input(label: String, value: String) {
                onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextReplacement(value)
            }
            input("书源名称", "云帆")
            input("站点地址", "https://books.example.org")
            input("搜索地址", "/find?q={{key}}")
            input("结果列表", ".list .book")
            input("书名", "a@text")
            input("书籍链接", "a@href")
            onNodeWithText("保存").performClick()
            fun waitForRow(name: String) =
                waitUntil(10000) {
                    onAllNodesWithContentDescription("启用$name").fetchSemanticsNodes().isNotEmpty()
                }
            waitForRow("云帆")
            onNodeWithText("云帆").assertIsDisplayed().performClick()
            captureScreen("source-form")
            input("书源名称", "云帆书库")
            onNodeWithText("保存").performClick()
            waitForRow("云帆书库")
            val saved = runOnIdle { SourceCatalog().apply { load(activity) }.current!! }
            org.junit.Assert.assertEquals(".list .book", saved.list)
            org.junit.Assert.assertEquals("云帆书库", saved.label)
            onNodeWithContentDescription("启用云帆书库").performClick()
            waitUntil(10000) {
                onAllNodes(hasContentDescription("启用云帆书库") and isOff()).fetchSemanticsNodes().isNotEmpty()
            }
            runOnIdle { check(SourceCatalog().apply { load(activity) }.current == null) }
            onNodeWithText("导入书源").performClick()
            onNodeWithText("网络导入").assertIsEnabled()
            onNodeWithText("相机扫码").assertIsDisplayed()
            onNodeWithText("从图片识别").assertIsDisplayed()
            onNodeWithText("选择文件").assertIsDisplayed()
            captureScreen("source-import")
            onNodeWithContentDescription("清空地址").performClick()
            onNodeWithText("网络导入").assertIsNotEnabled()
            onNodeWithText("填入示例").performClick()
            onNodeWithText(SOURCE_EXAMPLE).assertExists()
            val newSource = saved.copy(label = "山川", url = "https://library.example.org")
            val unsupported = saved.copy(label = "示例站点", search = "@js:unavailable")
            input("粘贴阅读书源 JSON", "[${newSource.json()},${saved.json()},${unsupported.json()}]")
            onNodeWithText("导入文本").performClick()
            waitUntil(10000) { onAllNodesWithText("山川").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("新增 1 个，重复 1 个，不兼容 1 个").assertIsDisplayed()
            onNodeWithText("查看跳过原因").performClick()
            onNodeWithText("示例站点：搜索地址需要动态生成").assertIsDisplayed()
            captureScreen("source-manager")
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("搜索范围：山川").assertIsDisplayed()
            onNodeWithContentDescription("搜索").assertIsNotEnabled()
            input("书名或作者", "春江夜航")
            onNodeWithContentDescription("搜索").assertIsEnabled()
            captureScreen("study-online")
            onNodeWithText("书源管理").performClick()
            onNodeWithContentDescription("删除山川").performClick()
            captureScreen("source-confirm", true)
            onNodeWithText("删除").performClick()
            waitForRow("云帆书库")
            onNodeWithText("山川").assertDoesNotExist()
            runOnIdle {
                check(SourceCatalog().apply { load(activity) }.sources.single() == saved.copy(enabled = false))
            }
        }
}
