package com.liulian.writing

import java.time.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Build29Test {
    @Test
    fun localNoonAndCatchup() {
        val morning = ZonedDateTime.parse("2026-03-07T11:55:00-05:00[America/New_York]")
        val noon = radarNoon(morning, null)
        assertEquals(Duration.ofMinutes(5), Duration.between(morning, noon))
        assertEquals(noon, radarNoon(morning.plusHours(5), "2026-03-06"))
        val tomorrow = radarNoon(noon, "2026-03-07")
        assertEquals(12, tomorrow.hour)
        assertEquals(23, Duration.between(noon, tomorrow).toHours())
    }

    @Test
    fun onlyLabeledRankSuggestionsSurvive() = runBlocking {
        val source =
            RankedBook(RankLink(1, "/page/125", ""), "雾江", "远帆", "仙侠", "渡口停航", listOf("雾里寻钟"), "")
                .material(firstCategory, "今日")
        val p = planStudy(source, 1, 1, 65536)
        val notes = mutableListOf<StudyPart>()
        runStudy(
            p,
            { task, _ ->
                assertTrue("选题推演：" in task)
                "**【开篇钩子】**\n选题推演：渡口为何停航？\n证据：目录 1 · 简介提及停航\n【黄金开篇】\n选题推演：让主角先听见钟声。\n证据：目录 1 · 第一条章名\n【金句赏析】\n不应出现\n证据：目录 1 · 简介"
            },
            { _, _ -> },
            { notes.add(it) },
        )
        val report = StudyReport(p.title, p.scope, p.calls, notes).toBook(source).savedStudy()!!
        assertEquals(listOf(StudyTopic.Hook, StudyTopic.Opening), report.cards.map { it.topic })
        assertTrue(report.copy(notes = notes.map { it.copy(body = it.body.replace("选题推演：", "")) }).cards.isEmpty())
    }

    @Test
    fun proseKeepsPunctuationAndShortLines() {
        val value = "起手：" + "水面".repeat(40) + "。**追问：**谁还在船上？\n\n渡口。"
        val parts = studyParagraphs(value)
        assertEquals(value.replace("\n", ""), parts.joinToString(""))
        assertEquals(3, parts.size)
    }

    @Test
    fun allEnabledSourcesAreBoundedIndependentAndDeduplicated() = runBlocking {
        val sources = (1..13).map { StudySource("源$it", "https://s$it.example", enabled = it != 13) }
        var live = 0
        var peak = 0
        val visits = mutableListOf<String>()
        val failures = mutableListOf<String>()
        searchTogether(
            sources + sources.first(),
            "夜行",
            { s, term ->
                visits.add(s.label)
                assertEquals("夜行", term)
                peak = maxOf(peak, ++live)
                kotlinx.coroutines.delay(10)
                live--
                if (s.label == "源2") throw StudyError("断线")
                emptyList()
            },
        ) { s, hits ->
            if (hits == null) failures.add(s.label)
        }
        assertEquals(12, peak)
        assertEquals(12, visits.size)
        assertEquals(sources.dropLast(1).map { it.label }.toSet(), visits.toSet())
        assertEquals(listOf("源2"), failures)
    }

    @Test
    fun formSearchJsonDirectoryAndCover() = runBlocking {
        val source =
            StudySource(
                    "夜航",
                    "https://books.example",
                    """/search,{"method":"POST","body":"q={{key}}&p={{page}}","charset":"GBK"}""",
                    "$.data",
                    "$.title",
                    "$.author",
                    "/book/{{$.id}}",
                    "$.data",
                    "$.chapter",
                    "/part/{{$.id}}",
                    "$.body",
                    tocUrl = "/toc/{{$.id}}",
                    cover = "$.art",
                )
                .checked()
        val request = source.request("书")
        val body = okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertEquals("POST", request.method)
        assertEquals("q=%CA%E9&p=1", body)
        val hit = source.hits("""{"data":[{"title":"雾江","id":101,"art":"/a.jpg"}]}""", source.url).single()
        assertEquals("https://books.example/a.jpg", hit.coverUrl)
        val book =
            downloadStudyBook(hit.copy(coverUrl = ""), {}) { url, _ ->
                when (url.encodedPath) {
                    "/toc/101" -> """{"data":[{"chapter":"渡口","id":7}]}"""
                    "/part/7" -> """{"body":"夜航"}"""
                    else -> error(url)
                }
            }
        assertEquals("夜航", book.chapter.body)
    }

    @Test
    fun radarRoundTripChangesHeatAndWeights() {
        fun sample(date: String, rank: Int, count: String): RadarDay {
            val b =
                RankedBook(
                    RankLink(rank, "/page/123", count),
                    "夜行",
                    "远帆",
                    "完结",
                    "系统 重生",
                    listOf("渡口"),
                    "30 万字",
                    "https://images.example/1.jpg",
                    120,
                    "2026-12-21",
                )
            return RadarDay(date, firstCategory, RankIndex(listOf(firstCategory), date, listOf(b.entry)), listOf(b))
        }
        val old = sample("2026-12-20", 4, "1.2万人在读")
        val fresh = sample("2026-12-22", 1, "1.5万人在读")
        assertEquals(fresh, RadarDay.decode(fresh.encode()))
        assertEquals("上升 3 位 · 在读 +3000", fresh.changes(old).values.single())
        assertTrue(old.changes(fresh).isEmpty())
        val heat = listOf(old, fresh).heat()
        assertEquals(15000L, heat.values.single())
        for (serial in listOf(true, false)) {
            val score = fresh.books.single().score(firstCategory, heat, serial, LocalDate.parse(fresh.day))
            assertEquals(100, score.weights.sum())
            assertTrue(score.total!! in 1..100)
        }
    }

    @Test
    fun legacyRowsAndLiteralLinksStayOnSite() = runBlocking {
        val request =
            StudySource(
                "江南",
                "https://books.example",
                "/s?q={{key}}",
                "#author@tbody@tr!0",
                ".odd.0@text",
                ".odd.1@text",
                "a.0@href##.com/##.la/",
            )
        val table = parseStudySources(request.json().toString()).single()
        val row = "<tr><td class=odd><a href='/novel'>夜行</a></td><td class=odd>远帆</td></tr>"
        val hit = table.hits("<table id=author>$row$row</table>", table.url).single()
        assertEquals("夜行", hit.title)
        assertEquals("远帆", hit.detail)
        val direct =
            parseStudySources(
                    request
                        .copy(
                            list = ".book",
                            name = "h3@text",
                            author = "",
                            link = """@onclick@js:result.match(/\('(.*?)', '', ''\)/)[1]""",
                            intro = "p@text",
                            content = "#story@text",
                        )
                        .json()
                        .toString()
                )
                .single()
        assertFalse(direct.json().toString().contains("@js:"))
        fun rows(handler: String) =
            direct.hits("""<div class=book onclick="$handler"><h3>夜行</h3><p>江上夜航。</p></div>""", direct.url)
        for (invalid in
            listOf("go('//other.example/1','','')", "go(dynamic,'','')", "go('/1','','');other()")) assertTrue(
            rows(invalid).isEmpty()
        )
        val found = rows("go('/novel', '', '');").single()
        assertEquals(hit.url, found.url)
        val book = downloadStudyBook(found, {}) { _, _ -> "<article id=story>夜航</article>" }
        assertEquals("江上夜航。", book.blurb)
    }

    @Test
    fun onlyPublicHttpsCoverLinks() {
        listOf(
                "file:///data/1",
                "https://192.168.1.1/",
                "http://books.example/",
                "https://u:p@books.example/",
                "https://[::1]/",
                "https://127.0.0.1/",
                "https://localhost/",
            )
            .forEach { assertNull(studyCoverAddress(it)) }
        assertNotNull(studyCoverAddress("https://images.example/a.jpg"))
    }
}
