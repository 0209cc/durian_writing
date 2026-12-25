package com.liulian.writing

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineBooksTest {
    @get:Rule val tmp = TemporaryFolder()
    private val source =
        StudySource(
            "海风",
            "https://books.example",
            "/find?q={{key}}",
            ".book",
            "a@text",
            "",
            "a@href",
            ".toc a",
            "text",
            "href",
            "#body",
            nextTocUrl = ".next@href",
            nextContentUrl = ".more@href",
            detailIntro = ".intro",
        )
    private val hit = StudyHit(source, source.url + "/novel", "夜航", "小舟")

    private fun toc(vararg ids: String) =
        ids.joinToString("", "<div class=toc>", "</div>") { "<a href='/$it'>章$it</a>" }

    private fun body(s: String) = "<main id=body>$s</main>"

    @Test
    fun previewIsReadOnlyAndOpeningReusesTheValidatedDirectory() = runBlocking {
        var requests = 0
        val store = OnlineStore(tmp.newFolder()) { _, _ ->
            requests++
            "<p class=intro>雾江夜行</p>" + toc("a", "b")
        }
        val preview = store.preview(hit)
        assertTrue(store.list().isEmpty())
        val entry = store.open(store.add(preview.hit))
        assertEquals(listOf("章a", "章b"), entry.titles)
        assertEquals(1, requests)
        store.open(entry, refresh = true)
        assertEquals(2, requests)
    }

    @Test
    fun metadataOnlyThenLazyReadAndOfflineResume() = runBlocking {
        val root = tmp.newFolder()
        val calls = mutableListOf<String>()
        val store =
            OnlineStore(root) { url, _ ->
                calls.add(url.encodedPath)
                when (url.encodedPath) {
                    "/novel" -> "<p class=intro>一叶小船</p>" + toc("a", "b")
                    "/b" -> body("下")
                    else -> error(url)
                }
            }
        val added = store.add(hit)
        assertEquals(added, store.add(hit))
        assertTrue(added.titles.isEmpty() && calls.isEmpty())
        val book = store.open(added)
        assertEquals("一叶小船", book.hit.intro)
        assertEquals(listOf("/novel"), calls)
        coroutineScope { List(4) { async { assertEquals("下", store.read(book, 1).body) } }.awaitAll() }
        assertEquals(listOf("/novel", "/b"), calls)
        assertEquals(0, store.list().single().position)
        val marked = store.progress(book, 1)
        assertEquals(1, marked.cached)
        val offline = OnlineStore(root) { _, _ -> error("unexpected network") }
        assertEquals(marked, offline.open(offline.list().single()))
        assertEquals("下", offline.read(marked, 1).body)
        offline.remove(marked)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun interruptionNeverPublishesPartialChapterOrRedownloadsFinishedOnes() = runBlocking {
        val root = tmp.newFolder()
        val calls = mutableListOf<String>()
        val fetch: StudyFetch = { url, _ ->
            calls.add(url.encodedPath)
            when (url.encodedPath) {
                "/novel" -> toc("a", "b")
                "/a" -> body("甲")
                "/b" -> body("乙") + "<a class=more href='/end'>继续</a>"
                "/end" -> if (calls.count { it == "/end" } == 1) throw CancellationException() else body("丙")
                else -> error(url)
            }
        }
        val store = OnlineStore(root, fetch)
        val entry = store.add(hit)
        try {
            store.download(entry) {}
            fail("cancellation swallowed")
        } catch (_: CancellationException) {}
        val restarted = OnlineStore(root, fetch)
        assertEquals(1, restarted.list().single().cached)
        val done = restarted.download(entry) {}
        assertEquals(2, done.cached)
        assertEquals("乙\n丙", restarted.read(done, 1).body)
        assertEquals(done, restarted.download(done) { fail("already complete") })
        assertEquals(listOf("/novel", "/a", "/b", "/end", "/b", "/end"), calls)
    }

    @Test
    fun pageAnchorSurvivesRestartAndStaleWritesCannotRewindChapter() = runBlocking {
        val root = tmp.newFolder()
        val store =
            OnlineStore(root) { url, _ -> if (url.encodedPath == "/novel") toc("a", "b") else body("甲".repeat(4000)) }
        val first = store.download(store.add(hit)) {}
        val saved = store.progress(first, 0, null)
        store.saveAnchor(saved, 411)
        val restarted = OnlineStore(root) { _, _ -> error("offline") }
        val restored = restarted.list().single()
        assertEquals(411, restarted.progress(restored, 0, null).anchor)
        restarted.progress(restored, 1)
        store.saveAnchor(saved, 566)
        assertEquals(1, restarted.list().single().position)
        assertEquals(0, restarted.list().single().anchor)
    }

    @Test
    fun refreshFollowsChapterIdentityNotOffset() = runBlocking {
        var page = toc("a", "b")
        val store =
            OnlineStore(tmp.newFolder()) { url, _ -> if (url.encodedPath == "/novel") page else body(url.encodedPath) }
        val book = store.download(store.add(hit)) {}
        store.progress(book, 1)
        page = toc("b", "c", "a").replace("章a", "另一章")
        val updated = store.open(book, refresh = true)
        assertEquals(0, updated.position)
        assertEquals(1, updated.cached)
        assertEquals("/b", store.read(updated, 0).body)
        assertEquals("/c", store.read(updated, 1).body)
        try {
            store.read(book, 0)
            fail("stale TOC used")
        } catch (_: StudyError) {}
        page = ""
        try {
            store.open(updated, true)
            fail("empty TOC saved")
        } catch (_: StudyError) {}
        assertEquals(updated.titles, store.open(updated).titles)
    }

    @Test
    fun directTextIsSplitOnceWithoutLocalImportCaps() = runBlocking {
        val direct =
            hit.copy(
                source =
                    source.copy(
                        toc = "",
                        chapterName = "",
                        chapterLink = "",
                        content = "",
                        nextContentUrl = "",
                        nextTocUrl = "",
                    )
            )
        var calls = 0
        val store =
            OnlineStore(tmp.newFolder()) { _, _ ->
                calls++
                "第一章\n" + "海".repeat(4_000_001) + "\n第二章\n岸"
            }
        val added = store.add(direct)
        assertEquals(0, calls)
        val book = store.open(added)
        assertEquals(2, book.cached)
        assertEquals("岸", store.read(book, 1).body)
        store.download(book) {}
        assertEquals(1, calls)
    }

    private val other = hit.copy(source = source.copy(label = "江南", url = "https://other.example"), url = "https://other.example/novel")

    @Test
    fun sourceIdentityRequiresKnownAuthorAndDifferentReadableSite() {
        val volume = ReadingVolume(OnlineEntry(hit, listOf("第一章 风", "第二章 雨"), 1))
        assertTrue(volume.accepts(other.copy(title = "《夜 航》", detail = "作者：小舟"), ""))
        assertFalse(volume.accepts(other.copy(title = "夜航续"), ""))
        assertFalse(volume.accepts(other.copy(detail = "小船"), "小船"))
        assertFalse(volume.accepts(other.copy(detail = ""), ""))
        assertFalse(volume.accepts(hit.copy(url = hit.url + "2"), ""))
        assertFalse(volume.accepts(other.copy(url = hit.url), ""))
        assertFalse(volume.accepts(other.copy(source = other.source.copy(searchOnly = true)), ""))
        assertFalse(volume.accepts(other.copy(source = other.source.copy(enabled = false)), ""))
        val local = ReadingVolume(Book(title = "夜航"), 0)
        assertFalse(local.accepts(other, ""))
        assertFalse(local.accepts(other.copy(detail = "未知"), "未知"))
        assertTrue(local.accepts(other, "小舟"))
        assertEquals(2, volume.matchChapter(listOf("序言", "第1章 风", "第2章 雨")))
        assertEquals(0, volume.matchChapter(listOf("新目录")))
        assertThrows(StudyError::class.java) { volume.matchChapter(emptyList()) }
    }

    @Test
    fun switchingStagesNewBookAndPreservesIndependentOfflineCopies() = runBlocking {
        val root = tmp.newFolder()
        var broken = true
        val store = OnlineStore(root) { url, _ ->
            when {
                url.host == "books.example" && url.encodedPath == "/novel" -> toc("a", "b")
                url.host == "books.example" -> body("原文".repeat(300))
                url.encodedPath == "/novel" -> toc("intro", "a", "b")
                broken -> throw StudyError("正文暂时不可用")
                else -> body("新版".repeat(300))
            }
        }
        val old = store.progress(store.download(store.add(hit)) {}, 1, 213)
        val volume = ReadingVolume(old)
        try {
            store.switchSource(volume, "", other, 213)
            fail("坏书源不应切换成功")
        } catch (_: StudyError) {}
        assertEquals(listOf(old), store.list())
        broken = false
        val page = store.switchSource(volume, "", other, 213)
        assertEquals(2, page.entry.position)
        assertEquals(213, page.entry.anchor)
        assertEquals("新版".repeat(300), page.chapter.body)
        val offline = OnlineStore(root) { _, _ -> error("离线时不应再发请求") }
        assertEquals(setOf(old, page.entry), offline.list().toSet())
        assertEquals("原文".repeat(300), offline.read(old, 1).body)
        assertEquals("新版".repeat(300), offline.read(page.entry, 2).body)
        try {
            offline.switchSource(volume, "", other.copy(source = other.source.copy(content = "#different")), 76)
            fail("同一链接换了规则，不应误用旧缓存")
        } catch (_: StudyError) {}
        assertEquals(setOf(old, page.entry), offline.list().toSet())
        val back = offline.switchSource(ReadingVolume(page.entry), "", hit, 106)
        assertEquals(1, back.entry.position)
        assertEquals(106, back.entry.anchor)
        assertEquals("原文".repeat(300), back.chapter.body)
    }

    @Test
    fun analysisRetainsOriginalNumbersForOnlineSelection() {
        val sample =
            Book(title = "夜航", chapters = listOf(Chapter(title = "风", body = "甲"), Chapter(title = "海", body = "乙")))
        val selected = planStudy(sample, 502, 502, 65536, offset = 500, total = 600)
        assertEquals("目录 502–502", selected.scope)
        assertEquals(StudyPart("502 · 海", "乙"), selected.parts.single())
        assertEquals("目录 1–2", planStudy(sample, 1, 2, 65536, total = 600).scope)
        assertThrows(StudyError::class.java) { planStudy(sample, 1, 2, 65536, offset = 500, total = 600) }
    }

    @Test
    fun noAggregateLimitsAndPaginationStopsAtKnownLinks() = runBlocking {
        val book =
            downloadStudyBook(hit, {}) { url, _ ->
                val path = url.encodedPath
                if (path.startsWith("/p") || path == "/novel") {
                    val i = path.removePrefix("/p").toIntOrNull() ?: 0
                    val next = if (i == 30) "/novel" else "/p${i + 1}"
                    toc(*(0..16).map { "c${i * 17 + it}" }.toTypedArray()) + "<a class=next href='$next'>下一页</a>"
                } else body("水".repeat(8000)) + "<a class=more href='/c1'>下一章</a>"
            }
        assertEquals(527, book.chapters.size)
        assertEquals(527 * 8000, book.chapters.sumOf { it.body.length })
    }
}
