package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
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
class MarketScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun openFromEngineReviewPermissionsAndCancel(): Unit = with(compose) {
        val vm = home()
        val index = """{"format":1,"plugins":[{"name":"outline-test","title":"离线大纲",
            "description":"整理章节","versions":[{"version":"1.0.0","source":{"type":"npm"}}]}]}"""
        val sidecar = """{"schema":1,"plugins":{"outline-test":{"version":"1.0.0",
            "integrity":"sha512-${"A".repeat(86)}==","risk":{"level":"medium"}}}}"""
        val cache = activity.cacheDir
        runBlocking {
            loadMarket(cache, MarketSource.Market, refresh = true) { url, _, _ ->
                MarketFile((if (url.endsWith("index.json")) index else sidecar).toByteArray())
            }
            val saved = loadMarket(cache, MarketSource.Market) { _, _, _ -> throw AssertionError("应命中离线目录") }
            assertEquals("离线大纲", saved.entries.single().plugin.title)
        }
        onNodeWithText("我的").performClick()
        onNodeWithText("本机引擎").performScrollTo().performClick()
        onNodeWithText("插件商店").performScrollTo().performClick()
        waitUntil(10000) { onAllNodesWithText("离线大纲").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("离线大纲").performClick()
        onNodeWithText("安装").assertIsNotEnabled()
        // 只模拟环境已就绪，不下载引擎，不调用安装器。
        runOnIdle {
            Harness::class.java.getDeclaredMethod("setAvailable", Boolean::class.javaPrimitiveType).apply {
                isAccessible = true
                invoke(vm.harness, true)
            }
        }
        onNodeWithText("安装").assertIsEnabled().performClick()
        onNodeWithText("第三方插件可接触书稿并访问网络", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("安装时禁用脚本", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText("更改后将自动重启写作引擎。").performScrollTo().assertIsDisplayed()
        onNode(hasText("确认安装") and hasClickAction()).assertIsEnabled()
        onNodeWithText("取消").performClick()
        onNodeWithText("关闭").performClick()
        onNodeWithText("已安装 · 0").performClick()
        onNodeWithText("尚未安装插件", substring = true).assertIsDisplayed()
        runOnIdle { assertTrue(vm.harness.plugins.installed.isEmpty()) }
    }
}
