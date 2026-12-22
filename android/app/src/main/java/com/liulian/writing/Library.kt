package com.liulian.writing

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

fun uid() = UUID.randomUUID().toString()
data class Chapter(val id: String = uid(), val title: String, val body: String = "", val summary: String = "",
    val plan: String = "", val revision: Revision = Revision(), val finalized: Boolean = false, val modified: Long = 0L,
    val memo: String = "")
data class Illustration(val name: String, val image: String, val id: String = uid())
data class RemovedChapter(val chapter: Chapter, val position: Int, val placeholderId: String? = null)
data class Message(val user: Boolean, val text: String, val steps: List<String> = emptyList(), val incomplete: Boolean = false, val chapterId: String? = null,
    val cardIds: List<String> = emptyList(), val cardLabels: List<String> = emptyList(), val files: List<ChatFile> = emptyList(),
    val contextIds: List<String> = emptyList())
data class Chat(val id: String = uid(), val messages: List<Message> = emptyList(), val draft: String = "", val cardIds: List<String> = emptyList(), val files: List<ChatFile> = emptyList(),
    val chapterIds: List<String> = emptyList(), val compact: Boolean = false, val usage: TurnUsage = TurnUsage()) {
    val canStartNew get() = messages.isNotEmpty() || hasDraft || chapterIds.isNotEmpty()
    val title get() = (messages.firstOrNull()?.let { it.text.ifBlank { it.cardLabels.firstOrNull() ?: it.files.firstOrNull()?.name.orEmpty() } } ?: draft).ifBlank {
        files.firstOrNull()?.name ?: when {
            cardIds.isNotEmpty() -> "卡片草稿"
            chapterIds.isNotEmpty() -> "已关联 ${chapterIds.size} 章"
            else -> "新对话"
        }
    }.lineSequence().first().take(32)
}
data class Book(
    val id: String = uid(), val title: String = "未命名作品", val chapters: List<Chapter> = listOf(Chapter(title = "第一章")),
    val current: Int = 0, val notes: String = "", val chats: List<Chat> = listOf(Chat()),
    val trash: Boolean = false, val folder: String = "", val story: Story = Story(),
    val removed: List<RemovedChapter> = emptyList(), val cover: Int = 0,
    val blurb: String = "", val coverImage: String = "", val images: List<Illustration> = emptyList(),
    val cards: List<WritingCard> = emptyList()
) {
    val chapter get() = chapters[current]
    val chat get() = chats.first()
    fun withChat(c: Chat) = copy(chats = listOf(c) + chats.filterNot { it.id == c.id })
    fun removeChapter(id: String): Book {
        val index = chapters.indexOfFirst { it.id == id }
        if (index < 0) return this
        // An open book always needs a writable chapter, even after recycling its last one.
        val placeholder = if (chapters.size == 1) Chapter(title = "第一章") else null
        val rest = if (placeholder != null) listOf(placeholder) else chapters.filterNot { it.id == id }
        return copy(chapters = rest, current = if (index < current) current - 1 else current.coerceAtMost(rest.lastIndex),
            chats = chats.map { if (id in it.chapterIds) it.copy(chapterIds = it.chapterIds - id) else it },
            removed = listOf(RemovedChapter(chapters[index], index, placeholder?.id)) + removed)
    }
    private fun untouchedPlaceholder(ch: Chapter): Boolean {
        val id = ch.id
        return removed.any { it.placeholderId == id } && (ch == Chapter(id, "空白草稿") || ch == Chapter(id, "第一章")) &&
            story.cast.none { it.chapterId == id } && story.knowledge.none { it.chapterId == id } &&
            story.threads.none { it.chapterId == id || it.dueId == id || it.resolvedId == id } &&
            chats.none { chat -> id in chat.chapterIds || chat.messages.any { it.chapterId == id } }
    }
    fun restoreChapter(id: String): Book {
        val entry = removed.firstOrNull { it.chapter.id == id } ?: return this
        val rest = chapters.filterNot(::untouchedPlaceholder)
        val at = entry.position.coerceIn(0, rest.size)
        return copy(chapters = rest.toMutableList().apply { add(at, entry.chapter) }, current = at,
            removed = removed.filterNot { it.chapter.id == id })
    }
    fun applyAnswer(answer: String, mode: String): Book = when (mode) {
        "保存设定", "保存架构", "保存蓝图" -> applyPlan(answer, mode)
        "新建章节" -> copy(chapters = chapters + Chapter(title = nextChapterTitle(), body = answer), current = chapters.size)
        "加入资料" -> copy(notes = joinText(notes, answer))
        "追加正文", "保存摘要" -> copy(chapters = chapters.mapIndexed { i, ch ->
            if (i != current) ch else if (mode == "保存摘要") ch.copy(summary = answer) else if (ch.finalized) ch else ch.copy(body = joinText(ch.body, answer))
        })
        else -> error("未知写入目标")
    }
}
private fun joinText(a: String, b: String) = if (a.isBlank()) b else "$a\n\n$b"

data class Library(val books: List<Book> = listOf(Book()), val font: Int = 18, val theme: Int = 0, val style: String = "", val folders: List<String> = emptyList(),
    val author: String = "", val daily: Map<String, Long> = emptyMap(), val prompts: List<WritingCard> = defaultPrompts(),
    val avatar: String = "", val gender: String = "", val birthday: String = "") {
    val folderNames get() = (folders + books.filterNot { it.trash }.map { it.folder }).filter { it.isNotBlank() }.distinct()
    fun removeFolder(name: String) = copy(folders = folders - name, books = books.map { if (it.folder == name) it.copy(folder = "") else it })
    val book get() = books.first()
    fun select(b: Book) = copy(books = listOf(b) + books.filterNot { it.id == b.id })
    // Opening a book, restoring a deleted chapter and importing a whole manuscript aren't typing.
    fun recordEdit(next: Book, now: Long = System.currentTimeMillis()): Library {
        if (book.id != next.id) return select(next)
        val ch = next.chapter
        val prior = if (book.chapter.id == ch.id) book.chapter else book.chapters.firstOrNull { it.id == ch.id }
        if (prior == null && (book.removed.any { it.chapter.id == ch.id } || next.removed.firstOrNull()?.placeholderId == ch.id)) return select(next)
        if (prior != null && ch.body == prior.body && ch.title == prior.title) return select(next)
        val updated = select(next.copy(chapters = next.chapters.toMutableList().apply { set(next.current, ch.copy(modified = now)) }))
        val delta = ch.body.editorCount().toLong() - (prior?.body?.editorCount() ?: 0)
        if (delta == 0L) return updated
        val date = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        return updated.copy(daily = daily + (date to (daily.getOrDefault(date, 0L) + delta)))
    }
    fun moveToTrash(b: Book): Library {
        val rest = books.filterNot { it.id == b.id }
        val keep = if (rest.any { !it.trash }) rest else listOf(Book()) + rest
        return copy(books = keep.sortedBy { it.trash } + b.copy(trash = true))
    }
}

private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
private fun <T> List<T>.array(convert: (T) -> JSONObject) = JSONArray().also { result -> forEach { result.put(convert(it)) } }
fun Chapter.json() = JSONObject().put("id", id).put("title", title).put("body", body).put("summary", summary)
    .put("plan", plan).put("memo", memo).put("revision", revision.json()).put("finalized", finalized).put("modified", modified)
fun Book.json(local: Boolean = false) = JSONObject().put("id", id).put("title", title).put("chapters", chapters.array { it.json() })
    .put("story", story.json()).put("cover", cover).put("blurb", blurb).put("coverImage", coverImage)
    .put("cards", cards.array { it.json() })
    .put("images", images.array { JSONObject().put("name", it.name).put("image", it.image).put("id", it.id) })
    .put("removed", removed.array { JSONObject().put("chapter", it.chapter.json()).put("position", it.position).put("placeholderId", it.placeholderId) })
    .put("current", current).put("notes", notes).put("trash", trash).put("folder", folder)
    .put("chats", chats.array { c -> JSONObject().put("id", c.id).put("draft", c.draft).put("files", c.files.fileArray(local = local)).put("cardIds", JSONArray(c.cardIds))
        .put("compact", c.compact).put("usage", if (local) c.usage.json() else null).put("chapterIds", JSONArray(c.chapterIds)).put("messages", c.messages.array { m ->
        JSONObject().put("user", m.user).put("text", m.text).put("steps", JSONArray(m.steps)).put("incomplete", m.incomplete).put("chapterId", m.chapterId)
            .put("contextIds", JSONArray(m.contextIds))
            .put("cardIds", JSONArray(m.cardIds)).put("cardLabels", JSONArray(m.cardLabels)).put("files", m.files.fileArray(local = local))
    }) })
fun Library.encode() = JSONObject().put("version", 1).put("books", books.array { it.json(local = true) }).put("font", font)
    .put("theme", theme).put("style", style).put("folders", JSONArray(folders)).put("author", author).put("daily", JSONObject(daily))
    .put("avatar", avatar).put("gender", gender).put("birthday", birthday)
    .put("prompts", prompts.array { it.json() }).toString()
fun parseBook(o: JSONObject, fresh: Boolean = false): Book {
    fun id(v: JSONObject) = if (fresh) uid() else v.getString("id")
    val remap = mutableMapOf<String, String>()
    fun chapter(row: JSONObject): Chapter {
        val key = id(row)
        if (row.has("id")) require(remap.put(row.getString("id"), key) == null) { "章节编号重复" }
        return Chapter(key, row.getString("title"), row.optString("body", row.optString("content")), row.optString("summary"),
            row.optString("plan"), parseRevision(row.optJSONObject("revision")), row.optBoolean("finalized"), row.optLong("modified"), row.optString("memo"))
    }
    val chapters = o.getJSONArray("chapters").objects().map(::chapter).ifEmpty { listOf(Chapter(title = "第一章")) }
    val removedRows = o.optJSONArray("removed")?.objects().orEmpty()
    val archived = removedRows.map { chapter(it.getJSONObject("chapter")) }
    val removed = removedRows.mapIndexed { i, row ->
        val placeholder = if (row.isNull("placeholderId")) null else row.getString("placeholderId")
        RemovedChapter(archived[i], row.optInt("position"), if (fresh) remap[placeholder] else placeholder)
    }
    // Never let an imported book address a local, global prompt by guessing its ID.
    val cards = o.optJSONArray("cards")?.readCards().orEmpty().filterNot { it.kind == CardKind.Prompt }
    val cardMap = cards.associate { it.id to if (fresh) uid() else it.id }
    fun bindings(row: JSONObject) = row.optJSONArray("cardIds").strings().distinct().mapNotNull { if (fresh) cardMap[it] else it }
    val activeIds = chapters.mapTo(hashSetOf()) { it.id }
    val chats = o.optJSONArray("chats")?.objects().orEmpty().map { c ->
        Chat(id(c), c.getJSONArray("messages").objects().map { m ->
            val steps = m.getJSONArray("steps")
            Message(m.getBoolean("user"), m.getString("text"), List(steps.length()) { steps.getString(it) }, m.optBoolean("incomplete"),
                if (m.isNull("chapterId")) null else remap[m.getString("chapterId")] ?: "archived", bindings(m), m.optJSONArray("cardLabels").strings(), m.chatFiles(trusted = !fresh),
                m.optJSONArray("contextIds").strings().map { remap[it] ?: "archived" })
        }, c.optString("draft"), bindings(c), c.chatFiles(trusted = !fresh), c.optJSONArray("chapterIds").strings()
            .mapNotNull { remap[it] }.filter { it in activeIds }.distinct().take(MAX_LINKED_CHAPTERS),
            c.optBoolean("compact"), if (fresh) TurnUsage() else c.optJSONObject("usage").usageStats())
    }.ifEmpty { listOf(Chat()) }
    return Book(id(o), o.getString("title"), chapters, o.optInt("current").coerceIn(chapters.indices),
        o.optString("notes", o.optString("desc")), chats, !fresh && o.optBoolean("trash"), o.optString("folder"),
        parseStory(o.optJSONObject("story"), remap), removed, o.optInt("cover").coerceIn(0, 3),
        o.optString("blurb"), o.optString("coverImage"), o.optJSONArray("images")?.objects().orEmpty().map {
            Illustration(it.getString("name"), it.getString("image"), id(it))
        }, cards.map { it.copy(id = cardMap.getValue(it.id)) })
}
fun decodeLibrary(text: String): Library {
    val o = JSONObject(text)
    require(o.getInt("version") == 1)
    val books = o.getJSONArray("books").objects().map { parseBook(it) }
    require(books.isNotEmpty() && !books.first().trash)
    val folders = o.optJSONArray("folders")?.let { rows -> List(rows.length()) { rows.getString(it) } }.orEmpty()
    return Library(books, o.optInt("font", 18).coerceIn(14, 26), o.optInt("theme").coerceIn(0, 2), o.optString("style"), folders,
        o.optString("author"), o.optJSONObject("daily")?.let { d -> d.keys().asSequence().associateWith { d.optLong(it) } }.orEmpty(),
        o.optJSONArray("prompts")?.readCards()?.filter { it.kind == CardKind.Prompt } ?: defaultPrompts(),
        o.optString("avatar"), o.optString("gender"), o.optString("birthday"))
}

private val heading = Regex("^(?:第[零〇一二三四五六七八九十百千万两0-9]+[章卷节回部]|序章|楔子|尾声|番外|chapter\\s+\\d+).{0,72}$", RegexOption.IGNORE_CASE)
private const val bookRule = "=============================="
private const val chapterRule = "--------------------"
fun Book.txt() = buildString {
    appendLine(title); appendLine(bookRule); appendLine()
    for (ch in chapters) { appendLine(ch.title); appendLine(chapterRule); appendLine(ch.body); appendLine() }
}
fun Book.markdown() = buildString {
    appendLine("# $title"); appendLine()
    for (ch in chapters) { appendLine("## ${ch.title}"); appendLine(); appendLine(ch.body); appendLine() }
}
fun importBook(text: String, name: String): Book {
    val raw = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r','\n')
    require(raw.isNotBlank()) { "文件为空" }
    if (name.endsWith(".json", true)) return parseBook(JSONObject(raw), fresh = true)
    val lines = raw.lines()
    val markdown = name.endsWith(".md", true) || name.endsWith(".markdown", true)
    val old = !markdown && lines.getOrNull(1) == bookRule
    val mainHeading = markdown && lines.first().startsWith("# ") && lines.any { it.startsWith("## ") }
    val title = (if (old) lines[0] else if (mainHeading) lines[0].drop(2) else name.substringBeforeLast('.')).trim().ifBlank { "导入作品" }
    val sections = mutableListOf<Chapter>()
    var label: String? = null
    var notes = ""
    val body = StringBuilder()
    fun finish() {
        val value = body.toString().trim('\n')
        if (old && label == null && value.startsWith("简介：")) notes = value.removePrefix("简介：")
        else if (label != null || value.isNotBlank()) sections += Chapter(title = label ?: "正文", body = value)
        body.clear()
    }
    var i = if (old) 2 else if (mainHeading) 1 else 0
    val mdHeading = markdown && lines.any { it.startsWith("## ") || it.startsWith("# ") }
    while (i < lines.size) {
        val s = lines[i++]
        if (if (old) lines.getOrNull(i) == chapterRule else if (mdHeading) s.startsWith("## ") || s.startsWith("# ") else heading.matches(s.trim())) {
            finish(); label = (if (mdHeading) s.trimStart('#') else s).trim().ifBlank { "未命名章节" }; if (old) i++
        } else body.appendLine(s)
    }
    finish()
    return Book(title = title, chapters = sections.ifEmpty { listOf(Chapter(title = "第一章")) }, notes = notes)
}
