package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.lifecycle.ViewModelProvider
import java.io.File

// 等书架出现后再关掉首次启动的提示
internal fun AndroidComposeTestRule<*, MainActivity>.home(): Notebook {
    waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
    for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
        onNodeWithText(tip).performClick()
    return runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
}

internal fun ComposeTestRule.captureScreen(label: String, dialog: Boolean = false) {
    waitForIdle()
    val image = (if (dialog) onNode(isDialog()) else onRoot()).captureToImage().asAndroidBitmap()
    File("build/screens")
        .apply { mkdirs() }
        .resolve("$label.png")
        .outputStream()
        .use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
}
