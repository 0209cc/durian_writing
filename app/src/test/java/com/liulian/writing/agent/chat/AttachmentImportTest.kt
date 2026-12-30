package com.liulian.writing

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AttachmentImportTest {
    @Test
    fun bookCoverUsesTheSubmittedImageAndPersistsWithoutItsOriginal() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://picker/${uid()}")
        val bitmap = Bitmap.createBitmap(960, 1440, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
        bitmap.recycle()
        shadowOf(app.contentResolver).registerInputStream(uri, png.toByteArray().inputStream())
        val image = app.readAttachment(uri)
        val draft = Book().withChat(Chat(files = listOf(image)))
        var current = draft.submitted(emptyList())
        val desk = AgentDesk(draft, { current }, {}, {}, { next, receipt ->
            assertFalse(next.coverImage in bookChanges(current, next, receipt))
            current = next
        }, attachmentCover = { app.attachmentCover(it) }) { error("不应委派") }
        val args = JSONObject().put("title", "江上灯").put("image", image.name)
        val conflict = JSONObject(args.toString()).put("cover", "寒梅映雪")
        assertTrue(JSONObject(desk.invoke("mcp_write_profile", conflict) { error("封面只能选一种") }).has("error"))
        var preview = ""
        val reply = desk.invoke("mcp_write_profile", args) { approval ->
            val cover = requireNotNull(approval.cover)
            assertEquals("江上灯", cover.title)
            assertTrue(current.coverImage.isEmpty())
            assertTrue(image.name in approval.arguments)
            preview = cover.image
            true
        }
        assertTrue(JSONObject(reply).has("result"))
        assertTrue(preview.isNotEmpty() && preview !in reply && checkNotNull(image.sourceId) !in reply)
        assertTrue(app.original(image).delete())
        val saved = decodeLibrary(Library(listOf(current)).encode()).book
        assertEquals(preview, saved.coverImage)
        val jpeg = android.util.Base64.decode(saved.coverImage, android.util.Base64.NO_WRAP)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertEquals(960, bounds.outHeight)
        assertEquals(640, bounds.outWidth)
    }

    @Test
    fun draftAndSentImageSurviveLocalReloadAndStartupCleanup() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://picker/${uid()}")
        val bytes = android.util.Base64.decode(samplePortrait(), android.util.Base64.DEFAULT)
        shadowOf(app.contentResolver).registerInputStream(uri, bytes.inputStream())
        val image = app.readAttachment(uri)
        fun reload(book: Book): Book {
            val restored = decodeLibrary(Library(books = listOf(book)).encode())
            app.pruneAttachments(restored)
            return restored.book
        }
        val draft = reload(Book().withChat(Chat(files = listOf(image))))
        assertEquals(1, app.prepareMedia(draft.chat.files).count)
        val sent = reload(draft.submitted(emptyList())).chat.messages.single().files.single()
        assertArrayEquals(bytes, app.original(sent).readBytes())
        assertEquals(1, app.prepareMedia(listOf(sent)).count)
    }

    @Test
    fun previewReadsRealPixelsWithDifferentBoundsAndRejectsMissingOrDamagedOriginals() {
        val app = RuntimeEnvironment.getApplication()
        val bitmap = Bitmap.createBitmap(1920, 1280, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.CYAN)
        val png = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
        bitmap.recycle()
        val uri = Uri.parse("content://picker/${uid()}")
        shadowOf(app.contentResolver).registerInputStream(uri, png.toByteArray().inputStream())
        val file = app.readAttachment(uri)
        val thumbnail = app.attachmentBitmap(file, expanded = false)
        val large = app.attachmentBitmap(file, expanded = true)
        assertTrue(thumbnail.width in 1..320 && large.width in (thumbnail.width + 1)..1280)
        for (image in listOf(thumbnail, large)) {
            assertEquals(android.graphics.Color.CYAN, image.getPixel(image.width / 2, image.height / 2))
            image.recycle()
        }
        assertThrows(AttachmentException::class.java) { app.attachmentBitmap(file.copy(sourceId = null), false) }
        val source = app.original(file)
        source.writeBytes(ByteArray(png.size()))
        assertThrows(IllegalArgumentException::class.java) { app.attachmentBitmap(file, false) }
        assertTrue(source.delete())
        assertThrows(AttachmentException::class.java) { app.attachmentBitmap(file, true) }
    }

    @Test
    fun pickedMediaCanBeReadImmediatelyThroughAnAliasedAppDirectory() {
        val app = RuntimeEnvironment.getApplication()
        // 不依赖宿主机创建符号链接的权限，模拟系统目录绝对路径和规范路径不同。
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = File(app.noBackupFilesDir, ".")
        }
        fun pick(bytes: ByteArray): ChatFile {
            val uri = Uri.parse("content://picker/${uid()}")
            shadowOf(app.contentResolver).registerInputStream(uri, bytes.inputStream())
            val file = context.readAttachment(uri)
            val stored = context.original(file)
            assertNotEquals(stored.absoluteFile, stored.canonicalFile)
            assertArrayEquals(bytes, stored.readBytes())
            assertEquals(stored.canonicalFile, app.original(file).canonicalFile)
            return file
        }
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png))
        bitmap.recycle()
        val image = pick(png.toByteArray())
        assertEquals("image", image.kind)
        val request = """{"messages":[{"role":"user","content":"看图"}]}"""
        val body = context.prepareMedia(listOf(image)).attachTo(request)
        val parts = JSONObject(body).getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val frame = parts.getJSONObject(2).getJSONObject("image_url").getString("url")
        assertTrue(frame.startsWith("data:image/jpeg;base64,"))
        assertFalse(checkNotNull(image.sourceId) in body)

        val video = pick("\u0000\u0000\u0000\u0018ftypmp42".toByteArray())
        assertEquals("video", video.kind)
        // 只有文件头的样本应该到达解码阶段，而不能误报原件丢失。
        val error = assertThrows(AttachmentException::class.java) { context.prepareMedia(listOf(video)) }
        assertTrue(error.message.orEmpty().contains("无法解码"))

        val source = context.original(video)
        assertThrows(AttachmentException::class.java) { context.original(video.copy(sourceId = null)) }
        source.appendText("changed")
        assertThrows(AttachmentException::class.java) { context.original(video) }
        assertTrue(source.delete())
        assertThrows(AttachmentException::class.java) { context.original(video) }
    }
}
