package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TurnProgressTest {
    private val chapter = Chapter("first", "初雪", "渡口无灯。")
    private val detail = AgentDetail(0, "思考", "私有记录")
    private val edit = AgentDetail(1, "修改", "已写入 · 章纲\n- 旧草稿\n+ 新草稿", true)
    private val reply = Message(false, "【小说正文】\n远处传来钟声。", listOf("查阅"), true, "first",
        details = listOf(detail, edit), interruption = "中断")
    private val chat = Chat(messages = listOf(Message(true, "改写这一段", chapterId = "first"), reply))
    private val book = Book(chapters = listOf(chapter, Chapter("next", "后文", "后文隐私")), chats = listOf(chat))

    @Test fun resumePreservesTailAndQuestionButNotPrivateDataOrNewDraft() {
        val pending = book.withChat(chat.copy(messages = chat.messages.dropLast(1), files = listOf(ChatFile("a.txt", "未发送资料"))))
        val raw = pending.resumeInput(Route(model = "test"), "", reply)
        val prompt = JSONObject(raw).getString("prompt")
        assertTrue(prompt.contains("改写这一段"))
        assertTrue(prompt.contains("已写入 · 章纲"))
        assertTrue(prompt.endsWith(reply.text))
        for (s in listOf("私有记录", "旧草稿", "未发送资料", "后文隐私")) assertFalse(s, s in raw)
        assertEquals(reply, book.interruptedReply())
        assertNull(book.copy(current = 1).interruptedReply())
        assertNull(book.withChat(chat.copy(messages = chat.messages.dropLast(1) + reply.copy(contextIds = listOf("next")))).interruptedReply())
    }

    @Test fun joinWithoutDuplicatingChapterOrDroppingSingleCharacter() {
        val combined = joinReply(reply.text, "【小说正文】\n传来钟声。雪停了。\n【正文结束】")
        assertEquals("远处传来钟声。雪停了。", manuscriptSections(combined).single().text)
        assertEquals("哈哈。", joinReply("哈", "哈。"))
        assertEquals(combined, joinReply(reply.text, combined))
    }

    @Test fun tagsAndStreamStaySeparateFromProse() {
        assertEquals("正文" to "核对", splitReply("<thinking>核对</thinking>\n正文"))
        assertEquals("" to "片段", splitReply("<think>片段"))
        val stream = CompletionStream { 0L }
        var notes = ""
        var text = ""
        stream.onReasoning = { notes = it }
        stream.push("""{"choices":[{"delta":{"reasoning_content":"第一"}}]}""") { text = it }
        stream.push("""{"choices":[{"delta":{"reasoning":"步","content":"答复"}}]}""") { text = it }
        stream.flush { text = it }
        assertEquals("第一步", notes)
        assertEquals("答复", text)
        assertTrue(runCatching { stream.result(false) }.isFailure)
    }

    @Test fun changesAndReasoningAreLocalOnly() {
        val library = Library(books = listOf(book))
        assertEquals(reply, decodeLibrary(library.encode()).book.interruptedReply())
        assertFalse(book.json().toString().contains("私有记录"))
        val restored = LibraryBackup.decode(LibraryBackup.encode(library).inputStream()).library
        assertTrue(restored.book.interruptedReply()!!.details.isEmpty())
        val updated = book.copy(chapters = listOf(chapter.copy(body = "渡口有灯。", memo = "记得带伞")))
        val diff = bookChanges(book, updated, "已修改")
        assertTrue(diff.contains("- 无\n+ 有"))
        assertTrue(diff.contains("+ 记得带伞"))
    }
}
