package com.liulian.writing

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InkSettingsControlsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun compactVolumeAndSoundGroupsShareOneSelection() = with(compose) {
        home()
        onNodeWithText("我的").performClick()
        onNodeWithContentDescription("设置").performClick()
        onNodeWithText("环境音").performScrollTo().performClick()
        val volume = onNodeWithContentDescription("环境音量").performScrollTo().assertHeightIsAtLeast(48.dp)
        volume.performSemanticsAction(SemanticsActions.SetProgress) { it(95f) }
            .assertRangeInfoEquals(ProgressBarRangeInfo(95f, 0f..100f))
        onNodeWithContentDescription("提高音量").performClick().assertIsNotEnabled()
        volume.assert(hasStateDescription("100%"))

        // 先归零，在不启动播放器的情况下验证跨组单选和静音。
        volume.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }.assert(hasStateDescription("0%"))
        onNodeWithContentDescription("降低音量").assertIsNotEnabled()
        val brook = onNode(hasText("潺潺流溪") and hasClickAction())
        val rain = onNode(hasText("细雨") and hasClickAction())
        brook.performScrollTo().assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        rain.performScrollTo().assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        brook.assertIsNotSelected()
        onNode(hasText("静音") and hasClickAction()).performScrollTo().performClick()
        rain.assertIsNotSelected()
        onNodeWithText("完成").performScrollTo().assertIsDisplayed().performClick()
        Unit
    }
}
