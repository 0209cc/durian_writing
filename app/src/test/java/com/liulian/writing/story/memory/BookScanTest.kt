package com.liulian.writing

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class BookScanTest {
    private val route = Route(model = "test", key = "test", contextLimit = 8192)
    private val book =
        Book(
            notes = "私人资料不可发送",
            chapters =
                listOf(
                    Chapter("a", "渡口", body = "已是黄昏，沈砚受伤。", memo = "本章私密备注"),
                    Chapter("b", "空白", body = "  \n "),
                    Chapter("c", "重逢", body = "阿青发现沈砚的空信。", memo = "后文私人备注"),
                ),
        )
    private val report = "【疑点】第1章左手受伤，与此处描写不符。建议核对伤势。"

    private fun String.isReview() = startsWith("你是小说连续性审校员")

    @Test
    fun readsInOrderWithoutFutureChaptersOrPrivateDataAndDoesNotStealFocus() = runBlocking {
        val other = Book(title = "无关书籍")
        var library = Library(listOf(other, book))
        val calls = mutableListOf<String>()
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                calls += prompt
                if (prompt.isReview()) report else sampleDelta
            }
        tasks.scan(book, route)
        assertTrue(tasks.scanState(book)!!.running)
        tasks.awaitAll(book)
        val state = tasks.scanState(book)!!
        assertFalse(state.running)
        assertEquals(2, state.done)
        assertEquals(2, state.total)
        assertEquals(listOf("a", "c"), state.reports.map { it.chapterId })
        assertTrue(state.reports.last().text.contains("第3章") && report in state.reports.last().text)
        assertEquals(4, calls.size)
        assertTrue(calls.none { "私人资料" in it || "私密备注" in it || "私人备注" in it || other.title in it })
        assertTrue(calls.take(2).none { book.chapters[2].body in it || "左手受伤" in it })
        assertTrue("左手受伤" in calls.last())
        for (word in listOf("身份", "时间线", "称谓", "伏笔", "世界观", "证据", "建议", "疑点")) assertTrue(word, word in calls.last())
        assertEquals(other, library.book)
        val updated = library.books.last()
        assertFalse(state.isStale(updated.copy(current = 2, notes = "修改私有笔记")))
        assertTrue(state.isStale(updated.copy(chapters = updated.chapters.reversed())))
        assertTrue(state.isStale(updated.copy(trash = true)))
        assertNull(updated.chapters[1].memory)
        assertEquals(book, updated.copy(chapters = updated.chapters.map { it.copy(memory = null) }))
        assertTrue(updated.chapters.filter { it.body.isNotBlank() }.all { it.validMemory() != null })
        assertFalse(report in library.encode())
    }

    @Test
    fun comparesAuthorFactsAtTheirChapterAndInvalidatesChangedInputs() = runBlocking {
        val story =
            Story(
                setting = "凡人无法穿越雾江。" + "雾".repeat(12000),
                structure = "结局机密",
                cast = listOf(CastChange("沈砚", "a", "对外自称掌柜"), CastChange("阿青", "c", "进入王宫")),
                threads = listOf(ThreadNote("遗落玉佩", "a", "c", "c"), ThreadNote("终局伏笔", "c")),
            )
        val original = book.copy(story = story)
        var library = Library(listOf(original))
        val checks = mutableListOf<String>()
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                if (prompt.isReview()) {
                    checks += prompt
                    report
                } else sampleDelta
            }
        tasks.scan(original, route)
        tasks.awaitAll(original)
        val state = tasks.scanState(original)!!
        assertEquals(state.status, 2, checks.size)
        assertTrue(checks.all { "凡人无法穿越雾江" in it && "结局机密" !in it && tokensOf(it) <= inputBudget(route.contextLimit) })
        assertTrue("对外自称掌柜" in checks.first() && "本章埋设：遗落玉佩" in checks.first())
        assertFalse("进入王宫" in checks.first() || "终局伏笔" in checks.first())
        assertTrue("本章已回收：遗落玉佩" in checks.last() && "进入王宫" in checks.last())
        assertFalse(state.isStale(library.book))
        for (changed in
            listOf(
                story.copy(setting = "变化"),
                story.copy(cast = emptyList()),
                story.copy(threads = emptyList()),
            )) assertTrue(state.isStale(library.book.copy(story = changed)))
    }

    @Test
    fun longChapterUsesEverySegmentInBothModesAndKeepsHistoryAfterReload() = runBlocking {
        val text = "首段" + "𠀀河水。".repeat(4300) + "最中间的鹤印" + "𠀀雾江。".repeat(4300) + "最后一行"
        val parts = memoryParts(text, route.contextLimit)
        assertTrue(parts.size > 20)
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it == it.toByteArray().toString(Charsets.UTF_8) })
        val original = Book(chapters = listOf(Chapter(title = "漫长的一夜", body = text)))
        var library = Library(listOf(original))
        val extracted = mutableListOf<String>()
        val reviewed = mutableListOf<String>()
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                if (prompt.isReview()) {
                    reviewed += prompt
                    "核查结果${reviewed.size}"
                } else {
                    extracted += prompt
                    sampleDelta.replace("暮色里", "时刻${extracted.size}").replace("左手受伤", "伤势${extracted.size}号")
                }
            }
        tasks.scan(original, route)
        tasks.awaitAll(original)
        val state = tasks.scanState(original)!!
        assertEquals(state.status, 1, state.done)
        assertEquals(parts.size, reviewed.size)
        assertEquals(parts.size, extracted.size)
        for ((i, part) in parts.withIndex()) {
            assertTrue(extracted[i].endsWith(part) && reviewed[i].endsWith(part))
            assertTrue("核查结果${i + 1}" in state.reports.single().text)
        }
        assertTrue("伤势1号" in reviewed.last())
        assertTrue((extracted + reviewed).all { tokensOf(it) <= inputBudget(route.contextLimit) })
        val memory = decodeLibrary(library.encode()).book.chapter.validMemory()!!
        assertEquals(parts.size, memory.events.size)
        assertEquals(parts.size, memory.cast.size)
        assertEquals(parts.size * 3, memory.links.size)
        assertTrue(memory.events.last().startsWith("时刻${parts.size}"))
        assertTrue(memory.cast.first().detail.startsWith("伤势1号"))
        extracted.clear()
        reviewed.clear()
        assertTrue(tasks.start(library.book, original.chapter.id, route).await())
        assertTrue(reviewed.isEmpty())
        assertEquals(parts.size, extracted.size)
        assertEquals(memory, library.book.chapter.validMemory())
    }

    @Test
    fun farHistoryReachesTheLastReviewEvenWithLotsOfInterveningFacts() = runBlocking {
        val middle = (1..36).map { Chapter(title = "旅途$it", body = "旅人$it 向东走。") }
        val original = book.copy(chapters = listOf(book.chapter) + middle + book.chapters.last())
        var library = Library(listOf(original))
        var lastReview = ""
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                when {
                    prompt.isReview() -> {
                        lastReview = prompt
                        report
                    }
                    prompt.endsWith(book.chapter.body) -> sampleDelta.replace("一枚鹤印", "罕见的双鹤朱印")
                    prompt.endsWith(book.chapters.last().body) -> sampleDelta
                    else -> {
                        val person = prompt.substringAfterLast('\n').substringBefore(' ')
                        sampleDelta.replace("沈砚", person).replace("空信", "钱袋$person").replace("鹤印", "铜钱")
                    }
                }
            }
        tasks.scan(original, route)
        tasks.awaitAll(original)
        val state = tasks.scanState(original)!!
        assertEquals(state.status, original.chapters.size, state.done)
        assertTrue(lastReview.endsWith(book.chapters.last().body))
        assertTrue("双鹤朱印" in lastReview)
    }

    @Test
    fun invalidReportCanResumeWithoutRepeatingCommittedChapters() = runBlocking {
        var library = Library(listOf(book))
        var calls = 0
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                calls++
                when {
                    calls == 4 -> "  "
                    prompt.isReview() -> report
                    else -> sampleDelta
                }
            }
        tasks.scan(book, route)
        tasks.awaitAll(book)
        val first = tasks.scanState(book)!!
        assertFalse(first.running)
        assertEquals(1, first.done)
        assertTrue("第3章" in first.status && "失败" in first.status)
        assertNotNull(library.book.chapter.validMemory())
        assertNull(library.book.chapters.last().memory)
        tasks.scan(library.book, route)
        tasks.awaitAll(book)
        assertEquals(6, calls)
        assertEquals(2, tasks.scanState(book)!!.done)
        assertEquals(first.reports.first(), tasks.scanState(book)!!.reports.first())
    }

    @Test
    fun invalidMiddleSegmentNeverPublishesPartialMemoryOrReport() = runBlocking {
        val text = "原稿".repeat(5000)
        val original =
            Book(chapters = listOf(Chapter(title = "旧稿", body = text, memory = parseMemory(sampleDelta, text))))
        var library = Library(listOf(original))
        var extracts = 0
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                if (prompt.isReview()) report else if (++extracts == 2) "{}" else sampleDelta.replace("左手受伤", "修改状态")
            }
        tasks.scan(original, route)
        tasks.awaitAll(original)
        assertTrue("失败" in tasks.scanState(original)!!.status)
        assertEquals(0, tasks.scanState(original)!!.done)
        assertSame(original, library.book)
        extracts = 0
        assertFalse(tasks.start(original, original.chapter.id, route).await())
        assertSame(original, library.book)
    }

    @Test
    fun editingAnotherChapterDuringScanInvalidatesTheInFlightResult() = runBlocking {
        var library = Library(listOf(book))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<String>()
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                if (prompt.isReview()) {
                    started.complete(Unit)
                    gate.await()
                } else sampleDelta
            }
        tasks.scan(book, route)
        withTimeout(5000) { started.await() }
        val edit = book.copy(chapters = book.chapters + Chapter(title = "新章", body = "结局"))
        library = library.select(edit)
        gate.complete(report)
        tasks.awaitAll(book)
        assertSame(edit, library.book)
        val state = tasks.scanState(book)!!
        assertTrue("变化" in state.status && state.isStale(edit))
        assertEquals(0, state.done)
    }

    @Test
    fun cancellationAndDuplicateStartsDoNotCompeteWithAWaitingContinuation() = runBlocking {
        var library = Library(listOf(book))
        val started = CompletableDeferred<Unit>()
        var calls = 0
        val tasks =
            MemoryTasks(this, { library }, { library = it }, {}) { _, prompt ->
                if (++calls == 1) {
                    started.complete(Unit)
                    awaitCancellation()
                }
                if (prompt.isReview()) report else sampleDelta
            }
        tasks.scan(book, route)
        withTimeout(5000) { started.await() }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { tasks.awaitAll(book) }
        assertFalse(waiting.isCompleted)
        tasks.scan(book, route)
        assertFalse(tasks.start(book, book.chapter.id, route).await())
        tasks.stopScan(book)
        withTimeout(5000) { waiting.await() }
        assertEquals(1, calls)
        assertFalse(tasks.scanState(book)!!.running)
        assertSame(book, library.book)
        tasks.scan(book, route)
        tasks.awaitAll(book)
        assertEquals(2, tasks.scanState(book)!!.done)
        assertEquals(5, calls)
    }

    @Test
    fun awaitAllIncludesLaterSingleChaptersAndScanWaitsForExclusiveAccess() = runBlocking {
        var library = Library(listOf(book))
        val gate = CompletableDeferred<String>()
        val tasks = MemoryTasks(this, { library }, { library = it }, {}) { _, _ -> gate.await() }
        val work = tasks.start(book, book.chapters.last().id, route)
        tasks.scan(book, route)
        assertFalse(tasks.scanState(book)!!.running)
        assertTrue("正在提取" in tasks.scanState(book)!!.status)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { tasks.awaitAll(book) }
        assertFalse(waiting.isCompleted)
        gate.complete(sampleDelta)
        waiting.await()
        assertTrue(work.await())
        assertNotNull(library.book.chapters.last().validMemory())
    }
}
