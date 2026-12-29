package com.liulian.writing

import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** 无论同个词出现多少次每章都只记匹配总数和一个位置 */
internal data class ChapterHit(val chapter: Chapter, val first: Int, val count: Int) {
    fun sizeAfter(query: String, replacement: String) =
        chapter.body.length.toLong() + count.toLong() * (replacement.length - query.length)
}

internal suspend fun Book.findInChapters(query: String): List<ChapterHit> = buildList {
    if (query.isEmpty()) return@buildList
    for (chapter in chapters) {
        coroutineContext.ensureActive()
        val first = chapter.body.indexOf(query)
        if (first < 0) continue
        var at = first
        var count = 0
        while (at >= 0) {
            if (++count % 4096 == 0) coroutineContext.ensureActive()
            at = chapter.body.indexOf(query, at + query.length)
        }
        add(ChapterHit(chapter, first, count))
    }
}

internal data class DraftChange(
    val before: String, val after: String, val first: Int,
    val beforeMarks: List<TextMark> = emptyList(), val afterMarks: List<TextMark> = emptyList(),
)

internal data class DraftBatch(val changes: Map<String, DraftChange>) {
    val chars = changes.values.sumOf { it.before.length.toLong() + it.after.length }

    // 提交前重新检查原文和锁定状态以免覆盖其他改动
    // 计划过期就整批放弃而撤销时也不能改动后来锁定的章节
    fun applyTo(book: Book, forward: Boolean, backup: Boolean = false): Book? {
        val now = System.currentTimeMillis()
        var applied = 0
        var story = book.story
        val chapters =
            book.chapters.map { chapter ->
                val patch = changes[chapter.id] ?: return@map chapter
                val source = if (forward) patch.before else patch.after
                if (chapter.finalized || chapter.body != source) return null
                if (chapter.marks != (if (forward) patch.beforeMarks else patch.afterMarks)) return null
                applied++
                val base = if (backup) chapter.snapshot("批量替换前") else chapter
                base.copy(body = if (forward) patch.after else patch.before, modified = now,
                    marks = if (forward) patch.afterMarks else patch.beforeMarks).also {
                    story = story.reanchor(chapter, it)
                }
            }
        return if (applied == 0 || applied != changes.size) null else book.copy(chapters = chapters, story = story)
    }
}

internal fun List<ChapterHit>.tooLarge(query: String, replacement: String): Boolean =
    any { it.sizeAfter(query, replacement) > maxOf(2_000_000L, it.chapter.body.length.toLong()) } ||
        sumOf { it.sizeAfter(query, replacement) - it.chapter.body.length } > 4_000_000L

internal suspend fun List<ChapterHit>.replacementPlan(query: String, replacement: String): DraftBatch? {
    if (query.isEmpty() || query == replacement || tooLarge(query, replacement)) return null
    val changes = buildMap {
        for (hit in this@replacementPlan) {
            coroutineContext.ensureActive()
            val ch = hit.chapter
            if (ch.finalized || !ch.body.startsWith(query, hit.first)) return null
            val after = ch.body.replace(query, replacement)
            val marks = if (ch.marks.isEmpty()) ch.marks else
                ch.marks.afterReplace(ch.body.editorMatches(query), query.length, replacement.length)
            put(ch.id, DraftChange(ch.body, after, hit.first, ch.marks, marks))
        }
    }
    return if (changes.isEmpty()) null else DraftBatch(changes)
}
