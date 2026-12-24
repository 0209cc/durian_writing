package com.liulian.writing

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal data class RadarDay(
    val day: String,
    val category: RankCategory,
    val index: RankIndex,
    val books: List<RankedBook>,
) {
    fun encode(): String {
        fun RankCategory.row() = JSONArray(listOf(channel, genre, path))
        return JSONObject()
            .put("day", day)
            .put("board", category.row())
            .put("cutoff", index.cutoff)
            .put("choices", JSONArray(index.categories.map { it.row() }))
            .put(
                "books",
                JSONArray(
                    books.map { b ->
                        JSONArray(
                            listOf(
                                b.entry.rank,
                                b.entry.path,
                                b.entry.readers,
                                b.title,
                                b.author,
                                b.tags,
                                b.abstract,
                                JSONArray(b.headings),
                                b.words,
                                b.coverUrl,
                                b.chapterCount,
                                b.updated,
                                b.entry.rankCover,
                            )
                        )
                    }
                ),
            )
            .toString()
    }

    companion object {
        fun decode(text: String): RadarDay {
            fun JSONArray.category() = RankCategory(getString(0), getString(1), getString(2))
            val o = JSONObject(text)
            val choices = o.getJSONArray("choices")
            val data = o.getJSONArray("books")
            val books =
                List(data.length()) { i ->
                    val row = data.getJSONArray(i)
                    val headings = row.getJSONArray(7)
                    RankedBook(
                        // 旧快照只有详情封面，没有榜单里的签名图。
                        RankLink(row.getInt(0), row.getString(1), row.getString(2), row.optString(12, "")),
                        row.getString(3),
                        row.getString(4),
                        row.getString(5),
                        row.getString(6),
                        List(headings.length()) { headings.getString(it) },
                        row.getString(8),
                        row.getString(9),
                        row.getInt(10),
                        row.getString(11),
                    )
                }
            val index =
                RankIndex(
                    List(choices.length()) { choices.getJSONArray(it).category() },
                    o.getString("cutoff"),
                    books.map { it.entry },
                )
            return RadarDay(o.getString("day"), o.getJSONArray("board").category(), index, books)
        }
    }
}

private val diskLock = Mutex()

private fun Context.radarFiles() = File(filesDir, "radar-days").apply { mkdirs() }

private fun File.snapshots() =
    listFiles().orEmpty().filter { it.extension == "json" }.sortedByDescending { it.lastModified() }

internal suspend fun Context.readRadar(): List<RadarDay> =
    withContext(Dispatchers.IO) {
        diskLock.withLock {
            radarFiles().snapshots().mapNotNull { f ->
                runCatching { RadarDay.decode(AtomicFile(f).readFully().decodeToString()) }.getOrNull()
            }
        }
    }

internal suspend fun Context.saveRadar(day: RadarDay) =
    withContext(Dispatchers.IO) {
        require(day.books.isNotEmpty() && day.books.map { it.entry } == day.index.links)
        val dir = radarFiles()
        val file = AtomicFile(File(dir, "${day.day}-${day.category.path.substringAfterLast('/')}.json"))
        val data = day.encode().toByteArray()
        diskLock.withLock {
            file.writeAtomically { it.write(data) }
            dir.snapshots().drop(60).forEach { AtomicFile(it).delete() }
        }
    }

internal suspend fun refreshRadar(context: Context) {
    val recent =
        context
            .readRadar()
            .distinctBy { it.category.path }
            .take(4)
            .map { it.category }
            .ifEmpty { listOf(firstCategory) }
    for (category in recent.reversed()) {
        currentCoroutineContext().ensureActive()
        if (!radarEnabled(context)) return
        try {
            val books = mutableListOf<RankedBook>()
            lateinit var index: RankIndex
            readRanking(category, { index = it }, { books += it })
            val day = RadarDay(LocalDate.now().toString(), category, index, books)
            context.saveRadar(day)
            context.cacheRadarImages(day)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StudyError) {
            // 官网正在限流或拒绝访问，这轮其他分类也不再请求。
            if (e.message == "书源访问频繁，请稍后继续" || e.message?.startsWith("书源返回 HTTP 4") == true) return
        } catch (_: Exception) {
            /* 单个榜单更新失败不影响其他榜单 */
        }
    }
}

private val countLabel = Regex(
    """(?:在读|字数)?\s*:?\s*((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]+)?)\s*([万亿]?)\s*(?:字|人?在读|人)?"""
)

internal fun String.readingCount(): Long? {
    val normalized = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFKC)
    // 同一套筛选也读旧快照里的“50.1 万”。只认完整的人数或字数，别把日期、百分比当人数。
    val match = countLabel.matchEntire(normalized.trim()) ?: return null
    val digits = when (match.groupValues[2]) {
        "万" -> 4
        "亿" -> 8
        else -> 0
    }
    val value = match.groupValues[1].replace(",", "").toBigDecimal().movePointRight(digits)
    if (value.stripTrailingZeros().scale() > 0 || value > 10_000_000_000L.toBigDecimal()) return null
    return value.toLong()
}

internal fun RadarDay.changes(previous: RadarDay?): Map<String, String> {
    if (previous == null || previous.day >= day || previous.category.path != category.path) return emptyMap()
    val old = previous.books.associateBy { it.entry.path }
    return books.associate { b ->
        val p = old[b.entry.path]
        b.entry.path to
            if (p == null) "新入榜"
            else
                buildString {
                    val delta = p.entry.rank - b.entry.rank
                    append(
                        when {
                            delta > 0 -> "上升 $delta 位"
                            delta < 0 -> "下降 ${-delta} 位"
                            else -> "持平"
                        }
                    )
                    val a = b.entry.readers.readingCount()
                    val before = p.entry.readers.readingCount()
                    if (a != null && before != null) append(" · 在读 ${if (a >= before) "+" else ""}${a - before}")
                }
    }
}

internal fun List<RadarDay>.heat() = sortedByDescending {
    it.day
}
    .distinctBy { it.category.path }
    .groupBy { it.category.genre }
    .mapValues { (_, days) ->
        days.flatMap { it.books }.distinctBy { it.entry.path }.sumOf { it.entry.readers.readingCount() ?: 0 }
    }

internal fun List<RankedBook>.hotWords() = distinctBy {
    it.entry.path
}
    .flatMap { b ->
        Regex("[一-龥]{2,}").findAll(b.title).flatMap { it.value.windowed(2) }.toSet()
    }
    .groupingBy { it }
    .eachCount()
    .filterValues { it > 1 }
    .entries
    .sortedByDescending { it.value }
    .take(10)

internal data class RadarScore(val parts: List<Pair<String, Int?>>, val weights: List<Int>) {
    val total: Int?
        get() {
            val known = parts.indices.filter { parts[it].second != null }
            if (known.size < 4) return null
            return (known.sumOf { weights[it] * parts[it].second!! }.toDouble() / known.sumOf { weights[it] })
                .roundToInt()
        }
}

internal fun RankedBook.score(
    category: RankCategory,
    heat: Map<String, Long>,
    serial: Boolean,
    date: LocalDate,
): RadarScore {
    val count = chapterCount
    val scale =
        if (count <= 0) null
        else if (serial) (count / 4.5).roundToInt().coerceAtMost(100)
        else
            when (count) {
                in 90..220 -> 100
                in 70..89,
                in 221..300 -> 75
                in 301..450 -> 50
                else -> 25
            }
    val completion =
        when {
            "完结" in tags -> 100
            "连载" in tags -> 40
            else -> null
        }
    val activity = runCatching {
        ChronoUnit.DAYS.between(LocalDate.parse(updated.take(10)), date)
    }
        .getOrNull()
        ?.takeIf { it >= 0 }
        ?.let {
            when {
                it <= 1 -> 100
                it <= 7 -> 70
                it <= 30 -> 35
                else -> 0
            }
        }
    val popularity = entry.readers.readingCount()?.let { (log10(1.0 + it) / 7 * 100).roundToInt().coerceAtMost(100) }
    val genre = heat[category.genre]?.takeIf { it > 0 }?.let { (100.0 * it / heat.values.max()).roundToInt() }
    fun hits(tokens: String) = tokens.split(' ').count { it in abstract || it in tags }
    val hooks = hits("重生 穿越 逆袭 打脸 复仇 退婚 宫斗 权谋 种田 甜宠 团宠 赘婿 直播 末世 无限流 破案 悬疑")
    val gifts = hits("系统 空间 读心 金手指 签到 模拟器 面板 预知 异能 回档")
    val tropes = if (abstract.isBlank()) null else (hooks * 25).coerceAtMost(100)
    val power =
        if (abstract.isBlank()) null
        else
            when (gifts) {
                0 -> 0
                1,
                2 -> 100
                else -> 60
            }
    return RadarScore(
        (if (serial) listOf("连载体量" to scale, "单书热度" to popularity, "更新活跃" to activity)
        else listOf("完结度" to completion, "体量适配" to scale, "单书热度" to popularity)) +
            listOf("题材热度" to genre, "套路密度" to tropes, "优势线索" to power),
        if (serial) listOf(25, 25, 15, 15, 10, 10) else listOf(20, 20, 15, 15, 15, 15),
    )
}
