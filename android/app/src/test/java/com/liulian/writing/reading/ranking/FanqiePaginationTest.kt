package com.liulian.writing

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class FanqiePaginationTest {
    private val category = RankCategory("女频新书榜", "分类", "/rank/0_1_1139")

    private fun rows(ranks: IntRange) = ranks.joinToString(",") { i ->
        """{"bookId":"$i","currentPos":$i,"curent_category_id":1139,"pos_category_id":1139,"read_count":"${90000 - i}"}"""
    }

    private fun start(total: Int = 100): String {
        val ranks = 1..minOf(10, total)
        val cards = ranks.joinToString("") { i ->
            """<div class=rank-book-item><div class=book-item-index><h1>$i</h1></div>
                <div class=title><a href='/page/$i'>书</a></div></div>"""
        }
        return """$cards<script>window.__INITIAL_STATE__={"rank":{"total_num":$total,
            "rankVersion":"1798166400","book_list":[${rows(ranks)}]}};</script>"""
    }

    private fun page(ranks: IntRange, total: Int = 100) =
        """{"code":0,"data":{"total_num":$total,"rankVersion":"1798166400","book_list":[${rows(ranks)}]}}"""

    private fun detail(id: Int) =
        """<script>window.__INITIAL_STATE__={"page":{"bookId":"$id","bookName":"书$id","abstract":"介绍"}};</script>"""

    @Test
    fun publicPagesStopAtThirtyAndDetailsAreBoundedAndOrdered() = runBlocking {
        val offsets = mutableListOf<Int>()
        val books = mutableListOf<RankedBook>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val firstBatch = CompletableDeferred<Unit>()
        lateinit var index: RankIndex
        readRanking(category, { index = it }, { books += it }) { url, _ ->
            when (url.encodedPath) {
                category.path -> start()
                "/api/rank/category/list" -> {
                    assertEquals("0", url.queryParameter("gender"))
                    assertEquals("1", url.queryParameter("rankMold"))
                    assertEquals("1139", url.queryParameter("category_id"))
                    assertEquals("1798166400", url.queryParameter("rank_version"))
                    assertEquals("10", url.queryParameter("limit"))
                    val offset = url.queryParameter("offset")!!.toInt()
                    offsets += offset
                    page(offset + 1..offset + 10)
                }
                else -> {
                    val id = url.encodedPath.substringAfterLast('/').toInt()
                    val n = active.incrementAndGet()
                    peak.updateAndGet { maxOf(it, n) }
                    if (n == 3) firstBatch.complete(Unit)
                    if (id in 2..4) withTimeout(5000) { firstBatch.await() }
                    if (id == 2) delay(30)
                    active.decrementAndGet()
                    detail(id)
                }
            }
        }
        assertEquals(listOf(10, 20), offsets)
        assertEquals(3, peak.get())
        assertEquals((1..30).toList(), index.links.map { it.rank })
        assertEquals(index.links, books.map { it.entry })
        assertEquals("在读：89970", books.last().entry.readers)
    }

    @Test
    fun missingRowsVersionChangesOrDuplicateBooksNeverPublishAnIndex() = runBlocking {
        val valid = page(11..20)
        for (bad in listOf(
            page(11..19),
            valid.replace("1798166400", "1798080000"),
            valid.replace("1139", "1140"),
            valid.replace("\"bookId\":\"11\"", "\"bookId\":\"1\""),
            valid.replace("\"currentPos\":11", "\"currentPos\":12"),
        )) {
            val failure = runCatching {
                readRanking(category, { error("不应发布残缺榜单") }, { error("不应请求详情") }) { url, _ ->
                    if (url.encodedPath == category.path) start() else bad
                }
            }.exceptionOrNull()
            assertTrue(failure is StudyError)
        }
    }

    @Test
    fun cancellationStopsInFlightDetailsAndSkipsSubsequentBatches() = runBlocking {
        val active = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val seen = mutableListOf<Int>()
        val job = launch {
            readRanking(category, {}, { seen += it.entry.rank }) { url, _ ->
                when (url.encodedPath) {
                    category.path -> start(6)
                    "/page/1" -> detail(1)
                    "/page/2", "/page/3", "/page/4" -> try {
                        if (active.incrementAndGet() == 3) started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        active.decrementAndGet()
                    }
                    else -> error("取消后不应再请求")
                }
            }
        }
        withTimeout(5000) { started.await() }
        job.cancelAndJoin()
        assertEquals(0, active.get())
        assertEquals(listOf(1), seen)
    }

    @Test
    fun shortLastPageAndMidBatchRateLimitStopAtFirstFailedBatch() = runBlocking {
        val seen = mutableListOf<Int>()
        val failure = runCatching {
            readRanking(category, { assertEquals(12, it.links.size) }, { seen += it.entry.rank }) { url, _ ->
                when (url.encodedPath) {
                    category.path -> start(12)
                    "/api/rank/category/list" -> page(11..12, 12)
                    "/page/1" -> detail(1)
                    "/page/2" -> throw StudyError("书源访问频繁，请稍后继续")
                    "/page/3", "/page/4" -> awaitCancellation()
                    else -> error("不应继续请求下一批")
                }
            }
        }.exceptionOrNull()
        assertEquals("书源访问频繁，请稍后继续", failure?.message)
        assertEquals(listOf(1), seen)
    }
}
