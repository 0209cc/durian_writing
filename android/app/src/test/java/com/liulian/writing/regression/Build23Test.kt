package com.liulian.writing

import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Build23Test {
    @Test
    fun exactNameConstraintsAndProfiles() {
        for (surname in listOf("", "何", " 欧阳 ", "𠮷")) for (length in 2..4) for (gender in listOf("不限", "男", "女")) {
            if (!validSurname(surname, length)) continue
            val names = customNames(gender, length, surname, Random(12))
            assertEquals(6, names.map { it.title }.distinct().size)
            for (person in names) {
                assertTrue(person.title.startsWith(surname.trim()))
                assertEquals(length, person.title.codePointCount(0, person.title.length))
                if (gender != "不限") assertEquals(gender, person.gender)
                assertTrue(person.detail.startsWith("古风${person.gender}名 · "))
            }
        }
        assertTrue(validSurname("𠮷", 2))
        assertFalse(validSurname("上官", 2))
        assertFalse(validSurname("陈3", 3))
        assertFalse(validSurname("一二三", 4))
    }

    @Test
    fun reportSurvivesSavingAndOnlyLastRequestAsksForCards() = runBlocking {
        val source =
            Book(
                title = "春江 · 夜航",
                cover = 2,
                coverImage = "sample",
                chapters = listOf(Chapter(title = "上", body = "甲"), Chapter(title = "下", body = "乙")),
            )
        for (last in 1..2) {
            val plan = planStudy(source, 1, last, 8192)
            val notes = mutableListOf<StudyPart>()
            runStudy(
                plan,
                { instruction, _ ->
                    assertEquals(notes.size == plan.calls - 1, studyCardTask in instruction)
                    StudyTopic.entries.joinToString("\n") { "【${it.title}】\n判断\n证据：目录 1 · 渡船停航\n借鉴：限制时间" }
                },
                { _, _ -> },
                { notes.add(it) },
            )
            val report = StudyReport(plan.title, plan.scope, plan.calls, notes)
            val book = report.toBook(source)
            assertEquals(source.coverImage, book.coverImage)
            assertEquals(source.cover, book.cover)
            assertEquals(report, book.savedStudy())
            assertEquals(StudyTopic.entries, report.cards.map { it.topic })
            assertTrue(report.copy(calls = plan.calls + 1).cards.isEmpty())
        }
    }

    @Test
    fun noFabricatedOpeningOrUncoveredCitation() {
        val notes =
            listOf(
                StudyPart(
                    "正文 1/1 · 2 · 过桥",
                    "【世界观】\n夜里封桥\n证据：目录 2 · 渡桥\n【开篇钩子】\n开局\n证据：目录 2 · 渡桥\n【金手指】\n识水\n证据：目录 3 · 归来",
                )
            )
        assertEquals(StudyTopic.World, studyCards(notes).single().topic)
    }

    @Test
    fun checkBuildNumbersNotDisplayVersion() {
        assertEquals("发现新版本：构建 24", releaseStatus("build-24", 23))
        assertEquals("已是最新版本", releaseStatus("v1.0.0-build.23", 23))
        assertTrue(releaseStatus("v1.0.0", 23).contains("核对"))
    }
}
