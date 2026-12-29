package com.liulian.writing

import androidx.compose.ui.text.TextRange

internal fun Chapter.threadFromSelection(selection: TextRange): ThreadNote? {
    val start = selection.min
    val end = selection.max
    if (start >= end || end > body.length) return null
    val quote = body.substring(start, end)
    if (quote.isBlank()) return null
    val title = quote.trim().lineSequence().first().take(24).dropLastWhile { it.isHighSurrogate() }
    return ThreadNote(title, id = uid(), chapterId = id, source = quote, start = start, end = end)
}

internal fun ThreadNote.locatedIn(chapter: Chapter) =
    chapterId == chapter.id && source.isNotEmpty() && start >= 0 && end > start && end <= chapter.body.length

/** 只移动原始字符坐标，不把段首缩进、头像等显示用字符计入选区。完全删除后保留快照与空锚点，供撤销恢复。 */
internal fun Story.reanchor(before: Chapter, after: Chapter, selection: TextRange? = null): Story {
    val old = before.body
    val next = after.body
    if (before.id != after.id || old == next || threads.none { it.chapterId == before.id && it.source.isNotEmpty() }) return this
    val edit = editedRange(old, next, selection)
    val delta = next.length - old.length
    val insertedEnd = edit.end + delta
    val moved = threads.map { note ->
        val a = note.start
        val b = note.end
        when {
            note.chapterId != before.id || note.source.isEmpty() || a < 0 || b !in a..old.length -> note
            a == b && a == edit.start && next.startsWith(note.source, a) -> note.copy(end = a + note.source.length)
            b <= edit.start -> note
            a >= edit.end -> note.copy(start = a + delta, end = b + delta)
            a == b -> note.copy(start = edit.start, end = edit.start)
            a >= edit.start && b <= edit.end -> {
                // 整章排版、批量替换可能横跨多条伏笔，仅在改动区中找仍存在的原文。
                val fragment = old.substring(a, b)
                val at = next.indexOf(fragment, edit.start)
                when {
                    at >= 0 && at + fragment.length <= insertedEnd -> note.copy(start = at, end = at + fragment.length)
                    a == edit.start && b == edit.end -> note.copy(start = a, end = insertedEnd)
                    else -> note.copy(start = edit.start, end = edit.start)
                }
            }
            else -> note.copy(start = minOf(a, edit.start), end = maxOf(insertedEnd, b + delta))
        }
    }
    return if (moved == threads) this else copy(threads = moved)
}
