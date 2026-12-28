package com.liulian.writing

import okhttp3.Request
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StudySearchPagesTest {
    private val first = StudySource("甲", "https://a.example", "/find?q={{key}}<,&p={{page}}>")
    private val second = StudySource("乙", "https://b.example", "/search/{{key}}")

    private fun Request.text() = Buffer().also { body!!.writeTo(it) }.readUtf8()

    @Test
    fun oldFormCharsetAndPageVariants() {
        val source = first.copy(search = legacySearchUrl("/s@q=searchKey{,&p=searchPage}|charset=GBK"))
        assertEquals("q=%CA%E9", source.request("书").text())
        assertEquals("q=%CA%E9&p=2", source.request("书", 2).text())
        assertThrows(StudyError::class.java) { legacySearchUrl("/s@q=searchKey|headers=private") }
    }

    @Test
    fun urlFormAndPageChoices() {
        val term = "夜 航&extra=1+?"
        assertNull(first.request(term).url.queryParameter("p"))
        val url = first.request(term, 7).url
        assertEquals(term, url.queryParameter("q"))
        assertEquals("7", url.queryParameter("p"))
        assertNull(url.queryParameter("extra"))
        val form = first.copy(search = """/s, {"method":"post","body":"q={{key}}&p={{page}}","charset":"GBK"}""")
        assertEquals("q=%CA%E9%20%26&p=3", form.request("书 &", 3).text())
        assertEquals("GBK", form.request("书").tag(String::class.java))
        assertThrows(StudyError::class.java) { first.request(term, 0) }
    }

    @Test
    fun jsonObjectOrSerializedBodyUsesValueSubstitutionNotTextInjection() {
        val term = "书\",\"admin\":true,\"p\":\"{{page}}\\尾"
        val template = """{"q":"{{key}}","page":{{page}},"filters":["{{key}}","{{page}}",true]}"""
        for (body in listOf(template, JSONObject.quote(template))) {
            val source = first.copy(search = """/api, {"method":"POST","body":$body}""")
            val request = source.request(term, 9)
            assertEquals("POST", request.method)
            assertEquals("json", request.body!!.contentType()!!.subtype)
            assertEquals(0, request.headers.size)
            val decoded = JSONObject(request.text())
            assertEquals(term, decoded.getString("q"))
            assertFalse(decoded.has("admin"))
            assertEquals(9, decoded.get("page"))
            assertEquals(term, decoded.getJSONArray("filters").getString(0))
            assertEquals("9", decoded.getJSONArray("filters").get(1))
        }
    }

    @Test
    fun rejectsPrivateOrDynamicOptionsAndRevalidatesEachPageOrigin() {
        val offset = first.copy(search = "/s?q={{key}}&p={{page+1}}")
        assertTrue(offset.hasSearchPage)
        assertEquals("2", offset.request("书").url.queryParameter("p"))
        assertEquals("2147483648", offset.request("书", Int.MAX_VALUE).url.queryParameter("p"))
        val paths =
            listOf(
                "/s?q={{key}}&p={{page+1+1}}",
                "/s?q={{key}}&p={{page+dynamic()}}",
                "/s?q={{key}}&p={{(page-1)*10000}}",
                "/s?q={{key}}&p={{page+1}}&next={{unknown}}",
                "/s?q={{key}}&cookie=secret",
                "/s?q={{key}}<js>bad</js>",
                """/s?q={{key}},{"headers":{"Authorization":"secret"}}""",
                """/s?q={{key}},{"followRedirects":true}""",
                """/s?q={{key}},{"webView":true}""",
                """/s?q={{key}},{"method":"GET"} trailing""",
                """/s,{"method":"POST","body":{"key":"{{key}}","nested":{"cookie":"x"}}}""",
                """/s,{"method":"POST","body":"q={{key}}&x=@js:bad"}""",
                """/s,{"method":"POST","body":{"{{key}}":"not a value"}}""",
            )
        for (path in paths) assertThrows(path, StudyError::class.java) { first.copy(search = path).request("书") }
        val other = first.copy(search = "</s,//other.example/s>?q={{key}}")
        assertEquals("a.example", other.request("书").url.host)
        assertThrows(StudyError::class.java) { other.request("书", 2) }
    }

    @Test
    fun stableRankingAndSourceSelectionAcrossPages() {
        val sources = listOf(first, second, first.copy(url = "https://A.example/"), second.copy(enabled = false))
        assertEquals(listOf(first, second), sources.searchableSources())
        val pages = StudySearchPages(sources.searchableSources(), "夜航", null)
        val a = StudyHit(first, "https://a.example/1", "《夜 航》", "作者：小舟")
        val b = StudyHit(second, "https://b.example/2", "夜航", "小舟")
        val other = a.copy(url = "https://a.example/3", detail = "北风")
        val author = a.copy(url = "https://a.example/4", title = "远山", detail = "夜航")
        val partial = a.copy(url = "https://a.example/5", title = "夜航记")
        pages.accept(second, listOf(b))
        assertEquals(mapOf(first to 1), pages.pending)
        pages.accept(first, listOf(partial, author, other, a, a))
        assertEquals(listOf(other, author, partial), pages.results())
        assertEquals(listOf(other, a, b), pages.versions(a))
        assertEquals(2, pages.rows().first().sourceCount)
        pages.verified(b, 200)
        assertEquals(b, pages.results().first())
        assertEquals(listOf(b, other, a), pages.versions(a))
        assertEquals(mapOf(first to 2), pages.pending)
        pages.accept(first, listOf(a))
        assertTrue(pages.pending.isEmpty())
        assertEquals(3, pages.size)
    }

    @Test
    fun missingAuthorsShareOneRowWithoutLosingLinksAndRankStillRequiresAuthor() {
        val a = StudyHit(first, "https://a.example/1", "夜航", "")
        val b = a.copy(url = "https://a.example/2")
        val pages = StudySearchPages(listOf(first), "夜航", null)
        pages.accept(first, listOf(a, b))
        assertEquals(listOf(a), pages.results())
        assertEquals(listOf(a, b), pages.versions(a))
        val rank = RankedBook(RankLink(1, "/page/1", ""), "夜航", "小舟", "", "", emptyList(), "")
        val exact = StudySearchPages(listOf(first), "夜航", rank)
        exact.accept(first, listOf(a))
        assertTrue(exact.results().isEmpty())
        assertEquals(2, exact.pending[first])
        val hit = b.copy(detail = "作者：小舟")
        exact.accept(first, listOf(hit))
        assertEquals(listOf(hit), exact.results())
        exact.accept(first, emptyList())
        assertTrue(exact.pending.isEmpty())
    }
}
