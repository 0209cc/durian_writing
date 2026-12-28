package com.liulian.writing

import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

private fun JSONObject.memoInkIndex() =
    optInt("memoInk", DEFAULT_MEMO_INK).takeIf { it in characterInks.indices } ?: DEFAULT_MEMO_INK

fun Chapter.json() =
    JSONObject()
        .put("id", id)
        .put("title", title)
        .put("body", body)
        .put("summary", summary)
        .put("plan", plan)
        .put("memo", memo)
        .put("memoTitle", memoTitle)
        .apply { if (memoInk != DEFAULT_MEMO_INK) put("memoInk", memoInk) }
        .put("memory", memory?.json())
        .put("revision", revision.json())
        .put("finalized", finalized)
        .put("modified", modified)

// 导出给别人时不写入只属于本机的记录
fun Book.json(local: Boolean = false) =
    JSONObject()
        .put("id", id)
        .put("title", title)
        .put("chapters", chapters.jsonRows { it.json() })
        .put("story", story.json())
        .put("cover", cover)
        .put("blurb", blurb)
        .put("coverImage", coverImage)
        .put("cards", cards.jsonRows { it.json() })
        .put("autoMemory", autoMemory)
        .put("memos", memos.jsonRows { note ->
            JSONObject().put("id", note.id).put("title", note.title).put("text", note.text)
                .apply { if (note.ink != DEFAULT_MEMO_INK) put("memoInk", note.ink) }
        })
        .put("images", images.jsonRows {
            JSONObject().put("name", it.name).put("image", it.image).put("id", it.id)
                .put("title", it.title).put("description", it.description)
        })
        .put(
            "removed",
            removed.jsonRows {
                JSONObject()
                    .put("chapter", it.chapter.json())
                    .put("position", it.position)
                    .put("placeholderId", it.placeholderId)
                    .apply { if (it.trashedAt > 0L) put("trashedAt", it.trashedAt) }
            },
        )
        .put("current", current)
        .put("notes", notes)
        .put("trash", trash)
        .apply { if (local && trash && trashedAt > 0L) put("trashedAt", trashedAt) }
        .put("folder", folder)
        .apply { if (local && shelfWorkspace) put("shelfWorkspace", true) }
        .put(
            "chats",
            chats.jsonRows { c ->
                JSONObject()
                    .put("id", c.id)
                    .put("draft", c.draft)
                    .put("files", c.files.fileArray(local = local))
                    .put("cardIds", JSONArray(c.cardIds))
                    .put("studio", c.studio)
                    .put("tasks", c.tasks.jsonRows { it.json() })
                    .put("agents", c.agents.jsonRows { it.json() })
                    .put("compact", c.compact)
                    .put("usage", if (local) c.usage.json() else null)
                    .put("chapterIds", JSONArray(c.chapterIds))
                    .put(
                        "messages",
                        c.messages.jsonRows { m ->
                            JSONObject()
                                .put("user", m.user)
                                .put("text", m.text)
                                .put("steps", JSONArray(m.steps))
                                .put("incomplete", m.incomplete)
                                .apply {
                                    if (m.interruption.isNotEmpty()) put("interruption", m.interruption)
                                    // 推理与改前原文只在本机保存，不随作品分享。
                                    if (local && m.details.isNotEmpty()) put("details", m.details.jsonRows { d ->
                                        JSONObject().put("position", d.position).put("label", d.label)
                                            .put("details", d.details).put("change", d.change)
                                    })
                                }
                                .put("chapterId", m.chapterId)
                                .put("contextIds", JSONArray(m.contextIds))
                                .apply { if (m.localOnly) put("localOnly", true) }
                                .put("cardIds", JSONArray(m.cardIds))
                                .put("cardLabels", JSONArray(m.cardLabels))
                                .put("files", m.files.fileArray(local = local))
                        },
                    )
            },
        )

fun Library.encode() =
    JSONObject()
        .put("version", 1)
        .put("books", books.jsonRows { it.json(local = true) })
        .put("font", font)
        .put("theme", theme)
        .put("style", style)
        .put("folders", JSONArray(folders))
        .put("author", author)
        .put("daily", JSONObject(daily))
        .put("avatar", avatar)
        .put("gender", gender)
        .put("birthday", birthday)
        .put("prompts", prompts.jsonRows { it.json() })
        .toString()

// 导入副本时要给章节换新编号并把相关的引用一起换掉
fun parseBook(o: JSONObject, fresh: Boolean = false): Book {
    fun id(v: JSONObject) = if (fresh) uid() else v.getString("id")
    val remap = mutableMapOf<String, String>()
    fun chapter(row: JSONObject): Chapter {
        val key = id(row)
        if (row.has("id")) require(remap.put(row.getString("id"), key) == null) { "章节编号重复" }
        return Chapter(
            key,
            row.getString("title"),
            row.optString("body", row.optString("content")),
            row.optString("summary"),
            row.optString("plan"),
            parseRevision(row.optJSONObject("revision")),
            row.optBoolean("finalized"),
            row.optLong("modified"),
            row.optString("memo"),
            row.optJSONObject("memory").storedMemory(),
            row.optString("memoTitle"),
            row.memoInkIndex(),
        )
    }
    val chapters = o.getJSONArray("chapters").objects().map(::chapter).ifEmpty { listOf(Chapter(title = "第一章")) }
    val removedRows = o.optJSONArray("removed")?.objects().orEmpty()
    val archived = removedRows.map { chapter(it.getJSONObject("chapter")) }
    val removed = removedRows.mapIndexed { i, row ->
        val placeholder = if (row.isNull("placeholderId")) null else row.getString("placeholderId")
        RemovedChapter(
            archived[i],
            row.optInt("position"),
            if (fresh) remap[placeholder] else placeholder,
            row.optLong("trashedAt").coerceAtLeast(0L),
        )
    }
    // 导入作品不能凭编号引用本机的通用提示词
    val cards = o.optJSONArray("cards")?.readCards().orEmpty().filterNot { it.kind == CardKind.Prompt }
    val cardMap = cards.associate { it.id to if (fresh) uid() else it.id }
    fun bindings(row: JSONObject) =
        row.optJSONArray("cardIds").strings().distinct().mapNotNull { if (fresh) cardMap[it] else it }
    val activeIds = chapters.mapTo(hashSetOf()) { it.id }
    val chats =
        o.optJSONArray("chats")
            ?.objects()
            .orEmpty()
            .map { c ->
                Chat(
                    id(c),
                    c.getJSONArray("messages").objects().map { m ->
                        val steps = m.getJSONArray("steps")
                        Message(
                            m.getBoolean("user"),
                            m.getString("text"),
                            steps.strings(),
                            m.optBoolean("incomplete"),
                            if (m.isNull("chapterId")) null else remap[m.getString("chapterId")] ?: "archived",
                            bindings(m),
                            m.optJSONArray("cardLabels").strings(),
                            m.chatFiles(trusted = !fresh),
                            m.optJSONArray("contextIds").strings().map { remap[it] ?: "archived" },
                            localOnly = m.optBoolean("localOnly"),
                            details = if (fresh) emptyList() else m.optJSONArray("details")?.objects().orEmpty().map {
                                AgentDetail(it.optInt("position"), it.optString("label"), it.optString("details"), it.optBoolean("change"))
                            },
                            interruption = m.optString("interruption"),
                        )
                    },
                    c.optString("draft"),
                    bindings(c),
                    c.chatFiles(trusted = !fresh),
                    c.optJSONArray("chapterIds")
                        .strings()
                        .mapNotNull { remap[it] }
                        .filter { it in activeIds }
                        .distinct()
                        .take(MAX_LINKED_CHAPTERS),
                    c.optBoolean("compact"),
                    if (fresh) TurnUsage() else c.optJSONObject("usage").usageStats(),
                    c.optString("studio").takeIf { it in setOf("titles", "atlas") }.orEmpty(),
                    c.savedTasks(),
                    c.savedAgents(fresh),
                )
            }
            .ifEmpty { listOf(Chat()) }
    return Book(
        id(o),
        o.getString("title"),
        chapters,
        o.optInt("current").coerceIn(chapters.indices),
        o.optString("notes", o.optString("desc")),
        chats,
        !fresh && o.optBoolean("trash"),
        o.optString("folder"),
        parseStory(o.optJSONObject("story"), remap),
        removed,
        o.optInt("cover").coerceIn(0, 3),
        o.optString("blurb"),
        o.optString("coverImage"),
        o.optJSONArray("images")?.objects().orEmpty().map {
            Illustration(it.getString("name"), it.getString("image"), id(it), it.optString("title"), it.optString("description"))
        },
        cards.map { it.copy(id = cardMap.getValue(it.id)) },
        autoMemory = o.optBoolean("autoMemory", true),
        shelfWorkspace = !fresh && o.optBoolean("shelfWorkspace"),
        trashedAt = if (!fresh && o.optBoolean("trash")) o.optLong("trashedAt").coerceAtLeast(0L) else 0L,
        memos = o.optJSONArray("memos")?.objects().orEmpty().map {
            LooseMemo(id(it), it.optString("title"), it.optString("text"), it.memoInkIndex())
        }.also { notes -> require(notes.map { it.id }.distinct().size == notes.size) { "便签编号重复" } },
    )
}

fun decodeLibrary(text: String): Library {
    val o = JSONObject(text)
    require(o.getInt("version") == 1)
    val books = o.getJSONArray("books").objects().map { parseBook(it) }
    require(books.isNotEmpty() && !books.first().trash)
    val folders = o.optJSONArray("folders").strings()
    return Library(
        books,
        o.optInt("font", 18).coerceIn(14, 26),
        InkTheme.fromId(o.optInt("theme")).id,
        o.optString("style"),
        folders,
        o.optString("author"),
        o.optJSONObject("daily")?.let { d -> d.keys().asSequence().associateWith { d.optLong(it) } }.orEmpty(),
        o.optJSONArray("prompts")?.readCards()?.filter { it.kind == CardKind.Prompt } ?: defaultPrompts(),
        o.optString("avatar"),
        o.optString("gender"),
        o.optString("birthday"),
    )
}
