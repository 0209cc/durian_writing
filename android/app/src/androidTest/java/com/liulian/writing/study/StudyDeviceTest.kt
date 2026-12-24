package com.liulian.writing

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

/** 安卓对正则写法要求更严所以要在设备上实际加载这些规则 */
class StudyDeviceTest {
    @Test
    fun longDirectoryAndOfflineResume() =
        kotlinx.coroutines.runBlocking {
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val root = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "reader-test").toFile()
            val site = "https://example.org"
            val source =
                StudySource(
                    "海风",
                    site,
                    "/q?s={{key}}",
                    ".book",
                    "a@text",
                    link = "a@href",
                    toc = ".toc a",
                    chapterName = "text",
                    chapterLink = "href",
                    content = "#content",
                )
            val hit = StudyHit(source, "$site/book", "远航", "海星")
            val store =
                OnlineStore(root) { url, _ ->
                    if (url.encodedPath == "/book")
                        (1..601).joinToString("", "<div class=toc>", "</div>") { "<a href='/$it'>章$it</a>" }
                    else "<main id=content>正文${url.encodedPath}</main>"
                }
            val saved = store.add(hit)
            try {
                val directory = store.open(saved)
                assertEquals(601, directory.titles.size)
                assertEquals(0, directory.cached)
                assertEquals("正文/601", store.read(directory, 600).body)
                assertEquals(1, store.progress(directory, 600).cached)
                assertTrue(store.download(directory) {}.complete)
                val offline = OnlineStore(root) { _, _ -> error("意外联网") }
                val book = offline.list().single()
                assertEquals(600, book.position)
                assertEquals("正文/501", offline.read(book, 500).body)
            } finally {
                store.remove(saved)
                root.delete()
            }
        }

    @Test
    fun publicRankCover(): Unit =
        kotlinx.coroutines.runBlocking {
            org.junit.Assume.assumeTrue(
                androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("liveRadar") == "true"
            )
            val origin = "https://fanqienovel.com"
            val index = rankIndex(fetchStudy((origin + firstCategory.path).toHttpUrl(), 1_000_000))
            val link = index.links.first()
            val book = rankDetail(link, fetchStudy((origin + link.path).toHttpUrl(), 4_000_000))
            assertTrue(book.title.isNotBlank() && book.author.isNotBlank() && book.chapterCount > 0)
            val cover = requireNotNull(decodeStudyCover(fetchStudyCover(book.coverUrl)))
            android.util.Log.i(
                "NovelStudy",
                "${link.path} ${book.title} ${book.author} ${book.words} ${book.chapterCount}章 ${cover.width}x${cover.height}",
            )
        }

    @Test
    fun longChapterReflowsWithNoLostOrDuplicatedLines() =
        kotlinx.coroutines.runBlocking {
            val chapter =
                Chapter(title = "第一章 渡口", body = (1..500).joinToString("\n") { "第${it}行，渡江的人点起了灯。" + "夜色🌙".repeat(6) })
            val layout = paginateChapter(chapter, LeafMetrics(602, 1150, 36f, 44f, 29))
            assertTrue(layout.pages.size > 20)
            val lines = layout.pages.flatten()
            assertEquals(layout.text.replace("\n", ""), lines.joinToString("") { layout.slice(it) })
            assertTrue(lines.none { layout.slice(it).lastOrNull()?.isHighSurrogate() == true })
            for ((index, page) in layout.pages.withIndex()) assertEquals(index, layout.pageAt(page.first().start))
            assertEquals(layout.pages.lastIndex, layout.pageAt(Int.MAX_VALUE))
            val wide = paginateChapter(chapter, LeafMetrics(1200, 630, 36f, 44f, 29))
            val anchor = layout.pages[5].first().start
            val found = wide.pages[wide.pageAt(anchor)]
            assertTrue(anchor in found.first().start until found.last().end)
        }

    @Test
    fun legacyAndPagedSearchRulesOnAndroid() {
        val legacy =
            """{"bookSourceName":"小舟","bookSourceUrl":"https://paper.example/","ruleSearchUrl":"/s?q=searchKey&p=searchPage","ruleSearchList":"class.result@tag.li!0","ruleSearchName":"tag.b@text|tag.a@text#《|》","ruleSearchNoteUrl":"a.0@href"}"""
        val source = parseStudySources(legacy).single()
        assertEquals("3", source.request("纸船", 3).url.queryParameter("p"))
        val hit = source.hits("<ul class=result><li>书名<li><a href='/1'>《纸船》</a></ul>", source.url).single()
        assertEquals("纸船", hit.title)
        val api = source.copy(search = """/api,{"method":"POST","body":{"name":"{{key}}","page":{{page}}}}""")
        assertEquals("json", api.request("纸船", 7).body!!.contentType()!!.subtype)
        val sample = "<meta charset=gbk>纸船"
        assertEquals(sample, decodeReading(sample.toByteArray(charset("GBK")), null, null))
    }

    @Test
    fun reloadSourceAndResolveTemplates() {
        val site = "https://example.org/"
        val rule =
            StudySource("测试书源", site, "/search?q={{key}}", "$.books[*]", "$.name", link = "/book/{{$.id}}/{{$.slug}}")
        val restored = parseStudySources(rule.json().toString()).single()
        val hit = restored.hits("""{"books":[{"id":15,"slug":"a b","name":"纸船"}]}""", site).single()
        assertEquals("https://example.org/book/15/a+b", hit.url)
        assertEquals(123000L, "１２．３万在读".readingCount())
    }
}
