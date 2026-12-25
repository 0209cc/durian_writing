package com.liulian.writing

private val cameraName = Regex("(?i)(?:(?:img|dsc|pxl|screenshot|wx_camera|mmexport)[_-]?)?[0-9_-]{6,}.*|[a-f0-9-]{20,}")

// 原文件名保留供搜索、核对；不要让相机编号或散列串占满题签。
internal val Illustration.displayTitle: String
    get() = title.ifBlank {
        val stem = name.substringBeforeLast('.').trim()
        stem.takeIf { it.length in 1..32 && !cameraName.matches(it) } ?: "图片素材"
    }

internal fun Illustration.matchesMaterial(query: String) =
    displayTitle.contains(query, true) || description.contains(query, true) || name.contains(query, true)

internal val Knowledge.chapterLabel: String
    get() = title.removePrefix("《$sourceTitle》 · ").ifBlank { "未命名章节" }

internal fun Knowledge.matchesMaterial(query: String) = title.contains(query, true) || content.contains(query, true)

internal data class ReferenceVolume(val title: String, val chapters: List<Knowledge>) {
    fun matches(query: String) = title.contains(query, true) || chapters.any { it.matchesMaterial(query) }
}

// 与参考抽样一样按 sourceTitle 归集，不能从带书名号的普通资料推断来源。
internal fun List<Knowledge>.referenceVolumes() =
    filter { it.sourceTitle.isNotBlank() }.groupBy { it.sourceTitle }.map { ReferenceVolume(it.key, it.value) }

/** 没有换行的长篇导入也要分批排版；只切阅读视图，不改原稿或拆开代理对。 */
internal fun materialParagraphs(text: String): List<String> = buildList {
    for (line in text.lineSequence()) {
        val paragraph = line.trim()
        var start = 0
        while (paragraph.length - start > 512) {
            var end = start + 512
            for (i in end - 1 downTo start + 256) if (paragraph[i] in "。！？”；") {
                end = i + 1
                break
            }
            if (paragraph[end - 1].isHighSurrogate()) end--
            add(paragraph.substring(start, end))
            start = end
        }
        if (start < paragraph.length) add(paragraph.substring(start))
    }
}

/** 编辑不能改变章节顺序，避免同时改变参考抽样首尾和最近导入的作品。 */
internal fun Book.updateMaterial(entry: Knowledge): Book {
    val rows = story.knowledge
    val index = rows.indexOfFirst { it.id == entry.id }
    val updated = if (index < 0) listOf(entry) + rows else rows.toMutableList().apply { set(index, entry) }
    return copy(story = story.copy(knowledge = updated))
}
