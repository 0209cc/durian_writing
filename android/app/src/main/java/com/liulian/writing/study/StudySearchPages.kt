package com.liulian.writing

import java.text.Normalizer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun List<StudySource>.searchableSources() = filter {
    it.enabled
}
    .distinctBy {
        it.url.toHttpUrlOrNull()?.toString() ?: it.url
    }

private fun String.bookKey() =
    Normalizer.normalize(trim(), Normalizer.Form.NFKC)
        .removeSurrounding("《", "》")
        .filterNot { it.isWhitespace() }
        .lowercase()

private fun String.authorKey() = bookKey().removePrefix("作者:").removePrefix("作者名:")

internal fun RankedBook.matches(hit: StudyHit): Boolean {
    val by = author.authorKey()
    return by.isNotBlank() && title.bookKey() == hit.title.bookKey() && by == hit.detail.authorKey()
}

// 缺少作者信息不能证明是同本书所以各自保留原链接
private data class WorkKey(val title: String, val author: String, val fallback: String?)

private data class Candidate(val hit: StudyHit, val key: WorkKey, val score: Int, val sourceIndex: Int, val index: Int)

/** 各书源分别记录翻页进度而请求失败时既不跳页也不丢掉前面的结果 */
internal class StudySearchPages(val sources: List<StudySource>, val term: String, val ranked: RankedBook?) {
    private val needle = term.bookKey()
    private val order = sources.mapIndexed { i, source -> source.url to i }.toMap()
    private val seen = mutableSetOf<String>()
    private val works = linkedMapOf<WorkKey, MutableList<Candidate>>()
    private val next = sources.associateWith { 1 }.toMutableMap()
    val pending
        get() = next.toMap()

    val size
        get() = works.size

    private val preference = compareBy<Candidate>({ it.hit.source.searchOnly }, { it.sourceIndex }, { it.index })

    fun accept(source: StudySource, hits: List<StudyHit>) {
        val page = next[source] ?: return
        var fresh = false
        for (hit in hits) {
            if (!seen.add(hit.url)) continue
            fresh = true
            if (ranked != null && !ranked.matches(hit)) continue
            val title = hit.title.bookKey()
            val by = hit.detail.authorKey()
            val key = WorkKey(title, by, hit.url.takeIf { by.isBlank() || title.isBlank() })
            val score =
                when {
                    title == needle -> 0
                    by == needle -> 1
                    title.startsWith(needle) -> 2
                    needle in title -> 3
                    needle in by -> 4
                    else -> 5
                }
            val versions = works.getOrPut(key) { mutableListOf() }
            if (versions.none { it.hit.source.url == source.url }) {
                versions += Candidate(hit, key, score, order.getValue(source.url), seen.size)
                versions.sortWith(preference)
            }
        }
        // 要按未经筛选的整页结果判断能否继续翻页因为完全匹配的书可能还在后面
        if (fresh && source.hasSearchPage && page < Int.MAX_VALUE) next[source] = page + 1 else next.remove(source)
    }

    fun results(): List<StudyHit> =
        works.values
            .map { it.first() }
            .sortedWith(
                compareBy<Candidate>({ it.score }, { -works.getValue(it.key).size }, { it.sourceIndex }, { it.index })
            )
            .map { it.hit }

    fun versions(hit: StudyHit): List<StudyHit> {
        val title = hit.title.bookKey()
        val by = hit.detail.authorKey()
        if (title.isEmpty() || by.isEmpty()) return listOf(hit)
        return works[WorkKey(title, by, null)]?.map { it.hit } ?: listOf(hit)
    }
}
