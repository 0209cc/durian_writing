package com.liulian.writing

internal fun Chapter.withMapTitle(name: String): Chapter {
    val next = name.trim().spacedHeading()
    return if (finalized || next.isEmpty() || next == title) this
    else copy(title = next, modified = System.currentTimeMillis())
}

// 大纲与文字编辑器共用行文本。仅独占一行（不计缩进和行尾空白）的零宽连字符代表空方块；
// 普通空行仍是段落间隔，用户输入的「空」也仍是正文。
private const val EMPTY_NODE = "\u2060"

/** 行号只在这份快照中有效。0 是书名或章名，不把它或空行写成节点。 */
internal class MindOutline(private val source: String) {
    class Node(
        val label: String,
        val parent: Int,
        val depth: Int,
        val indent: String,
        val start: Int,
        val end: Int,
        val newline: String,
    ) {
        val children = mutableListOf<Int>()
        var last = 0 // 子树末尾（含自身）
        val columns = indent.columns()
    }

    val nodes = mutableListOf(Node("", -1, 0, "", 0, 0, ""))
    private val newline: String
    private val unit: String

    init {
        // 逐行扫描而非 split/join：换行符可以混用，空白和行尾空格也属于原稿。
        var start = 0
        var firstBreak = ""
        var step = ""
        var parent = 0
        while (start < source.length) {
            var end = start
            while (end < source.length && source[end] != '\r' && source[end] != '\n') end++
            val next = when {
                end == source.length -> end
                source.startsWith("\r\n", end) -> end + 2
                else -> end + 1
            }
            val separator = source.substring(end, next)
            if (firstBreak.isEmpty()) firstBreak = separator
            val line = source.substring(start, end)
            val label = line.trim()
            if (label.isNotEmpty()) {
                val prefix = line.takeWhile { it.isWhitespace() }
                val columns = prefix.columns()
                while (parent != 0 && nodes[parent].columns >= columns) parent = nodes[parent].parent
                val base = nodes[parent]
                if (step.isEmpty() && parent != 0 && prefix.startsWith(base.indent)) step = prefix.drop(base.indent.length)
                base.children.add(nodes.size)
                nodes.add(Node(if (label == EMPTY_NODE) "" else label, parent, base.depth + 1, prefix, start, end, separator))
                parent = nodes.lastIndex
            }
            start = next
        }
        for (i in nodes.lastIndex downTo 1) {
            val node = nodes[i]
            node.last = maxOf(i, node.last)
            val base = nodes[node.parent]
            base.last = maxOf(base.last, node.last)
        }
        newline = firstBreak.ifEmpty { "\n" }
        unit = step.ifEmpty { "  " }
    }

    private fun childIndent(i: Int): String {
        val node = nodes[i]
        return node.children.lastOrNull()?.let { nodes[it].indent } ?: if (i == 0) "" else node.indent + unit
    }

    fun rename(i: Int, value: String): String {
        val node = nodes[i]
        val label = value.trim()
        if (i == 0 || label == node.label || '\n' in value || '\r' in value) return source
        val offset = node.start + node.indent.length
        return source.replaceRange(offset, offset + node.label.ifEmpty { EMPTY_NODE }.length, label.ifEmpty { EMPTY_NODE })
    }

    fun add(i: Int, value: String, sibling: Boolean = false): String {
        if ('\n' in value || '\r' in value) return source
        val label = value.trim().ifEmpty { EMPTY_NODE }
        val branch = nodes[i]
        val prefix = if (sibling && i != 0) branch.indent else childIndent(i)
        if (nodes.size == 1) {
            return source + (if (source.isNotEmpty() && source.last() !in "\r\n") newline else "") + label
        }
        val tail = nodes[branch.last]
        val separator = tail.newline.ifEmpty { newline }
        return source.replaceRange(tail.end, tail.end, separator + prefix + label)
    }

    fun remove(i: Int): String {
        if (i == 0) return source
        // 只删目标各行，不吞掉夹在其中的段间空白。
        return buildString {
            var from = 0
            val previous = nodes[i - 1]
            val trimBreak = nodes[nodes[i].last].newline.isEmpty() && i > 1 &&
                previous.end + previous.newline.length == nodes[i].start
            for (j in i..nodes[i].last) {
                val node = nodes[j]
                append(source, from, if (j == i && trimBreak) previous.end else node.start)
                from = node.end + node.newline.length
            }
            append(source, from, source.length)
        }
    }

    fun canIndent(i: Int): Boolean = i > 0 && nodes[nodes[i].parent].children.first() != i

    /** 降级到前一同级节点下；升级时连同子树移到原父节点之后，避免带走后面的兄弟。 */
    fun shift(i: Int, deeper: Boolean): String {
        val node = nodes[i]
        if (i == 0 || (if (deeper) !canIndent(i) else node.parent == 0)) return source
        val base = nodes[node.parent]
        val prefix = if (deeper) {
            val previous = base.children[base.children.indexOf(i) - 1]
            childIndent(previous)
        } else base.indent
        val last = nodes[node.last]
        val moved = buildString {
            var from = node.start
            for (j in i..node.last) {
                val line = nodes[j]
                append(source, from, line.start)
                append(prefix)
                if (line.indent.startsWith(node.indent)) append(line.indent.drop(node.indent.length))
                else append(" ".repeat(line.columns - node.columns))
                from = line.start + line.indent.length
            }
            append(source, from, last.end)
        }
        if (deeper || node.last == base.last) return source.replaceRange(node.start, last.end, moved)
        val destination = nodes[base.last].end
        return buildString {
            append(source, 0, node.start)
            append(source, last.end + last.newline.length, destination)
            append(last.newline)
            append(moved)
            append(source, destination, source.length)
        }
    }
}

private fun String.columns() = length + count { it == '\t' || it == '　' }
