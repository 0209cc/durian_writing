package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoryMemoryScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(label: String) =
        with(compose) {
            waitForIdle()
            val image = onRoot().captureToImage().asAndroidBitmap()
            File("build/screens")
                .apply { mkdirs() }
                .resolve("$label.png")
                .outputStream()
                .use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        }

    @Test
    fun shelfCommandsCannotBypassAgentOrMutateWithoutModel() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
                onNodeWithText(tip).performClick()
            val vm = runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
            val novel = memoryExample()
            runOnIdle {
                check(vm.route.key.isBlank())
                vm.save(Library(listOf(novel, Book(title = "风雨桥"))))
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("写作指令").performTextReplacement("清空书架")
            onNodeWithContentDescription("发送").performClick()
            runOnIdle {
                check(!vm.busy && vm.harness.approval == null && vm.book.chat.draft == "清空书架")
                vm.send()
                check(vm.library.books.count { it.onShelf } == 2 && vm.book.id == novel.id)
                check(vm.book.chapters == novel.chapters && vm.book.eligibleHistory("续写").isEmpty())
            }
        }

    private fun openMemory(book: Book): Notebook =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            for (tip in listOf("知道了", "使用轻量模式")) if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty())
                onNodeWithText(tip).performClick()
            val vm = runOnIdle { ViewModelProvider(activity)[Notebook::class.java] }
            runOnIdle { vm.save(Library(listOf(book))) }
            onNodeWithText("创意工坊").performClick()
            onNodeWithText("故事记忆").performScrollTo().performClick()
            onNodeWithText("全书记忆").assertIsSelected()
            vm
        }

    @Test
    fun inspectMemoryInOrderAndFollowRelationship() =
        with(compose) {
            val vm = openMemory(memoryExample())
            onNodeWithText("记忆覆盖 2 / 2 章").assertIsDisplayed()
            onNodeWithText("暮色里", substring = true).assertIsDisplayed()
            onNodeWithText("次晨", substring = true).assertIsDisplayed()
            onNodeWithText("自动提取").assertIsOn()
            shot("story-memory")
            onNodeWithText("自动提取").performClick()
            runOnIdle { check(!vm.book.autoMemory) }
            onNodeWithText("时间线").performClick()
            onNodeWithText("暮色里", substring = true).assertIsDisplayed()
            shot("timeline")
            onNodeWithText("关系图谱").performClick()
            onNodeWithText("结伴寻访旧船主").assertIsDisplayed()
            shot("relationships")
            onNodeWithText("结伴寻访旧船主").performClick()
            onNodeWithText("清除", substring = true).assertDoesNotExist()
            onNodeWithContentDescription("清除本章记忆").performClick()
            onNodeWithText("清除").performClick()
            runOnIdle { check(vm.book.chapter.memory == null && vm.book.chapters.first().validMemory() != null) }
            onNodeWithText("关系图谱").performClick()
            onNodeWithText("互为掩护").assertIsDisplayed()
            Unit
        }

    @Test
    fun browseAllCategoriesAndFilterHistoryWithoutMovingEditor() =
        with(compose) {
            val book = memoryExample().copy(current = 0)
            val vm = openMemory(book)
            // 即使正在编辑开头也能查看后续章节的记忆
            onNodeWithText("次晨", substring = true).assertIsDisplayed()
            for ((category, evidence) in
                listOf(
                    "角色" to "左手受伤",
                    "伏笔" to "信封有一枚鹤印",
                    "世界观" to "夜间禁止渡船",
                    "关系" to "互为掩护",
                )) {
                onNodeWithText(category).performClick().assertIsSelected()
                onAllNodesWithText(evidence, substring = true).onFirst().assertIsDisplayed()
            }
            onNodeWithText("事件").performClick()
            onNodeWithText(book.chapters[1].title).performClick()
            onNodeWithText("本章记忆").assertIsSelected()
            onNodeWithText("次晨", substring = true).assertExists()
            onNodeWithText("暮色里", substring = true).assertDoesNotExist()
            runOnIdle { check(vm.book.chapter.id == book.chapter.id) }
            onNodeWithContentDescription("选择记忆章节").performClick()
            onNodeWithText("1　${book.chapters.first().title}").performClick()
            onNodeWithText("时间线").performClick()
            onNodeWithText("暮色里", substring = true).assertIsDisplayed()
            onNodeWithText("次晨", substring = true).assertDoesNotExist()
            onNodeWithText("关系图谱").performClick()
            onNodeWithText("互为掩护").assertIsDisplayed()
            onNodeWithText("结伴寻访旧船主").assertDoesNotExist()
            onNodeWithText("返回全书").performClick()
            onNodeWithText("结伴寻访旧船主").assertIsDisplayed()
            onNodeWithText("全书记忆").performClick().assertIsSelected()
            runOnIdle { check(vm.book.chapter.id == book.chapter.id && vm.book.chapters == book.chapters) }
        }

    @Test
    fun scanRequiresConfirmationAndRetainsStatusAfterLeavingPage() =
        with(compose) {
            val book = memoryExample()
            val vm = openMemory(book)
            runOnIdle { check(vm.route.key.isBlank()) }
            onNodeWithText("通读全书核查").performClick()
            onNodeWithText("《${book.title}》共 2 章有正文。", substring = true).assertIsDisplayed()
            onNodeWithText("正文、记忆和相关设定将分段发给模型，可能多次计费。", substring = true).assertIsDisplayed()
            onNodeWithText("逐章更新记忆，不改正文。", substring = true).assertIsDisplayed()
            onNodeWithText("取消").performClick()
            onNodeWithText("开始核查").assertDoesNotExist()
            runOnIdle { check(vm.memories.scanState(book) == null && vm.book.chapters == book.chapters) }
            onNodeWithText("通读全书核查").performClick()
            onNodeWithText("开始核查").performClick()
            // 测试环境没有配置模型所以不会发起外部请求
            onNodeWithText("请先配置文本模型", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("返回创意工坊").performClick()
            onNodeWithText("故事记忆").performScrollTo().performClick()
            onNodeWithText("已核查 0 / 2 章").assertIsDisplayed()
            onNodeWithText("请先配置文本模型", substring = true).assertIsDisplayed()
            runOnIdle { check(vm.memories.scanState(book)?.running == false && vm.book.chapters == book.chapters) }
        }

    @Test
    fun findDistantChapterAndReturnToWholeEmptyBook() =
        with(compose) {
            val book = Book(chapters = List(120) { Chapter(title = "远行 ${it + 1}") })
            val vm = openMemory(book)
            onNodeWithText("通读全书核查").assertIsNotEnabled()
            onNodeWithContentDescription("选择记忆章节").performClick()
            onNode(hasSetTextAction()).performTextInput("120")
            onNodeWithText("120　远行 120").performClick()
            onNodeWithText("本章记忆").assertIsSelected()
            onNodeWithText("提取本章记忆").assertIsNotEnabled()
            onNodeWithContentDescription("选择记忆章节").performClick()
            onNodeWithText("查看全书").performClick()
            onNodeWithText("全书记忆").assertIsSelected()
            runOnIdle { check(vm.book.current == book.current) }
        }
}
