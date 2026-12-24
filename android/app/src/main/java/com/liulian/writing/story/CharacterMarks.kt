package com.liulian.writing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText

// 备份还原前后颜色顺序必须保持不变且每种墨色都有对应的夜间色
internal val characterInks = listOf("朱砂", "青黛", "松绿", "藤紫", "琥珀", "胭脂")
private val daylight = intArrayOf(0xA23525, 0x22558C, 0x106051, 0x6D408B, 0x814708, 0x963562)
private val moonlight = intArrayOf(0xFF9C89, 0x92C9FF, 0x79DCC5, 0xD7B0FF, 0xF8C37A, 0xFFA9D3)

internal fun characterColor(ink: Int, dark: Boolean): Color =
    Color((if (dark) moonlight else daylight)[ink.coerceIn(characterInks.indices)] or 0xFF000000.toInt())

internal val WritingCard.resolvedInk: Int
    get() = profile.ink.takeIf { it in characterInks.indices } ?: Math.floorMod(title.hashCode(), characterInks.size)

internal fun nextCharacterInk(cards: List<WritingCard>): Int {
    val counts = IntArray(characterInks.size)
    for (card in cards) if (card.kind == CardKind.Character) counts[card.resolvedInk]++
    return counts.indices.minBy { counts[it] }
}

// 用看不见的全角左括号占位让头像和后面的字一起换行
// 普通全角空格在行尾会被系统裁掉导致头像无处显示
internal const val PORTRAIT_SLOT = '「'

internal data class FaceSlot(val offset: Int, val id: String)

internal data class MarkedManuscript(val display: TransformedText, val faces: List<FaceSlot>)

/** 只在显示时给头像留位置而输入和撤销以及搜索和复制仍用原文 */
private class FaceOffsets(val base: OffsetMapping, val faces: List<FaceSlot>) : OffsetMapping {
    override fun originalToTransformed(offset: Int): Int {
        val point = base.originalToTransformed(offset)
        var lo = 0
        var hi = faces.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (faces[mid].offset - mid < point) lo = mid + 1 else hi = mid
        }
        return point + lo
    }

    override fun transformedToOriginal(offset: Int): Int {
        val i = faces.binarySearchBy(offset) { it.offset }
        return base.transformedToOriginal(offset - if (i >= 0) i else -i - 1)
    }
}

/** 只在换书或改卡片时重建匹配规则并优先认较长的名字即使它不显示标记 */
internal class CharacterNames(cards: List<WritingCard>, dark: Boolean) {
    private val names =
        cards
            .filter { it.kind == CardKind.Character && it.title.isNotBlank() }
            .distinctBy { it.title }
            .sortedByDescending { it.title.length }
            .groupBy { it.title.first() }
    private val styles =
        names.values.flatten().associate { it.id to SpanStyle(color = characterColor(it.resolvedInk, dark)) }
    val portraits =
        names.values.flatten().filter { it.profile.mark == NameMark.Avatar && it.profile.avatar.isNotEmpty() }

    fun render(raw: String, available: Set<String>, plain: TransformedText = raw.indentedText()): MarkedManuscript {
        val unmarked = MarkedManuscript(plain, emptyList())
        if (names.isEmpty()) return unmarked
        val text = plain.text.text
        val faces = mutableListOf<FaceSlot>()
        val output = AnnotatedString.Builder()
        var cursor = 0
        var start = 0
        while (cursor < text.length) {
            val card = names[text[cursor]]?.firstOrNull { text.startsWith(it.title, cursor) }
            if (card == null) {
                cursor++
                continue
            }
            val end = cursor + card.title.length
            if (card.profile.mark != NameMark.Off) {
                output.append(text, start, cursor)
                if (card.profile.mark == NameMark.Avatar && card.id in available) {
                    faces.add(FaceSlot(output.length, card.id))
                    output.append(PORTRAIT_SLOT)
                    output.addStyle(SpanStyle(color = Color.Transparent), output.length - 1, output.length)
                } else output.addStyle(styles.getValue(card.id), output.length, output.length + card.title.length)
                output.append(card.title)
                start = end
            }
            cursor = end
        }
        if (start == 0) return unmarked
        output.append(text, start, text.length)
        val mapping = if (faces.isEmpty()) plain.offsetMapping else FaceOffsets(plain.offsetMapping, faces)
        return MarkedManuscript(TransformedText(output.toAnnotatedString(), mapping), faces)
    }
}
