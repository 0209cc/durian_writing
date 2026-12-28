package com.liulian.writing

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InspirationTest {
    @Test
    fun allStylesYieldSixDistinctUsableIdeas() {
        val chineseTitle = Regex("[一-龥]+")
        for (kind in InspirationKind.entries) {
            assertTrue(kind.styles.size in 3..4)
            assertEquals(kind.styles.size, kind.styles.toSet().size)
            for ((style, label) in kind.styles.withIndex()) {
                val seen = mutableSetOf<String>()
                repeat(64) { seed ->
                    val context = "${kind.label} / $label / $seed"
                    val ideas = inspire(kind, style, Random(seed))
                    assertEquals(context, 6, ideas.size)
                    assertEquals(context, 6, ideas.map { it.title }.distinct().size)
                    assertEquals(context, 6, ideas.map { it.detail }.distinct().size)
                    for (idea in ideas) {
                        seen.add(idea.title)
                        assertTrue(context, chineseTitle.matches(idea.title))
                        assertTrue(context, idea.detail.isNotBlank() && '�' !in idea.detail)
                        if (kind != InspirationKind.Name) assertEquals("未设定", idea.gender)
                    }
                }
                assertTrue(label, seen.size > 6)
            }
        }
    }

    @Test
    fun seedControlsBothSelectionAndComposition() {
        for (kind in InspirationKind.entries) {
            for (style in kind.styles.indices) {
                assertEquals(inspire(kind, style, Random(42)), inspire(kind, style, Random(42)))
            }
            val first = inspire(kind, random = Random(1))
            assertEquals(first, inspire(kind, 0, Random(1)))
            for (invalid in listOf(Int.MIN_VALUE, -1, kind.styles.size, Int.MAX_VALUE)) {
                assertEquals(first, inspire(kind, invalid, Random(1)))
            }
        }
    }

    @Test
    fun namesPreserveGenderEraAndSurnameStructure() {
        val kind = InspirationKind.Name
        val compound = setOf("上官", "司马", "欧阳", "皇甫", "令狐", "慕容", "长孙", "夏侯", "闻人", "公孙", "南宫", "诸葛")
        assertEquals(listOf("古风男名", "古风女名", "现代姓名", "古风复姓"), kind.styles)
        for (style in kind.styles.indices) {
            val ideas = inspire(kind, style, Random(7))
            val maleCount = listOf(6, 0, 3, 3)[style]
            assertEquals(maleCount, ideas.count { it.gender == "男" })
            assertEquals(6 - maleCount, ideas.count { it.gender == "女" })
            for (idea in ideas) {
                val era = if (style == 2) "现代" else "古风"
                assertTrue(idea.detail.startsWith("$era${idea.gender}名"))
                if (style == 3) {
                    assertTrue(idea.title.take(2) in compound)
                    assertTrue(idea.title.length in 3..4)
                } else {
                    assertTrue(idea.title.length in 2..3)
                }
            }
        }
    }

    @Test
    fun customNamesRespectPresetEraGenderAndUnicodeLength() {
        for (style in NameStyle.entries) {
            for (surname in listOf("", "林", "𠮷", "上官")) for (size in 2..4) {
                val count = surname.codePointCount(0, surname.length)
                val allowed = if (style == NameStyle.Compound) size >= 3 && count != 1 else size > count
                assertEquals(allowed, style.accepts(surname, size))
                if (!allowed) continue
                for (gender in listOf("不限", "男", "女")) {
                    val batch = customNames(gender, size, surname, Random(39), style)
                    assertEquals(6, batch.distinctBy { it.title }.size)
                    for (item in batch) {
                        assertEquals(size, item.title.codePointCount(0, item.title.length))
                        assertTrue(item.title.startsWith(surname))
                        assertTrue(gender == "不限" || item.gender == gender)
                        assertTrue(item.detail.startsWith(if (style == NameStyle.Modern) "现代" else "古风"))
                    }
                }
            }
        }
    }

    @Test
    fun eachGenreCanGiveTheSameOpeningDifferentTurns() {
        val kind = InspirationKind.Hook
        val otherGenres = mutableSetOf<String>()
        for (style in kind.styles.indices) {
            val ideas = (0..31).flatMap { inspire(kind, style, Random(it)) }
            val byTitle = ideas.groupBy { it.title }
            assertTrue(byTitle.keys.none { it in otherGenres })
            otherGenres.addAll(byTitle.keys)
            assertTrue(byTitle.values.any { group -> group.map { it.detail }.distinct().size > 1 })
            assertTrue(ideas.all { it.detail.substringAfter('。', "").isNotBlank() })
        }
    }
}
