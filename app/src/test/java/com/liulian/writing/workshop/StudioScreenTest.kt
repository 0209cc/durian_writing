package com.liulian.writing

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(label: String, dialog: Boolean = false) =
        with(compose) {
            val dir = java.io.File("build/screens").apply { mkdirs() }
            waitForIdle()
            val image = (if (dialog) onNode(isDialog()) else onRoot()).captureToImage().asAndroidBitmap()
            dir.resolve("$label.png").outputStream().use {
                check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }

    private fun waitText(label: String) =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        }

    private fun start(label: String) =
        with(compose) {
            waitText("书架")
            for (tip in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(tip).performClick()
            }
            onNodeWithText("工作流建书").assertDoesNotExist()
            onNodeWithText("封面工坊").assertDoesNotExist()
            onNodeWithText("创意工坊").performClick()
            onNodeWithText(label).assertIsDisplayed().performClick()
        }

    @Test
    fun protectedSkillDetailsAreReadOnly() =
        with(compose) {
            waitText("书架")
            for (tip in listOf("知道了", "使用轻量模式")) {
                if (onAllNodesWithText(tip).fetchSemanticsNodes().isNotEmpty()) onNodeWithText(tip).performClick()
            }
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("更多创作工具").performClick()
            onNodeWithText("Skill 与 MCP").performClick()
            waitText("中文小说创作")
            onNodeWithText("内置 · 始终启用 · 只读").assertIsDisplayed()
            shot("writing-skill")
            for (doc in protectedSkills) {
                onNodeWithText(doc.name).assert(hasText(doc.description)).performScrollTo().performClick()
                onNode(hasAnyAncestor(isDialog()) and hasText(doc.name)).assertIsDisplayed()
                onNode(hasAnyAncestor(isDialog()) and hasText(doc.description)).assertIsDisplayed()
                onNodeWithText(doc.body.lineSequence().first(), substring = true).assertDoesNotExist()
                onNode(hasAnyAncestor(isDialog()) and hasSetTextAction()).assertDoesNotExist()
                for (action in listOf("编辑", "保存", "删除", "删除配置")) {
                    onNode(hasAnyAncestor(isDialog()) and hasText(action)).assertDoesNotExist()
                }
                if (doc == polishSkill) {
                    shot("skill-summary", true)
                    onNodeWithText("来源与许可").performClick()
                    onNodeWithText("GNU GENERAL PUBLIC LICENSE", substring = true).assertIsDisplayed()
                    onNodeWithText("返回").performClick()
                }
                onNodeWithText("关闭").assertIsDisplayed().performClick()
            }
            onNodeWithText("对白打磨").assert(hasText("按人物身份、动机和潜台词修改对白")).performScrollTo().performClick()
            onNodeWithText("技能正文").performScrollTo().assertIsDisplayed()
            onNodeWithText("取消").performClick()
            Unit
        }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h680dp-xhdpi")
    fun narrowWorkshopKeepsAllNameStylesReachable() =
        with(compose) {
            start("随机名字")
            val refresh = onNodeWithText("换一批").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val custom = onNodeWithText("自定义").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            check(custom.right <= refresh.left)
            for (style in InspirationKind.Name.styles) {
                val tab = onNodeWithText(style).assertIsDisplayed()
                // 小屏幕上也要把预设排在操作按钮上方
                check(tab.fetchSemanticsNode().boundsInRoot.bottom <= minOf(custom.top, refresh.top))
                tab.performClick().assertIsSelected()
            }
            onAllNodesWithText("角色卡").assertCountEquals(6)
            Unit
        }

    @Test
    fun workshopCollectsIntoChosenBookAndRestoresBatch() =
        with(compose) {
            start("随机名字")
            val vm = runOnIdle { androidx.lifecycle.ViewModelProvider(activity)[Notebook::class.java] }
            val other = Book(title = "空山春晓")
            runOnIdle { vm.save(vm.library.copy(books = vm.library.books + other)) }
            onNodeWithContentDescription("切换作品").performClick()
            onNodeWithText(other.title).performClick()
            onNodeWithText("古风女名").performClick()
            shot("workshop")
            onAllNodesWithText("角色卡")[0].performClick()
            val card = runOnIdle {
                check(vm.book.id == other.id && vm.library.books.last().cards.isEmpty())
                vm.book.cards.single().also { check(it.kind == CardKind.Character && it.profile.gender == "女") }
            }
            onNodeWithContentDescription("已收录${card.title}").assertIsNotEnabled()
            onNodeWithText("随机功法").performClick()
            onNodeWithText("心法").performClick()
            onNodeWithText("换一批").performClick()
            onAllNodesWithText("知识库")[0].performClick()
            val note = runOnIdle { vm.book.story.knowledge.single() }
            shot("workshop-arts")
            onNode(hasText("我的") and hasClickAction()).performClick()
            onNode(hasText("创意工坊") and hasClickAction()).performClick()
            onNodeWithText("心法").assertIsSelected()
            onNodeWithContentDescription("已收录${note.title}").assertIsNotEnabled()
            for (label in listOf("随机门派", "随机地名", "随机法宝", "剧情灵感")) {
                onNodeWithText(label).performClick().assertIsSelected()
                onAllNodesWithText("知识库").assertCountEquals(6)
            }
            runOnIdle {
                val library = vm.library
                check(library.collectIdea(other.id, InspirationKind.Name, Inspiration(card.title, "不同设定")) === library)
                check(library.collectIdea("别的书", InspirationKind.Art, Inspiration("试剑", "示例")) === library)
                check(vm.book.chapter.body.isEmpty() && vm.book.story.knowledge.single() == note)
            }
        }

    @Test
    fun studioSettingsHistoryAndCover() =
        with(compose) {
            start("封面工坊")
            onNodeWithText("封面制作器").assertIsDisplayed()
            onNodeWithText("排版").performClick()
            onNodeWithContentDescription("显示书名").performClick()
            onNode(hasSetTextAction() and hasText("封面书名（可换行）")).performTextReplacement("山月来信")
            onNodeWithText("画面").performClick()
            onNodeWithText("排版").performClick()
            shot("studio")
            onNodeWithContentDescription("生图 API 设置").performClick()
            waitText("封面与角色头像")
            shot("api")
            onNodeWithText("保存").performClick()
            onNodeWithText("请填写 HTTPS", substring = true).assertExists()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("排版").assertIsSelected()
            onNodeWithText("保存 / 导出").performClick()
            onNodeWithText("保存到历史").performClick()
            waitText("已保存到本书封面历史")
            onNodeWithText("应用封面").performClick()
            onNodeWithText("应用到本书").performClick()
            waitUntil(20000) { onAllNodesWithText("已应用到", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("返回").performClick()
            onNode(hasText("创意工坊") and hasClickAction()).assertIsSelected()
            onNode(hasText("书架") and hasClickAction()).performClick()
            onNodeWithContentDescription("新建作品").assertIsDisplayed()
            waitUntil(10000) { onAllNodesWithContentDescription("未命名作品的封面").fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(6000)
            shot("shelf")
        }

    @Test
    fun editCoverKeepsDraftWhenReturningFromSettings() =
        with(compose) {
            start("封面工坊")
            onNodeWithText("改图").performClick()
            onNodeWithText("选择参考封面").assertIsDisplayed()
            onNode(hasSetTextAction() and hasText("新书名")).performTextInput("山月来信")
            onNode(hasSetTextAction() and hasText("新作者名")).performTextInput("江迟")
            onNode(hasSetTextAction() and hasText("底图修改要求")).performTextInput("远山换成雨夜的渡口，留一盏渔火。")
            onNodeWithText("配置改图模型").performClick()
            waitText("封面与角色头像")
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("山月来信").assertExists()
            onNodeWithText("江迟").assertExists()
            shot("cover-remix")
            onNodeWithText("沿用当前排版").performClick()
            onNodeWithContentDescription("封面预览，山月来信，江迟").assertIsDisplayed()
            onNodeWithText("底图修改要求").assertDoesNotExist()
            shot("cover-remix-local")
            onNodeWithText("保存排版到工坊").performClick()
            waitText("改图已存入本书历史")
            onNodeWithContentDescription("封面预览，山月来信，江迟").assertIsDisplayed()
            onNodeWithText("画面").assertIsSelected()
            Unit
        }

    @Test
    fun manualWorkflowCreatesBook() =
        with(compose) {
            start("工作流建书")
            waitText("故事灵感")
            onNode(hasSetTextAction() and hasText("故事灵感")).performTextInput("每年冬至，渡口都会多出一封写给未来的信。")
            shot("flow")
            fun next(label: String) {
                onNodeWithText(label).performScrollTo().performClick()
            }
            next("下一步 · 参数")
            next("下一步 · 大纲")
            onNode(hasSetTextAction() and hasText("全书总纲")).performTextInput("摆渡人查明来信的秘密。")
            next("下一步 · 设定")
            next("下一步 · 建书")
            onNode(hasSetTextAction() and hasText("书名")).performTextInput("冬渡")
            next("创建新书")
            waitText("打开作品目录")
            onNodeWithText("打开作品目录").performClick()
            onNodeWithText("冬渡").assertExists()
            Unit
        }
}
