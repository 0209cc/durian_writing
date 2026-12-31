package com.liulian.writing

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MarketCatalogTest {
    @get:Rule val temp = TemporaryFolder()
    private val integrity = "sha512-${"A".repeat(86)}=="

    private fun row(name: String = "@books/outline", category: String = "writing", kind: String = "npm", version: String = "1.10.0") =
        """{"name":"$name","title":{"en":"Outline","zh":"大纲"},"description":"按章节整理",
            "metadata":{"category":"$category","keywords":["Novel"]},"author":"Author",
            "versions":[{"version":"$version","source":{"type":"$kind"}}]}"""

    private fun index(vararg rows: String) =
        """{"format":1,"plugins":[${rows.joinToString(",")}],
            "metadata":{"categories":{"writing":{"title":{"zh":"写作"}}}}}""".toByteArray()

    private fun listing(version: String = "1.10.0", hash: String = integrity) =
        """{"schema":1,"plugins":{"@books/outline":{"version":"$version","integrity":"$hash",
            "blockedVersions":["1.0.0"],"risk":{"level":"medium"},"summary":{"zh":"整理章节"}}}}""".toByteArray()

    @Test fun sharedSpecRequiresAnExactPackageAndOptionalSha512() {
        assertTrue(validMarketSpec("@books/outline", "1.0.0-rc.3+build.1", integrity))
        assertTrue(validMarketSpec("outline", "1.0.0", ""))
        assertFalse(validMarketSpec("outline", "1.0.0", " "))
        assertFalse(validMarketSpec("outline", "1.0.0", "sha512-invalid"))
        assertFalse(validMarketSpec("--flag", "1.0.0", ""))
        assertFalse(validMarketSpec("@books/outline@other", "1.0.0", ""))
        assertFalse(validMarketSpec("outline", "latest", ""))
        assertFalse(validMarketSpec("outline", "^1.0.0", ""))
    }

    @Test fun localizedCatalogKeepsOnlyExactNpmCandidates() {
        val doc = index(
            row(), row(), row("skin-reader"), row("panel", category = "ui-experience"), row("git-pkg", kind = "git"),
            row("--flag"), row("fake@npm:wrong"), row("latest", version = "latest"), row("bad", version = "01.0.0"),
        )
        val entry = parseMarket(MarketSource.Find, doc).single()
        assertEquals("大纲", entry.plugin.title)
        assertEquals("写作", entry.category)
        assertEquals("", entry.plugin.integrity)
        assertTrue(entry.matches("novel"))
        assertTrue(entry.matches("OUTLINE"))
        assertFalse(entry.matches("诗歌"))
    }

    @Test fun versionAndChecksumMustComeFromTheSameListing() {
        val doc = index(row())
        val entry = parseMarket(MarketSource.Market, doc, listing()).single()
        assertEquals(integrity, entry.plugin.integrity)
        assertEquals("整理章节", entry.plugin.summary)
        assertEquals("中", entry.risk)
        assertTrue("1.0.0" in entry.withdrawn)
        for (sidecar in listOf(null, listing("1.9.0"), listing(hash = "invalid"), listing("1.0.0"))) {
            assertThrows(IllegalArgumentException::class.java) { parseMarket(MarketSource.Market, doc, sidecar) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            parseMarket(MarketSource.Market, index(row(version = "1.0.0")), listing("1.0.0"))
        }
    }

    @Test fun updatesUseSemverPrecedenceNotLexicalOrdering() {
        val order = listOf("1.9.0", "1.10.0-alpha", "1.10.0-rc.1", "1.10.0-rc.10", "1.10.0", "2.0.0")
        order.zipWithNext().forEach { (a, b) ->
            assertTrue(marketVersionCompare(a, b) < 0)
            assertTrue(marketVersionCompare(b, a) > 0)
        }
        assertEquals(0, marketVersionCompare("1.0.0+build", "1.0.0"))
    }

    @Test fun mirrorTagsStayScopedAndOfflineLoadsTheLastValidCopy() = runBlocking {
        val dir = temp.newFolder()
        val feed = MarketSource.Pro
        val urls = mutableListOf<String>()
        val first = loadMarket(dir, feed) { url, old, _ ->
            assertNull(old)
            urls.add(url)
            if (url == feed.urls.first()) throw IOException()
            MarketFile(index(row()), "mirror")
        }
        assertEquals(feed.urls.take(2), urls)
        assertEquals(1, first.entries.size)
        assertEquals(first, loadMarket(dir, feed) { _, _, _ -> throw AssertionError("should use fresh cache") })
        val renewed = loadMarket(dir, feed, refresh = true) { url, old, _ ->
            if (url == feed.urls.first()) {
                assertNull(old)
                throw IOException()
            }
            assertEquals("mirror", old?.tag)
            requireNotNull(old)
        }
        assertEquals(first, renewed)
        val stale = loadMarket(dir, feed, refresh = true) { _, _, _ -> MarketFile("{}".toByteArray()) }
        assertEquals(first.entries, stale.entries)
        assertTrue(stale.notice.contains("缓存"))
        val offline = loadMarket(dir, MarketSource.Find) { _, _, _ -> throw IOException() }
        assertTrue(offline.entries.isEmpty())
        assertTrue(offline.notice.isNotBlank())
    }

    @Test fun mismatchedMirrorPairDoesNotPoisonTheCache() = runBlocking {
        val dir = temp.newFolder()
        val feed = MarketSource.Market
        val first = loadMarket(dir, feed) { url, _, _ ->
            MarketFile(if (url.endsWith("index.json")) index(row()) else listing())
        }
        assertEquals(integrity, first.entries.single().plugin.integrity)
        val stale = loadMarket(dir, feed, refresh = true) { url, _, _ ->
            MarketFile(if (url.endsWith("index.json")) index(row(version = "1.11.0")) else listing())
        }
        assertEquals(first.entries, stale.entries)
        assertTrue(stale.notice.isNotBlank())
        assertEquals(first, loadMarket(dir, feed) { _, _, _ -> throw AssertionError("cache lost") })
    }
}
