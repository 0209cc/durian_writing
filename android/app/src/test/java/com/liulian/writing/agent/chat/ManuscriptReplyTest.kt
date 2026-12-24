package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class ManuscriptReplyTest {
    private val request = Message(true, "帮我写第一章，不要超过2500字")

    @Test
    fun keepsSeparateDraftsWithoutTheirTitlesOrNotes() {
        val parts = manuscriptSections(
            "初稿\r\n【小说正文】\r\n## 第一章 梦中的武道世界\r\n　　江城三中。\r\n【正文结束】\r\n另一版\r\n【小说正文】\r\n风吹过操场。\r\n【正文结束】\r\n点评。"
        )
        assertEquals(listOf("初稿", "　　江城三中。", "另一版", "风吹过操场。", "点评。"), parts.map { it.text })
        assertEquals(listOf("第一章 梦中的武道世界", ""), parts.mapNotNull { it.title })
        assertEquals("第一章 梦中的武道世界\n　　江城三中。", parts[1].plain)
        assertTrue(parts.all { it.complete })
    }

    @Test
    fun recognizesExistingChaptersAndStopsAtCommentary() {
        val parts = manuscriptSections("第一章 梦中的武道世界\n　　“咋了，你也想抱法爷大腿？”\n江城三中，操场上。\n\n**创作说明**：在对话中交代背景。", request)
        assertEquals("第一章 梦中的武道世界", parts.first().title)
        assertEquals("　　“咋了，你也想抱法爷大腿？”\n江城三中，操场上。", parts.first().text)
        assertFalse(parts.last().manuscript)
        assertTrue(manuscriptSections("林舟站在桥头。", Message(true, "续写")).single().manuscript)
    }

    @Test
    fun incompleteDraftsAndExamplesAreNotAppendable() {
        assertFalse(manuscriptSections("【小说正文】\n未完。", request).single().complete)
        for (text in listOf("好的，我还需要一点信息。", "第一章 情节大纲\n- 风起。", "```\n【小说正文】\n示例。\n【正文结束】\n```", "请提供更多信息。")) {
            assertFalse(manuscriptSections(text, request).any { it.manuscript })
        }
        assertFalse(manuscriptSections("第一章 梦中\n这里需要更多冲突。", Message(true, "分析第一章")).single().manuscript)
        assertFalse(manuscriptSections("可以分三段。", Message(true, "怎么写开头？")).single().manuscript)
    }
}
