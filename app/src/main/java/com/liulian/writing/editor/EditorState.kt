package com.liulian.writing

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

// 多个操作可能同时到达所以要按最新书稿更新而不能沿用旧位置
internal class EditorSession(var book: Book, var publish: (Book) -> Unit) {
    val chapter
        get() = book.chapters[book.current]

    private fun emit(next: Book) {
        if (next == book) return
        book = next
        publish(next)
    }

    fun update(id: String, selection: TextRange? = null, change: (Chapter) -> Chapter) {
        val index = book.chapters.indexOfFirst { it.id == id }
        if (index < 0) return
        val chapters = book.chapters.toMutableList()
        chapters[index] = change(chapters[index])
        emit(book.copy(chapters = chapters, story = book.story.reanchor(book.chapters[index], chapters[index], selection)))
    }

    fun replace(buffer: EditorBuffer, id: String, batch: DraftBatch): Boolean {
        if (chapter.id != id || chapter.body != buffer.value.text) return false
        val next = batch.applyTo(book, forward = true, backup = true) ?: return false
        buffer.recordBatch(batch, id)
        emit(next)
        return true
    }

    fun history(buffer: EditorBuffer, id: String, forward: Boolean): Boolean {
        if (chapter.id != id || chapter.body != buffer.value.text) return false
        val batch = buffer.nextBatch(forward)
        if (batch != null) {
            val next = batch.applyTo(book, forward) ?: return false
            buffer.step(forward)
            emit(next)
        } else {
            if (chapter.finalized) return false
            buffer.step(forward)
            update(id) { it.copy(body = buffer.value.text, marks = buffer.marks) }
        }
        return true
    }

    fun notes(value: String) = emit(book.copy(notes = value))

    fun select(id: String) {
        val index = book.chapters.indexOfFirst { it.id == id }
        if (index >= 0) emit(book.copy(current = index))
    }

    fun add(title: String = book.nextChapterTitle()) {
        val chapters = book.chapters + Chapter(title = title)
        emit(book.copy(chapters = chapters, current = chapters.lastIndex))
    }

    fun delete(id: String) = emit(book.removeChapter(id))

    fun restore(id: String) = emit(book.restoreChapter(id))

    fun purge(id: String) = emit(book.purgeChapters(book.removed, id))
}

internal fun String.editorCount(): Int {
    // 统计字数时忽略空白并把生僻字当作完整的字
    var i = 0
    var count = 0
    while (i < length) {
        if (!this[i].isWhitespace()) count++
        i += Character.charCount(codePointAt(i))
    }
    return count
}

internal fun String.editorFormat(input: WritingInput = WritingInput()): String =
    lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(input.paragraphBreak) { input.prefix + it }

/** 调整缩进或分段后仍要选中原来的文字 */
internal fun TextFieldValue.formattedChapter(input: WritingInput = WritingInput()): TextFieldValue {
    if (text.isBlank()) return this
    val formatted = text.editorFormat(input)
    if (formatted == text) return this
    fun map(offset: Int): Int {
        if (offset == text.length) return formatted.length
        var original = 0
        var target = 0
        while (original < offset) {
            if (!text[original++].isWhitespace()) {
                while (target < formatted.length && formatted[target].isWhitespace()) target++
                if (target < formatted.length) target++
            }
        }
        if (offset == 0 || text[offset - 1].isWhitespace()) {
            while (target < formatted.length && formatted[target].isWhitespace()) target++
        }
        return target
    }
    val start = map(selection.start)
    return TextFieldValue(formatted, TextRange(start, if (selection.collapsed) start else map(selection.end)))
}

/** 只记录当前章节的编辑状态而不把书稿和撤销记录塞进系统保存的页面状态 */
internal class EditorBuffer(body: String, selection: TextRange = TextRange.Zero) {
    var value by mutableStateOf(TextFieldValue(body, selection))
        private set

    var marks by mutableStateOf(emptyList<TextMark>())
        private set
    private data class Entry(val field: TextFieldValue, val batch: DraftBatch?, val marks: List<TextMark>)

    private val undo = mutableStateListOf<Entry>()
    private val redo = mutableStateListOf<Entry>()
    val canUndo
        get() = undo.isNotEmpty()

    val canRedo
        get() = redo.isNotEmpty()

    private var lastInput = 0L
    private var lastDirection = 0

    fun endTyping() {
        lastDirection = 0
        lastInput = 0L
    }

    fun style(style: TextMark?) {
        val next = marks.restyle(value.selection, style)
        if (next == marks) return
        push(undo)
        redo.clear()
        marks = next
        endTyping()
    }

    fun sync(body: String, spans: List<TextMark> = emptyList()) {
        if (body == value.text && spans == marks) {
            val max = body.length
            val safe = value.selection.start.coerceIn(0, max)..value.selection.end.coerceIn(0, max)
            if (safe.first != value.selection.start || safe.last != value.selection.end) {
                value = value.copy(selection = TextRange(safe.first, safe.last))
            }
            return
        }
        val max = body.length
        value =
            TextFieldValue(
                body,
                TextRange(value.selection.start.coerceIn(0, max), value.selection.end.coerceIn(0, max)),
            )
        marks = spans
        undo.clear()
        redo.clear()
        lastDirection = 0
    }

    fun nextBatch(forward: Boolean) = (if (forward) redo else undo).lastOrNull()?.batch

    fun recordBatch(batch: DraftBatch, id: String) {
        push(undo, batch)
        redo.clear()
        batch.changes[id]?.let {
            marks = it.afterMarks
            value = TextFieldValue(it.after, TextRange(it.first))
        }
        lastDirection = 0
        lastInput = 0L
    }

    private fun push(stack: MutableList<Entry>, batch: DraftBatch? = null) {
        stack.add(Entry(value.copy(composition = null), batch, marks))
        var chars = 0L
        for (i in stack.indices.reversed()) {
            chars += stack[i].batch?.chars ?: stack[i].field.text.length.toLong()
            if (i != stack.lastIndex && (chars > 1_500_000 || stack.size - i > 80)) {
                stack.subList(0, i + 1).clear()
                break
            }
        }
    }

    fun edit(next: TextFieldValue, typing: Boolean = false, nextMarks: List<TextMark>? = null) {
        val old = value
        if (next.text != old.text) {
            val now = SystemClock.uptimeMillis()
            val delta = next.text.length - old.text.length
            val direction =
                when {
                    !typing || !old.selection.collapsed || !next.selection.collapsed -> 0
                    delta in 1..2 && next.selection.start == old.selection.start + delta -> 1
                    delta in -2..-1 && next.selection.start == old.selection.start + delta -> -1
                    else -> 0
                }
            val composing = typing && old.composition != null && lastInput != 0L
            if (!composing && (direction == 0 || direction != lastDirection || now - lastInput > 900)) {
                push(undo)
            }
            redo.clear()
            marks = nextMarks ?: marks.afterEdit(old.text, next.text, old.selection)
            lastInput = if (typing) now else 0L
            lastDirection = direction
        } else if (next.selection != old.selection) {
            lastDirection = 0
            lastInput = 0L
        }
        value = next
    }

    fun insertShortcut(token: String, input: WritingInput = WritingInput()) = edit(value.writingKey(token, input))

    fun type(next: TextFieldValue, input: WritingInput, pasted: Boolean) {
        val result = if (pasted) next else value.smartCommit(next, input)
        // 按键和随它自动补出的标点要能一起撤销
        edit(result, typing = !pasted && result === next)
    }

    fun step(forward: Boolean) {
        val from = if (forward) redo else undo
        if (from.isEmpty()) return
        val entry = from.removeAt(from.lastIndex)
        push(if (forward) undo else redo, entry.batch)
        value = entry.field
        marks = entry.marks
        lastDirection = 0
        lastInput = 0L
    }

    companion object {
        fun saver(body: String) =
            listSaver<EditorBuffer, Int>(
                save = { listOf(it.value.selection.start, it.value.selection.end) },
                restore = { EditorBuffer(body, TextRange(it[0], it[1])) },
            )
    }
}
