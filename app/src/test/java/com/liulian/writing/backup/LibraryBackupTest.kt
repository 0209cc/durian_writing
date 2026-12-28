package com.liulian.writing

import java.nio.ByteBuffer
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryBackupTest {
    private val chapter = Chapter(title = "夜航", body = "潮生。", plan = "过河", memo = "记得补月色",
        revision = Revision(listOf(Manuscript("初稿", "潮来。", 100L)), listOf(MarginNote("潮生", "铺垫"))))
    private val book = Book(title = "青石", chapters = listOf(chapter),
        story = Story("南方水乡", "逆叙", cast = listOf(CastChange("舟子", chapter.id, "离岸")),
            knowledge = listOf(Knowledge("历法", "初一", chapter.id))),
        cards = listOf(WritingCard(CardKind.Outline, "大纲", "渡河")),
        memos = listOf(LooseMemo(title = "船", text = "乌篷")),
        chats = listOf(Chat(messages = listOf(Message(true, "检查资料", chapterId = chapter.id)),
            chapterIds = listOf(chapter.id))),
        removed = listOf(RemovedChapter(Chapter(title = "删节", body = "旧章"), 1)))
    private val library = Library(books = listOf(book, Book(title = "旧书", trash = true, trashedAt = 123L)),
        folders = listOf("古风"), author = "江流", theme = 1, daily = mapOf("20261213" to 55L))

    @Test
    fun snapshotIncludesHistoryReferencesAndBothBinsWithoutInheritingDeviceRights() {
        val preview = LibraryBackup.decode(LibraryBackup.encode(library).inputStream())
        assertTrue(preview.created > 0L)
        assertEquals(library, preview.library)
        val restored = preview.forRestore()
        assertTrue(restored.books.none { copy -> library.books.any { it.id == copy.id } })
        assertEquals(book, restored.book.copy(id = book.id))
        assertEquals("旧章", restored.book.restoreChapter(book.removed.single().chapter.id).chapter.body)
    }

    @Test
    fun stripsOriginalFileHandlesFromDraftAndSentMessagesButKeepsExcerpts() {
        val file = ChatFile("札记.md", "原文片段", "excerpt", 32, uid())
        val chat = Chat(files = listOf(file), messages = listOf(Message(true, "读札记", files = listOf(file))))
        val current = Library(listOf(book.copy(chats = listOf(chat))))
        val bytes = LibraryBackup.encode(current)
        val text = bytes.decodeToString()
        assertFalse(text.contains("sourceId"))
        assertFalse(text.contains(checkNotNull(file.sourceId)))
        val copy = LibraryBackup.decode(bytes.inputStream()).library.book.chat
        assertEquals(file.copy(sourceId = null), copy.files.single())
        assertEquals(copy.files, copy.messages.single().files)
        assertNotNull(current.book.chat.files.single().sourceId)
        reject(framed(current.encode()))
    }

    @Test
    fun rejectsTruncationBitChangesTrailingBytesVersionAndUnboundedLengths() {
        val bytes = LibraryBackup.encode(library)
        reject(bytes.copyOf(8))
        reject(bytes.copyOf(bytes.size - 1))
        reject(bytes + byteArrayOf(0))
        for (index in listOf(0, 7, 13, 30, bytes.lastIndex)) {
            reject(bytes.clone().also { it[index] = (it[index].toInt() xor 1).toByte() })
        }
        for (size in listOf(-1, 0, Int.MAX_VALUE)) {
            reject(bytes.clone().also { ByteBuffer.wrap(it).putInt(16, size) })
        }
    }

    // 重新生成合法摘要，确保不是仅依赖摘要来拒绝结构损坏的书库。
    @Test
    fun rejectsMissingDraftInvalidStructureAndDuplicateIdsEvenWithValidDigest() {
        fun corrupt(mutate: (JSONObject) -> Unit) {
            val root = JSONObject(library.encode())
            mutate(root.getJSONArray("books").getJSONObject(0))
            reject(framed(root.toString()))
        }
        corrupt { it.put("chapters", JSONArray()) }
        corrupt { it.put("trash", true) }
        corrupt { it.put("id", library.books.last().id) }
        corrupt { it.getJSONArray("chapters").getJSONObject(0).remove("body") }
        corrupt { it.getJSONArray("chapters").getJSONObject(0).put("revision", JSONObject()) }
        corrupt { it.put("id", "../local") }
        reject(framed(library.encode() + "{}"))
        reject(framed("[".repeat(1000) + "]".repeat(1000)))
    }

    private fun reject(bytes: ByteArray) {
        assertThrows(Exception::class.java) { LibraryBackup.decode(bytes.inputStream()) }
    }

    private fun framed(json: String): ByteArray {
        val bytes = json.encodeToByteArray()
        val prefix = ByteBuffer.allocate(20 + bytes.size)
            .putInt(0x4c4c424b).putInt(1).putLong(123L).putInt(bytes.size).put(bytes).array()
        return prefix + MessageDigest.getInstance("SHA-256").digest(prefix)
    }
}
