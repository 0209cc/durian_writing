package com.liulian.writing

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.style.TextAlign
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatFileTest {
    private val file = ChatFile("岸边.md", "灯塔在西边")
    private val draft = Book(chats = listOf(Chat(files = listOf(file))))

    @Test
    fun oneTurnOnlyAndBackup() {
        assertTrue(draft.chat.hasDraft)
        assertTrue(draft.chat.requestText(emptyList()).isNotBlank())
        val saved = draft.submitted(emptyList())
        assertFalse(saved.chat.hasDraft)
        val restored = parseBook(saved.json(), true)
        assertEquals(file, restored.chat.messages.single().files.single())
        assertFalse(restored.agentInput(Route(), "", "继续").contains(file.text))
        assertEquals(draft, decodeLibrary(Library(listOf(draft)).encode()).book)
        listOf("../x.md", "C:\\x.txt", ".秘密.md", "x.exe", "a\u202etxt.json").forEach { name ->
            assertThrows(IllegalArgumentException::class.java) { ChatFile(name, "x") }
        }
    }

    @Test
    fun originalReferenceSurvivesLocalReloadButNeverLeavesThisDeviceOrTurn() {
        val image = ChatFile("云.jpg", "", "image", 9L, uid())
        val video = ChatFile("海.mp4", "", "video", 55L, uid())
        val book =
            draft.withChat(Chat(files = listOf(image), messages = listOf(Message(true, "", files = listOf(video)))))
        val local = decodeLibrary(Library(listOf(book)).encode()).book
        assertEquals(book, local)
        val input = local.agentInput(Route(), "", "画面的构图")
        assertTrue(image.name in input && "缩放" in input)
        assertFalse(video.name in input || image.sourceId!! in input || "data:image" in input)
        assertFalse("sourceId" in local.json().toString())
        val untrusted = parseBook(local.json(local = true), fresh = true)
        assertNull(untrusted.chat.files.single().sourceId)
        assertNull(untrusted.chat.messages.single().files.single().sourceId)
        assertTrue("仅文件信息" in untrusted.agentInput(Route(), "", "画面的构图"))
    }

    @Test
    fun quickJsPublishesFinalRevisionOnly() = runBlocking {
        val output = mutableListOf<ChatFile>()
        var requests = 0
        val answer =
            runDsh(
                File("src/main/assets/agent.js").readText(),
                draft.agentInput(Route(model = "test"), "", "把西改为东"),
                {},
                { output += it },
            ) { json ->
                assertFalse(json.contains(file.text))
                if (++requests == 1) {
                    """{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[{"type":"function","id":"edit","function":{"name":"edit_file","arguments":"{\"name\":\"岸边.md\",\"before\":\"西\",\"after\":\"东\"}"}}]}}]}"""
                } else {
                    assertTrue(JSONObject(json).getJSONArray("messages").toString().contains("已生成副本"))
                    """{"choices":[{"finish_reason":"stop","message":{"content":"已完成"}}]}"""
                }
            }
        assertEquals("已完成", answer)
        assertEquals(listOf(ChatFile(file.name, "灯塔在东边")), output)
        assertEquals("灯塔在西边", draft.chat.files.single().text)
    }

    @Test
    fun replyFormattingSupportsNightAndPartialOutput() {
        for (colors in listOf(lightColorScheme(), darkColorScheme())) {
            val result = formatReply("## 章名\n- **正文**\n> 引文\n```\n**原文**\n```\n`片段`\n**未完", colors)
            assertEquals("章名\n•  正文\n┃ 引文\n**原文**\n片段\n**未完", result.text)
            assertEquals(TextAlign.Center, result.paragraphStyles.first().item.textAlign)
            assertTrue(result.spanStyles.any { it.item.color == colors.primary })
        }
    }
}
