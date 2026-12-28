package com.liulian.writing

import java.text.Normalizer
import kotlin.math.abs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// 本地书只借用分页器，不伪造网址，也不把书稿写进在线缓存。
internal class ReadingVolume
private constructor(
    val title: String,
    val titles: List<String>,
    val position: Int,
    val online: OnlineEntry?,
    val local: Book?,
) {
    constructor(entry: OnlineEntry) : this(entry.hit.title, entry.titles, entry.position, entry, null)

    constructor(book: Book, position: Int) : this(book.title, book.chapters.map { it.title }, position, null, book)

    val key = online?.hit?.storageKey ?: "local:${checkNotNull(local).id}"
    val author = online?.hit?.detail.orEmpty().takeIf { it.readerAuthor().isNotEmpty() }.orEmpty()
}

private fun String.readerKey() =
    Normalizer.normalize(trim(), Normalizer.Form.NFKC)
        .removeSurrounding("《", "》")
        .filterNot { it.isWhitespace() }
        .lowercase()

private fun String.readerAuthor() =
    readerKey()
        .removePrefix("作者:")
        .removePrefix("作者名:")
        .takeUnless {
            it in setOf("未知", "未知作者", "作者未知", "佚名", "匿名", "无名氏", "暂无", "不详", "unknown", "null", "-")
        }
        .orEmpty()

internal val StudySource.readerSite
    get() = url.toHttpUrlOrNull()?.toString() ?: url

// 只凭书名很容易换到另一部同名作品。已有作者时不允许拿手填值绕过核对。
internal fun ReadingVolume.accepts(hit: StudyHit, suppliedAuthor: String): Boolean {
    val by = author.ifBlank { suppliedAuthor }.readerAuthor()
    val old = online?.hit
    return by.isNotEmpty() &&
        by == hit.detail.readerAuthor() &&
        title.readerKey().let { it.isNotEmpty() && it == hit.title.readerKey() } &&
        hit.source.enabled &&
        !hit.source.searchOnly &&
        hit.storageKey != old?.storageKey &&
        hit.source.readerSite != old?.source?.readerSite
}

private val chapterPrefix = Regex("^第[零〇一二三四五六七八九十百千万两0-9]+[章回节篇][.:、—-]*")

// 新版可能多一篇序言。先找完整章名，再去掉章号找最近的同名章，最后才沿用章序。
internal fun ReadingVolume.matchChapter(titles: List<String>): Int {
    if (titles.isEmpty()) throw StudyError("新书源没有目录")
    val name = this.titles[position].readerKey()
    fun closest(key: String, normalize: (String) -> String): Int? =
        if (key.isEmpty()) null
        else titles.indices.asSequence().filter { normalize(titles[it]) == key }.minByOrNull { abs(it - position) }
    return closest(name) { it.readerKey() }
        ?: closest(name.replaceFirst(chapterPrefix, "")) { it.readerKey().replaceFirst(chapterPrefix, "") }
        ?: position.coerceIn(titles.indices)
}

internal data class SourcePage(val entry: OnlineEntry, val chapter: Chapter, val face: android.graphics.Typeface?)
