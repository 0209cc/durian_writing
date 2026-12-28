package com.liulian.writing

import androidx.compose.ui.test.*

// 用工作区里实际的主题按钮切换样式
internal fun WorkspaceTest.checkNightEditor() {
    with(compose) {
        onNodeWithText("我的").performClick()
        onNodeWithText("模型与偏好设置").performScrollTo().performClick()
        onNodeWithText("墨夜").performScrollTo().performClick()
        onNodeWithText("保存").performClick()
        onNodeWithText("书架").performClick()
        onNodeWithText("1 章 · 0 字").performClick()
        onNodeWithText("第一章").performClick()
        val body = onNodeWithContentDescription("章节正文")
        val title = onNodeWithContentDescription("章节标题")
        body.performTextInput("河面升起了雾。")
        title
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
            .assertIsFocused()
            .performTextReplacement("灯火\n初明")
        onNode(isDialog()).assertDoesNotExist()
        body
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
            .assertTextContains("河面升起了雾。")
        title.assertTextContains("灯火 初明")
        title.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        title.assertIsFocused().performTextClearance()
        body.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        title.assertTextContains("灯火 初明")
        onNodeWithContentDescription("返回").performClick()
        onNodeWithContentDescription("灯火 初明的操作").performClick()
        onNodeWithText("修改章节标题").performClick()
        title.assertIsFocused().performTextReplacement("潮声")
        onNode(isDialog()).assertDoesNotExist()
        onNodeWithContentDescription("完成改名").performClick()
        onNodeWithText("潮声").performClick()
        title.assertTextContains("潮声")
        body.assertTextContains("河面升起了雾。")
        Unit
    }
}
