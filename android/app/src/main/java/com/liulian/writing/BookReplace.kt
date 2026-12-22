package com.liulian.writing

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Keep a count and a single offset per chapter, even when a common word occurs millions of times. */
internal data class ChapterHit(val chapter: Chapter, val first: Int, val count: Int) {
    fun sizeAfter(query: String, replacement: String) = chapter.body.length.toLong() +
        count.toLong() * (replacement.length - query.length)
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

internal data class DraftChange(val before: String, val after: String, val first: Int)
internal data class DraftBatch(val changes: Map<String, DraftChange>) {
    val chars = changes.values.sumOf { it.before.length.toLong() + it.after.length }

    // Recheck both source text and lock state at commit time. Never partially apply a stale plan,
    // overwrite unrelated edits, or undo a chapter that has since been locked.
    fun applyTo(book: Book, forward: Boolean, backup: Boolean = false): Book? {
        val now = System.currentTimeMillis()
        var applied = 0
        val chapters = book.chapters.map { chapter ->
            val patch = changes[chapter.id] ?: return@map chapter
            val source = if (forward) patch.before else patch.after
            if (chapter.finalized || chapter.body != source) return null
            applied++
            val base = if (backup) chapter.snapshot("批量替换前") else chapter
            base.copy(body = if (forward) patch.after else patch.before, modified = now)
        }
        return if (applied == 0 || applied != changes.size) null else book.copy(chapters = chapters)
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
            put(ch.id, DraftChange(ch.body, ch.body.replace(query, replacement), hit.first))
        }
    }
    return if (changes.isEmpty()) null else DraftBatch(changes)
}
