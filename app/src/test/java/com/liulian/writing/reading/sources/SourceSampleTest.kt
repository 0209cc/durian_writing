package com.liulian.writing

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 可用外部样本做联调但应用不附带第三方规则 */
@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SourceSampleTest {
    @Test
    fun offlineRadarCoverAndHistory() =
        kotlinx.coroutines.runBlocking {
            val context = org.robolectric.RuntimeEnvironment.getApplication()
            val url = "https://covers.example/101.jpg"
            val bitmap = android.graphics.Bitmap.createBitmap(64, 80, android.graphics.Bitmap.Config.ARGB_8888)
            val buffer = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, buffer)
            val encoded = encodeStudyCover(buffer.toByteArray())
            assertTrue(encoded.isNotEmpty())
            assertEquals(encoded, context.radarImage(url) { encoded })
            assertEquals(encoded, context.radarImage(url) { error("unexpected network request") })
            val entry = RankLink(2, "/page/101", "1万")
            val book = RankedBook(entry, "月下", "远帆", "连载", "江边", emptyList(), "", url)
            val day =
                RadarDay(
                    "2026-12-21",
                    firstCategory,
                    RankIndex(listOf(firstCategory), "今日", listOf(entry)),
                    listOf(book),
                )
            context.saveRadar(day)
            assertEquals(day, context.readRadar().single())
            assertTrue(runCatching { context.saveRadar(day.copy(books = emptyList())) }.isFailure)
            assertEquals(day, context.readRadar().single())
        }

    @Test
    fun imageAndReadingBundle() {
        val qr = System.getenv("NOVEL_SAMPLE_QR")
        val json = System.getenv("NOVEL_SAMPLE_JSON")
        assumeTrue(json != null)
        if (qr != null)
            assertEquals(SOURCE_EXAMPLE, sourceAddress(File(qr).inputStream().use(::readSourceQr)).toString())
        val file = File(json!!)
        fun batch(existing: List<StudySource>) = file.inputStream().use { readSourceBatch(it, existing) }
        val result = batch(emptyList())
        println("${result.summary} ${result.skipped.groupingBy { it.substringAfterLast('：') }.eachCount()}")
        println("仅搜索：${result.additions.count { it.searchOnly }}")
        for (source in result.additions.filter { it.searchOnly }) {
            with(source) {
                assertTrue(listOf(toc, chapterName, chapterLink, content, tocUrl, nextTocUrl, nextContentUrl,
                    detailCover, detailIntro).all { it.isEmpty() })
                assertTrue(listOf(list, name, link).all { it.isNotBlank() })
                assertTrue(request("山海").url.isHttps)
            }
        }
        assertTrue(result.additions.isNotEmpty())
        val examples = result.additions.associateBy { it.label }
        if (examples.containsKey("酷我小说")) {
            assertEquals("$.intro", examples.getValue("酷我小说").intro)
            assertFalse(result.skipped.any { "请检查书源 JSON 格式" in it })
            println("默认启用：${result.additions.count { it.enabled }}")
        }
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        SourceCatalog().commit(context, result.additions, null)
        val restored = SourceCatalog().apply { load(context) }.sources
        assertEquals(result.additions.size, restored.size)
        result.additions.forEachIndexed { index, source -> assertEquals("书源 $index", source, restored[index]) }
        val repeated = batch(result.additions)
        assertTrue(repeated.additions.isEmpty())
        assertEquals(result.additions.size + result.duplicates, repeated.duplicates)
        assertEquals(result.skipped, repeated.skipped)
        for (source in result.additions) assertEquals(source, parseStudySources(source.json().toString()).single())
    }
}
