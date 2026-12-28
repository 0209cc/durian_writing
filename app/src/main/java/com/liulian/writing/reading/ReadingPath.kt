package com.liulian.writing

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/** 在每个上级元素各自的匹配结果里按位置取值 */
internal class ReadingPath
private constructor(
    private val steps: List<Step>,
    private val attribute: String,
) {
    private class Step(val selector: String, val indices: String) {
        fun collect(node: Element): List<Element> {
            val key = selector.substringAfter('.')
            val matches =
                when {
                    selector == "children" || selector.isEmpty() -> node.children()
                    selector.startsWith("class.") -> node.getElementsByClass(key)
                    selector.startsWith("tag.") -> node.getElementsByTag(key)
                    selector.startsWith("id.") -> listOfNotNull(node.getElementById(key))
                    selector.startsWith("text.") -> node.getElementsContainingOwnText(key)
                    else -> node.select(selector)
                }
            if (indices.isEmpty() || matches.isEmpty()) return matches
            val chosen = linkedSetOf<Int>()
            fun position(i: Int) = if (i < 0) matches.size + i else i
            for (item in indices.removePrefix("!").split(',')) {
                val bounds = item.split(':')
                if (bounds.size == 1) {
                    val i = position(item.toInt())
                    if (i in matches.indices) chosen += i
                } else {
                    // 网页范围包含起点和终点而数据切片不含终点
                    val start = position(bounds[0].toIntOrNull() ?: 0)
                    val end = position(bounds[1].toIntOrNull() ?: -1)
                    if (maxOf(start, end) < 0 || minOf(start, end) >= matches.size) continue
                    val a = start.coerceIn(matches.indices)
                    val b = end.coerceIn(matches.indices)
                    val stride = kotlin.math.abs(bounds.getOrNull(2)?.toIntOrNull() ?: 1)
                    chosen.addAll((if (a <= b) a..b else a downTo b) step stride)
                }
            }
            return if (indices.startsWith('!')) matches.filterIndexed { i, _ -> i !in chosen }
            else chosen.map { matches[it] }
        }
    }

    fun nodes(root: Element): List<Element> =
        steps.fold(listOf(root)) { parents, step ->
            val found = linkedSetOf<Element>()
            var visited = 0
            for (parent in parents) {
                val group = step.collect(parent)
                visited += group.size
                if (visited > 10000) throw StudyError("书源规则匹配项过多")
                found.addAll(group)
            }
            found.toList()
        }

    fun values(root: Element): List<String> {
        var total = 0
        return nodes(root).mapNotNull { node ->
            val value =
                when (attribute) {
                    "text",
                    "html",
                    "all" -> node.wholeText()
                    "ownText" -> node.ownText()
                    "textNodes" ->
                        node.textNodes().map { it.text().trim() }.filter { it.isNotEmpty() }.joinToString("\n")
                    else -> node.attr(attribute)
                }.trim()
            total += value.length
            if (total > 4_000_000) throw StudyError("书源提取结果过长")
            value.ifBlank { null }
        }
    }

    companion object {
        private val legacy = Regex("""([.!])(-?\d{1,5}(?::-?\d{1,5})*)$""")
        private val bracket = Regex("""\[(!?[\d,: -]+)\]$""")
        private val number = Regex("""-?\d{1,5}""")
        private val attr =
            Regex(
                """text|html|all|ownText|textNodes|title|href|content|alt|src|value|placeholder|data-[a-zA-Z0-9_-]+"""
            )
        private val pseudo =
            Regex(
                """:(?:(?:first|last|only)-(?:child|of-type)|empty|root|(?:eq|gt|lt|nth-child|nth-last-child|nth-of-type|nth-last-of-type)\(\s*-?\d{1,5}\s*\)|(?:contains|containsOwn|not|has)\([\p{L}\p{N} #_.=-]{1,48}\))"""
            )
        private val metadata = Regex("""og:[a-zA-Z_:-]+""")

        private fun unsupported(): Nothing = throw StudyError("暂不支持该阅读路径或 CSS 选择器")

        private fun step(raw: String): Step {
            val suffix = bracket.find(raw) ?: legacy.find(raw)
            val selector = raw.take(suffix?.range?.first ?: raw.length).trim()
            val indexes =
                when {
                    suffix == null -> ""
                    suffix.value.startsWith('[') -> suffix.groupValues[1].replace(" ", "")
                    else -> suffix.value.take(1).removePrefix(".") + suffix.groupValues[2].replace(':', ',')
                }
            if (indexes.isNotEmpty()) {
                val parts = indexes.removePrefix("!").split(',')
                if (parts.size > 24) unsupported()
                for (item in parts) {
                    val bounds = item.split(':')
                    if (
                        item.isEmpty() ||
                            bounds.size > 3 ||
                            bounds.any { it.isNotEmpty() && !number.matches(it) } ||
                            bounds.getOrNull(2)?.toIntOrNull() == 0
                    )
                        unsupported()
                }
            }
            if (selector.isEmpty() && indexes.isEmpty()) unsupported()
            // 只接受已知的筛选写法以免让外部规则传入任意正则表达式
            val plain = selector.replace(pseudo, "").replace(metadata, "")
            if (
                "~=" in selector ||
                    plain.any { it in ":()\\{}!;|" || it.isISOControl() } ||
                    selector.count { it == ':' } > 8
            )
                unsupported()
            val result = Step(selector, indexes)
            if (selector.startsWith('/')) unsupported()
            try {
                result.collect(Jsoup.parse(""))
            } catch (_: RuntimeException) {
                unsupported()
            }
            return result
        }

        fun parse(rule: String, list: Boolean = false): ReadingPath {
            val path = rule.removePrefix("@").split('@').map { it.trim() }
            if (path.size > 9 || path.any { it.isEmpty() }) unsupported()
            val explicit = !list && (path.size > 1 || attr.matches(path.last()) || rule.startsWith('@'))
            val attribute = if (explicit) path.last() else "text"
            if (!attr.matches(attribute)) unsupported()
            return ReadingPath((if (explicit) path.dropLast(1) else path).map(::step), attribute)
        }
    }
}
