package com.liulian.writing

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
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
