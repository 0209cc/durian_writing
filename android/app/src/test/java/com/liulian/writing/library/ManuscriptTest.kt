package com.liulian.writing

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ManuscriptTest {
    private val book =
        Book(
            title = "灯塔",
            chapters =
                listOf(
                    Chapter(title = "雨", body = "青石阶上有一枚铜钱。", finalized = true),
                    Chapter(title = "雾", body = "潮水退去。"),
                    Chapter(title = "山", body = "铜钱消失。", finalized = true),
                ),
            current = 1,
        )

    @Test
    fun markdownAndOrderedArchive() {
        val parsed = importBook(book.markdown(), "text.md")
        assertEquals(book.markdown(), parsed.markdown())
        val out = ByteArrayOutputStream()
        book.exportChapters(out)
        ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            book.chapters.forEachIndexed { i, ch ->
                assertEquals("000${i+1}-${ch.title}.md", zip.nextEntry.name)
                assertTrue(zip.readBytes().decodeToString().contains(ch.body))
            }
            assertNull(zip.nextEntry)
        }
    }

    @Test
    fun samplesAreSeparateAndRestorable() {
        val source = Book(title = "故事集", chapters = (1..12).map { Chapter(title = "章$it", body = "段落$it。") })
        val target =
            book
                .addReference(source)
                .addReference(Book(title = "冬天", chapters = listOf(Chapter(title = "开篇", body = "初雪"))))
        assertEquals(book.markdown(), target.markdown())
        val copy = parseBook(target.json(), true)
        assertTrue(copy.recall(ANALYZE_REFERENCE).contains("初雪"))
        val blocks = copy.recall("$ANALYZE_REFERENCE《故事集》")
        assertTrue("段落1。" in blocks && "段落12。" in blocks && "初雪" !in blocks)
    }

    @Test
    fun priorChaptersOnlyEvenAfterRestore() {
        val messages =
            listOf(
                Message(true, "前情", chapterId = book.chapters[0].id),
                Message(false, "未来桥段", chapterId = book.chapters[2].id),
            )
        val restored = parseBook(book.withChat(Chat(messages = messages)).json(), true)
        val input = restored.agentInput(Route(), "", "铜钱")
        assertTrue("前情" in input && "未来桥段" !in input && "铜钱消失" !in input)
        assertTrue("青石阶" in restored.recall("铜钱"))
        assertTrue("未来桥段" in restored.copy(current = 2).agentInput(Route(), "", "铜钱"))
    }

    @Test
    fun onlyChosenReviewNotesReachModel() {
        val report = "小结\n1. 【严重】时间错位\n2. 【建议】变更视角"
        val items = reviewItems(report)
        assertEquals(2, items.size)
        val request = revisionRequest(items.take(1), "保持语气")
        val json =
            book
                .withChat(Chat(messages = listOf(Message(false, report, chapterId = book.chapter.id))))
                .agentInput(Route(), "", request)
        assertTrue("保持语气" in json && "时间错位" in json && "变更视角" !in json)
        assertEquals(0, JSONObject(json).getJSONArray("history").length())
    }

    @Test
    fun nativeUpgradeAndRestoration() {
        val old = JSONObject(Library(listOf(book)).encode())
        val b = old.getJSONArray("books").getJSONObject(0)
        listOf("story", "removed", "cover").forEach { b.remove(it) }
        repeat(3) { i ->
            val chapter = b.getJSONArray("chapters").getJSONObject(i)
            listOf("plan", "revision", "finalized").forEach { chapter.remove(it) }
        }
        val restored = decodeLibrary(old.toString()).book
        assertEquals(book.markdown(), restored.markdown())
        assertEquals(Story(), restored.story)
        assertTrue(restored.chapters.none { it.finalized })
        val archived = restored.applyPlan("先寻找铜钱", "保存蓝图").removeChapter(restored.chapter.id)
        val copy = parseBook(archived.json(), true)
        assertEquals("先寻找铜钱", copy.restoreChapter(copy.removed.single().chapter.id).chapter.plan)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpubTest {
    @Test
    fun spineOrderOverridesFileOrder() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(path: String, body: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<container><rootfiles><rootfile full-path="OPS/main.opf"/></rootfiles></container>""",
            )
            put(
                "OPS/main.opf",
                """<package><metadata><title>潮落</title></metadata><manifest><item id="a" href="a.xhtml"/><item id="b" href="b.xhtml"/></manifest><spine><itemref idref="b"/><itemref idref="a"/></spine></package>""",
            )
            put("OPS/a.xhtml", "<html><body><h2>尾声</h2><p>雪停了。</p></body></html>")
            put("OPS/b.xhtml", "<html><body><h1>序言</h1><p>初雪。</p></body></html>")
        }
        val book = epub(out.toByteArray().inputStream(), "import.epub")
        assertEquals("潮落", book.title)
        assertEquals(listOf("序言", "尾声"), book.chapters.map { it.title })
        assertEquals("初雪。", book.chapter.body)
    }
}
