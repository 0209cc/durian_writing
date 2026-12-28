package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
class AtlasScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun previewOnlySavesAfterConfirmationAndOpensSelection() = with(compose) {
        val vm = home()
        val store = runOnIdle { AtlasStore(activity.filesDir, vm.book.id) }
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("地图绘制").performClick()
        waitUntil(15000) { onAllNodesWithText("绘制第一幅地图").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("绘制第一幅地图").performClick()
        fun ready(description: String) = waitUntil(15000) {
            onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
        }
        ready("山河地图预览，横幅")
        onNodeWithText("山河").assertIsSelected()
        captureScreen("atlas-preview", true)
        onNodeWithText("换一张").performScrollTo().performClick()
        onNodeWithText("疆域").performScrollTo().performClick()
        onNodeWithText("方幅").performScrollTo().performClick()
        ready("疆域地图预览，方幅")
        assertTrue(store.list().maps.isEmpty())
        onNodeWithText("使用此图并编辑").performScrollTo().performClick()
        ready("图纸与导出")
        onNodeWithText("选择").assertIsSelected()
        val map = store.list().maps.single()
        assertEquals(AtlasPaper.Square, map.paper)
        assertEquals("九州疆域图", map.name)
        assertTrue(map.marks.any { it.tool == AtlasTool.Land })
        captureScreen("atlas-edit")
        onNodeWithContentDescription("返回图册").performClick()
        onNodeWithText(map.name).performClick()
        ready("图纸与导出")
        onNodeWithText("选择").assertIsSelected()
        Unit
    }
}
