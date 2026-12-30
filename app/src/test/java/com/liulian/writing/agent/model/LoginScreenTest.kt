package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LoginScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun browserChoicesAndCustomEditor() = with(compose) {
        home()
        onNodeWithText("我的").performClick()
        onNodeWithText("模型管理").performScrollTo().performClick()
        onNodeWithText("3 个渠道 · 0 个可用").assertIsDisplayed()
        for (kind in LoginKind.entries) {
            onNodeWithText(kind.title).assert(hasText(kind.hint)).assertHasClickAction().assertIsDisplayed()
        }
        onAllNodesWithText("登录").assertCountEquals(3)
        captureScreen("model-login")
        onNodeWithText("添加渠道").performScrollTo().performClick()
        onNodeWithText("API Key").performScrollTo().assertIsDisplayed()
        Unit
    }

    @Test fun accountDoesNotOpenApiKeyEditor() = with(compose) {
        val vm = home()
        runOnIdle {
            val p = LoginResult(JSONObject(), listOf(ModelOption("demo")), name = "测试工作区").provider(LoginKind.Go)
            @Suppress("UNCHECKED_CAST")
            val models = Notebook::class.java.getDeclaredField("models\$delegate").apply { isAccessible = true }
                .get(vm) as androidx.compose.runtime.MutableState<ModelBook>
            models.value = ModelBook(listOf(p))
        }
        onNodeWithText("我的").performClick()
        onNodeWithText("模型管理").performScrollTo().performClick()
        onNodeWithText("3 个渠道 · 1 个可用").assertIsDisplayed()
        onNodeWithText("测试工作区 · 使用中").performScrollTo().performClick()
        onNodeWithText("退出登录").assertIsDisplayed()
        onNodeWithText("选择模型 · 1 个").performClick()
        onNodeWithText("此渠道尚未配置 API Key").assertDoesNotExist()
        onNodeWithText("确认选择").performScrollTo().assertIsEnabled()
        Unit
    }
}
