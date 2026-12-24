package com.liulian.writing

import org.json.JSONObject

// 各章分别记录人物状态和人物关系
// 关系变化时不会覆盖人物之前的状态
data class CastChange(
    val name: String,
    val chapterId: String,
    val text: String,
    val other: String = "",
    val id: String = uid(),
) {
    val pair
        get() = if (other.isBlank()) name to "" else minOf(name, other) to maxOf(name, other)

    val label
        get() = if (other.isBlank()) name else "$name 与 $other"
}

data class ThreadNote(
    val text: String,
    val chapterId: String,
    val dueId: String? = null,
    val resolvedId: String? = null,
    val id: String = uid(),
)

data class Knowledge(
    val title: String,
    val content: String,
    val chapterId: String? = null,
    val id: String = uid(),
    val sourceTitle: String = "",
)

data class Story(
    val setting: String = "",
    val structure: String = "",
    val cast: List<CastChange> = emptyList(),
    val threads: List<ThreadNote> = emptyList(),
    val knowledge: List<Knowledge> = emptyList(),
)

fun Story.hasSetting() = setting.isNotBlank()

fun Story.hasStructure() = structure.isNotBlank()

private fun List<CastChange>.people() = flatMap { listOf(it.name, it.other) }.filter { it.isNotBlank() }.distinct().size

fun Story.castCount(): Int = cast.people()

fun Book.castCount(): Int {
    val ids = chapters.mapTo(hashSetOf()) { it.id }
    return story.cast.filter { it.chapterId in ids }.people()
}

fun Story.json(): JSONObject =
    JSONObject()
        .put("setting", setting)
        .put("structure", structure)
        .put(
            "cast",
            cast.jsonRows {
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("other", it.other)
                    .put("chapterId", it.chapterId)
                    .put("text", it.text)
            },
        )
        .put(
            "threads",
            threads.jsonRows {
                JSONObject()
                    .put("id", it.id)
                    .put("text", it.text)
                    .put("chapterId", it.chapterId)
                    .put("dueId", it.dueId)
                    .put("resolvedId", it.resolvedId)
            },
        )
        .put(
            "knowledge",
            knowledge.jsonRows {
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("content", it.content)
                    .put("chapterId", it.chapterId)
                    .put("sourceTitle", it.sourceTitle)
            },
        )

fun parseStory(o: JSONObject?, remap: Map<String, String>): Story {
    if (o == null) return Story()
    fun <T : Any> rows(key: String, read: (JSONObject) -> T?): List<T> {
        val array = o.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { read(array.getJSONObject(it)) }
    }
    fun JSONObject.ref(key: String) = if (isNull(key)) null else remap[getString(key)]
    fun JSONObject.key() = optString("id").ifBlank { uid() }
    return Story(
        o.optString("setting"),
        o.optString("structure"),
        rows("cast") { row ->
            row.ref("chapterId")?.let { chapter ->
                CastChange(row.getString("name"), chapter, row.getString("text"), row.optString("other"), row.key())
            }
        },
        rows("threads") { row ->
            row.ref("chapterId")?.let { chapter ->
                ThreadNote(row.getString("text"), chapter, row.ref("dueId"), row.ref("resolvedId"), row.key())
            }
        },
        rows("knowledge") { row ->
            val chapter = row.ref("chapterId")
            // 章节彻底删除后不能把它的专属资料变成全书通用资料
            if (chapter == null && !row.isNull("chapterId")) null
            else
                Knowledge(
                    row.getString("title"),
                    row.getString("content"),
                    chapter,
                    row.key(),
                    row.optString("sourceTitle"),
                )
        },
    )
}

fun Book.applyPlan(text: String, mode: String): Book =
    when (mode) {
        "保存设定" -> copy(story = story.copy(setting = text))
        "保存架构" -> copy(story = story.copy(structure = text))
        "保存蓝图" ->
            copy(
                chapters =
                    chapters.mapIndexed { i, chapter -> if (i == current) chapter.copy(plan = text) else chapter }
            )
        else -> error("未知规划目标")
    }

/** 只给在用章节排序并保留已归档的事件以便恢复 */
internal class StoryView(book: Book) {
    private val position = book.chapters.mapIndexed { i, ch -> ch.id to i }.toMap()
    private val current = book.current

    fun index(id: String?) = position[id]

    fun visible(id: String?) = index(id)?.let { it <= current } == true

    val history = book.story.cast.filter { visible(it.chapterId) }.sortedByDescending { index(it.chapterId) }
    val states = history.distinctBy { it.pair }
    val threads = book.story.threads.filter { visible(it.chapterId) }

    fun resolved(note: ThreadNote) = visible(note.resolvedId)

    fun due(note: ThreadNote) = !resolved(note) && visible(note.dueId)

    fun status(note: ThreadNote): String =
        when {
            resolved(note) -> "第 ${(index(note.resolvedId) ?: 0) + 1} 章已回收"
            due(note) && index(note.dueId) == current -> "本章到期"
            due(note) -> "已逾期 ${current - index(note.dueId)!!} 章"
            else -> "待回收"
        }
}

fun Book.visibleKnowledge(): List<Knowledge> {
    val ids = chapters.take(current + 1).mapTo(hashSetOf()) { it.id }
    return story.knowledge.filter { it.chapterId == null || it.chapterId in ids }
}

fun Book.dueCount(): Int = StoryView(this).run { threads.count { due(it) } }

// 截取文字时不能把生僻字或表情拆开
private fun String.excerpt(limit: Int): String {
    if (length <= limit) return this
    val end = if (this[limit - 1].isHighSurrogate()) limit - 1 else limit
    return substring(0, end) + "…"
}

fun Book.storyContext(): String {
    val view = StoryView(this)
    val relevant = chapter.plan.take(1600) + chapter.summary.take(400) + chapter.body.takeLast(1200)
    val states = view.states.sortedByDescending { it.name in relevant || it.other.isNotBlank() && it.other in relevant }
    val tasks =
        view.threads
            .filter { view.due(it) || it.chapterId == chapter.id || it.resolvedId == chapter.id }
            .sortedByDescending { view.due(it) }
    // 完整架构可能透露结局所以只有作者明确要求规划时才会发送
    return buildString {
            if (story.hasSetting()) appendLine("全书设定：${story.setting.excerpt(900)}")
            if (chapter.plan.isNotBlank()) appendLine("本章蓝图：${chapter.plan.excerpt(1400)}")
            tasks.take(8).forEach { appendLine("伏笔（${view.status(it)}）：${it.text.excerpt(130)}") }
            states.take(10).forEach {
                appendLine("${it.label.excerpt(42)}（第 ${view.index(it.chapterId)!! + 1} 章起）：${it.text.excerpt(130)}")
            }
        }
        .trimEnd()
        .excerpt(5600)
}
