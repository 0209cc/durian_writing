package com.liulian.writing

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue

/** 与 TextRange 一致，按 UTF-16 计数，包含 start，不包含 end。默认墨色也占一段。 */
data class MemoInk(val start: Int, val end: Int, val ink: Int)

private fun MutableList<MemoInk>.appendInk(count: Int, ink: Int) {
    if (count <= 0) return
    val last = lastOrNull()
    val at = last?.end ?: 0
    if (last != null && last.ink == ink) this[lastIndex] = last.copy(end = at + count)
    else add(MemoInk(at, at + count, ink))
}

// 旧便签没有分段，先按旧色补全再换笔。相邻同色只保存一段。
internal fun memoRuns(length: Int, ink: Int, inks: List<MemoInk>): List<MemoInk> = buildList {
    var at = 0
    for (run in inks) {
        val start = run.start.coerceIn(at, length)
        val end = run.end.coerceAtMost(length)
        if (end <= start || run.ink !in DEFAULT_MEMO_INK..characterInks.lastIndex) continue
        appendInk(start - at, ink)
        appendInk(end - start, run.ink)
        at = end
    }
    appendInk(length - at, ink)
}

/** 按原文位置从左到右处理替换，多行排版时只改行首标记，不重染中间的文字。 */
internal class MemoEdits(private val runs: List<MemoInk>, private val ink: Int) {
    private val result = mutableListOf<MemoInk>()
    private var index = 0
    private var from = 0

    private fun keepTo(end: Int) {
        while (index < runs.size) {
            val run = runs[index]
            if (run.start >= end) break
            result.appendInk(minOf(end, run.end) - maxOf(from, run.start), run.ink)
            if (run.end > end) break
            index++
        }
    }

    fun replace(start: Int, end: Int, count: Int) {
        keepTo(start)
        result.appendInk(count, ink)
        from = end
    }

    fun finish(): List<MemoInk> {
        keepTo(Int.MAX_VALUE)
        return result
    }
}

internal fun List<MemoInk>.editedMemo(
    old: String,
    next: String,
    ink: Int,
    cursor: Int?,
    selection: TextRange? = null,
): List<MemoInk> {
    if (old == next) return this
    if (next.isEmpty()) return emptyList()
    // 重复字之间输入时，公共前缀不能越过新光标；选区替换还需保留实际的替换边界。
    val delta = next.length - old.length
    val oldCursor = cursor?.minus(delta)?.takeIf {
        it in 0..old.length && old.regionMatches(it, next, it + delta, old.length - it)
    }
    val selected = selection?.takeIf { !it.collapsed && oldCursor == it.max }
    val limit = minOf(old.length, next.length, selected?.min ?: oldCursor?.let { minOf(it, it + delta) } ?: next.length)
    var start = 0
    while (start < limit && old[start] == next[start]) start++
    if (start > 0 && old.getOrNull(start)?.isLowSurrogate() == true) start--
    var end = old.length
    var newEnd = next.length
    val stop = selected?.max ?: start
    while (end > stop && newEnd > start && old[end - 1] == next[newEnd - 1]) {
        end--
        newEnd--
    }
    if (old.getOrNull(end)?.isLowSurrogate() == true) end++
    return MemoEdits(this, ink).apply { replace(start, end, end + delta - start) }.finish()
}

internal fun Chapter.updateMemo(text: String = memo, ink: Int = memoInk, cursor: Int? = null): Chapter =
    if (memoInks.isEmpty() && ink == memoInk) copy(memo = text)
    else copy(memo = text, memoInk = ink, memoInks = memoRuns(memo.length, memoInk, memoInks).editedMemo(memo, text, ink, cursor))

internal fun LooseMemo.updateMemo(text: String = this.text, ink: Int = this.ink, cursor: Int? = null): LooseMemo =
    if (inks.isEmpty() && ink == this.ink) copy(text = text)
    else copy(text = text, ink = ink, inks = memoRuns(this.text.length, this.ink, inks).editedMemo(this.text, text, ink, cursor))

// 把色号（而不是当前主题的 RGB）和文字一起交给 EditorBuffer，撤销重做不需要第二套历史栈。
private const val MEMO_INK_TAG = "memoInk"

internal fun TextFieldValue.withMemoInks(inks: List<MemoInk>) = copy(
    annotatedString = buildAnnotatedString {
        append(this@withMemoInks.text)
        for (run in inks) addStringAnnotation(MEMO_INK_TAG, run.ink.toString(), run.start, run.end)
    }
)

internal fun TextFieldValue.memoInks() =
    annotatedString.getStringAnnotations(MEMO_INK_TAG, 0, text.length).map { MemoInk(it.start, it.end, it.item.toInt()) }

internal fun TextFieldValue.typeMemo(next: TextFieldValue, ink: Int): TextFieldValue {
    if (text == next.text) return copy(selection = next.selection, composition = next.composition)
    val result = continueMemo(next)
    val runs = memoInks().ifEmpty { memoRuns(text.length, ink, emptyList()) }
    return result.withMemoInks(runs.editedMemo(text, result.text, ink, result.selection.end, selection))
}
