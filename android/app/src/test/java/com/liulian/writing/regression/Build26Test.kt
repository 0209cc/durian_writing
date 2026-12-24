package com.liulian.writing

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal val exampleMap26 =
    """{"name":"雾江行旅图","places":[{"name":"松岭","x":18,"y":22,"type":"山岭"},{"name":"渡口","x":38,"y":56,"type":"港口"},{"name":"雁城","x":76,"y":36,"type":"城池"},{"name":"南关","x":63,"y":81,"type":"关隘"}],"roads":[["松岭","渡口"],["渡口","雁城"],["雁城","南关"]],"rivers":[[[0,45],[22,64],[45,48],[64,57],[98,50]]]}"""

class Build26Test {
    @Test
    fun platformAndDedupe() {
        assertEquals(6, PublishingPlatform.entries.map { titleTask(it.title) }.distinct().size)
        fun parse(s: String) = parseTitles(JSONObject("""{"titles":[$s]}"""))
        assertEquals("青山", parse(""""《青山》","雾起","断桥","玉河","清歌"""").first())
        for (bad in listOf(""""雾起"""", """"青山","雾起","雾 起！","玉河","清歌"""", """"青山","雾起","","玉河","清歌"""")) assertTrue(
            runCatching { parse(bad) }.isFailure
        )
    }

    @Test
    fun onlyVisibleReferenceIsUsed() {
        val second = Chapter(title = "乙", body = "渡船", summary = "夜航")
        val b =
            Book(
                title = "江城",
                notes = "秘密",
                story = Story(setting = "云州"),
                chapters = listOf(Chapter(title = "甲", body = "剧透"), second),
            )
        assertEquals("书名：江城\n章节：乙\n摘要：夜航\n正文：渡船", b.studioReference(second.id))
        assertNull(b.studioReference("已删除"))
        assertNull(b.copy(trash = true).studioReference(second.id))
        val long = b.copy(chapters = listOf(second.copy(body = "🌙".repeat(3000)))).studioReference(second.id)!!
        assertEquals(2500, long.codePointCount(0, long.length))
        assertTrue(long.endsWith("🌙"))
    }

    @Test
    fun mapIsEditableAndRejectsBrokenGeometry() {
        val map = parseAtlas(JSONObject(exampleMap26))
        assertEquals(12, map.marks.size)
        assertEquals(map, AtlasMap.decode(map.encode()))
        assertEquals(11, map.replace(0, null).marks.size)
        for (bad in
            listOf(
                exampleMap26.replace(":18,", ":118,"),
                exampleMap26.replaceFirst("松岭", "南关"),
                exampleMap26.replace("[\"松岭\"", "[\"山谷\""),
            )) assertTrue(runCatching { parseAtlas(JSONObject(bad)) }.isFailure)
    }

    @Test
    fun scopedRankAndStudy() = runBlocking {
        val html =
            """<div class=arco-menu-inline><div class=arco-menu-inline-header>阅读榜</div><a href='/rank/1_2_1140'>仙侠</a><a href='//example.org'>无效</a></div>
            <div class=rank-book-item><div class=book-item-index><h1>01</h1></div><div class=title><a href='/page/1234'>雾</a></div></div>"""
        val detail =
            """<div class=info-name><h1>雾江</h1></div><div class=page-abstract-content>夜航遇险</div><div class=chapter-item><a class=chapter-item-title>夜航</a></div>"""
        assertTrue(rankIndex(html.replace("/page/1234", "//example.org")).links.isEmpty())
        val results = mutableListOf<RankedBook>()
        readRanking(firstCategory, { assertEquals(1, it.categories.size) }, { results.add(it) }) { url, _ ->
            assertEquals("fanqienovel.com", url.host)
            if (url.encodedPath == firstCategory.path) html else detail
        }
        val book = results.single().material(firstCategory, "今日")
        assertTrue(book.isRankMaterial && "夜航遇险" in book.chapter.body)
        val p = planStudy(book, 1, 1, 65536)
        val notes = mutableListOf<StudyPart>()
        runStudy(
            p,
            { task, data ->
                assertTrue("不是正文" in task && "公开章名" in data)
                "【世界观】\n水路受阻\n证据：目录 1 · 简介\n【黄金开篇】\n无依据\n证据：目录 1 · 简介"
            },
            { _, _ -> },
            { notes.add(it) },
        )
        val saved = StudyReport(p.title, p.scope, p.calls, notes).toBook(book).savedStudy()!!
        assertEquals(StudyTopic.World, saved.cards.single().topic)
    }

    @Test
    fun verifyExternalSnapshotWhenAvailable() {
        val dir = File("build/rank-check")
        if (!dir.isDirectory) return
        val index = rankIndex(dir.resolve("rank.html").readText())
        val category = index.categories.first { it.path == firstCategory.path }
        val book = rankDetail(index.links.first(), dir.resolve("book.html").readText())
        println(
            "$category ${index.categories.size} categories, ${index.links.size} entries, ${index.cutoff}, ${book.title}, ${book.author}, ${book.tags}, ${book.words}, ${book.headings.size} headings"
        )
        println(
            "Cover available: ${book.coverUrl.isNotBlank()}, chapters: ${book.chapterCount}, updated: ${book.updated}"
        )
        assertTrue(book.coverUrl.startsWith("https://"))
        assertTrue(book.chapterCount > 0)
        assertEquals(firstCategory, category)
        assertEquals(10, index.links.size)
        assertTrue(book.headings.isNotEmpty() && book.abstract.isNotEmpty() && book.author.isNotBlank())
    }
}
