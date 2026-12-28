package com.liulian.writing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun themePreviewsSaveAndPreserveEditorPaper() =
        with(compose) {
            val vm = home()
            runOnIdle { vm.paper.select(PaperKind.Parchment) }
            onNodeWithText("我的").performClick()
            onNodeWithContentDescription("设置").performClick()
            onNodeWithText("字体导入").performScrollTo()
            onNodeWithText("跟随系统").assertIsSelected()
            for (label in listOf("竹青", "杏笺", "霁蓝", "星夜")) {
                onNodeWithText(label).assertIsDisplayed().performClick().assertIsSelected()
            }
            runOnIdle { assertEquals(0, vm.library.theme) }
            captureScreen("theme-picker")
            onNodeWithText("保存").performClick()
            runOnIdle {
                assertEquals(InkTheme.Stars.id, vm.library.theme)
                assertEquals(PaperKind.Parchment, vm.paper.kind)
            }
            val file = File(activity.application.filesDir, "library.json")
            waitUntil(10000) { runCatching { decodeLibrary(file.readText()).theme }.getOrNull() == InkTheme.Stars.id }
            onNodeWithContentDescription("设置").performClick()
            onNodeWithText("星夜").performScrollTo().assertIsSelected()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("书架").performClick()
            captureScreen("theme-night")
        }

    @Test
    fun tintedPaperHasLegibleInkAndButtons() {
        for (theme in listOf(InkTheme.Bamboo, InkTheme.Apricot, InkTheme.Sky, InkTheme.Stars)) {
            val c = theme.colors
            fun checkInk(foreground: Color, background: Color) {
                val a = foreground.luminance()
                val b = background.luminance()
                val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
                assertTrue("${theme.label}: $ratio", ratio >= 4.5f)
            }
            for (paper in listOf(c.background, c.surface, c.surfaceContainer)) {
                checkInk(c.onSurface, paper)
                checkInk(c.onSurfaceVariant, paper)
                checkInk(c.primary, paper)
                checkInk(c.tertiary, paper)
            }
            checkInk(c.onPrimary, c.primary)
            checkInk(c.onTertiary, c.tertiary)
            checkInk(c.onPrimaryContainer, c.primaryContainer)
        }
    }
}
