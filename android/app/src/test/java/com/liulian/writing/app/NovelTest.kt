package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NovelTest {
    private val book =
        Book(
            title = "山川",
            chapters = listOf(Chapter(title = "序", body = "第一段。"), Chapter(title = "重逢", body = "桥上有灯。")),
            current = 1,
            notes = "灯在桥头",
        )

    @Test
    fun roundTrip() {
        val chat = Chat(draft = "草稿", messages = listOf(Message(false, "输出", listOf("读章节"))))
        val lib = Library(listOf(book.withChat(chat)), 20, 2, "白描")
        assertEquals(lib, decodeLibrary(lib.encode()))
        val copy = importBook(lib.book.json().toString(), "山川.json")
        assertNotEquals(lib.book.id, copy.id)
        assertEquals(lib.book.chat.messages, copy.chat.messages)
        assertEquals(book.chapter.body, copy.chapter.body)
    }

    @Test
    fun foldersPreserveBooksAndLegacyData() {
        val shelf = Library(listOf(book.copy(folder = "长篇")), folders = listOf("空文件夹", "长篇"))
        val restored = decodeLibrary(shelf.encode())
        assertEquals(listOf("空文件夹", "长篇"), restored.folderNames)
        assertEquals(book, restored.removeFolder("长篇").book)
        val legacy = JSONObject(shelf.encode()).apply { remove("folders") }
        assertEquals(listOf("长篇"), decodeLibrary(legacy.toString()).folderNames)
    }

    @Test
    fun textAndLegacyMigration() {
        val plain = importBook("\uFEFF序章\r\n晴。\r\n第2章 回来\r\n夜。", "旧书.txt")
        assertEquals(listOf("晴。", "夜。"), plain.chapters.map { it.body })
        val restored = importBook(book.txt(), "copy.txt")
        assertEquals(book.title, restored.title)
        assertEquals(book.chapters.map { it.body }, restored.chapters.map { it.body })
        val legacy =
            importBook("旧作\n==============================\n\n简介：往事\n\n\n夜雨\n--------------------\n原文", "export.txt")
        assertEquals("往事", legacy.notes)
        assertEquals("夜雨", legacy.chapter.title)
        assertEquals("原文", legacy.chapter.body)
    }

    @Test
    fun chapterOperations() {
        var value = book
        val session = EditorSession(book) { value = it }
        session.delete(book.chapters.first().id)
        assertEquals(0, value.current)
        assertEquals("重逢", value.chapter.title)
        session.delete(value.chapter.id)
        assertEquals(1, value.chapters.size)
        session.add("尾声")
        assertEquals(1, value.current)
        assertEquals(3, "你 好\n𠀀".editorCount())
        assertEquals("　　山\n\n　　水", " 山\n\n水 ".editorFormat())
    }

    @Test
    fun manualApplyAndTrash() {
        val revised = book.applyAnswer("续", "追加正文")
        assertEquals("桥上有灯。\n\n续", revised.chapter.body)
        assertEquals("桥上有灯。", book.chapter.body)
        val library = Library(listOf(book)).moveToTrash(book)
        assertFalse(library.book.trash)
        assertTrue(library.books.last().trash)
        assertEquals("新章", book.applyAnswer("新章", "新建章节").chapter.body)
    }

    @Test
    fun streamFragments() {
        val stream = CompletionStream()
        val parts =
            listOf(
                """{"reasoning_content":"r","tool_calls":[{"index":0,"id":"x","function":{"name":"read_chapter","arguments":"{"}}]}""",
                """{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]}""",
            )
        parts.forEach { stream.push("""{"choices":[{"delta":$it}]}""") {} }
        val msg = JSONObject(stream.result(true)).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        assertEquals("r", msg.getString("reasoning_content"))
        assertEquals(
            "{}",
            msg.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"),
        )
        assertThrows(IllegalStateException::class.java) { CompletionStream().result(false) }
    }

    @Test
    fun httpsOnly() {
        assertThrows(IllegalArgumentException::class.java) { Route("http://example.org").url() }
        assertEquals("https://example.org/v1/chat/completions", Route("https://example.org/v1/").url().toString())
        assertFalse(book.agentInput(Route(key = "fake-secret"), "", "问题").contains("fake-secret"))
    }

    @Test
    fun realQuickJsBridge() = runBlocking {
        val source = File("src/main/assets/agent.js").readText()
        val actions = mutableListOf<String>()
        var calls = 0
        val result =
            runDsh(source, book.agentInput(Route(model = "test"), "", "找灯"), { actions += it }) { json ->
                val request = JSONObject(json)
                assertEquals(8, request.getJSONArray("tools").length())
                if (++calls == 1) {
                    """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"type":"function","id":"c1","function":{"name":"read_chapter","arguments":"{}"}}]}}]}"""
                } else {
                    val messages = request.getJSONArray("messages")
                    val last = messages.getJSONObject(messages.length() - 1)
                    assertEquals("tool", last.getString("role"))
                    assertTrue(last.getString("content").contains("桥上有灯。"))
                    """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"灯在桥头。"}}]}"""
                }
            }
        assertEquals("灯在桥头。", result)
        assertEquals(2, calls)
        assertEquals(listOf("查阅第 2 章"), actions)
    }
}
