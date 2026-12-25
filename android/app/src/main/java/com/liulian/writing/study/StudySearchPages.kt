package com.liulian.writing

import java.text.Normalizer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun List<StudySource>.searchableSources() = filter { it.enabled }
    .distinctBy { it.url.toHttpUrlOrNull()?.toString() ?: it.url }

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

internal data class SearchEdition(val hit: StudyHit, val chapters: Int? = null) {
    val status get() = when {
        hit.source.searchOnly -> "仅搜索"
        chapters == null -> if (hit.source.toc.isBlank()) "单页正文" else "目录待核对"
        chapters > 0 -> "目录正常 · $chapters 章"
        else -> "暂未读到目录"
    }

    val priority get() = when {
        hit.source.searchOnly -> 4
        chapters == 0 -> 3
        chapters != null -> 0
        hit.source.toc.isNotBlank() -> 1
        else -> 2
    }
}

internal data class SearchWork(val key: String, val editions: List<SearchEdition>, val relevance: Int, val order: Int) {
    val best get() = editions.first()
    val sourceCount = editions.distinctBy { it.hit.source.url }.size
}

// 书名只用来决定显示在哪一行；选源、作者核对、阅读进度及离线缓存始终按原版本处理。
private class Work(val key: String, val initial: Int) {
    val editions = mutableListOf<SearchEdition>()
    var score = Int.MAX_VALUE
    var snapshot: SearchWork? = null
}

internal class StudySearchPages(val sources: List<StudySource>, val term: String, val ranked: RankedBook?) {
    private val needle = term.bookKey()
    private val order = sources.mapIndexed { i, source -> source.url to i }.toMap()
    private val seen = mutableSetOf<String>()
    private val works = linkedMapOf<String, Work>()
    private val next = sources.associateWith { 1 }.toMutableMap()
    val pending get() = next.toMap()
    val size get() = works.size
    private val preference = compareBy<SearchEdition>({ it.priority }, { order[it.hit.source.url] })

    fun accept(source: StudySource, hits: List<StudyHit>) {
        val page = next[source] ?: return
        var fresh = false
        for (hit in hits) {
            if (!seen.add(hit.url)) continue
            fresh = true
            if (ranked != null && !ranked.matches(hit)) continue
            val title = hit.title.bookKey()
            val by = hit.detail.authorKey()
            val key = title.ifBlank { "url:${hit.url}" }
            val work = works.getOrPut(key) { Work(key, works.size) }
            val score = when {
                title == needle -> 0
                by == needle -> 1
                title.startsWith(needle) -> 2
                needle in title -> 3
                needle in by -> 4
                else -> 5
            }
            work.score = minOf(work.score, score)
            work.editions += SearchEdition(hit)
            work.snapshot = null
        }
        if (fresh && source.hasSearchPage && page < Int.MAX_VALUE) next[source] = page + 1 else next.remove(source)
    }

    fun verified(hit: StudyHit, chapters: Int, info: StudyHit = hit) {
        val work = works[hit.title.bookKey()] ?: return
        val index = work.editions.indexOfFirst { it.hit.url == hit.url }
        if (index < 0 || hit.source.searchOnly) return
        work.editions[index] = SearchEdition(info, chapters)
        work.snapshot = null
    }

    private fun Work.row() = snapshot ?: SearchWork(key, editions.sortedWith(preference), score, initial)
        .also { snapshot = it }

    fun rows(): List<SearchWork> = works.values.map { it.row() }.sortedWith(
        compareBy<SearchWork>({ it.relevance }, { it.best.priority }, { -it.sourceCount }, { it.order })
    )

    fun results() = rows().map { it.best.hit }
    fun versions(hit: StudyHit) = works[hit.title.bookKey()]?.row()?.editions?.map { it.hit } ?: listOf(hit)
}
