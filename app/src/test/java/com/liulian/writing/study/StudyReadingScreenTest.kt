package com.liulian.writing

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h720dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudyReadingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val book = Book(
        title = "雾江夜行",
        chapters = listOf(
            Chapter(title = "第一章 渡口", body = "昨夜，最后一班船空着回来。"),
            Chapter(title = "第二章 钟声", body = "钟响第三声，岸边的灯灭了。"),
            Chapter(title = "第三章 暗潮"),
        ),
        current = 1,
    )

    @Test
    fun batchesAreReadableBeforeTheReportIsReady() = with(compose) {
        val vm = home()
        runOnIdle { vm.save(vm.library.copy(theme = 2)) }
        onNodeWithText("创意工坊").performClick()
        onNodeWithText("AI 拆书").performClick()
        val session = runOnIdle { ViewModelProvider(activity)[StudySession::class.java] }
        waitUntil(15000) { session.reader.ready }
        val plan = planStudy(book, 1, 2, 32000)
        val raw = "# 渡口研读笔记\n### 开篇悬念\n- **反常细节**：末班船空着回来，船头却亮着灯。\n> 先写结果，再让读者追问原因。"
        runOnIdle {
            session.select(book)
            session.plan = plan
            session.work("正文 1/2 · 1 · 第一章 渡口", analysis = true) { awaitCancellation() }
        }
        onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0f, 0f..1f))).assertIsDisplayed()
        runOnIdle {
            session.notes.add(StudyPart(session.status, raw))
            session.done = 1
            session.status = "正文 2/2 · 2 · 第二章 钟声"
        }
        onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(1f / plan.calls, 0f..1f))).assertIsDisplayed()
        onNodeWithText("第二章 钟声").assertIsDisplayed()
        onNodeWithText("渡口研读笔记").assertIsDisplayed()
        onNodeWithText("开篇悬念").assertIsDisplayed()
        onNodeWithText("反常细节：", substring = true).assertExists()
        onNodeWithText("###", substring = true).assertDoesNotExist()
        captureScreen("study-progress-night")
        onNodeWithText("取消").performClick()
        waitUntil(10000) { session.task == null }
        onNodeWithText("已取消，已完成的批次仍可保存").assertIsDisplayed()
        runOnIdle { check(!session.analyzing && session.reportBook().chapter.body == raw) }
    }

    @Test
    fun previewTurnsAndJumpsWithoutSwitchingTheDraft() = with(compose) {
        val vm = home()
        runOnIdle { vm.save(Library(books = listOf(book), theme = 2)) }
        onNodeWithText("智能体").performClick()
        onNodeWithContentDescription("进入写作区").performClick()
        onNodeWithContentDescription("更多操作").performClick()
        onNodeWithText("书籍预览").performClick()
        fun awaitPage(text: String) {
            waitUntil(15000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }
        awaitPage("钟响第三声")
        onNodeWithText("2/3").assertIsDisplayed()
        onNodeWithText("换书源").assertDoesNotExist()
        onNodeWithText("拆解本章").assertDoesNotExist()
        captureScreen("editor-reader-night", true)
        onNodeWithTag("reading-leaf").performTouchInput { swipeLeft() }
        awaitPage("暂无正文")
        onNodeWithText("3/3").assertIsDisplayed()
        onNodeWithTag("reading-leaf").performTouchInput { click() }
        onNodeWithText("书籍目录").assertIsDisplayed()
        onNodeWithText("渡口", substring = true).performScrollTo().performClick()
        awaitPage("最后一班船")
        onNodeWithText("1/3").assertIsDisplayed()
        onNodeWithContentDescription("关闭预览").performClick()
        onNodeWithContentDescription("章节正文").assertTextContains(book.chapter.body)
        runOnIdle { check(vm.book.current == 1 && vm.book.chapters == book.chapters) }
    }
}
