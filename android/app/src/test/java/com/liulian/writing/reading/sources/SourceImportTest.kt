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
