package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChapterContextScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun linksStayInTheirOwnConversationAndNeverChangeTheWritingTarget() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (label in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(label).performClick()
            }
            val book =
                Book(
                    title = "潮声来信",
                    current = 2,
                    chapters =
                        listOf(
                            Chapter("a", "雾中渡口", "潮水没过了石阶。".repeat(320)),
                            Chapter("b", "一封旧信", "纸背有一幅地图。".repeat(270)),
                            Chapter("c", "夜航", "风里的灯笼晃了晃。".repeat(130)),
                            Chapter("d", "海上的灯塔", "旧灯塔又亮了。".repeat(180)),
                            Chapter("e", "归途"),
                        ),
                    chats = listOf(Chat(draft = "核对前后的线索")),
                )
            val other = book.copy(id = uid(), title = "另一本书") // 刻意让不同的书共用相同的章节和对话编号
            val vm = runOnIdle {
                ViewModelProvider(activity)[Notebook::class.java].also { it.save(Library(listOf(book, other))) }
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("更多创作工具").performClick()
            onNodeWithText("关联章节").performClick()
            onNodeWithText("归途").assertIsNotEnabled()
            onNodeWithText("海上的灯塔").performClick().assertIsOn()
            onNodeWithText("雾中渡口").performClick().assertIsOn()
            onNodeWithText("一封旧信").performClick().assertIsOn()
            onNode(hasText("夜航") and isToggleable()).assertIsOff()
            onNodeWithText("完成（3/12）").assertIsDisplayed()
            val bitmap = runOnIdle {
                val decor = ShadowDialog.getLatestDialog().window!!.decorView
                Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888).also {
                    val canvas = Canvas(it)
                    activity.window.decorView.draw(canvas)
                    decor.draw(canvas)
                }
            }
            File(File("build/screens").apply { mkdirs() }, "chapters.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            onNodeWithText("完成（3/12）").performClick()
            val summary = onNodeWithText("已关联 3 章 · 将发送后文")
            summary.assertIsDisplayed().performClick()
            onNodeWithText("一封旧信").performClick().assertIsOff()
            onNodeWithContentDescription("取消关联选择").performClick()
            summary.assertIsDisplayed()
            runOnIdle {
                assertEquals(listOf("a", "b", "d"), vm.book.chat.chapterIds)
                assertEquals("c", vm.book.chapter.id)
                assertEquals(book.chat.draft, vm.book.chat.draft)
                val active = vm.book
                vm.save(vm.library.select(other))
                vm.linkChapters(active, listOf("b"))
                assertTrue(vm.book.chat.chapterIds.isEmpty())
                vm.save(vm.library.select(active))
                vm.retry(Message(true, "重试", contextIds = listOf("b")))
                assertNotEquals(active.chat.id, vm.book.chat.id)
                assertEquals(active.chat.chapterIds, vm.book.chat.chapterIds)
                assertEquals("重试", vm.book.chat.draft)
            }
            summary.performClick()
            onNodeWithText("清空").performClick()
            onNodeWithText("完成（0/12）").performClick()
            summary.assertDoesNotExist()
            onNodeWithContentDescription("本书对话").performClick()
            onNodeWithText(book.chat.draft).performClick()
            summary.assertIsDisplayed()
            onNodeWithContentDescription("清除关联章节").performClick()
            runOnIdle {
                assertEquals(book.chat, vm.book.chat)
                assertEquals(book.chapter, vm.book.chapter)
            }
        }
}
