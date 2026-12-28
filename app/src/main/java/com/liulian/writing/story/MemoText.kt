package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal const val DEFAULT_MEMO_INK = -1

data class LooseMemo(
    val id: String = uid(),
    val title: String = "",
    val text: String = "",
    val ink: Int = DEFAULT_MEMO_INK,
    val inks: List<MemoInk> = emptyList(),
)

// 章节便签直接读写章节本身以免在素材库里留下另一份旧稿
internal fun Book.updateMemo(
    id: String,
    chapter: Boolean,
    title: String? = null,
    text: String? = null,
    ink: Int? = null,
    inks: List<MemoInk>? = null,
): Book =
    if (chapter)
        copy(
            chapters =
                chapters.map { ch ->
                    if (ch.id != id) return@map ch
                    val next = if (title == null) ch else ch.copy(memoTitle = title)
                    when {
                        inks != null -> next.copy(memo = text ?: ch.memo, memoInk = ink ?: ch.memoInk, memoInks = inks)
                        text == null && ink == null -> next
                        else -> next.updateMemo(text ?: ch.memo, ink ?: ch.memoInk)
                    }
                }
        )
    else
        copy(
            memos =
                memos.map { note ->
                    if (note.id != id) return@map note
                    val next = if (title == null) note else note.copy(title = title)
                    when {
                        inks != null -> next.copy(text = text ?: note.text, ink = ink ?: note.ink, inks = inks)
                        text == null && ink == null -> next
                        else -> next.updateMemo(text ?: note.text, ink ?: note.ink)
                    }
                }
        )

internal enum class MemoStyle(val mark: String, val label: String) {
    Plain("", "正文"),
    Heading("# ", "一级标题"),
    Subheading("## ", "二级标题"),
    Small("### ", "三级标题"),
    Task("☐ ", "勾选框"),
    Done("☑ ", "已勾选"),
    Ordered("1. ", "编号列表"),
    Bullet("• ", "项目符号"),
    Quote("> ", "引用"),
}

private val numberMark = Regex("^[0-9]{1,8}\\. ")

internal fun String.memoMark() =
    numberMark.find(this)?.value
        ?: MemoStyle.entries
            .firstOrNull {
                it != MemoStyle.Plain && startsWith(it.mark)
            }
            ?.mark
            .orEmpty()

internal fun String.memoStyle(): MemoStyle {
    val prefix = memoMark()
    return MemoStyle.entries.firstOrNull { it.mark == prefix } ?: MemoStyle.Ordered
}

private fun String.lineStart(pos: Int) = lastIndexOf('\n', pos - 1) + 1

private fun String.lineEnd(pos: Int) = indexOf('\n', pos).let { if (it < 0) length else it }

// 选择多行时保留原来的选择方向和文字范围
internal fun TextFieldValue.styleMemo(style: MemoStyle, ink: Int = DEFAULT_MEMO_INK): TextFieldValue {
    val edits = memoInks().takeIf { it.isNotEmpty() || text.isEmpty() }?.let { MemoEdits(it, ink) }
    val start = text.lineStart(selection.min)
    val end = text.lineEnd(if (selection.collapsed) selection.max else selection.max - 1)
    val lines = text.substring(start, end).split('\n')
    val clearing = lines.all { it.memoStyle() == style || style == MemoStyle.Task && it.memoStyle() == MemoStyle.Done }
    val previous = if (start == 0) "" else text.substring(text.lineStart(start - 1), start - 1)
    var number = previous.memoMark().substringBefore('.').toIntOrNull() ?: 0
    var left = selection.start
    var right = selection.end
    var oldAt = start
    val result = StringBuilder(text.substring(0, start))
    lines.forEachIndexed { i, line ->
        if (i > 0) result.append('\n')
        val old = line.memoMark()
        val mark =
            when {
                clearing -> ""
                style == MemoStyle.Ordered -> "${++number}. "
                style == MemoStyle.Task && old == MemoStyle.Done.mark -> old
                else -> style.mark
            }
        fun map(pos: Int) = result.length + mark.length + (pos - oldAt - old.length).coerceAtLeast(0)
        if (selection.start in oldAt..oldAt + line.length) left = map(selection.start)
        if (selection.end in oldAt..oldAt + line.length) right = map(selection.end)
        if (old != mark) edits?.replace(oldAt, oldAt + old.length, mark.length)
        result.append(mark).append(line.drop(old.length))
        oldAt += line.length + 1
    }
    if (selection.start > end) left += result.length - end
    if (selection.end > end) right += result.length - end
    result.append(text.substring(end))
    val next = TextFieldValue(result.toString(), TextRange(left, right))
    return if (edits == null) next else next.withMemoInks(edits.finish())
}

internal fun TextFieldValue.continueMemo(next: TextFieldValue): TextFieldValue {
    val pos = selection.start
    if (
        !selection.collapsed ||
            !next.selection.collapsed ||
            next.composition != null ||
            next.selection.start != pos + 1 ||
            next.text.length != text.length + 1 ||
            next.text[pos] != '\n' ||
            text.lineEnd(pos) != pos
    )
        return next
    val start = text.lineStart(pos)
    val line = text.substring(start, pos)
    val mark =
        when (line.memoStyle()) {
            MemoStyle.Ordered -> "${line.substringBefore('.').toInt() + 1}. "
            MemoStyle.Bullet -> MemoStyle.Bullet.mark
            MemoStyle.Task,
            MemoStyle.Done -> MemoStyle.Task.mark
            else -> return next
        }
    if (line == line.memoMark()) return TextFieldValue(text.removeRange(start, pos), TextRange(start))
    val cursor = pos + 1
    return TextFieldValue(next.text.replaceRange(cursor, cursor, mark), TextRange(cursor + mark.length))
}

internal fun TextFieldValue.toggleMemoTask(at: Int): TextFieldValue {
    val replacement =
        when (text.getOrNull(at)) {
            '☐' -> "☑"
            '☑' -> "☐"
            else -> return this
        }
    return TextFieldValue(text.replaceRange(at, at + 1, replacement), selection).withMemoInks(memoInks())
}
