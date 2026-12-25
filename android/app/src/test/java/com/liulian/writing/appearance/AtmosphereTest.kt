package com.liulian.writing

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlinx.coroutines.*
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
class AtmosphereTest {
    private val app
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun defaultsAndPersistedChoices() = runBlocking {
        val store = AtmosphereStore(app, this)
        assertSame(WenKai, store.family)
        assertEquals("霞鹜文楷", store.face.label)
        assertSame(WenKai, writingTypography(store.family).bodyLarge.fontFamily)
        assertEquals(PaperMotion.Off, store.motion)
        assertEquals(Ambience.Off, store.sound)
        store.selectFace(WritingFace.Local)
        assertEquals(WritingFace.WenKai, store.face)
        store.selectFace(WritingFace.Serif)
        assertSame(Song, AtmosphereStore(app, this).family)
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

    @Test
    fun fontImportRejectsWebAndCorruptionKeepsPreviousCopyAndRemovesIt() = runBlocking {
        val picker = LocalFontDocument()
        val intent = picker.createIntent(app, Unit)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("*/*", intent.type)
        assertFalse(intent.hasExtra(Intent.EXTRA_MIME_TYPES))
        val result = Intent().setData(Uri.parse("content://downloads/LXGWWenKaiGBScreen.ttf"))
        assertNull(picker.parseResult(android.app.Activity.RESULT_CANCELED, result))
        assertEquals(result.data, picker.parseResult(android.app.Activity.RESULT_OK, result))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        val store = AtmosphereStore(app, this)
        val good = Uri.parse("content://fonts/novel.ttf")
        val bad = Uri.parse("content://fonts/broken.otf")
        val resolver = shadowOf(app.contentResolver)
        val sample = System.getenv("WRITING_TEST_FONT")?.let { File(it).inputStream() }
        resolver.registerInputStream(good, sample ?: app.resources.openRawResource(R.font.noto_serif_sc))
        resolver.registerInputStream(bad, ByteArray(64).inputStream())
        suspend fun settle() {
            coroutineContext.job.children.toList().joinAll()
        }
        store.importFont(Uri.parse("https://example.invalid/font.ttf"))
        settle()
        assertFalse(store.hasFont)
        assertTrue(store.fontError.isNotEmpty())
        store.importFont(good)
        settle()
        assertEquals(store.fontError, WritingFace.Local, store.face)
        val family = store.family
        val type = writingTypography(family)
        val roles =
            listOf(
                type.displayLarge,
                type.displayMedium,
                type.displaySmall,
                type.headlineLarge,
                type.headlineMedium,
                type.headlineSmall,
                type.titleLarge,
                type.titleMedium,
                type.titleSmall,
                type.bodyLarge,
                type.bodyMedium,
                type.bodySmall,
                type.labelLarge,
                type.labelMedium,
                type.labelSmall,
            )
        roles.forEach { assertEquals(family, it.fontFamily) }
        val code = formatReply("文本 `内联`", androidx.compose.material3.lightColorScheme(), family)
        assertEquals(family, code.spanStyles.single().item.fontFamily)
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
        assertSame(WenKai, restored.family)
        assertFalse(File(app.noBackupFilesDir, "writing-font.sfnt").exists())
        assertFalse(AtmosphereStore(app, this).hasFont)
    }

    @Test
    fun nativeReaderUsesWritingFaceExceptForEncodedBody() {
        val local = android.graphics.Typeface.MONOSPACE
        val web = android.graphics.Typeface.SERIF
        val metrics = LeafMetrics(560, 920, 36f, 44f, 30, writingFace = local)
        assertEquals(local, metrics.paint(false).typeface)
        val encoded = metrics.copy(webFace = web)
        assertEquals(web, encoded.paint(false).typeface)
        assertEquals(metrics.paint(true).typeface, encoded.paint(true).typeface)
        assertTrue(checkNotNull(encoded.paint(true).typeface).isBold)
    }

    @Test
    fun brokenDirectoryAndOversizeFilesFailBeforeNativeDecoding() {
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
    @Test
    fun mutedAndAudibleScenesAreDistinctAndRespectGain() {
        fun block(scene: Ambience, volume: Int) =
            ShortArray(4096).also {
                AmbientSamples(scene, Random(17)).fill(it, volume)
            }
        val silent = ShortArray(4096)
        assertArrayEquals(silent, block(Ambience.Off, 100))
        val audible =
            Ambience.entries
                .filter { it != Ambience.Off && it.recording == null }
                .map { scene ->
                    assertArrayEquals(silent, block(scene, 0))
                    val full = block(scene, 100)
                    val quiet = block(scene, 20)
                    assertTrue(full.any { it != 0.toShort() })
                    assertTrue(
                        quiet.indices.all { kotlin.math.abs(quiet[it].toInt()) <= kotlin.math.abs(full[it].toInt()) }
                    )
                    full.toList()
                }
        assertEquals(3, audible.distinct().size)
    }
}
