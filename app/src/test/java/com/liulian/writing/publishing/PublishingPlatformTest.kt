package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class PublishingPlatformTest {
    private val draft =
        BookFlowDraft(id = "platform", stage = FlowStage.Options, genre = "海上悬疑").edit(FlowPart.Idea, "轮渡靠岸时多了一个人。")

    @Test
    fun localSuggestionsFollowPlatformAcrossSavesButNotAfterManualEdits() {
        var current = draft
        val styles = mutableSetOf<String>()
        val icons = mutableSetOf<Int>()
        for (platform in PublishingPlatform.entries) {
            current = current.selectPlatform(platform.title)
            assertTrue(current.automaticStyle)
            assertTrue(current.style.isNotBlank() && styles.add(current.style))
            assertTrue(icons.add(platform.icon))
            current = decodeFlows(listOf(current).encodeFlows()).single()
            assertEquals(platform.suggestion, current.style)
            assertTrue(current.selectPlatform("独立杂志").style.isEmpty())
        }
        val manual = current.edit(FlowPart.Style, "用航海日志叙事。")
        val changed = BookFlowDraft.parse(manual.json()).selectPlatform("番茄免费小说")
        assertEquals(manual.style, changed.style)
        assertEquals(manual.style, changed.selectPlatform("").style)
        assertFalse(changed.automaticStyle)
        val cleared = changed.edit(FlowPart.Style, "")
        assertEquals(cleared, BookFlowDraft.parse(cleared.json()))
        assertEquals(PublishingPlatform.Qidian.suggestion, cleared.selectPlatform("起点").style)
    }

    @Test
    fun legacyAliasesAndCustomNamesPreserveOriginalProse() {
        fun legacy(platform: String, style: String = ""): BookFlowDraft {
            val row = draft.copy(platform = platform, style = style).json()
            row.remove("automaticStyle")
            return BookFlowDraft.parse(row)
        }
        val old = legacy(" 番茄小说 ")
        assertEquals("番茄免费小说", old.platform)
        assertEquals(PublishingPlatform.Fanqie.suggestion, old.style)
        assertEquals("旧稿", legacy("起点读书", "旧稿").selectPlatform("番茄").style)
        val custom = legacy("起点独立文学社", "保留方言")
        assertEquals("起点独立文学社", custom.platform)
        assertEquals("保留方言", custom.style)
        assertNull(PublishingPlatform.match(custom.platform))
    }

    @Test
    fun modelProposalNeedsAcceptanceAndFeedsPlanningBookAndChapterPrompts() {
        val selected = draft.selectPlatform("起点中文网")
        val prompt = selected.prompt(FlowPart.Style)
        for (text in listOf(selected.genre, selected.platform, selected.style, selected[FlowPart.Idea])) assertTrue(
            text in prompt
        )
        val response = "以潮汐变化标记时间，交叉剪辑船头和船尾的行动。"
        val proposed = selected.response(FlowPart.Style, response, preview = false)
        assertEquals(selected.style, proposed.style)
        assertEquals(response, proposed.proposal?.text)
        val accepted = BookFlowDraft.parse(proposed.json()).applyProposal()
        assertEquals(response, accepted.style)
        assertFalse(accepted.automaticStyle)
        assertEquals(response, accepted.selectPlatform("晋江文学城").style)
        val ready = accepted.copy(stage = FlowStage.Build).edit(FlowPart.Title, "夜渡").edit(FlowPart.Arc, "多出的乘客是船长。")
        val library = ready.create(Library())
        val writing = ready.reconcile(library)
        for (text in
            listOf(
                ready.prompt(FlowPart.Arc),
                library.book.story.setting,
                writing.prompt(FlowPart.Body, library.book),
            )) {
            assertTrue(ready.platform in text && response in text)
            assertFalse(selected.style in text)
        }
    }
}
