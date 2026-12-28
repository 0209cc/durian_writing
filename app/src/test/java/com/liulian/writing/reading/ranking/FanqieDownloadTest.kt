package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun rankFixture(count: Int = 3) =
    """<script>window.__INITIAL_STATE__={"page":{"bookId":"123","chapterTotal":$count}}</script>""" +
        (1..count).joinToString("") {
            "<div class=chapter-item><a class=chapter-item-title href='/reader/$it'>第${it}章 渡口</a></div>"
        }

internal fun readerFixture(id: String) =
    """<script>window.__INITIAL_STATE__={"reader":{"chapterData":{"bookId":"123","itemId":"$id","needPay":0,"isChapterLock":false,"isPaidPublication":false,"isPaidStory":false}}}</script><div class=muye-reader-content><p>江上有雾。</p><p>第${id}艘船。</p></div>"""

class FanqieDownloadTest {
    @get:Rule val temp = TemporaryFolder()
    private val hit = RankedBook(RankLink(1, "/page/123", ""), "雾江夜行", "远帆", "", "", emptyList(), "").directHit()

    @Test
    fun resumeOnlyMissingAfterErrorAndReopenOffline() = runBlocking {
        val calls = mutableListOf<String>()
        val store =
            OnlineStore(temp.root) { url, _ ->
                val id = url.pathSegments.last()
                calls += id
                when {
                    id == "123" -> rankFixture()
                    id == "3" && calls.count { it == "3" } == 1 -> throw StudyError("断网")
                    else -> readerFixture(id)
                }
            }
        val entry = store.open(store.add(hit))
        assertTrue(runCatching { store.download(entry, 1..2) {} }.exceptionOrNull() is StudyError)
        assertEquals(setOf(1), store.list().single().offline)
        val copy = store.download(entry, 1..2) {}
        assertEquals(listOf("123", "2", "3", "3"), calls)
        assertEquals(setOf(1, 2), copy.offline)
        assertFalse(copy.complete)
        assertTrue(runCatching { store.download(entry, -1..2) {} }.exceptionOrNull() is StudyError)
        val offline = OnlineStore(temp.root) { _, _ -> error("network") }
        val restored = offline.open(offline.list().single())
        assertTrue(restored.hit.fromRank)
        assertEquals("江上有雾。\n第2艘船。", offline.read(restored, 1).body)
    }

    @Test
    fun rejectMismatchedAndRestrictedPages() = runBlocking {
        val toc = hit.fanqieDirectory { _, _ -> rankFixture() }
        val valid = readerFixture("1")
        for (bad in
            listOf(
                readerFixture("9"),
                valid.replace("123", "234"),
                valid.replace("false", "true"),
                valid.replace("\"needPay\":0", "\"needPay\":1"),
                valid.replace("江", "\uE011"),
                valid.replace("muye-reader-content", "preview"),
            )) {
            assertTrue(
                runCatching { toc.fanqieChapter(toc.rows.first()) { _, _ -> bad } }.exceptionOrNull() is StudyError
            )
        }
        for (bad in
            listOf(
                rankFixture().replace("/reader/1", "https://example.org/reader/1"),
                rankFixture().replace("123", "234"),
                rankFixture().replace("/reader/1", "/reader/2"),
                rankFixture().replace("Total\":3", "Total\":4"),
            )) {
            assertTrue(runCatching { hit.fanqieDirectory { _, _ -> bad } }.exceptionOrNull() is StudyError)
        }
    }

    @Test
    fun optionalPublicSnapshot() = runBlocking {
        val dir = System.getenv("NOVEL_PUBLIC_SNAPSHOT")?.let(::File) ?: return@runBlocking
        val book = hit.copy(url = "https://fanqienovel.com/page/7077516958534470656")
        val toc = book.fanqieDirectory { _, _ -> dir.resolve("page.html").readText() }
        assertEquals(4053, toc.rows.size)
        assertEquals("7081837085425926656", toc.rows.first().url.substringAfterLast('/'))
        val chapter = toc.fanqieChapter(toc.rows.first()) { _, _ -> dir.resolve("reader.html").readText() }
        assertTrue(chapter.body.length > 500 && chapter.body.requiresWebFont())
    }
}
