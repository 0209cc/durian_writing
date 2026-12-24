package com.liulian.writing

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w390dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorTypesettingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun typography() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(tip).performClick()
            }
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("码字设置").performClick()
            onNodeWithText("排版设置").performScrollTo().performClick()
            onNodeWithText("段首缩进两字符").assertIsOn()
            onNodeWithText("光标下方留白").assertExists()
            waitForIdle()
            val image = onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/screens")
                .apply { mkdirs() }
                .resolve("typography.png")
                .outputStream()
                .use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            onNodeWithText("段首缩进两字符").performClick().assertIsOff()
            onNodeWithText("段落空行规则").performClick()
            onNodeWithText("段间不空行").performClick()
            onNodeWithContentDescription("行距 1.55 倍").performClick().assertIsSelected()
            onNodeWithText("完成").performScrollTo().performClick()
            runOnIdle {
                assertEquals(
                    WritingInput(indent = false, doubleBreak = false, linePercent = 155),
                    WritingInputStore(activity).read(),
                )
            }
            Unit
        }
}
