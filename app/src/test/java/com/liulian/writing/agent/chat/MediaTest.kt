package com.liulian.writing

import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaTest {
    @get:Rule val tmp = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val image = ChatFile("雪.png", "", "image", 201, id)

    @Test
    fun ordinaryFilesGoStraightToSendButBatchAndMemoryReviewsRemain() {
        val video = ChatFile("潮声.mp4", "", "video", 145, uid())
        val chat = Chat(files = listOf(image, video, ChatFile("稿件.txt", "初春")))
        val book = Book(chats = listOf(chat), chapters = listOf(Chapter(title = "第一章", body = "前文")))
        val review = book.sendReview(chat.requestText(emptyList()), 65536)
        assertFalse(review.needsConfirmation)
        assertEquals(chat.files, review.snapshot.chat.files)
        assertTrue(book.sendReview("续写", 65536).needsConfirmation)
        assertTrue(review.copy(later = true).needsConfirmation)
        val long = book.withChat(chat.copy(files = listOf(image, ChatFile("长文.txt", "雨".repeat(20001)))))
        val batch = long.sendReview("读完附件", 65536)
        assertTrue(batch.batches > 0 && batch.needsConfirmation)
    }

    @Test
    fun noticeFollowsTheSelectedRouteAndActualFrameBudget() {
        val route = Route("https://models.example.org/private", "vision-test", "secret-key")
        val video = ChatFile("潮声.mp4", "", "video", 145, uid())
        val pdf = ChatFile("海.pdf", "", "pdf", 800, uid())
        val files = listOf(image, video, pdf)
        assertTrue(route.attachmentWarning(files).isEmpty())
        assertTrue(route.attachmentWarning(listOf(ChatFile("文案.md", "春天"))).isEmpty())
        assertTrue("设置" in route.copy(key = "").attachmentWarning(files))
        assertTrue("切换图文模型" in route.copy(vision = false).attachmentWarning(files))
        assertTrue("重新添加" in route.attachmentWarning(listOf(image.copy(sourceId = null))))
        assertEquals("格式不支持，仅发送文件信息", route.attachmentWarning(listOf(ChatFile("文件.dat", "", "binary"))))
        val notice = route.attachmentNotice(files)
        assertTrue("models.example.org" in notice && route.model in notice)
        assertFalse("private" in notice || route.key in notice || id in notice)
        assertTrue("缩放图片" in notice && "最多抽 2 帧" in notice && "PDF 前 2 页" in notice)
        assertTrue("最多抽 4 帧" in route.attachmentNotice(listOf(video)))
        assertTrue("仅文件信息" in route.attachmentNotice(listOf(image.copy(sourceId = null))))
        assertTrue("切换图文模型" in route.copy(vision = false).attachmentNotice(files))
        assertTrue(route.attachmentNotice(emptyList()).isEmpty())
    }

    @Test
    fun onlyTrustedLibraryCanResolveOriginals() {
        val files = listOf(image, ChatFile("草稿.txt", "正文"))
        val rows = JSONObject().put("files", files.fileArray(local = true))
        assertEquals(files, rows.chatFiles(trusted = true))
        assertFalse(id in files.fileArray().toString())
        assertFalse(id in files.agentFiles().toString())
        assertFalse(rows.chatFiles().first().canSave)
        assertTrue("仅文件信息" in rows.chatFiles().first().scope)
        rows.getJSONArray("files").getJSONObject(0).put("sourceId", "../$id").put("path", "/data/sensitive")
        assertNull(rows.chatFiles(trusted = true).first().sourceId)
        assertThrows(IllegalArgumentException::class.java) { image.copy(sourceId = "../$id") }
        assertThrows(IllegalArgumentException::class.java) { image.copy(text = "hidden") }
        assertThrows(IllegalArgumentException::class.java) { image.copy(bytes = MAX_ATTACHMENT_BYTES + 1) }
    }

    @Test
    fun injectsOnlyCurrentUserOnceOnEachToolRound() {
        val request =
            """{"messages":[{"role":"user","content":"旧"},{"role":"assistant","content":"答"},{"role":"user","content":"新"},{"role":"assistant","content":null},{"role":"tool","content":"结果"}]}"""
        val media = MediaTurn(listOf(MediaFrame("一", byteArrayOf(1, 2, 3)), MediaFrame("二", byteArrayOf(4))))
        repeat(2) {
            val rows = JSONObject(media.attachTo(request)).getJSONArray("messages")
            assertEquals("旧", rows.getJSONObject(0).getString("content"))
            assertEquals("结果", rows.getJSONObject(4).getString("content"))
            val parts = rows.getJSONObject(2).getJSONArray("content")
            assertEquals(5, parts.length())
            assertEquals("新", parts.getJSONObject(0).getString("text"))
            assertEquals("image_url", parts.getJSONObject(2).getString("type"))
            assertEquals(
                "data:image/jpeg;base64,AQID",
                parts.getJSONObject(2).getJSONObject("image_url").getString("url"),
            )
            assertEquals("二", parts.getJSONObject(3).getString("text"))
        }
        assertEquals(request, MediaTurn(emptyList()).attachTo(request))
        assertThrows(AttachmentException::class.java) { media.attachTo("""{"messages":[]}""") }
        assertThrows(IllegalArgumentException::class.java) { MediaTurn(List(9) { MediaFrame("", byteArrayOf(3)) }) }
        assertEquals(listOf(125000L, 375000L, 625000L, 875000L), videoSampleTimes(1000, 4))
    }

    @Test
    fun bytesStayExactAndReadsAreBounded() {
        val bytes = ByteArray(45_000) { it.toByte() }
        val out = ByteArrayOutputStream()
        assertEquals(bytes.size.toLong(), bytes.inputStream().copyAttachment(out, bytes.size.toLong()))
        assertArrayEquals(bytes, out.toByteArray())
        assertThrows(AttachmentException::class.java) {
            bytes.inputStream().copyAttachment(ByteArrayOutputStream(), 1024)
        }
        val file = tmp.newFile(id)
        file.writeBytes(bytes)
        val binary = inspectAttachment(file, "未知.dat", "application/octet-stream")
        assertEquals("binary", binary.kind)
        assertFalse(binary.agentText().contains("base64"))
        assertTrue("仅文件信息" in binary.agentText())
        file.writeText("\uFEFF新文档")
        assertEquals("新文档", inspectAttachment(file, "文案.any", "").text)
        file.writeText("a".repeat(119999) + "🙂结尾")
        val excerpt = inspectAttachment(file, "文案.txt", "text/plain")
        assertEquals("excerpt", excerpt.kind)
        assertEquals(119999, excerpt.text.length)
        assertTrue("已截断" in excerpt.scope)
    }

    private fun ChatFile.agentText() = listOf(this).agentFiles().getJSONObject(0).getString("text")

    @Test
    fun extractsOfficeTextButNeverExpandsEntitiesOrOversizedSkippedEntries() {
        val file = tmp.newFile(id)
        fun zip(vararg parts: Pair<String, String>) {
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name, text) in parts) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }
        val doc = "word/document.xml" to """<w:document xmlns:w="u"><w:p><w:t>灯塔</w:t></w:p></w:document>"""
        zip(doc, "word/comments.xml" to "<t>批注</t>")
        assertEquals("灯塔", inspectAttachment(file, "小说.docx", "").text)
        zip(
            "xl/worksheets/sheet1.xml" to "<row><c t='s'><v>0</v></c><c><v>2</v></c></row>",
            "xl/sharedStrings.xml" to "<sst><si><t>页码</t></si></sst>",
        )
        assertEquals("页码\t2", inspectAttachment(file, "书.xlsx", "").text)
        zip(doc.first to "<!DOCTYPE p [<!ENTITY x 'bad'>]><p><t>&x;</t></p>")
        assertEquals("binary", inspectAttachment(file, "小说.docx", "").kind)
        zip("images/junk" to "a".repeat(6 * 1024 * 1024), doc)
        assertEquals("binary", inspectAttachment(file, "小说.docx", "").kind)
    }
}
