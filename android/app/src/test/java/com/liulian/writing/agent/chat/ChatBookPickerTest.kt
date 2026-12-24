package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ChatBookSelectionTest {
    @Test
    fun searchesLiveBooksAndRejectsStaleOrLockedSelections() {
        val a = Book(title = "雪夜")
        val b = Book(title = "雪夜", folder = "Winter")
        val gone = Book(title = "雪山", trash = true)
        val shelf = Library(books = listOf(a, b, gone))
        assertEquals(listOf(a, b), shelf.chatBooks(" 雪 "))
        assertEquals(listOf(b), shelf.chatBooks("winter"))
        assertSame(shelf, shelf.selectChatBook(a.id, false))
        assertSame(shelf, shelf.selectChatBook(b.id, true))
        assertSame(shelf, shelf.selectChatBook(gone.id, false))
        assertSame(shelf, shelf.selectChatBook("missing", false))
        val changed = b.withChat(b.chat.copy(draft = "刚改的草稿"))
        val latest = shelf.copy(books = listOf(a, changed, gone))
        val selected = latest.selectChatBook(b.id, false)
        assertSame(changed, selected.book)
        assertEquals(latest, selected.selectChatBook(a.id, false))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w320dp-h720dp-xhdpi")
class ChatBookPickerTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun switchFromChatKeepsEachManuscriptAndDraftSeparate() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
            // 即使编号相同也不能把旧附件或写入确认框带到别的书里
            val a =
                Book(
                    title = "停在港口的最后一艘未曾启航的白帆船",
                    chapters = listOf(Chapter(title = "序"), Chapter("ch", "旧码头")),
                    current = 1,
                    chats = listOf(Chat("chat", draft = "旧稿", files = listOf(ChatFile("船.txt", "木船")))),
                )
            val b =
                Book(
                    title = "春晓",
                    folder = "短篇",
                    chapters = listOf(Chapter("ch", "新月")),
                    chats = listOf(Chat("chat", messages = listOf(Message(false, "试稿如下。\n【小说正文】\n第一章 新月\n月落\n【正文结束】\n这里留下悬念。")), draft = "新稿")),
                    autoMemory = false,
                )
            val vm = runOnIdle {
                ViewModelProvider(activity)[Notebook::class.java].also { it.save(Library(books = listOf(a, b))) }
            }
            onNodeWithText("智能体").performClick()
            val picker = onNodeWithContentDescription("切换作品")
            picker.assertIsDisplayed().assertTextContains(a.title).performClick()
            onNode(hasText(a.title) and isSelected()).assertIsDisplayed()
            val search = onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
            search.performTextInput("荒野")
            onNodeWithText("没有匹配的作品", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("清空搜索").performClick()
            search.performTextInput("短篇")
            onNodeWithText(b.title).performClick()
            picker.assertTextContains(b.title)
            onNodeWithText("新月").assertIsDisplayed()
            onNodeWithText("船.txt").assertDoesNotExist()
            onNodeWithContentDescription("写作指令").assertTextContains("新稿").performTextReplacement("改稿")
            onNodeWithText("写入作品", substring = true).performClick()
            onNodeWithText("写入《春晓》").assertIsDisplayed()
            runOnIdle { vm.save(vm.library.selectChatBook(a.id, vm.busy)) }
            onNodeWithText("追加正文").assertDoesNotExist()
            onNodeWithText("旧码头").assertIsDisplayed()
            onNodeWithText("船.txt").assertIsDisplayed()
            onNodeWithContentDescription("写作指令").assertTextContains("旧稿")
            picker.performClick()
            onNodeWithText(b.title).performClick()
            onNodeWithContentDescription("写作指令").assertTextContains("改稿")
            onNodeWithText("追加正文").performScrollTo().performClick()
            onNodeWithText("确认追加").performClick()
            runOnIdle {
                assertEquals(b.id, vm.book.id)
                assertEquals("月落", vm.book.chapter.body)
                assertEquals(a, vm.library.books.single { it.id == a.id })
            }
        }
}
