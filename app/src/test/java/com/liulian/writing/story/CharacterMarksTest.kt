package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class CharacterMarksTest {
    private val role =
        WritingCard(CardKind.Character, "沈岚", "", profile = CharacterProfile("女", "PRIVATE_IMAGE", NameMark.Avatar, 1))
    private val other = WritingCard(CardKind.Character, "沈岚舟", "医师", profile = CharacterProfile(ink = 2))

    @Test
    fun legacyAndPortableProfilesDoNotLeakImages() {
        val story = Book(cards = listOf(role, other))
        assertEquals(story, decodeLibrary(Library(listOf(story)).encode()).book)
        val exported = story.json()
        val fresh = parseBook(exported, fresh = true)
        assertNotEquals(role.id, fresh.cards.first().id)
        assertEquals(role.profile, fresh.cards.first().profile)
        val prompt = story.chat.requestText(listOf(role))
        assertTrue(prompt.contains("性别：女"))
        assertFalse(story.agentInput(Route(), "", prompt).contains("PRIVATE_IMAGE"))
        assertFalse(story.txt().contains("PRIVATE_IMAGE"))
        val legacy = exported.getJSONArray("cards").getJSONObject(1)
        legacy.remove("profile")
        assertEquals(CharacterProfile(), parseBook(exported).cards.last().profile)
        assertThrows(IllegalArgumentException::class.java) { WritingCard(CardKind.Prompt, "空白", "") }
    }

    @Test
    fun longestNamesWinAndDisabledNamesBlockShorterMatches() {
        val disabled = role.copy(title = "沈岚舟子", id = uid(), profile = CharacterProfile(mark = NameMark.Off))
        val names = CharacterNames(listOf(role, other, disabled, WritingCard(CardKind.Clue, "雨", "线索")), false)
        val display = names.render("沈岚舟子，沈岚舟，沈岚。雨", setOf(role.id))
        assertEquals("　　沈岚舟子，沈岚舟，${PORTRAIT_SLOT}沈岚。雨", display.display.text.text)
        assertEquals(1, display.faces.size)
        val span =
            display.display.text.spanStyles.single { it.item.color != androidx.compose.ui.graphics.Color.Transparent }
        assertEquals("沈岚舟", display.display.text.text.substring(span.start, span.end))
        assertEquals(characterColor(2, false), span.item.color)
        val fallback = names.render("沈岚", emptySet())
        assertTrue(fallback.faces.isEmpty())
        assertEquals(characterColor(1, false), fallback.display.text.spanStyles.single().item.color)
        assertEquals(0, nextCharacterInk(listOf(role, other)))
        assertNotEquals(characterColor(1, true), characterColor(1, false))
    }

    @Test
    fun nestedOffsetsPreserveSearchCaretAndSourceAcrossIndentationAndAdjacentNames() {
        val raw = "沈岚沈岚，雨𠮷\n\n  沈岚。\n　　沈岚舟问沈岚"
        val marked = CharacterNames(listOf(role, other), true).render(raw, setOf(role.id))
        assertEquals(4, marked.faces.size)
        val map = marked.display.offsetMapping
        val text = marked.display.text.text
        val forward = (0..raw.length).map(map::originalToTransformed)
        val reverse = (0..text.length).map(map::transformedToOriginal)
        assertEquals(forward.sorted(), forward)
        assertEquals(reverse.sorted(), reverse)
        assertEquals(raw.length, reverse.last())
        assertEquals(text.length, forward.last())
        for (i in raw.indices) if (!raw[i].isWhitespace()) assertEquals(i, reverse[forward[i]])
        for (face in marked.faces) {
            assertEquals(PORTRAIT_SLOT, text[face.offset])
            assertEquals(reverse[face.offset], reverse[face.offset + 1])
            assertTrue(raw.startsWith(role.title, reverse[face.offset]))
        }
        assertEquals("　　沈岚", CharacterNames(emptyList(), true).render("沈岚", setOf(role.id)).display.text.text)
    }
}
