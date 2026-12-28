package com.liulian.writing

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import org.junit.Assert.*
import org.junit.Test

class AgentReplyTest {
    @Test
    fun longOutlineKeepsSectionsAndFencedTextWhileStreaming() {
        val intro = "铺垫。\n\n".repeat(250)
        val details = (1..60).map { "- 第${it}章" }
        val outline = intro + "---\n\n  ##\t第四卷\n\n" + details.joinToString("\n\n\n")
        val example = "## 字面标题\n\n---\n- 保留列表"
        val stream = "$outline\n\n```txt\n$example"
        val parts = replyParts(stream).drop(250)
        assertEquals(ReplyPart(ReplyKind.Rule, ""), parts.first())
        assertEquals(ReplyPart(ReplyKind.Heading, "第四卷", "##"), parts[1])
        val batches = parts.drop(2).dropLast(1)
        assertTrue(batches.size in 2 until details.size)
        assertEquals(details, batches.flatMap { it.body.lines() })
        assertEquals(ReplyPart(ReplyKind.Code, example, "txt"), parts.last())
        val completed = replyParts("$stream\n```\n\n### 下一节").drop(250)
        assertEquals(parts + ReplyPart(ReplyKind.Heading, "下一节", "###"), completed)
    }

    @Test
    fun streamingKeepsShortDraftButNotMarkerFragments() {
        val intro = "这是第一稿。\n"
        val start = "【小说正文】"
        val end = "【正文结束】"
        for (n in 1 until start.length) {
            val parts = manuscriptSections(intro + start.take(n), streaming = true)
            assertEquals(listOf(ReplySection(intro.trimEnd())), parts)
        }
        val source = "$intro$start\n## 渡口\n雨落\n"
        for (n in 0 until end.length) {
            val parts = manuscriptSections(source + end.take(n), streaming = true)
            assertEquals(ReplySection("雨落", "渡口", complete = false), parts.last())
        }
        assertEquals(ReplySection("雨落", "渡口"), manuscriptSections(source + end).last())
        assertEquals("雨落\n【正文结", manuscriptSections(source + "【正文结").last().text)
    }

    @Test
    fun markedAndUntitledDraftsKeepSurroundingChatOutside() {
        val parts = manuscriptSections("开场\n**【小说正文】**\n## 春晓\n天亮了。\n【正文结束】\n另一版\n【小说正文】\n“雨停了吗？”\n【正文结束】\n说明。")
        assertEquals(listOf(null, "春晓", null, "", null), parts.map { it.title })
        assertEquals(listOf("开场", "天亮了。", "另一版", "“雨停了吗？”", "说明。"), parts.map { it.text })
        val old = manuscriptSections("写好了。\n**正文**：\n\n## 春晓\n天亮了。\n\n## 说明\n到这里停笔。")
        assertEquals(ReplySection("天亮了。", "春晓"), old[1])
        assertEquals(ReplySection("## 说明\n到这里停笔。"), old.last())
        assertFalse(manuscriptSections("## 春晓\n天亮了。").single().manuscript)
    }

    @Test
    fun diffColorsPreserveOriginalTextAndContext() {
        val diff = "段落 1\r\n- 旧句\r\n+ 新句\r\n  − 删去\n＋ 增补\n原样保留 + 和 -"
        for (colors in listOf(lightColorScheme(), darkColorScheme())) {
            val result = changeDetails(diff, colors)
            assertEquals(diff, result.text)
            assertEquals(listOf("- 旧句", "+ 新句", "  − 删去", "＋ 增补"), result.spanStyles.map { diff.substring(it.start, it.end) })
            assertEquals(listOf(colors.error, colors.primary, colors.error, colors.primary), result.spanStyles.map { it.item.color })
        }
    }
}
