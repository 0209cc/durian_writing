package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w390dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorTypesettingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun openTypesetting(body: String = "") = with(compose) {
        home()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        if (body.isNotEmpty()) onNodeWithContentDescription("章节正文").performTextInput(body)
        onNodeWithContentDescription("更多操作").performClick()
        onNodeWithText("码字设置").performClick()
        onNodeWithText("排版设置").performScrollTo().performClick()
    }

    @Test
    fun dragPreviewsTheManuscriptAndOnlyReleaseSaves() = with(compose) {
        openTypesetting(
            "天色刚亮，渡口的老船工已经收好了缆绳。白雾里露出一盏灯，灯下站着一个撑伞的人。\n" +
                "林舟认得那把伞。他快步走下石阶，听见有人隔着水面喊他的名字。\n" +
                "船靠了岸。来人把一封信放在他手上，信纸上还留着淡淡的墨香。",
        )
        val slider = onNodeWithContentDescription("编辑区域宽度").performScrollTo()
        val body = onNodeWithContentDescription("章节正文")
        val original = body.fetchSemanticsNode().size.width
        val position = slider.fetchSemanticsNode().boundsInRoot
        fun saved() = runOnIdle { WritingInputStore(activity).read().widthPercent }
        fun drag() {
            slider.performTouchInput {
                down(percentOffset(.7f, .5f))
                moveTo(percentOffset(.5f, .5f))
                moveTo(percentOffset(.2f, .5f))
            }
            slider.assertIsDisplayed()
            onNodeWithText("排版设置").assertDoesNotExist()
            onNodeWithContentDescription("行距").assertDoesNotExist()
            onNodeWithText("完成").assertDoesNotExist()
            assertEquals(position, slider.fetchSemanticsNode().boundsInRoot)
            assertTrue(body.fetchSemanticsNode().size.width < original)
            assertEquals(88, saved())
        }

        drag()
        slider.performTouchInput { cancel() }
        onNodeWithText("排版设置").assertExists()
        slider.assert(hasStateDescription("88%"))
        assertEquals(original, body.fetchSemanticsNode().size.width)
        assertEquals(88, saved())

        drag()
        val width = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current.toInt()
        slider.assert(hasStateDescription("$width%"))
        captureScreen("typography-drag", true)
        // captureScreen 只截到透明的弹层；将同一时刻的编辑器补在它下面。
        val file = File("build/screens/typography-drag.png")
        val overlay = checkNotNull(BitmapFactory.decodeFile(file.path))
        val image = Bitmap.createBitmap(overlay.width, overlay.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        runOnIdle { activity.window.decorView.draw(canvas) }
        canvas.drawBitmap(overlay, 0f, 0f, null)
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }

        slider.performTouchInput { up() }
        onNodeWithText("排版设置").assertExists()
        onNodeWithContentDescription("行距").assertExists()
        onNodeWithText("完成").assertExists()
        assertEquals(position, slider.fetchSemanticsNode().boundsInRoot)
        assertEquals(width, saved())
        assertTrue(body.fetchSemanticsNode().size.width < original)
    }

    @Test
    fun typography() = with(compose) {
        openTypesetting()
        onNodeWithText("段首缩进两字符").assertIsOn()
        onNodeWithText("光标下方留白").assertExists()
        captureScreen("typography", dialog = true)

        fun adjust(title: String, original: ProgressBarRangeInfo, target: Float, expected: String) {
            onNodeWithContentDescription(title)
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .assertRangeInfoEquals(original)
                .performSemanticsAction(SemanticsActions.SetProgress) { it(target) }
                .assert(hasStateDescription(expected))
        }
        adjust("行距", ProgressBarRangeInfo(150f, 120f..260f, 27), 154f, "1.55 倍")
        adjust("段间距", ProgressBarRangeInfo(100f, 100f..250f, 29), 125f, "1.25 倍")
        adjust("编辑区域宽度", ProgressBarRangeInfo(88f, 60f..100f, 39), 87f, "87%")
        adjust("顶部边距", ProgressBarRangeInfo(0f, 0f..64f, 63), 1f, "1 dp")
        adjust("光标下方留白", ProgressBarRangeInfo(25f, 0f..70f, 13), 70f, "70%")
        onNodeWithText("段首缩进两字符").performScrollTo().performClick().assertIsOff()
        onNodeWithText("段落空行规则").performScrollTo().performClick()
        onNodeWithText("段间不空行").performClick()
        onNodeWithText("完成").performScrollTo().performClick()
        runOnIdle {
            assertEquals(
                WritingInput(
                    indent = false,
                    doubleBreak = false,
                    linePercent = 155,
                    paragraphPercent = 125,
                    widthPercent = 87,
                    topDp = 1,
                    belowPercent = 70,
                ),
                WritingInputStore(activity).read(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w800dp-h340dp-land-night-xhdpi")
    fun compactSheetScrollsVerticallyAndAdjustsHorizontally() = with(compose) {
        openTypesetting()
        val slider = onNodeWithContentDescription("顶部边距").performScrollTo().assertIsDisplayed()
        slider.assertHeightIsAtLeast(48.dp)
        val before = slider.fetchSemanticsNode().boundsInRoot
        // 滑条语义边界会向轨道两侧延伸；从内部起手，避免在弹层外沿发出手势。
        slider.performTouchInput { swipe(percentOffset(.1f, .5f), percentOffset(.9f, .5f)) }
        val right = runOnIdle { WritingInputStore(activity).read().topDp }
        assertTrue("右滑后顶部边距为 $right dp", right in 1..64)
        assertEquals(before, slider.fetchSemanticsNode().boundsInRoot)
        slider.performTouchInput { swipe(percentOffset(.9f, .5f), percentOffset(.1f, .5f)) }
        val left = runOnIdle { WritingInputStore(activity).read().topDp }
        assertTrue("左滑后顶部边距由 $right 变为 $left dp", left in 0 until right)
        onNodeWithText("删除缩进规则").performScrollTo().assertIsDisplayed()
        onNodeWithText("完成").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithContentDescription("顶部边距").assertDoesNotExist()
        Unit
    }
}
