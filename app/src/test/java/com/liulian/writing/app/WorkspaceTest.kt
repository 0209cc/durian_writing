package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
class WorkspaceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun home() =
        with(compose) {
            waitUntil(20000) { onAllNodesWithText("书架").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithText("知道了")
                .fetchSemanticsNodes()
                .ifEmpty { null }
                ?.let { onNodeWithText("知道了").performClick() }
            if (onAllNodesWithText("使用轻量模式").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("使用轻量模式").performClick()
            listOf("书架", "智能体", "创意工坊", "我的").forEach { onNode(hasClickAction() and hasText(it)).assertIsDisplayed() }
            onNode(hasClickAction() and hasText("书架")).assertIsSelected()
            onNodeWithContentDescription("打开侧栏").assertDoesNotExist()
        }

    @Test
    fun renameInEditorAndCatalogWithoutLosingBody() {
        home()
        checkNightEditor()
    }

    @Test
    fun blankModelAndFileActions() =
        with(compose) {
            home()
            onNodeWithText("智能体").performClick()
            onNodeWithText("选择模型").performClick()
            onNodeWithText("V4 Flash").assertDoesNotExist()
            onNodeWithText("GPT-4.1 mini").assertDoesNotExist()
            onNodeWithContentDescription("关闭模型选择").performClick()
            onNodeWithContentDescription("更多创作工具").performClick()
            onNodeWithText("添加附件").assertIsDisplayed()
            Unit
        }

    @Test
    fun editorChatAndShelf() =
        with(compose) {
            home()
            onNodeWithContentDescription("书架选项").performClick()
            listOf("导入作品", "新建文件夹").forEach { onNodeWithText(it).assertIsDisplayed() }
            listOf("更多工具", "工作流建书", "封面工坊", "搜索作品", "DSH 写作助手").forEach {
                onNode(hasAnyAncestor(isDialog()) and hasText(it)).assertDoesNotExist()
            }
            onNodeWithContentDescription("关闭面板").performClick()
            onNodeWithText("智能体").performClick()
            onNodeWithText("续写本章").assertIsDisplayed().performClick()
            onNodeWithText("提示词 · 续写本章").assertIsDisplayed()
            onNodeWithText("续写约", substring = true).assertDoesNotExist()
            onNodeWithContentDescription("进入写作区").performClick()
            onNodeWithText("更多").assertDoesNotExist()
            onNodeWithContentDescription("章节正文").performTextInput("晨雾散去。")
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("提示词 · 续写本章").assertIsDisplayed()
            onNodeWithText("续写约", substring = true).assertDoesNotExist()
            onNode(hasClickAction() and hasText("书架")).performClick()
            onNodeWithText("1 章 · 5 字").assertIsDisplayed()
            onNodeWithContentDescription("新建作品").assertIsEnabled()
            onNodeWithText("1 章 · 5 字").performTouchInput { click(percentOffset(.3f, .35f)) }
            onNodeWithText("章节").assertIsSelected()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("晨雾散去。")
            Unit
        }

    @Test
    fun tabsRestoreStateAndDraft() =
        with(compose) {
            home()
            onNodeWithText("论坛").assertDoesNotExist()
            onNodeWithText("素材").assertDoesNotExist()
            onNodeWithText("智能体").performClick().assertIsSelected()
            onNodeWithText("续写本章").performClick()
            onNodeWithText("提示词 · 续写本章").assertIsDisplayed()
            onNodeWithText("续写约", substring = true).assertDoesNotExist()
            onNodeWithText("我的").performClick()
            onNodeWithText("模型与偏好设置").performClick()
            onNodeWithContentDescription("返回").performClick()
            onNode(hasText("我的") and hasClickAction()).assertIsSelected()
            onNodeWithText("智能体").performClick()
            onNodeWithText("提示词 · 续写本章").assertIsDisplayed()
            onNodeWithText("续写约", substring = true).assertDoesNotExist()
            onNodeWithText("我的").performClick()
            listOf("创作工具箱", "作品目录", "导入作品", "导出作品", "导出当前作品").forEach { onNodeWithText(it).assertDoesNotExist() }
            onNodeWithText("提示词").performScrollTo().assertIsDisplayed()
            onNodeWithText("书架").performClick()
            onNode(hasClickAction() and hasText("书架")).assertIsDisplayed()
            Unit
        }

    @Test
    fun createAndOpenFolderFromShelf() =
        with(compose) {
            home()
            onNodeWithContentDescription("书架选项").performClick()
            onNodeWithText("新建文件夹").performClick()
            onNode(hasSetTextAction()).performTextInput("短篇")
            onNodeWithText("创建").performClick()
            onNodeWithText("短篇").performClick()
            onNodeWithText("文件夹为空").assertIsDisplayed()
            onNodeWithContentDescription("新建作品").assertIsDisplayed().assertIsEnabled()
            onNodeWithContentDescription("返回").performClick()
            onNode(hasClickAction() and hasText("书架")).assertIsDisplayed()
            Unit
        }

    @Test
    fun lockAndReopenChapter() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("章节正文").performTextInput("雾钟敲了两下。")
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("本章定稿").performClick()
            onNodeWithText("确认定稿").performClick()
            onNodeWithText("定稿 · 7 字").assertIsDisplayed()
            onNodeWithText("重新修改").performClick()
            onNodeWithText("确认重新修改").performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("雾钟敲了两下。")
            Unit
        }

    @Test
    fun addMaterialAndSearch() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithText("素材库").performClick()
            onNodeWithContentDescription("添加素材").performClick()
            onNodeWithText("新建文字素材").performClick()
            onNode(hasText("素材标题") and hasSetTextAction()).performTextInput("灯塔")
            onNode(hasText("素材内容") and hasSetTextAction()).performTextInput("白色石墙")
            onNodeWithText("保存素材").performClick()
            onNodeWithText("灯塔").assertIsDisplayed()
            onNode(hasSetTextAction()).performTextInput("潮汐")
            onNodeWithText("灯塔").assertDoesNotExist()
            onNodeWithContentDescription("清空搜索").performClick()
            onNodeWithText("灯塔").assertIsDisplayed()
            Unit
        }

    @Test
    fun editorPromptsReturnToManuscript() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("AI 写作").performClick()
            onNodeWithText("整章审稿").assertIsNotEnabled()
            onNodeWithText("续写正文").performClick()
            onNodeWithContentDescription("写作指令").assertTextContains("请承接本章结尾续写", substring = true)
            onNodeWithContentDescription("选择写作章节").performClick()
            onNodeWithText("第一章").assertIsDisplayed().assertIsSelected().performClick()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithContentDescription("章节正文").assertIsDisplayed()
            Unit
        }

    @Test
    fun sidebarRetainsDraftAndToolGridIsHorizontal() =
        with(compose) {
            home()
            onNodeWithText("智能体").performClick()
            onNodeWithContentDescription("写作指令").performTextClearance()
            onNodeWithContentDescription("语音输入").assertIsDisplayed()
            onNodeWithContentDescription("写作指令").performTextInput("停在港口的船\n没有点灯")
            onNodeWithContentDescription("发送").assertIsDisplayed()
            onNodeWithContentDescription("本书对话").performClick()
            onNodeWithText("开始新对话").assertIsDisplayed().performClick()
            onNodeWithContentDescription("语音输入").assertIsDisplayed()
            onNodeWithContentDescription("更多创作工具").performClick()
            val a = onNodeWithText("添加附件").fetchSemanticsNode().boundsInRoot
            val b = onNode(hasText("素材库") and hasAnyAncestor(isDialog())).fetchSemanticsNode().boundsInRoot
            assertTrue(a.top == b.top && a.right <= b.left)
            onNodeWithText("作品书架").assertDoesNotExist()
            onNodeWithText("本轮上下文").performClick()
            onNodeWithText("切换作品").assertDoesNotExist()
            onNodeWithContentDescription("关闭上下文").performClick()
            onNodeWithContentDescription("本书对话").performClick()
            onNode(hasSetTextAction()).performTextInput("没有点灯")
            onNodeWithText("停在港口的船").performClick()
            onNodeWithContentDescription("写作指令").assertTextContains("没有点灯", substring = true)
            Unit
        }

    @Test
    fun switchChaptersFromEditorSidebar() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithContentDescription("章节目录").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("章节正文").performTextInput("旧码头")
            onNodeWithContentDescription("章节目录").performClick()
            onNodeWithText("新建章节").performClick()
            onNodeWithText("创建并打开").assertDoesNotExist()
            onNodeWithText("第二章").assertIsDisplayed()
            onNodeWithContentDescription("章节正文").performTextInput("雾钟")
            onNodeWithContentDescription("章节目录").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("旧码头")
            onNodeWithContentDescription("章节目录").performClick()
            onNodeWithContentDescription("关闭目录").performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("旧码头")
            Unit
        }

    @Test
    fun combinePromptAndCharacterWithoutChangingTheDraft() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("角色").performClick()
            onNodeWithText("新建角色卡").performClick()
            onNode(hasText("角色名") and hasSetTextAction()).performTextInput("沈岚")
            onNodeWithText("女").performClick()
            onNodeWithContentDescription("藤紫").performClick().assertIsSelected()
            onNode(hasText("角色描述（选填）") and hasSetTextAction()).performScrollTo().performTextInput("不说谎的守灯人")
            onNodeWithText("保存").performScrollTo().performClick()
            onNodeWithText("沈岚").performClick()
            onNodeWithText("角色 · 沈岚").assertIsDisplayed()
            onNodeWithContentDescription("发送").assertIsDisplayed()
            onNodeWithContentDescription("写作指令").performTextReplacement("他回来了")
            onNodeWithContentDescription("写作指令").assertTextEquals("他回来了")
            onNodeWithText("提示词").performClick()
            onNodeWithText("拆解参考小说").performClick()
            onNodeWithText("提示词 · 拆解参考小说").assertIsDisplayed()
            onNodeWithContentDescription("写作指令").assertTextEquals("他回来了")
            onNodeWithText("提示词 · 拆解参考小说").performClick()
            onNodeWithText("提示词 · 拆解参考小说").assertDoesNotExist()
            onNodeWithText("角色 · 沈岚").assertIsDisplayed()
            Unit
        }

    @Test
    fun catalogKeepsTabForChildPagesButReopensOnChapters() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("大纲").performClick()
            onNodeWithText("新建大纲卡").assertIsDisplayed().assertHasClickAction()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            onNodeWithContentDescription("作品选项").performClick()
            onNodeWithText("章节回收站").performScrollTo().performClick()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("大纲").assertIsSelected()
            onNodeWithContentDescription("返回").performClick()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("章节").assertIsSelected()
            onNodeWithText("第一章").assertIsDisplayed()
            Unit
        }

    @Test
    fun browseChapterDetailsFromCatalog() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("情节").performClick()
            onNode(hasSetTextAction()).performTextInput("奇怪的船")
            onNodeWithText("角色").performClick()
            onNodeWithText("记录变化").assertIsDisplayed()
            onNodeWithText("伏笔").performScrollTo().performClick()
            onNodeWithText("埋下伏笔").assertDoesNotExist()
            onNodeWithText("选中正文后点「新建伏笔」").assertIsDisplayed()
            onNodeWithText("情节").performScrollTo().performClick()
            onNode(hasSetTextAction()).assertTextContains("奇怪的船")
            Unit
        }

    @Test
    fun inlineFindAndFormatAreUndoable() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            val body = onNodeWithContentDescription("章节正文")
            body.performTextInput("灯塔\n灯火")
            onNodeWithText("排版").performClick()
            body.assertTextContains("　　灯塔\n\n　　灯火")
            onNodeWithContentDescription("撤销").performClick()
            body.assertTextContains("灯塔\n灯火")
            onNodeWithContentDescription("查找替换").performClick()
            onNodeWithContentDescription("在本章查找").performTextInput("灯")
            onNodeWithText("1 / 2").assertIsDisplayed()
            onNodeWithContentDescription("下一处").performClick()
            onNodeWithText("2 / 2").assertIsDisplayed()
            onNodeWithContentDescription("替换为").performTextInput("渔")
            onNodeWithText("替换").performClick()
            body.assertTextContains("灯塔\n渔火")
            onNodeWithText("全部替换").performClick()
            onNodeWithText("确定").performClick()
            body.assertTextContains("渔塔\n渔火")
            onNodeWithContentDescription("关闭查找").performClick()
            onNodeWithContentDescription("撤销").performClick()
            body.assertTextContains("灯塔\n渔火")
            Unit
        }

    @Test
    fun editorReportsChapterAndSelectionCopiesOnAndroid15() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            val body = onNodeWithContentDescription("章节正文")
            body.performTextInput("春风又绿江南岸")
            val copy = onNodeWithContentDescription("复制")
            fun assertCopy(expected: String, message: String) {
                copy.performClick()
                runOnIdle {
                    val clipboard =
                        checkNotNull(activity.getSystemService(android.content.ClipboardManager::class.java))
                    assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim())
                    assertEquals(message, org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
                }
            }
            assertCopy("春风又绿江南岸", "已复制本章正文")
            body.performTextInputSelection(TextRange(4, 6))
            assertCopy("江南", "已复制选段")
        }

    @Test
    fun replyCopyConfirmsOnlyAfterClipboardWrite() =
        with(compose) {
            home()
            onNodeWithText("智能体").performClick()
            val reply = "山寺在北岸，沈舟必须先过江。"
            runOnIdle {
                val vm = androidx.lifecycle.ViewModelProvider(activity)[Notebook::class.java]
                vm.edit(vm.book.withChat(Chat(messages = listOf(Message(true, "路线？"), Message(false, reply)))))
            }
            val previous = runOnIdle { org.robolectric.shadows.ShadowToast.shownToastCount() }
            onNodeWithContentDescription("复制回复").performClick()
            onNodeWithContentDescription("已复制回复").assertIsDisplayed()
            mainClock.advanceTimeBy(2000)
            onNodeWithContentDescription("复制回复").assertIsDisplayed()
            runOnIdle {
                val clipboard = checkNotNull(activity.getSystemService(android.content.ClipboardManager::class.java))
                assertEquals(reply, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                assertEquals(previous, org.robolectric.shadows.ShadowToast.shownToastCount())
                activity.copyPlainText("", "不应出现")
                assertEquals("没有可复制的内容", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
                assertEquals(reply, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            }
        }

    @Test
    fun workspaceLayoutEditsApplyToEditorAndCanBeRestored() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            val body = onNodeWithContentDescription("章节正文")
            body.performTextInput("春风")
            fun configure() {
                onNodeWithContentDescription("更多操作").performClick()
                onNodeWithText("工作区配置").performClick()
                onNodeWithText("顶部导航栏").assertIsDisplayed()
            }
            configure()
            onNodeWithContentDescription("顶部导航栏：复制").performClick()
            onNodeWithText("左移").performClick()
            onNodeWithContentDescription("顶部导航栏：左移").performClick()
            onNodeWithContentDescription("向左移动").performClick()
            onNodeWithContentDescription("移到键盘工具栏").performClick()
            onNodeWithContentDescription("移除按钮").performClick()
            onNodeWithContentDescription("选择顶部导航栏").performClick()
            onNodeWithText("左移").performClick()
            onNodeWithText("显示快捷短语栏").performClick()
            onNodeWithText("保存").performClick()
            val saved = DeskStore(activity).read()
            assertEquals(DeskLayout.default.top - DeskKey.Copy + DeskKey.Left, saved.top)
            assertEquals(DeskLayout.default.keyboard, saved.keyboard)
            assertFalse(saved.phrases)
            onNodeWithContentDescription("复制").assertDoesNotExist()
            body.performTextInputSelection(TextRange(2))
            onNodeWithContentDescription("左移").performClick()
            body.performTextInput("和")
            body.assertTextContains("春和风")
            configure()
            onNodeWithText("恢复默认").performClick()
            onNodeWithText("恢复默认布局").performClick()
            onNodeWithText("保存").performClick()
            assertEquals(DeskLayout.default, DeskStore(activity).read())
            onNodeWithContentDescription("复制").assertIsDisplayed()
            body.assertTextContains("春和风")
            Unit
        }

    @Test
    fun workspaceEmptyBarsKeepRecoveryPathAndPhrases() =
        with(compose) {
            home()
            val empty = DeskLayout(emptyList(), emptyList(), false)
            DeskStore(activity).write(empty)
            ShortcutStore(activity).write(listOf("落日"))
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithText("落日").assertDoesNotExist()
            onNodeWithContentDescription("撤销").assertDoesNotExist()
            onNodeWithText("排版").assertDoesNotExist()
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("工作区配置").performClick()
            onNodeWithContentDescription("选择键盘工具栏").performClick()
            onNodeWithText("常用标点").performClick()
            onNodeWithText("双引号").performClick()
            onNodeWithText("显示快捷短语栏").performClick()
            onNodeWithText("保存").performClick()
            onNodeWithText("落日").performClick()
            onNodeWithContentDescription("双引号").performClick()
            onNodeWithContentDescription("章节正文").assertTextContains("落日“”")
            assertEquals(empty.copy(keyboard = listOf(DeskKey.Quotes), phrases = true), DeskStore(activity).read())
        }

    @Test
    fun settingsKeepPreferencesButNotEditorWorkspace() =
        with(compose) {
            home()
            onNodeWithText("我的").performClick()
            onNodeWithContentDescription("设置").performClick()
            onNodeWithText("模型与偏好").assertIsDisplayed()
            onNodeWithText("工作区配置", substring = true).assertDoesNotExist()
            onNodeWithText("调整编辑器顶部与键盘工具栏").assertDoesNotExist()
            onNodeWithText("开源许可").assertDoesNotExist()
            onNodeWithText("字体导入").performScrollTo().performClick()
            onNodeWithText("导入本地字体").performScrollTo().assertIsDisplayed()
            onNodeWithText("完成").performScrollTo().performClick()
            onNodeWithText("页面背景", substring = true).assertDoesNotExist()
            onNodeWithText("墨夜").assertExists()
            Unit
        }

    @Test
    fun workspaceDragAndDiscardFromEditor() =
        with(compose) {
            home()
            onNodeWithText("1 章 · 0 字").performClick()
            onNodeWithText("第一章").performClick()
            onNodeWithContentDescription("更多操作").performClick()
            onNodeWithText("工作区配置").performClick()
            val chapter = onNodeWithContentDescription("顶部导航栏：章节目录")
            val copy = onNodeWithContentDescription("顶部导航栏：复制")
            val startX = chapter.fetchSemanticsNode().boundsInRoot.left
            chapter.performTouchInput {
                down(center)
                advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                moveBy(androidx.compose.ui.geometry.Offset(width.toFloat(), 0f))
                up()
            }
            assertEquals(startX, copy.fetchSemanticsNode().boundsInRoot.left, 1f)
            onNodeWithContentDescription("退出工作区配置").performClick()
            onNodeWithText("放弃修改").performClick()
            assertEquals(DeskLayout.default, DeskStore(activity).read())
        }

    @Test
    fun shortcutsPersistAndWrapSelectedText() {
        val store = ShortcutStore(compose.activity)
        store.write(listOf("灯塔", "“”", "小岛"))
        assertEquals(listOf("灯塔", "小岛"), ShortcutStore(compose.activity).read())
        val buffer = EditorBuffer("钟声", TextRange(2, 0))
        buffer.insertShortcut("“”")
        assertEquals("“钟声”", buffer.value.text)
        buffer.insertShortcut("灯塔")
        assertEquals("“钟声”灯塔", buffer.value.text)
        buffer.step(false)
        assertEquals("“钟声”", buffer.value.text)
        buffer.step(false)
        assertEquals(TextRange(2, 0), buffer.value.selection)
    }
}
