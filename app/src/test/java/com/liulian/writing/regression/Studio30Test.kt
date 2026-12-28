package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Studio30Test {
    private val names = """{"titles":["雾航","江南客","去时月","雨中行","尖塔"]}"""
    private val atlas =
        """{"name":"两岸","places":[{"name":"渡口","type":"港口","x":20,"y":70},{"name":"松岭","type":"山岭","x":75,"y":30}],"roads":[["渡口","松岭"]]}"""

    @Test
    fun onlySelectedChaptersShareOneEditableBudget() {
        val chapters =
            List(MAX_LINKED_CHAPTERS + 1) { i ->
                Chapter(
                    id = "c$i",
                    title = "标题".repeat(100),
                    body = "正文$i。" + "🌙".repeat(5000),
                    summary = "摘要".repeat(500),
                )
            }
        val ids = chapters.drop(1).map { it.id }.reversed()
        val source = Book(chapters = chapters, notes = "私密资料")
        val excerpt = source.studioReference(ids + ids.first())!!
        assertEquals(2500, excerpt.codePointCount(0, excerpt.length))
        assertEquals(excerpt, excerpt.encodeToByteArray().decodeToString())
        assertFalse("正文0。" in excerpt || "私密资料" in excerpt)
        val offsets = ids.indices.map { excerpt.indexOf("正文${it + 1}。") }
        assertTrue(offsets.all { it >= 0 } && offsets == offsets.sorted())
        assertNull(source.studioReference(ids + "c0"))
        assertNull(source.studioReference(listOf("c1", "已删除")))
        assertNull(source.studioReference(emptySet()))
        assertNull(source.copy(trash = true).studioReference(ids))
    }

    @Test
    fun dshCallsTheStudioToolAndFollowUpSeesItsResult() = runBlocking {
        val previous = Chat(draft = "私人草稿", messages = listOf(Message(true, "旧对话")))
        val book = Book(chats = listOf(previous), chapters = listOf(Chapter(title = "正文", body = "不应出现")))
        val draft =
            StudioDraft().apply {
                manual = "未选描述"
                reference = "编辑过的素材"
            }
        for ((drawing, expected) in listOf(false to names, true to atlas)) {
            val chat = draft.chat(drawing)
            val submitted = book.withChat(chat).submitted(emptyList())
            assertEquals(previous, submitted.chats.last())
            val turn = StudioTurn(chat)
            val route = Route(model = "studio-test")
            val input = turn.input(route, chat.draft)
            val name = "mcp_preview_${chat.studio}"
            val tasks = mutableListOf<AgentTask>()
            val outputs = mutableListOf<ChatFile>()
            var calls = 0
            val answer =
                runDsh(
                    File("src/main/assets/agent.js").readText(),
                    input,
                    {},
                    mcp = { call ->
                        turn.invoke(call) { tasks.addAll(it) }
                    },
                ) { raw ->
                    val request = turn.request(raw)
                    assertFalse(
                        listOf("旧对话", "私人草稿", "不应出现", "未选描述", "read_chapter", "write_file").any { it in request }
                    )
                    assertTrue("编辑过的素材" in request && name in request)
                    assertEquals(2, JSONObject(request).getJSONArray("tools").length())
                    if (++calls == 1) {
                        """{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[
                    {"id":"p","type":"function","function":{"name":"mcp_todo_write","arguments":"{\"todos\":[{\"content\":\"核对素材\",\"status\":\"completed\"}]}"}},
                    {"id":"t","type":"function","function":{"name":"$name","arguments":${JSONObject.quote(expected)}}}]}}]}"""
                    } else {
                        assertTrue("预览校验通过" in request)
                        """{"choices":[{"finish_reason":"stop","message":{"content":"取材自渡口。"}}]}"""
                    }
                }
            assertEquals("核对素材", tasks.single().content)
            assertEquals(2, calls)
            val reply = Message(false, turn.finish(answer) { outputs.add(it) }, files = outputs)
            assertEquals("取材自渡口。", reply.text)
            assertNull(reply.copy(incomplete = true).studioPreview(chat.studio))
            val after = submitted.withChat(submitted.chat.copy(messages = submitted.chat.messages + reply))
            val restored = decodeLibrary(Library(books = listOf(after)).encode()).book.chat
            val preview = restored.messages.last().studioPreview(restored.studio)!!
            if (drawing) assertEquals(5, preview.map!!.marks.size) else assertEquals(5, preview.titles.size)
            val follow = StudioTurn(restored)
            val history = follow.input(route, "为什么这样设计？")
            assertTrue("编辑过的素材" in history && (if (drawing) "松岭" else "雾航") in history)
            assertEquals("因为…", follow.finish("因为…") { fail("讨论不应生成新的预览") })
        }
    }

    @Test
    fun malformedOrWrongToolDoesNotProduceAnAction() {
        val turn = StudioTurn(Chat(studio = "titles"))
        val call = JSONObject().put("name", "mcp_preview_atlas").put("args", JSONObject(atlas))
        assertTrue(JSONObject(turn.invoke(call.toString()) {}).has("error"))
        call.put("name", "mcp_preview_titles")
        assertTrue(JSONObject(turn.invoke(call.toString()) {}).has("error"))
        turn.finish("尚未生成") { fail("无有效预览") }
        val files = mutableListOf<ChatFile>()
        turn.finish("```json\n$names\n```") { files += it }
        assertEquals("雾航", Message(false, "完成", files = files).studioPreview("titles")!!.titles.first())
        assertNull(Message(true, "完成", files = files).studioPreview("titles"))
        assertNull(Message(false, "完成", files = files).studioPreview("atlas"))
    }
}
