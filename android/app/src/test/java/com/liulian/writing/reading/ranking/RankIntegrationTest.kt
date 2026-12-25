package com.liulian.writing

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RankIntegrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun concurrentChaptersRemainOrderedAndReusable() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val calls = AtomicInteger()
        val barrier = CompletableDeferred<Unit>()
        val store = OnlineStore(temp.root) { url, _ ->
            if (url.encodedPath == "/page/123") rankFixture(8) else {
                calls.incrementAndGet()
                val n = active.incrementAndGet()
                peak.updateAndGet { maxOf(it, n) }
                if (n == 3) barrier.complete(Unit)
                withTimeout(5000) { barrier.await() }
                active.decrementAndGet()
                readerFixture(url.pathSegments.last())
            }
        }
        val hit = RankedBook(RankLink(2, "/page/123", ""), "雾江", "远帆", "", "", emptyList(), "").directHit()
        val entry = store.open(store.add(hit))
        val copy = store.download(entry, 1..6) {}
        assertEquals((1..6).toSet(), copy.offline)
        assertEquals(3, peak.get())
        store.download(copy, 1..6) {}
        for (i in 1..6) assertTrue(store.read(copy, i).body.endsWith("第${i + 1}艘船。"))
        assertEquals(6, calls.get())
    }

    // 联网冒烟需显式启用，不向模型发送任何内容，也不写入本地书库。
    @Test
    fun publicBoardAndFirstChapterWhenEnabled() = runBlocking {
        if (System.getenv("NOVEL_LIVE_RANK") != "1") return@runBlocking
        val books = mutableListOf<RankedBook>()
        val start = System.nanoTime()
        readRanking(firstCategory, {}, { books.add(it) })
        assertEquals((1..30).toList(), books.map { it.entry.rank })
        assertEquals(30, books.distinctBy { it.entry.path }.size)
        val saved = RadarDay("2026-12-25", firstCategory, RankIndex(listOf(firstCategory), "", books.map { it.entry }), books)
        assertEquals(saved, RadarDay.decode(saved.encode()))
        println("rank=${books.size}, elapsedMs=${(System.nanoTime()-start)/1000000}")
        val directory = books.first().directHit().fanqieDirectory(::fetchStudy)
        val chapter = directory.fanqieChapter(directory.rows.first(), ::fetchStudy).forFanqieStudy()
        assertTrue(chapter.body.isNotBlank() && !chapter.body.requiresWebFont())
        println("chapters=${directory.rows.size}, firstBodyLength=${chapter.body.length}")
    }
}
