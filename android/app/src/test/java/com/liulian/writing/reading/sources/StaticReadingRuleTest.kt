package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class StaticReadingRuleTest {
    private val site = "https://paper.example/"

    @Test
    fun oldAndModernSourcesAreIndependentAndRoundTrip() = runBlocking {
        val legacy =
            """{"bookSourceName":"小舟","bookSourceUrl":"$site","enable":false,
          "ruleSearchUrl":"/s?word=searchKey&p=searchPage","ruleSearchList":"-class.result@tag.li!0",
          "ruleSearchName":"tag.b@text|tag.a@text#《|》","ruleSearchAuthor":"tag.i@text#作者：",
          "ruleSearchNoteUrl":"a.0@href","ruleChapterUrl":".catalog@href","ruleChapterList":"-#toc a",
          "ruleChapterName":"text","ruleContentUrl":"href","ruleBookContent":"#main@text",
          "loginUrl":"secret","header":"secret"}"""
        val other =
            JSONObject()
                .put("bookSourceName", "江")
                .put("bookSourceUrl", "https://river.example/")
                .put("searchUrl", "/s?q={{key}}")
                .put(
                    "ruleSearch",
                    """{"bookList":"@json:$.data[*].items[1:]","name":"$.title||$.names[-1]","bookUrl":"/b/{{$.book.id}}","author":"@js:secret"}""",
                )
        val sources = parseStudySources("[$legacy,$other]")
        val source = sources.first()
        assertFalse(source.enabled)
        assertEquals("1", source.searchUrl("书").queryParameter("p"))
        for (s in sources) {
            assertFalse(s.json().toString().contains("secret"))
            assertEquals(s, parseStudySources(s.json().toString()).single())
        }
        val hits =
            source.hits("<ul class=result><li>标题<li><a href=/1>北风</a><li><a href=/2>《晴》</a><i>作者：甲</i></ul>", site)
        assertEquals(listOf("晴", "北风"), hits.map { it.title })
        assertEquals("甲", hits.first().detail)
        val directory =
            studyDirectory(hits.first()) { url, _ ->
                when (url.encodedPath) {
                    "/2" -> "<a class=catalog href=/list>完整</a>"
                    "/list" -> "<div id=toc><a href=/c2>下</a><a href=/c1>上</a></div>"
                    else -> error(url)
                }
            }
        assertEquals(listOf("上", "下"), directory.rows.map { it.title })
        val api = sources.last()
        val hit = api.hits("""{"data":[{"items":[{}, {"names":["原名","青灯"],"book":{"id":"a b"}}]}]}""", api.url).single()
        assertEquals("青灯", hit.title)
        assertEquals("https://river.example/b/a+b", hit.url)
    }

    @Test
    fun chainedCssAndIndexesKeepParentScope() {
        val doc = Jsoup.parse("<main><p><b>甲</b><i>乙</i></p><p><b>丙</b><i>丁</i></p></main>")
        fun texts(rule: String) = StaticReadingRule(rule).values(doc)
        assertEquals(listOf("丙", "甲"), texts("main > p[-1:0]@children[0]@text"))
        assertEquals(listOf("甲", "乙", "丙", "丁"), texts("b@text%%i@text"))
        assertEquals(listOf("丙", "乙"), texts("p[!0]@b@text&&p:first-child@i@text"))
    }

    @Test
    fun executableOrUnboundedRulesAreRejected() {
        for (rule in
            listOf(
                "@js:run()",
                "@css:a:matches(foo)@text",
                "a[href~=abc]@text",
                "p@text##.*",
                "$.data[?(@.ok)]",
                "p[1:3:0]@text",
            )) {
            assertThrows(StudyError::class.java) { StaticReadingRule(rule) }
        }
    }
}
