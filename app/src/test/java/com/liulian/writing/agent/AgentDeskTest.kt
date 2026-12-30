package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentDeskTest {
    @get:Rule val folder = TemporaryFolder()
    private val model = Route(model = "test")
    private val source by lazy { File("src/main/assets/agent.js").readText() }
    private val book = Book(title = "雾江夜行", notes = "未授权的资料")

    private fun call(tool: String, data: String) =
        JSONObject()
            .put(
                "choices",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("finish_reason", "tool_calls")
                            .put(
                                "message",
                                JSONObject()
                                    .put("role", "assistant")
                                    .put("content", "先核对线索。")
                                    .put(
                                        "tool_calls",
                                        JSONArray()
                                            .put(
                                                JSONObject()
                                                    .put("type", "function")
                                                    .put("id", "call_$tool")
                                                    .put(
                                                        "function",
                                                        JSONObject().put("name", tool).put("arguments", data),
                                                    )
                                            ),
                                    ),
                            )
                    ),
            )
            .toString()

    private val end = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"已核对。"}}]}"""
    private val plan = """{"todos":[{"content":"核对线索","status":"in_progress"}]}"""
    private val write = """{"mode":"追加正文","text":"檐下的灯亮了。"}"""

    @Test
    fun actualToolLoopWithConfirmationThenChildFollowUp() = runBlocking {
        var current = book
        val states = mutableListOf<AgentThread>()
        var tasks = emptyList<AgentTask>()
        var approved = 0
        val desk =
            AgentDesk(book, { current }, { tasks = it }, { states += it }, { next, _ -> current = next }) { "船灯应在渡口。" }
        val input =
            JSONObject(book.agentInput(model, "", "委派并追加")).put("remote", JSONArray(agentDefinitions)).toString()
        var round = 0
        val logs = mutableListOf<String>()
        val answer =
            runDsh(
                source,
                input,
                { logs += it },
                mcp = { raw ->
                    val tool = JSONObject(raw)
                    desk.invoke(tool.getString("name"), tool.getJSONObject("args")) {
                        approved++
                        true
                    }
                },
            ) { raw ->
                when (round++) {
                    0 -> call("mcp_todo_write", plan)
                    1 -> call("mcp_subagent", """{"name":"情节编辑","prompt":"查船灯"}""")
                    2 -> {
                        check("船灯应在渡口" in raw)
                        call("mcp_write_book", write)
                    }
                    else -> {
                        check("已写入" in raw)
                        end
                    }
                }
            }
        assertEquals("已核对。", answer)
        assertEquals(2, approved)
        assertEquals("檐下的灯亮了。", current.chapter.body)
        assertEquals("核对线索", tasks.single().content)
        assertEquals(listOf(true, false), states.map { it.running })
        assertEquals(3, logs.size)
        val child = states.last().let { it.copy(lines = it.lines + AgentLine(true, "依据呢？")) }
        val result =
            runDsh(source, child.followUpInput(model), {}) { raw ->
                check("船灯应在渡口" in raw && "依据呢" in raw && "未授权的资料" !in raw && "mcp_write_book" !in raw)
                end
            }
        assertEquals("已核对。", result)
    }

    @Test
    fun renameSecondChapterFromFirstThroughToolLoopAndReopenLibrary() = runBlocking {
        val prompt = "帮我第二章添加一个章节名"
        val second = Chapter(title = "第二章", body = "后文原稿不可见", summary = "后文摘要不可见", memo = "私人批注")
        val original = book.copy(chapters = book.chapters + second).withChat(Chat(draft = prompt))
        val file = folder.newFile("library.json")
        var library = Library(listOf(original.submitted(emptyList())))
        file.writeText(library.encode())
        var approvals = 0
        val desk = AgentDesk(original, { library.book }, {}, {}, { next, receipt ->
            val details = bookChanges(library.book, next, receipt)
            assertTrue("- 第二章\n+ 第二章 夜渡" in details)
            assertFalse(second.body in details)
            library = library.recordEdit(next)
            file.writeText(library.encode())
        }) { error("不应委派") }
        val input = JSONObject(original.agentInput(model, "", prompt))
            .put("remote", JSONArray(agentDefinitionsFor(DraftAccess.Ask)))
        assertEquals(1, input.getJSONArray("chapters").length())
        var round = 0
        runDsh(source, input.toString(), {}, mcp = { raw ->
            val tool = JSONObject(raw)
            desk.invoke(tool.getString("name"), tool.getJSONObject("args")) {
                approvals++
                assertTrue("目录第 2 位" in it.tool && "原章名：第二章" in it.arguments && "新章名：第二章 夜渡" in it.arguments)
                assertEquals(second, library.book.chapters[1])
                true
            }
        }) { raw ->
            check(second.body !in raw && second.summary !in raw && second.memo !in raw) { "第 $round 轮出现未授权后文" }
            when (round++) {
                0 -> {
                    val tools = JSONObject(raw).getJSONArray("tools")
                    val names = List(tools.length()) { tools.getJSONObject(it).getJSONObject("function").getString("name") }
                    check(names.containsAll(listOf("mcp_read_book", "mcp_write_catalog", "mcp_write_profile"))) { "实际工具列表缺项：$names" }
                    check(prompt in raw && second.id !in raw) { "初始请求不应包含后文章节 ID" }
                    call("mcp_read_book", """{"target":"目录"}""")
                }
                1 -> {
                    check(second.id in raw) { "目录未返回第二章 ID" }
                    call("mcp_write_catalog", """{"mode":"改名","chapter":2,"id":"${second.id}","title":"第二章夜渡"}""")
                }
                else -> {
                    check("已写入" in raw && "第二章 夜渡" in raw) { "未收到改名回执" }
                    end
                }
            }
        }
        assertEquals(1, approvals)
        val saved = decodeLibrary(file.readText())
        assertEquals(2, saved.book.chapters.size)
        assertEquals(original.chapter, saved.book.chapter)
        val changed = saved.book.chapters[1]
        assertTrue(changed.modified > 0)
        assertEquals(second.copy(title = "第二章 夜渡", modified = changed.modified), changed)
        assertTrue(saved.daily.isEmpty())
    }

    @Test
    fun refusalAndChapterChangePreventWrites() = runBlocking {
        for (cancel in listOf(true, false)) {
            var current = book
            val desk =
                AgentDesk(book, { current }, {}, {}, { _, _ -> error("unexpected write") }) {
                    error("unexpected delegation")
                }
            val reply =
                desk.invoke("mcp_write_book", JSONObject(write)) {
                    assertTrue(it.arguments.contains("灯亮"))
                    if (!cancel) current = book.copy(notes = "有更新")
                    !cancel
                }
            assertTrue(JSONObject(reply).has("error"))
            if (cancel)
                assertTrue(
                    JSONObject(desk.invoke("mcp_write_book", JSONObject(write)) { error("asked twice") }).has("error")
                )
        }
    }

    @Test
    fun tasksAndThreadsSurviveRestartButNeverPretendToRun() {
        val child = AgentThread("编辑", listOf(AgentLine(true, "检查时间")))
        val chat =
            Chat(agents = listOf(child, child.copy(id = uid()).finish("时间一致")), tasks = parseTasks(JSONObject(plan)))
        val restored = decodeLibrary(Library(listOf(book.withChat(chat))).encode()).book.chat
        assertEquals(chat.tasks, restored.tasks)
        assertEquals("已中断", restored.agents.first().state)
        assertEquals(chat.agents.last(), restored.agents.last())
        assertThrows(IllegalArgumentException::class.java) {
            parseTasks(JSONObject(plan.replace("in_progress", "unknown")))
        }
    }
}
