package com.liulian.writing

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaDeviceTest {
    @Test
    fun onlyTheSystemProvidedParentMayBeAnAlias() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "media-test-")
        val actual = Files.createDirectory(root.resolve("actual"))
        val alias = root.resolve("alias")
        val dir = actual.resolve("chat-attachments")
        val source = dir.resolve(uid())
        val redirect = dir.resolve(uid())
        fun contextAt(base: File) = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = base
        }
        try {
            Files.createSymbolicLink(alias, actual)
            Files.createDirectory(dir)
            Files.write(source, byteArrayOf(4, 5, 6))
            val file = inspectAttachment(source.toFile(), "视频.mp4", "video/mp4")
            val context = contextAt(alias.toFile())
            assertEquals(source.toFile().canonicalFile, context.original(file).canonicalFile)
            Files.createSymbolicLink(redirect, source)
            val link = file.copy(sourceId = redirect.fileName.toString())
            assertTrue(runCatching { context.original(link) }.exceptionOrNull() is AttachmentException)
            Files.createSymbolicLink(root.resolve("chat-attachments"), dir)
            assertTrue(runCatching { contextAt(root.toFile()).original(file) }.exceptionOrNull() is AttachmentException)
        } finally {
            Files.deleteIfExists(root.resolve("chat-attachments"))
            Files.deleteIfExists(redirect)
            Files.deleteIfExists(source)
            Files.deleteIfExists(dir)
            Files.deleteIfExists(alias)
            Files.deleteIfExists(actual)
            Files.deleteIfExists(root)
        }
    }

    @Test
    fun pickedPixelsReachVisionRequestButNotBackupOrHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.noBackupFilesDir, "chat-attachments")
        check(dir.isDirectory || dir.mkdirs())
        val source = File(dir, uid())
        check(source.createNewFile())
        try {
            val bitmap = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            source.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val file = inspectAttachment(source, "蓝.png", "image/png")
            val request = """{"messages":[{"role":"user","content":"颜色？"}]}"""
            val body = context.prepareMedia(listOf(file)).attachTo(request)
            val url =
                JSONObject(body)
                    .getJSONArray("messages")
                    .getJSONObject(0)
                    .getJSONArray("content")
                    .getJSONObject(2)
                    .getJSONObject("image_url")
                    .getString("url")
            val bytes = Base64.getDecoder().decode(url.substringAfter(','))
            assertTrue(bytes.size <= 256 * 1024)
            val frame = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            assertTrue(frame.width <= 1280 && frame.width == frame.height * 2)
            assertTrue(Color.blue(frame.getPixel(frame.width / 2, frame.height / 2)) > 240)
            frame.recycle()
            assertFalse(body.contains(source.name))
            val restored = JSONObject().put("files", listOf(file).fileArray(local = true)).chatFiles()
            assertEquals(request, context.prepareMedia(restored).attachTo(request))
        } finally {
            source.delete()
        }
    }
}
