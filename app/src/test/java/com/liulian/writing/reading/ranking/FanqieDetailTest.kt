package com.liulian.writing

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val skeletonUrl = "https://p1-tt.byteimg.com/origin/novel-static/5cb03bd354145bc7815a5e09d4b15cfc"

class FanqieDetailTest {
    private val entry = RankLink(1, "/page/7077516958534470656", "在读：50.5万")
    private val dom =
        """
        <div class=info-name><h1>凡骨</h1></div><div class=author-name-text>壹更大师</div>
        <div class=page-abstract-content>世间灵骨，共分四品。</div>
        <div class=info-count-word><span>832.8</span><span>万字</span></div>
        <div class=page-directory-header>目录4053<!-- -->章</div>
        <img class=book-cover-img src='$skeletonUrl'>
    """

    @Test
    fun sameIdDetailsOverrideObfuscatedLabelsAndRoundedCounts() {
        val state =
            """<script>(function(){ window.__INITIAL_STATE__ = {
            "rank":{"bookId":"42","chapterTotal":7},
            "page":{"bookId":"7077516958534470656","bookName":"凡骨","author":"壹更大师",
            "abstract":"世间灵骨，共分四品。\n一品，天灵骨。","chapterTotal":4053,"wordNumber":"8328216",
            "thumbUrl":"https:\u002F\u002Fp9-novel-sign.byteimg.com\u002Fnovel-pic\u002Fcover.image?lk3s=1\u0026x-signature=a%2Fb%3D"}
        }; })()</script>"""
        val book = rankDetail(entry, dom.replace("凡骨", "凡\uE4C2").replace("壹更大师", "壹\uE4C2") + state)
        assertEquals("凡骨", book.title)
        assertEquals("壹更大师", book.author)
        assertEquals("世间灵骨，共分四品。\n一品，天灵骨。", book.abstract)
        assertEquals("8328216字", book.words)
        assertEquals(4053, book.chapterCount)
        assertEquals(
            "https://p9-novel-sign.byteimg.com/novel-pic/cover.image?lk3s=1&x-signature=a%2Fb%3D",
            book.coverUrl,
        )
        assertTrue("共4053章" in book.material(firstCategory, "今日").chapter.body)
        assertThrows(StudyError::class.java) { rankDetail(entry.copy(path = "/page/42"), dom + state) }
        assertThrows(StudyError::class.java) { rankDetail(entry, "<link rel=canonical href='/page/42'>" + dom) }
    }

    @Test
    fun crossSourceSearchRequiresBothTitleAndAuthor() {
        val book = rankDetail(entry, dom)
        val source = StudySource("样本", "https://books.example", "/find?q={{key}}", ".book", "a@text", link = "a@href")
        val hit = StudyHit(source, "https://books.example/1", "《凡骨》", "作者：壹更大师")
        assertTrue(book.matches(hit))
        assertFalse(book.matches(hit.copy(detail = "")))
        assertFalse(book.matches(hit.copy(detail = "他人")))
        assertFalse(book.matches(hit.copy(title = "凡骨外传")))
    }

    @Test
    fun combinedFiltersKeepOfficialRanksAndRejectUnknownMetrics() {
        val book = rankDetail(entry, dom).copy(tags = "连载 · 东方仙侠")
        val other = book.copy(entry = RankLink(4, "/page/42", "101万在读"), tags = "完结", words = "300000字")
        val books = listOf(book, other, other.copy(entry = RankLink(5, "/page/43", "")))
        assertEquals(listOf(book), RadarFilter(1, 3, 0, 3).apply(books, "凡骨 仙侠"))
        assertEquals(listOf(other), RadarFilter(2, 2, 0, 4).apply(books, ""))
        assertEquals(listOf(4, 1, 5), RadarFilter(order = 1).apply(books, "").map { it.entry.rank })
    }

    @Test
    fun fallbackMetadataIsScopedAndNeverUsesTheSkeletonOrAvatar() {
        val html =
            dom +
                """<img class='author-img' src='https://images.example/avatar'>
            <script>window.__INITIAL_STATE__={broken};</script>
            <script type="application/ld+json">{"@id":"https://fanqienovel.com/page/42","image":["https://images.example/42"]}</script>"""
        val blank = rankDetail(entry, html)
        assertEquals("", blank.coverUrl)
        assertEquals("832.8万字", blank.words)
        assertEquals(4053, blank.chapterCount)
        val json =
            """<script type="application/ld+json">{"image":["$skeletonUrl","https://images.example/cover.png"]}</script>"""
        assertEquals("https://images.example/cover.png", rankDetail(entry, html + json).coverUrl)
        val lazy = html.replace("class=book-cover-img", "class=book-cover-img data-src='//images.example/b.jpg'")
        assertEquals("https://images.example/b.jpg", rankDetail(entry, lazy).coverUrl)
        assertEquals("", rankDetail(entry, lazy.replace("images.example", "127.0.0.1")).coverUrl)
        assertNull(studyCoverAddress("$skeletonUrl~tplv-resize:225:300.image?foo=1"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FanqieCoverTest {
    @Test
    fun oldDiskSkeletonIsIgnoredBeforeFetchingOrDecoding() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val hash =
            MessageDigest.getInstance("SHA-256").digest(skeletonUrl.toByteArray()).joinToString("") {
                "%02x".format(it)
            }
        val file = File(context.filesDir, "radar-covers/$hash.jpg")
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals("", context.radarImage(skeletonUrl) { error("Should not download a skeleton") })
    }

    @Test
    fun pngCoverNormalizesToBoundedJpegAndInvalidDataHasNoBitmap() {
        val source = Bitmap.createBitmap(225, 300, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        source.eraseColor(android.graphics.Color.BLUE)
        assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, out))
        source.recycle()
        val decoded = requireNotNull(decodeStudyCover(encodeStudyCover(out.toByteArray())))
        assertEquals(225, decoded.width)
        assertEquals(300, decoded.height)
        assertNull(decodeStudyCover(""))
        assertNull(decodeStudyCover("AQID"))
    }
}
