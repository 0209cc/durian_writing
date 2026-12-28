package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.time.LocalDateTime
import java.time.ZoneId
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
class ChapterTrashPageTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun drawerOpensFullPageAndClearOnlyAffectsConfirmedBook() = with(compose) {
        val vm = home()
        onNodeWithText("1 章 · 0 字").performClick()
        val time = LocalDateTime.of(2026, 12, 25, 11, 17, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val other = Book(chapters = listOf(Chapter("d", "他书"))).removeChapter("d")
        val book = runOnIdle {
            val draft = vm.book.copy(
                title = "雾港来信",
                chapters = listOf(Chapter("a", "旧稿", "夜雨。"), Chapter("b", "风过渡口", " 风 \n𠀀。\t雨"), Chapter("c", "留在目录")),
            ).removeChapter("a", now = 0L).removeChapter("b", now = time)
            vm.save(vm.library.copy(books = listOf(draft, other), theme = 1))
            draft
        }
        onNodeWithContentDescription("章节目录").performClick()
        onNodeWithContentDescription("章节回收站").performClick()
        onNodeWithText("章节回收站").assertIsDisplayed()
        onNode(isDialog()).assertDoesNotExist()
        onNodeWithText("留在目录").assertDoesNotExist()
        onNodeWithText("章节字数：4字").assertIsDisplayed()
        onNodeWithText("回收时间：2026.12.25 11:17:05").assertIsDisplayed()
        onNodeWithText("回收时间：未记录").assertIsDisplayed()
        captureScreen("chapter-trash")
        runOnIdle { vm.save(vm.library.copy(theme = 2)) }
        captureScreen("chapter-trash-night")
        onNodeWithContentDescription("全部删除").performClick()
        onNodeWithText("删除回收站中的全部 2 章？").assertIsDisplayed()
        onNodeWithText("取消").performClick()
        runOnIdle { assertEquals(book, vm.book) }
        onNodeWithContentDescription("全部删除").performClick()
        onNodeWithText("确认删除").performClick()
        onNodeWithText("暂无删除的章节").assertIsDisplayed()
        onNodeWithContentDescription("全部删除").assertIsNotEnabled()
        runOnIdle { assertEquals(listOf(book.copy(removed = emptyList()), other), vm.library.books) }
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("留在目录").assertIsDisplayed()
        Unit
    }
}
