package com.liulian.writing

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtmosphereTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun defaultsAndPersistedChoices() = runBlocking {
        val store = AtmosphereStore(app, this)
        assertSame(Song, store.family)
        assertEquals(PaperMotion.Off, store.motion)
        assertEquals(Ambience.Off, store.sound)
        store.selectFace(WritingFace.Local)
        assertEquals(WritingFace.Serif, store.face)
        store.selectFace(WritingFace.System)
        store.selectMotion(PaperMotion.Rain)
        store.reduceMotion(true)
        store.selectSound(Ambience.Sea)
        store.adjustVolume(-4)
        assertEquals(0, store.volume)
        store.adjustVolume(120)
        val restored = AtmosphereStore(app, this)
        assertSame(FontFamily.Default, restored.family)
        assertEquals(PaperMotion.Rain, restored.motion)
        assertTrue(restored.reduced)
        assertEquals(Ambience.Sea, restored.sound)
        assertEquals(100, restored.volume)
    }

    @Test fun fontImportRejectsWebAndCorruptionKeepsPreviousCopyAndRemovesIt() = runBlocking {
        val intent = LocalFontDocument().createIntent(app, arrayOf("font/*"))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        val store = AtmosphereStore(app, this)
        val good = Uri.parse("content://fonts/novel.ttf")
        val bad = Uri.parse("content://fonts/broken.otf")
        val resolver = shadowOf(app.contentResolver)
        resolver.registerInputStream(good, app.resources.openRawResource(R.font.noto_serif_sc))
        resolver.registerInputStream(bad, ByteArray(64).inputStream())
        suspend fun settle() { coroutineContext.job.children.toList().joinAll() }
        store.importFont(Uri.parse("https://example.invalid/font.ttf"))
        settle()
        assertFalse(store.hasFont)
        assertTrue(store.fontError.isNotEmpty())
        store.importFont(good)
        settle()
        assertEquals(store.fontError, WritingFace.Local, store.face)
        val family = store.family
        store.importFont(bad)
        settle()
        assertTrue(store.fontError.isNotEmpty())
        assertSame(family, store.family)
        val restored = AtmosphereStore(app, this)
        settle()
        assertTrue(restored.hasFont)
        assertEquals(WritingFace.Local, restored.face)
        restored.removeFont()
        settle()
        assertFalse(restored.hasFont)
        assertSame(Song, restored.family)
        assertFalse(File(app.noBackupFilesDir, "writing-font.sfnt").exists())
        assertFalse(AtmosphereStore(app, this).hasFont)
    }

    @Test fun brokenDirectoryAndOversizeFilesFailBeforeNativeDecoding() {
        val f = File(app.cacheDir, "invalid-font")
        RandomAccessFile(f, "rw").use { out ->
            out.writeInt(0x00010000)
            out.writeShort(1)
            out.seek(12)
            out.writeBytes("cmap")
            out.writeInt(0)
            out.writeInt(Int.MAX_VALUE)
            out.writeInt(512)
            assertThrows(IllegalArgumentException::class.java) { checkWritingFont(f) }
            out.setLength(FONT_LIMIT_MB * 1024L * 1024 + 1)
            assertThrows(IllegalArgumentException::class.java) { checkWritingFont(f) }
        }
    }
}

class AtmosphereSamplesTest {
    @Test fun mutedAndAudibleScenesAreDistinctAndRespectGain() {
        fun block(scene: Ambience, volume: Int) = ShortArray(4096).also {
            AmbientSamples(scene, Random(17)).fill(it, volume)
        }
        val silent = ShortArray(4096)
        assertArrayEquals(silent, block(Ambience.Off, 100))
        val audible = Ambience.entries.filterNot { it == Ambience.Off }.map { scene ->
            assertArrayEquals(silent, block(scene, 0))
            val full = block(scene, 100)
            val quiet = block(scene, 20)
            assertTrue(full.any { it != 0.toShort() })
            assertTrue(quiet.indices.all { kotlin.math.abs(quiet[it].toInt()) <= kotlin.math.abs(full[it].toInt()) })
            full.toList()
        }
        assertEquals(3, audible.distinct().size)
    }
}
