package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class MaterialIndexTest {
    @Test
    fun oversizedParagraphsAreRenderedInUnicodeSafeBlocks() {
        val text = "夜".repeat(511) + "𠀀" + "雪".repeat(600)
        val blocks = materialParagraphs(text)
        assertEquals(text, blocks.joinToString(""))
        assertTrue(blocks.all { it.length <= 512 && !it.first().isLowSurrogate() && !it.last().isHighSurrogate() })
    }

    @Test
    fun imageLabelsRoundTripAndOldFilesRemainSearchable() {
        val photo = Illustration("IMG_20251115_083425.jpg", "jpeg", title = "渡口", description = "暮色中\n一盏风灯")
        val book = Book(images = listOf(photo))
        val saved = decodeLibrary(Library(books = listOf(book)).encode()).books.single().images.single()
        assertEquals(photo, saved)
        assertTrue(saved.matchesMaterial("083425"))
        assertTrue(saved.matchesMaterial("风灯"))
        assertTrue(saved.matchesMaterial("渡口"))
        val json = book.json()
        json.getJSONArray("images").getJSONObject(0).apply { remove("title"); remove("description") }
        val legacy = parseBook(json).images.single()
        assertEquals(photo.copy(title = "", description = ""), legacy)
        assertEquals("图片素材", legacy.displayTitle)
        assertEquals("旧城.桥", legacy.copy(name = "旧城.桥.jpg").displayTitle)
    }

    @Test
    fun groupingRespectsVisibilityAndEditingPreservesSourceAndOrder() {
        val destination = Book(chapters = listOf(Chapter("one", "上"), Chapter("two", "下")))
        val source = Book(title = "归舟", chapters = listOf(Chapter(title = "入港", body = "日落"), Chapter(title = "上岸", body = "月升")))
        val book = destination.addReference(source).addReference(source.copy(title = "潮生"))
            .updateMaterial(Knowledge("《普通资料》 · 正文", "目录以外"))
        val entries = book.visibleKnowledge().referenceVolumes()
        assertEquals(listOf("归舟", "潮生"), entries.map { it.title })
        assertEquals(listOf("入港", "上岸"), entries.first().chapters.map { it.chapterLabel })
        val chapter = entries.first().chapters.last()
        val edited = book.updateMaterial(chapter.copy(content = "修订", chapterId = "two"))
        assertFalse(edited.visibleKnowledge().referenceVolumes().first().matches("修订"))
        val restored = parseBook(edited.copy(current = 1).json())
        assertEquals(book.story.knowledge.map { it.id }, restored.story.knowledge.map { it.id })
        assertTrue(restored.visibleKnowledge().referenceVolumes().first().matches("修订"))
        assertTrue(restored.referenceSamples("归舟").contains("修订"))
    }
}
