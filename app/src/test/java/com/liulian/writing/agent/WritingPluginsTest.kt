package com.liulian.writing

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WritingPluginsTest {
    private val book = Book(
        current = 1,
        chapters = listOf(
            Chapter(title = "一", body = "阿青推开木门。\n阿青回头。", memo = "绝密批注"),
            Chapter(title = "二", body = "阿青推开木门，看了看，又推开木门。"),
            Chapter(title = "三", body = "阿青发现暗室。"),
            Chapter(title = "四", body = "阿青看见密诏。"),
        ),
    )

    private suspend fun WritingPlugins.local(name: String, args: String): JSONObject =
        JSONObject(invoke(name, JSONObject(args)) { error("本机统计不应请求网络或写入授权") })

    @Test
    fun switchesBlockBothAdvertisementAndCalls() = runBlocking {
        val plugins = WritingPlugins(book, repetition = false, search = false)
        val definition = plugins.definitions.single()
        assertEquals("mcp_character_index", definition.getString("name"))
        assertEquals("names", definition.getJSONObject("parameters").getJSONArray("required").getString(0))
        for (name in listOf("mcp_word_repetition", "mcp_web_search", "unknown")) {
            assertTrue("未启用" in plugins.local(name, "{}").getString("error"))
        }
        assertTrue(WritingPlugins(book, false, false, false).definitions.isEmpty())
    }

    @Test
    fun literalIndexShowsCountsAndEvidenceOnlyInScope() = runBlocking {
        val linked = book.withLinkedChapters(listOf(book.chapters[3].id))
        val plugins = WritingPlugins(linked)
        val name = "mcp_character_index"
        val result = plugins.local(name, """{"names":"阿青、阿青、.*"}""").getString("result")
        assertTrue("【阿青】3 次" in result && "1:2、2:1" in result)
        assertTrue("首次 第1章@1" in result && "末次 第2章@1" in result && "【.*】0 次" in result)
        assertFalse(listOf("暗室", "密诏", "绝密批注").any { it in result })
        val future = plugins.local(name, """{"names":"阿青","scope":"linked"}""").getString("result")
        assertTrue("后文" in future && "密诏" in future && "1 次" in future)
        assertFalse("暗室" in future || "木门" in future)
        assertTrue(WritingPlugins(book).local(name, """{"names":"阿青","scope":"linked"}""").has("error"))
    }

    @Test
    fun repetitionDiscoversPhrasesAndConfirmsLiteralSpacing() = runBlocking {
        val plugins = WritingPlugins(book)
        val name = "mcp_word_repetition"
        val discovered = plugins.local(name, "{}").getString("result")
        assertTrue("【推开木门】3 次" in discovered)
        val exact = plugins.local(name, """{"terms":"推开木门","scope":"current"}""").getString("result")
        assertTrue("【推开木门】2 次" in exact && "间隔 6 字符" in exact)
        val repeated = WritingPlugins(Book(chapters = listOf(Chapter(title = "一", body = "哈哈哈"))))
        assertTrue("1 次" in repeated.local(name, """{"terms":"哈哈"}""").getString("result"))
        assertTrue("未发现" in repeated.local(name, "{}").getString("result"))
    }

    @Test
    fun invalidArgumentsNeverWidenScope() = runBlocking {
        val plugins = WritingPlugins(book)
        val name = "mcp_character_index"
        for (args in listOf("{}", """{"names":12}""", """{"names":"阿青","scope":"all"}""", """{"names":"阿青","book":"x"}""")) {
            assertTrue(plugins.local(name, args).has("error"))
        }
    }
}
