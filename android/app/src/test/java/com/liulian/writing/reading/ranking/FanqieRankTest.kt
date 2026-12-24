package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FanqieRankTest {
    private val signed =
        "https://images.example/novel-pic/one~tplv-resize:225:0.image?x-expires=200&x-signature=a%2Fb%3D"
    private val row =
        """{"bookId":"123","currentPos":1,"curent_category_id":1140,"pos_category_id":1140,
        "read_count":"501158","readCount":"0","thumbUri":"${signed.replace("&", "\\u0026")}"}"""
    private val other =
        """{"bookId":"456","currentPos":2,"read_count":"341810","thumbUri":"https://images.example/two"}"""
    private val board =
        """
        <div class=muye-rank-wrap-header><p>统计时间截止至<!-- -->12-23 24:00</p></div>
        <div class=rank-book-item><div class=book-item-index><h1>01</h1></div>
          <div class=title><a href='/page/123'>同名书</a></div><span class=book-item-count>在读：50.1万</span></div>
        <div class=rank-book-item><div class=book-item-index><h1>02</h1></div>
          <div class=title><a href='/page/456'>同名书</a></div><span class=book-item-count>在读：34.2万</span></div>
        <script>window.__INITIAL_STATE__={"rank":{"book_list":[$other,$row]}};</script>
    """
    private val html = """<div class=info-name><h1>同名书</h1></div><div class=page-abstract-content>渡口</div>"""
    private val page = """<script>window.__INITIAL_STATE__={"page":{"bookId":"123","author":"小舟"}};</script>"""

    @Test
    fun reorderedRowsUseIdAndOfficialRankNotNameOrArrayPosition() {
        val index = rankIndex(board)
        val first = index.links.first()
        assertEquals("统计时间截止至12-23 24:00", index.cutoff)
        assertEquals(listOf("在读：501158", "在读：341810"), index.links.map { it.readers })
        assertEquals(signed, first.rankCover)
        val book = rankDetail(first, html + page)
        assertEquals("小舟", book.author)
        assertEquals(signed, book.coverUrl)
        val snapshot = RadarDay("2026-12-24", firstCategory, index.copy(links = listOf(first)), listOf(book))
        assertEquals(snapshot, RadarDay.decode(snapshot.encode()))
        val old = JSONObject(snapshot.encode())
        old.getJSONArray("books").getJSONArray(0).remove(12)
        assertEquals("", RadarDay.decode(old.toString()).books.single().entry.rankCover)
    }

    @Test
    fun neverBorrowAnotherBooksImageOrCount() {
        for (bad in listOf(row.replace("123", "789"), row.replace("Pos\":1", "Pos\":3"), "$row,$row")) {
            val first = rankIndex(board.replace(row, bad)).links.first()
            assertEquals("", first.rankCover)
            assertEquals("在读：50.1万", first.readers)
        }
        for (value in listOf("0", "999999", "-1")) {
            val stale = rankIndex(board.replace("501158", value)).links.first()
            assertEquals("在读：50.1万", stale.readers)
        }
        assertThrows(StudyError::class.java) { rankIndex(board.replace("/page/456", "/page/123")) }
        assertThrows(StudyError::class.java) { rankIndex(board.replace("<h1>02", "<h1>01")) }
    }

    @Test
    fun compareExpiryOnlyForTheSamePictureAndNeverRegenerateTheSignature() {
        val first = rankIndex(board).links.first()
        fun cover(url: String): String {
            val state = page.replace("\"author\"", "\"thumbUrl\":\"$url\",\"author\"")
            return rankDetail(first, html + state).coverUrl
        }
        val shorter = signed.replace("225:0", "225:300").replace("expires=200", "expires=100")
        assertEquals(signed, cover(shorter))
        val changed = shorter.replace("one~", "new~")
        assertEquals(changed, cover(changed))
        assertEquals(signed, cover("http://127.0.0.1/bad"))
        assertThrows(StudyError::class.java) { rankDetail(first, html) }
        assertThrows(StudyError::class.java) { rankDetail(first, html + page + page.replace("123", "456")) }
        assertThrows(StudyError::class.java) {
            rankDetail(first, html + page + "<meta property='og:url' content='/page/456'>")
        }
    }

    @Test
    fun ignoreOtherBooksAndAuthorImagesWhenFallingBack() {
        val entry = RankLink(1, "/page/123", "")
        val unrelated =
            """
            <script type="application/ld+json">{"@type":"Person","image":"https://images.example/avatar"}</script>
            <script type="application/ld+json">{"name":"同名书外传","image":"https://images.example/other"}</script>
            <div class=page-header-info><div class=info-name><h1>同名书</h1></div></div>
            <div class=recommend><img class=book-cover-img src="https://images.example/recommend"></div>
        """
        assertEquals("", rankDetail(entry, html + unrelated).coverUrl)
        val matched = """<script type="application/ld+json">{"@id":"/page/123","images":["$signed"]}</script>"""
        assertEquals(signed, rankDetail(entry, html + unrelated + matched).coverUrl)
    }

    @Test
    fun stopOnRateLimitOrWrongCategory() = runBlocking {
        val requests = mutableListOf<String>()
        suspend fun attempt(data: String) = runCatching {
            readRanking(firstCategory, {}, { error("不应写入") }) { url, _ ->
                requests += url.encodedPath
                if (url.encodedPath == firstCategory.path) data else throw StudyError("书源访问频繁，请稍后继续")
            }
        }
            .exceptionOrNull()
        assertTrue(attempt(board.replace("1140", "1139")) is StudyError)
        assertEquals(listOf(firstCategory.path), requests)
        requests.clear()
        assertEquals("书源访问频繁，请稍后继续", attempt(board)?.message)
        assertEquals(listOf(firstCategory.path, "/page/123"), requests)
    }

    @Test
    fun unknownCountsStayUnknown() {
        assertEquals(501158L, "在读：501,158".readingCount())
        assertEquals(123000L, "１２．３万在读".readingCount())
        assertEquals(12000L, "1.2万人在读".readingCount())
        assertEquals(300000L, "30 万字".readingCount())
        for (label in listOf("在读：-3", "约 60%", "2026-12-24", "1,20", "1.2人", "暂无数据")) assertNull(label.readingCount())
    }
}
