package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentDeskTest {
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
