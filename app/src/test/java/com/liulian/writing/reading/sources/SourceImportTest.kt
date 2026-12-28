package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SourceImportTest {
    private val src =
        StudySource(
            "春江",
            "https://books.example.org",
            "/search?q={{key}}",
            "class.item",
            "tag.h3.0@tag.a.0@text##《|》",
            "tag.p.1@tag.a.0@text##作者：",
            "tag.a.0@href",
            "class.full_chapters@children[0]@tag.a",
            "text",
            "href",
            "class.con.0@tag.p@text",
            tocUrl = "class.catalog-more.0@href",
            nextTocUrl = "id.pages.0@class.gr.0@href",
            nextContentUrl = "class.prenext.0@tag.span.-1@text.下一页.0@href",
        )

    @Test
    fun mixedBatchAndDuplicateProtection() {
        val row = src.json()
        val data =
            "\uFEFF[$row,${src.copy(url = src.url + "/").json()},null,${src.copy(search = "@js:invalid").json()},{}]"
        val result = readSourceBatch(data.byteInputStream(), emptyList())
        assertEquals(listOf(src), result.additions)
        assertEquals(1, result.duplicates)
        assertEquals(3, result.skipped.size)
        assertEquals(2, readSourceBatch(data, listOf(src.copy(enabled = false))).duplicates)
        assertEquals(listOf(src), parseStudySources(row.toString()))
        for (bad in listOf("[]", "{} trailing", "<html>", "[", "x".repeat(SOURCE_LIMIT + 1))) assertThrows(
            StudyError::class.java
        ) {
            readSourceBatch(bad, emptyList())
        }
        assertThrows(StudyError::class.java) { readSourceBatch(byteArrayOf(-1).inputStream(), emptyList()) }
    }

    @Test
    fun exactLimitAndExtraByteAreCheckedOnTheStream() {
        val json = src.json().toString().toByteArray()
        fun padded(extra: Int): java.io.InputStream {
            val padding =
                object : java.io.InputStream() {
                    var left = 50 * 1024 * 1024 - json.size + extra

                    override fun read() = if (left-- > 0) 32 else -1

                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                        if (left <= 0) return -1
                        val count = minOf(left, length)
                        bytes.fill(32, offset, offset + count)
                        left -= count
                        return count
                    }
                }
            return java.io.SequenceInputStream(json.inputStream(), padding)
        }
        assertEquals(listOf(src), readSourceBatch(padded(0), emptyList()).additions)
        assertEquals(
            SOURCE_TOO_LARGE,
            assertThrows(StudyError::class.java) {
                    readSourceBatch(padded(1), emptyList())
                }
                .message,
        )
    }

    @Test
    fun largeBundleKeepsStaticRulesAndSkipsDynamicRows() {
        val rows =
            (1..504).map { n ->
                src.copy(url = "https://books$n.example.org").json().apply {
                    remove("searchOnly")
                    put("jsLib", "x".repeat(1600))
                    put("searchUrl", """@js:var url = baseUrl + "/find?q={{key}}"; result=url;""")
                }
            }
        val data = rows.joinToString(prefix = "[", postfix = ", {\"searchUrl\":\"@js:dynamic()\"}]")
        val batch = readSourceBatch(data.byteInputStream(), emptyList())
        assertEquals(504, batch.additions.size)
        assertEquals(1, batch.skipped.size)
        assertEquals("/find?q={{key}}", batch.additions.last().search)
        assertFalse(batch.additions.last().searchOnly)
    }

    @Test
    fun fallbackLinkIsCanonicalBeforeTheFirstSearch() {
        val row = src.copy(link = "//div[unknown()]/@href||a.0@href", content = "@js:unsupported()" ).json()
        val imported = readSourceBatch(row.toString(), emptyList()).additions.single()
        assertTrue(imported.searchOnly)
        assertEquals("tag.a.0@href", imported.link)
        assertEquals(imported, parseStudySources(imported.json().toString()).single())
        val html = "<div class=item><h3><a href='/1'>雨夜</a></h3><a href='/2'>作者</a></div>"
        assertEquals(src.url + "/1", imported.hits(html, src.url).single().url)
    }

    @Test
    fun brokenReadingGroupsCannotDiscardOrPolluteSearch() {
        for (key in listOf("ruleBookInfo", "ruleToc", "ruleContent")) {
            val json = src.copy(detailIntro = "#extra@text", detailCover = "img@src", enabled = false).json()
                .put(key, "{bad json")
            val imported = readSourceBatch(json.toString(), emptyList()).additions.single()
            assertTrue(imported.searchOnly)
            assertFalse(imported.enabled)
            assertEquals(listOf("", "", "", "", "", "", "", "", ""), with(imported) {
                listOf(toc, chapterName, chapterLink, content, tocUrl, nextTocUrl, nextContentUrl, detailIntro, detailCover)
            })
            assertEquals(imported, parseStudySources(imported.json().toString()).single())
        }
    }

    @Test
    fun onlyKeepStaticSearchPathsAndRemovePostProcessing() {
        val row = src.copy(
            list = ".item||//div[unknown()]",
            name = "h3@text@js:result.replace(/secret/, '')",
            author = "@js:secret()",
            link = "a@href##^##https://other.example",
            content = "@js:secret()",
            detailIntro = "#extra@text",
            intro = "p@text",
            search = """{{cookie.removeCookie(source.getKey())}} /find?q={{key}},{"headers":{"Cookie":"secret"},"webView":true}""",
        ).json()
        val imported = readSourceBatch(row.toString(), emptyList()).additions.single()
        assertTrue(imported.searchOnly)
        assertFalse(imported.json().toString().contains("secret"))
        assertEquals("", imported.detailIntro)
        assertEquals("", imported.author)
        assertEquals("书", imported.request("书").url.queryParameter("q"))
        val hit = imported.hits("<div class=item><h3>夜航</h3><a href=/a></a><p>秋天</p></div>", src.url).single()
        assertEquals("夜航", hit.title)
        assertEquals("秋天", hit.intro)
        assertEquals("${src.url}/a", hit.url)
    }

    @Test
    fun staticJsonSlotsAndPageOffsetsUseOnlySourceData() {
        val json = src.copy(
            list = "data.books", name = "title", author = "writer", link = "${src.url}/book/{$.id}",
            search = "/find?q={{key}}&start={{(page-1)*20}}&p={{page-1}}", content = "",
        ).json()
        val imported = readSourceBatch(json.toString(), emptyList()).additions.single()
        assertTrue(imported.searchOnly)
        assertTrue(imported.hasSearchPage)
        assertEquals("40", imported.request("书", 3).url.queryParameter("start"))
        assertEquals("2", imported.request("书", 3).url.queryParameter("p"))
        val hits = imported.hits("""{"data":{"books":[{"title":"山","id":"a/b","writer":"月"},{"title":"无链接"}]}}""", src.url)
        assertEquals("${src.url}/book/a%2Fb", hits.single().url)
        assertEquals("月", hits.single().detail)
    }

    @Test
    fun limitedXPathAndMatchingLinkAliasReadRealAttributes() {
        val sample = "<ul class='books small'><li><a href='/novel/1'>秋雨</a></li></ul>"
        for (row in listOf(
            src.copy(list = "//ul[contains(@class,'books')]/li", name = "//a/text()", link = "//a/@href"),
            src.copy(list = "li", name = """a@text@put:{u:"a.0@href"}""", link = "@get:{u}"),
        )) {
            val source = readSourceBatch(row.json().toString(), emptyList()).additions.single()
            val hit = source.hits(sample, source.url).single()
            assertEquals("秋雨", hit.title)
            assertEquals("${src.url}/novel/1", hit.url)
        }
    }

    @Test
    fun rejectMissingOrDynamicSearchEssentials() {
        for (bad in listOf(
            src.copy(search = "/find?q={{dynamic(key)}}"), src.copy(search = "@js:makeUrl(key)"),
            src.copy(list = "@js:makeList(result)"), src.copy(name = "@js:makeTitle()"),
            src.copy(link = "$.id@js:makeLink(result)"), src.copy(link = "https://other.example/b/{{$.id}}"),
            src.copy(link = "/fixed"), src.copy(link = ""), src.copy(search = "https://other.example/?q={{key}}"),
        )) {
            val result = readSourceBatch(bad.json().toString(), emptyList())
            assertEquals(bad.toString(), 1, result.skipped.size)
        }
    }

    @Test
    fun addressesAreNotArbitraryIntents() {
        assertEquals(SOURCE_EXAMPLE, sourceAddress(" $SOURCE_EXAMPLE\n").toString())
        for (value in
            listOf(
                "http://example.org",
                "https://user@host.net",
                "file:///storage",
                "intent://example.org",
                "https://localhost/",
                "https://127.0.0.1/",
                "https://[::1]/",
                "https://a.com/a#b",
                "https://a.com/a\nb",
            )) assertThrows(StudyError::class.java) { sourceAddress(value) }
    }

    @Test
    fun exampleDownloadMatchesLocalFixtureWhenRequested() {
        val local = System.getenv("NOVEL_VERIFY_DOWNLOAD") ?: return
        val expected = java.io.File(local).inputStream().use { readSourceBatch(it, emptyList()) }
        val downloaded = runBlocking { downloadSources(SOURCE_EXAMPLE, emptyList()) }
        assertTrue("Remote sample changed", expected == downloaded)
    }

    @Test
    fun staticRulesResolveDirectoryAndPages() = runBlocking {
        val hit =
            src.checked()
                .hits("""<div class=item><h3><a href=/book>《山海》</a></h3><p>小说</p><p><a>作者：小舟</a></p></div>""", src.url)
                .single()
        assertEquals("山海", hit.title)
        assertEquals("小舟", hit.detail)
        val book =
            downloadStudyBook(hit, {}) { url, _ ->
                when (url.encodedPath) {
                    "/book" -> "<a class=catalog-more href='/toc/1'>全部</a>"
                    "/toc/1" ->
                        "<div class=full_chapters><ul><li><a href='a'>上</a></ul></div><div id=pages><a class=gr href='2'>下页</a></div>"
                    "/toc/2" -> "<div class=full_chapters><ul><li><a href='b'>下</a></ul></div>"
                    "/toc/a" ->
                        "<div class=con><p>甲</p><p>乙</p></div><div class=prenext><span></span><span><a href='a_2'>下一页</a></span></div>"
                    "/toc/a_2" ->
                        "<div class=con><p>丙</p></div><div class=prenext><span><a href='b'>下一章</a></span></div>"
                    "/toc/b" -> "<div class=con><p>丁</p></div>"
                    else -> error(url)
                }
            }
        assertEquals(listOf("上", "下"), book.chapters.map { it.title })
        assertEquals(listOf("甲\n乙\n丙", "丁"), book.chapters.map { it.body })
    }
}
