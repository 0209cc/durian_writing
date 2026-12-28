package com.liulian.writing

import android.content.Intent
import android.net.Uri
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class DeliveredFilesTest {
    @Test
    fun copiesAreIsolatedAndNeverSubstituteAnExcerptForTheOriginal() {
        val app = RuntimeEnvironment.getApplication()
        val file = ChatFile("渡口.md", "春潮\n第一稿")
        val first = app.deliveryCopy(file)
        val second = app.deliveryCopy(file.copy(text = "第二稿"))
        assertEquals(File(app.cacheDir, "delivered"), first.parentFile)
        assertEquals("md", first.extension)
        assertNotEquals(first, second)
        assertEquals(file.text, first.readText())
        assertEquals("第二稿", second.readText())

        val excerpt = ChatFile("参考.txt", "截断", "excerpt", 4, uid())
        val dir = File(app.noBackupFilesDir, "chat-attachments").also { it.mkdirs() }
        val original = File(dir, checkNotNull(excerpt.sourceId))
        original.writeText("full")
        assertEquals("full", app.deliveryCopy(excerpt).readText())
        original.writeText("bad")
        assertThrows(AttachmentException::class.java) { app.deliveryCopy(excerpt) }
        assertThrows(AttachmentException::class.java) { app.deliveryCopy(excerpt.copy(sourceId = null)) }
        assertEquals(3, first.parentFile!!.listFiles()!!.size)
    }

    @Test
    fun openAndShareGrantReadOnlyAccessToOneContentUri() {
        val uri = Uri.parse("content://com.liulian.writing.deliveries/files/abc.md")
        val file = ChatFile("渡口.md", "春潮")
        for (action in listOf(DeliveryAction.Open, DeliveryAction.Choose, DeliveryAction.Share)) {
            val intent = deliveryIntent(file, uri, action)
            val target = if (action == DeliveryAction.Open) intent else {
                assertEquals(Intent.ACTION_CHOOSER, intent.action)
                checkNotNull(intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
            }
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, target.flags)
            assertEquals(1, target.clipData!!.itemCount)
            assertEquals(uri, target.clipData!!.getItemAt(0).uri)
            assertEquals("text/markdown", target.type)
            if (action == DeliveryAction.Share) {
                assertEquals(Intent.ACTION_SEND, target.action)
                assertEquals(uri, target.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            } else {
                assertEquals(Intent.ACTION_VIEW, target.action)
                assertEquals(uri, target.data)
            }
        }
    }
}
