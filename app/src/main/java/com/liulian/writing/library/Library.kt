package com.liulian.writing

import java.util.UUID

fun uid() = UUID.randomUUID().toString()

data class Chapter(
    val id: String = uid(),
    val title: String,
    val body: String = "",
    val summary: String = "",
    val plan: String = "",
    val revision: Revision = Revision(),
    val finalized: Boolean = false,
    val modified: Long = 0L,
    val memo: String = "",
    val memory: ChapterMemory? = null,
    val memoTitle: String = "",
    val memoInk: Int = DEFAULT_MEMO_INK,
    val memoInks: List<MemoInk> = emptyList(),
    val marks: List<TextMark> = emptyList(),
    val planLayout: Int = 0,
) {
    internal val checkedMemory by lazy { memory?.takeIf { it.source == body.memoryStamp() } }
}

data class Illustration(
    val name: String,
    val image: String,
    val id: String = uid(),
    val title: String = "",
    val description: String = "",
)

data class RemovedChapter(
    val chapter: Chapter,
    val position: Int,
    val placeholderId: String? = null,
    val trashedAt: Long = 0L,
)

data class AgentDetail(val position: Int, val label: String, val details: String, val change: Boolean = false)

data class Message(
    val user: Boolean,
    val text: String,
    val steps: List<String> = emptyList(),
    val incomplete: Boolean = false,
    val chapterId: String? = null,
    val cardIds: List<String> = emptyList(),
    val cardLabels: List<String> = emptyList(),
    val files: List<ChatFile> = emptyList(),
    val contextIds: List<String> = emptyList(),
    val localOnly: Boolean = false,
    val details: List<AgentDetail> = emptyList(),
    val interruption: String = "",
)

data class Chat(
    val id: String = uid(),
    val messages: List<Message> = emptyList(),
    val draft: String = "",
    val cardIds: List<String> = emptyList(),
    val files: List<ChatFile> = emptyList(),
    val chapterIds: List<String> = emptyList(),
    val compact: Boolean = false,
    val usage: TurnUsage = TurnUsage(),
    val studio: String = "",
    val tasks: List<AgentTask> = emptyList(),
    val agents: List<AgentThread> = emptyList(),
) {
    val canStartNew
        get() = messages.isNotEmpty() || hasDraft || chapterIds.isNotEmpty()

    val title
        get() =
            (messages.firstOrNull()?.let {
                    it.text.ifBlank { it.cardLabels.firstOrNull() ?: it.files.firstOrNull()?.name.orEmpty() }
                } ?: draft)
                .ifBlank {
                    files.firstOrNull()?.name
                        ?: when {
                            cardIds.isNotEmpty() -> "卡片草稿"
                            chapterIds.isNotEmpty() -> "已关联 ${chapterIds.size} 章"
                            else -> "新对话"
                        }
                }
                .lineSequence()
                .first()
                .take(32)
}

data class Book(
    val id: String = uid(),
    val title: String = "未命名作品",
    val chapters: List<Chapter> = listOf(Chapter(title = "第一章")),
    val current: Int = 0,
    val notes: String = "",
    val chats: List<Chat> = listOf(Chat()),
    val trash: Boolean = false,
    val folder: String = "",
    val story: Story = Story(),
    val removed: List<RemovedChapter> = emptyList(),
    val cover: Int = 0,
    val blurb: String = "",
    val coverImage: String = "",
    val images: List<Illustration> = emptyList(),
    val cards: List<WritingCard> = emptyList(),
    val autoMemory: Boolean = true,
    val shelfWorkspace: Boolean = false,
    val memos: List<LooseMemo> = emptyList(),
    val trashedAt: Long = 0L,
) {
    val chapter
        get() = chapters[current]

    val chat
        get() = chats.first()

    fun withChat(c: Chat) = copy(chats = listOf(c) + chats.filterNot { it.id == c.id })

    fun removeChapter(id: String, now: Long = System.currentTimeMillis()): Book {
        val index = chapters.indexOfFirst { it.id == id }
        if (index < 0) return this
        // 末章被移进回收站后也要留个能继续写的章节
        val placeholder = if (chapters.size == 1) Chapter(title = "第一章") else null
        val rest = if (placeholder != null) listOf(placeholder) else chapters.filterNot { it.id == id }
        return copy(
            chapters = rest,
            current = if (index < current) current - 1 else current.coerceAtMost(rest.lastIndex),
            chats = chats.map { if (id in it.chapterIds) it.copy(chapterIds = it.chapterIds - id) else it },
            removed = listOf(RemovedChapter(chapters[index], index, placeholder?.id, now)) + removed,
        )
    }

    private fun untouchedPlaceholder(ch: Chapter): Boolean {
        val id = ch.id
        return removed.any { it.placeholderId == id } &&
            (ch == Chapter(id, "空白草稿") || ch == Chapter(id, "第一章")) &&
            story.cast.none { it.chapterId == id } &&
            story.knowledge.none { it.chapterId == id } &&
            story.threads.none { it.chapterId == id || it.dueId == id || it.resolvedId == id } &&
            chats.none { chat -> id in chat.chapterIds || chat.messages.any { it.chapterId == id } }
    }

    fun restoreChapter(id: String): Book {
        val entry = removed.firstOrNull { it.chapter.id == id } ?: return this
        val rest = chapters.filterNot(::untouchedPlaceholder)
        val at = entry.position.coerceIn(0, rest.size)
        return copy(
            chapters = rest.toMutableList().apply { add(at, entry.chapter) },
            current = at,
            removed = removed.filterNot { it.chapter.id == id },
        )
    }

    // 确认期间若又回收或恢复了章节，需要重新确认。单章和清空共用一次资料清理。
    internal fun purgeChapters(confirmed: List<RemovedChapter>, only: String? = null): Book {
        if (removed.isEmpty() || removed != confirmed) return this
        val ids = when {
            only == null -> removed.mapTo(hashSetOf()) { it.chapter.id }
            removed.any { it.chapter.id == only } -> setOf(only)
            else -> return this
        }
        return copy(
            removed = if (only == null) emptyList() else removed.filterNot { it.chapter.id == only },
            story = story.copy(
                cast = story.cast.filterNot { it.chapterId in ids },
                knowledge = story.knowledge.filterNot { it.chapterId in ids },
                threads = story.threads.filterNot { it.chapterId in ids }.map { note ->
                    note.copy(
                        dueId = note.dueId?.takeUnless(ids::contains),
                        resolvedId = note.resolvedId?.takeUnless(ids::contains),
                    )
                },
            ),
        )
    }

    fun applyAnswer(answer: String, mode: String): Book =
        when (mode) {
            "保存设定",
            "保存架构",
            "保存情节",
            "保存蓝图" -> applyPlan(answer, mode)
            "新建章节" ->
                copy(chapters = chapters + Chapter(title = nextChapterTitle(), body = answer), current = chapters.size)
            "加入资料" -> copy(notes = joinText(notes, answer))
            "追加正文",
            "保存摘要" ->
                copy(
                    chapters =
                        chapters.mapIndexed { i, ch ->
                            if (i != current) ch
                            else if (mode == "保存摘要") ch.copy(summary = answer)
                            else if (ch.finalized) ch else ch.copy(body = joinText(ch.body, answer),
                                marks = if (ch.body.isBlank()) emptyList() else ch.marks)
                        }
                )
            else -> error("未知写入目标")
        }
}

private fun joinText(a: String, b: String) = if (a.isBlank()) b else "$a\n\n$b"

data class Library(
    val books: List<Book> = listOf(Book()),
    val font: Int = 18,
    val theme: Int = 0,
    val style: String = "",
    val folders: List<String> = emptyList(),
    val author: String = "",
    val daily: Map<String, Long> = emptyMap(),
    val prompts: List<WritingCard> = defaultPrompts(),
    val avatar: String = "",
    val gender: String = "",
    val birthday: String = "",
) {
    val folderNames
        get() = (folders + books.filterNot { it.trash }.map { it.folder }).filter { it.isNotBlank() }.distinct()

    fun removeFolder(name: String) =
        copy(folders = folders - name, books = books.map { if (it.folder == name) it.copy(folder = "") else it })

    val book
        get() = books.first()

    fun select(b: Book) = copy(books = listOf(b) + books.filterNot { it.id == b.id })

    // 打开作品和恢复章节以及导入整本书稿都不算新写的字
    fun recordEdit(next: Book, now: Long = System.currentTimeMillis()): Library {
        if (book.id != next.id) return select(next)
        val ch = next.chapter
        val prior = if (book.chapter.id == ch.id) book.chapter else book.chapters.firstOrNull { it.id == ch.id }
        if (
            prior == null &&
                (book.removed.any { it.chapter.id == ch.id } || next.removed.firstOrNull()?.placeholderId == ch.id)
        )
            return select(next)
        if (prior != null && ch.body == prior.body && ch.title == prior.title) return select(next)
        // 版本恢复等操作可能不经过 EditorSession。
        val story = if (prior != null && book.story === next.story) next.story.reanchor(prior, ch) else next.story
        val updated =
            select(
                next.copy(story = story, chapters = next.chapters.toMutableList().apply { set(next.current, ch.copy(modified = now)) })
            )
        val delta = ch.body.editorCount().toLong() - (prior?.body?.editorCount() ?: 0)
        if (delta == 0L) return updated
        val date = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        return updated.copy(daily = daily + (date to (daily.getOrDefault(date, 0L) + delta)))
    }

    fun moveToTrash(b: Book): Library = changeShelf(setOf(b.id), restore = false)
}
