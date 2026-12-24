package com.liulian.writing

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CardTest {
    private val prompt = WritingCard(CardKind.Prompt, "对白", "只用对白推进故事")
    private val role = WritingCard(CardKind.Character, "守灯人", "不愿提起那场海难")
    private val story = Book(cards = listOf(role), chats = listOf(Chat(draft = "继续").bind(role.id).bind(prompt.id)))
    private val library = Library(listOf(story, Book()), prompts = listOf(prompt))

    @Test
    fun cardReferencesRoundTripAndExpandOnlyForTheSubmittedTurn() {
        val restored = decodeLibrary(library.encode())
        assertEquals(library, restored)
        val chat = restored.book.chat.bind(role.id)
        assertEquals(2, chat.cardIds.size)
        assertEquals("继续", chat.draft)
        val bound = library.availableCards.resolve(chat.cardIds)
        val text = chat.requestText(bound)
        assertTrue(text.startsWith("继续"))
        assertTrue(text.indexOf(prompt.body) in 1 until text.indexOf(role.body))
        val sent = story.submitted(bound)
        assertFalse(sent.chat.hasDraft)
        val message = sent.chat.messages.single()
        assertEquals("继续", message.text)
        assertEquals(listOf("角色 · 守灯人", "提示词 · 对白"), message.cardLabels)
        val next = sent.agentInput(Route(), "", "下一问")
        assertFalse(next.contains(prompt.body) || next.contains(role.body))
    }

    @Test
    fun globalAndBookScopesAreIsolated() {
        val other = library.books.last()
        val switched = library.select(other.withChat(other.chat.bind(prompt.id)))
        assertEquals(listOf(prompt), switched.availableCards)
        val updated = switched.upsert(prompt.copy(body = "新指令"))
        assertEquals("新指令", updated.prompts.single().body)
        val removed = updated.withoutCard(prompt)
        assertTrue(removed.books.all { prompt.id !in it.chat.cardIds })
        assertTrue(removed.select(story).withoutCard(role).book.cards.isEmpty())
        assertTrue(decodeLibrary(removed.encode()).prompts.isEmpty())
    }

    @Test
    fun cardOnlyDraftCanBeSent() {
        val chat = Chat().bind(prompt.id)
        assertTrue(chat.hasDraft)
        assertTrue(chat.requestText(listOf(prompt)).contains(prompt.body))
        assertTrue(chat.requestText(listOf(role)).contains("建议"))
        assertEquals("提示词 · 对白", Book(chats = listOf(chat)).submitted(listOf(prompt)).chat.title)
    }

    @Test
    fun oldLibraryMigratesAndImportedIdsAreLocal() {
        val old = JSONObject(library.encode()).apply { remove("prompts") }
        old.getJSONArray("books").getJSONObject(0).apply {
            remove("cards")
            getJSONArray("chats").getJSONObject(0).remove("cardIds")
        }
        val migrated = decodeLibrary(old.toString())
        assertEquals(defaultPrompts(), migrated.prompts)
        assertEquals("继续", migrated.book.chat.draft)
        val copy = importBook(story.json().toString(), "作品.json")
        assertNotEquals(role.id, copy.cards.single().id)
        assertEquals(listOf(copy.cards.single().id), copy.chat.cardIds)
        assertFalse(copy.json().toString().contains(prompt.body))
    }
}
