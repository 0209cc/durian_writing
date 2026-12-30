package com.liulian.writing

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class DraftPolicyTest {
    @Test fun fullEditIsBoundToTheOriginalDraftAndBackedUp() = runBlocking {
        val base = Book(chapters = listOf(Chapter(title = "第一章", body = "旧稿")))
        val args = JSONObject().put("mode", "替换正文").put("text", "新稿")
        for (policy in DraftAccess.entries) {
            var current = base
            val desk = AgentDesk(base, { current }, {}, {}, { book, _ -> current = book }, policy) { error("unused") }
            val reply = desk.invoke("mcp_write_book", args) { error("不应弹窗") }
            if (policy == DraftAccess.Full) {
                assertTrue(JSONObject(reply).has("result"))
                assertEquals("新稿", current.chapter.body)
                assertEquals("旧稿", current.chapter.revision.versions.single().body)
                assertTrue(JSONObject(desk.invoke("mcp_write_book", args) { false }).has("error"))
            } else {
                assertTrue(JSONObject(reply).has("error"))
                assertEquals(base, current)
            }
        }
        val locked = base.copy(chapters = listOf(base.chapter.copy(finalized = true)))
        for (source in listOf(base, locked)) {
            val desk = AgentDesk(source, { locked }, {}, {}, { _, _ -> error("不得修改") }, DraftAccess.Full) { "" }
            assertTrue(JSONObject(desk.invoke("mcp_write_book", args) { false }).has("error"))
        }
    }

    @Test fun dateBoundsAndDistinctToolMarks() {
        val today = LocalDate.of(2026, 2, 15)
        val leap = LocalDate.of(2004, 2, 29)
        assertEquals(LocalDate.of(2005, 2, 28), leap.changeBirthday(2005, 2, 29, today))
        assertEquals(today, leap.changeBirthday(2026, 3, 1, today))
        val tools = listOf("web_search", "word_repetition", "character_index", "read_web", "todo_write", "write_book", "subagent")
        assertEquals(tools.size, tools.map { stepIcon(stepTitle("MCP · $it")) }.distinct().size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Workspace43Test {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun engineUsesOneConsole() = with(compose) {
        val vm = home()
        onNodeWithText("我的").performClick()
        onNodeWithText("本机引擎").performScrollTo().performClick()
        onNodeWithText("日志").performScrollTo().assertIsDisplayed()
        for (removed in listOf("更换或重装环境", "直接运行", "使用轻量模式", "重新安装", "离线诊断"))
            onNodeWithText(removed, substring = true).assertDoesNotExist()
        assertTrue(vm.harness.logs.isEmpty())
        onNodeWithText("暂无日志").assertIsDisplayed()
        onNodeWithContentDescription("复制日志").assertIsNotEnabled()
        onNodeWithContentDescription("分享日志").assertIsNotEnabled()
        onNodeWithText("运行环境").performScrollTo().assertIsDisplayed()
        onNodeWithText("tawcroot · Linux").performScrollTo().assertIsDisplayed().assertHasNoClickAction()
        onNodeWithText("Ubuntu $ubuntuVersion · Node $nodeVersion").performScrollTo().assertIsDisplayed()
        onNodeWithText("Android ${android.os.Build.VERSION.RELEASE} · ", substring = true).performScrollTo().assertIsDisplayed()
        captureScreen("engine-console")
    }

    @Test fun consoleFollowsLiveOutputUntilScrolledBack(): Unit = with(compose) {
        val vm = home()
        onNodeWithText("我的").performClick()
        onNodeWithText("本机引擎").performScrollTo().performClick()
        val console = vm.harness.console
        runOnIdle {
            repeat(50) { console.append("stdout │ row $it") }
            console.append("$ /opt/node/bin/node --version")
            console.append("stdout │ v$nodeVersion")
            console.append("[exit 0]")
            console.append("stderr │ Warning: deprecated option")
            console.append("stderr │ Error: ENOENT /root/config")
            console.append("stderr │     at run (/root/agent.mjs:16:11)")
        }
        onNodeWithText("运行环境").performScrollTo()
        onNodeWithText("stderr │ Error: ENOENT /root/config").assertIsDisplayed()
        onNodeWithContentDescription("分享日志").assertIsEnabled()
        onNodeWithContentDescription("复制日志").assertIsEnabled()
        captureScreen("engine-console-colors")
        onNode(hasScrollToIndexAction()).performScrollToIndex(34)
        onNodeWithContentDescription("回到最新日志").assertIsDisplayed()
        runOnIdle { console.append("[exit 1]") }
        onNodeWithText("[exit 1]").assertDoesNotExist()
        onNodeWithContentDescription("回到最新日志").performClick()
        onNodeWithText("[exit 1]").assertIsDisplayed()
        runOnIdle { repeat(40) { console.append("stdout │ update $it") } }
        onNodeWithText("stdout │ update 39").assertIsDisplayed()
    }

    @Test fun settingsPermissionAndServiceAreIndependent() = with(compose) {
        val vm = home()
        onNodeWithText("我的").performClick()
        onNodeWithContentDescription("设置").performClick()
        captureScreen("preferences")
        onNodeWithText("工作区设置").performClick()
        onNodeWithText("完整修改").performScrollTo().performClick()
        captureScreen("permissions", true)
        onNodeWithText("应用到本书").performScrollTo().performClick()
        onNodeWithText("允许修改").performClick()
        runOnIdle {
            val saved = WritingWorkspace(activity)
            assertEquals(DraftAccess.Full, saved.options(vm.book.id).access)
            assertEquals(DraftAccess.Ask, saved.options("其他书").access)
        }
        onNodeWithText("联网搜索").performClick()
        waitUntil(5000) { onAllNodesWithText("允许联网搜索").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("允许联网搜索").performClick()
        onNodeWithText("学术文献", substring = true).assertDoesNotExist()
        onNodeWithText("DeepSeek 联网搜索").assertExists()
        onNodeWithText("SearXNG 网页搜索").performClick()
        onNodeWithText("保存搜索设置").assertIsNotEnabled()
        onNodeWithText("中文维基百科").performScrollTo().performClick()
        captureScreen("search-settings", true)
        onNodeWithText("保存搜索设置").performScrollTo().performClick()
        waitUntil(5000) { onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
        onNodeWithText("内置插件").performClick()
        onNodeWithText("人物出场索引").performClick()
        onNodeWithText("完成").performScrollTo().performClick()
        onNodeWithText("触控反馈").performScrollTo().performClick()
        runOnIdle {
            val saved = WritingWorkspace(activity)
            check(!saved.haptics && saved.repetition && !saved.characters && saved.search)
        }
        onNodeWithText("环境音").performScrollTo().performClick()
        onNodeWithText("自然录音").assertIsDisplayed()
        captureScreen("ambient", true)
        Unit
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-night-xhdpi")
    fun birthdayShowsInThemeAndCommitsOnlyOnAccept() = with(compose) {
        val vm = home()
        runOnIdle { vm.save(vm.library.copy(birthday = "2004-02-29")) }
        onNodeWithText("我的").performClick()
        onNodeWithText("本地作者").performClick()
        onNodeWithText("生日").performScrollTo().performClick()
        onNodeWithText("2005年").performClick()
        onNodeWithText("28日").assertIsSelected()
        captureScreen("birthday", true)
        onNodeWithText("取消").performClick()
        onNodeWithText("2004-02-29").assertExists()
        onNodeWithText("生日").performClick()
        onNodeWithText("2005年").performClick()
        onNodeWithText("确定").performClick()
        onNodeWithText("2005-02-28").assertExists()
        onNodeWithText("保存").performClick()
        runOnIdle { assertEquals("2005-02-28", vm.library.birthday) }
    }

    @Test fun deviceDefinitionsAndChatSteps() = with(compose) {
        val vm = home()
        val book = runOnIdle { vm.book }
        val shelf = ShelfTools({ vm.library }) { _, _ -> error("不可写") }
        val desk = AgentDesk(book, { book }, {}, {}, { _, _ -> error("不可写") }, DraftAccess.Read) { "" }
        val device = DeviceTools(activity, book, null, "", "", "", shelf, desk, DeskOptions(DraftAccess.Read),
            WritingPlugins(book, characters = false, search = false))
        val names = device.definitions.map { it.getString("name") }
        assertTrue("mcp_list_books" in names && "mcp_word_repetition" in names)
        for (name in listOf("mcp_write_book", "mcp_trash_books", "mcp_restore_books", "mcp_character_index", "mcp_web_search")) {
            assertFalse(name in names)
            assertTrue(JSONObject(runBlocking { device.invoke(name, JSONObject()) { error("不应弹窗") } }).has("error"))
        }
        val steps = listOf("更新任务清单", "查阅第 1 章", "使用技能 · 人物小传", "MCP · web_search", "MCP · character_index", "MCP · word_repetition")
        val chat = Chat(messages = listOf(Message(true, "核对阿岚的出场和称谓。"), Message(false, "阿岚在第一章首次登场。", steps)))
        runOnIdle { vm.edit(book.withChat(chat)) }
        onNodeWithText("智能体").performClick()
        onNodeWithText("统计人物出场").assertIsDisplayed()
        captureScreen("agent-tools")
        Unit
    }
}
