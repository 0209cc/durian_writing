package com.liulian.writing

private val headingNumber = Regex("^\\s*第\\s*([0-9一二三四五六七八九十百千万零〇两]+)\\s*章")

internal fun String.spacedHeading(): String {
    val head = headingNumber.find(this)?.value ?: return this
    val subtitle = substring(head.length).trimStart()
    return if (subtitle.isEmpty()) head else "$head $subtitle"
}

internal fun String.headingSplit(): Int? = headingNumber.find(this)?.value?.length

private const val digits = "零一二三四五六七八九"

// 导入的章节保留原题而只给新建章节自动起名
private fun String.chapterOrdinal(): Int? {
    val text = headingNumber.find(this)?.groupValues?.get(1) ?: return null
    text.toIntOrNull()?.let {
        return it.takeIf { n -> n in 1..99999999 }
    }
    var total = 0L
    var group = 0L
    var part = 0L
    for (char in text.replace('〇', '零').replace('两', '二')) {
        val value = digits.indexOf(char)
        if (value >= 0) part = part * 10 + value
        else if (char == '万') {
            total += (group + part).coerceAtLeast(1) * 10000
            group = 0
            part = 0
        } else {
            val unit =
                when (char) {
                    '十' -> 10
                    '百' -> 100
                    '千' -> 1000
                    else -> return null
                }
            group += part.coerceAtLeast(1) * unit
            part = 0
        }
        if (total + group + part > 99999999) return null
    }
    return (total + group + part).toInt()
}

private fun Int.chapterNumerals(): String = buildString {
    if (this@chapterNumerals >= 100000000) {
        append(this@chapterNumerals)
        return@buildString
    }
    if (this@chapterNumerals >= 10000) {
        append((this@chapterNumerals / 10000).chapterNumerals()).append('万')
    }
    var rest = this@chapterNumerals % 10000
    var missing = isNotEmpty()
    for ((index, unit) in listOf(1000, 100, 10, 1).withIndex()) {
        val d = rest / unit
        rest %= unit
        if (d == 0) {
            missing = isNotEmpty()
            continue
        }
        if (missing && (index > 0 || last() != '万')) append('零')
        if (d != 1 || unit != 10 || isNotEmpty()) append(digits[d])
        if (unit > 1) append("千百十"[index])
        missing = false
    }
}

internal fun Book.nextChapterTitle(): String {
    val last = chapters.maxOfOrNull { it.title.chapterOrdinal() ?: 0 } ?: 0
    return "第${(maxOf(chapters.size, last) + 1).chapterNumerals()}章"
}
