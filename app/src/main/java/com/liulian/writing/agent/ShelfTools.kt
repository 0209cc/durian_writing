package com.liulian.writing

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

// 书库始终需要当前章节和对话所以只隐藏明确标记且尚未动笔的临时作品
// 这些作品的对话仍能在聊天列表里找到
private const val WORKSPACE_TITLE = "书架助手"
internal val Book.isShelfWorkspace: Boolean
    get() =
        shelfWorkspace &&
            !trash &&
            chapters.size == 1 &&
            this ==
                Book(
                    id = id,
                    title = WORKSPACE_TITLE,
                    chapters = listOf(Chapter(chapter.id, "第一章")),
                    chats = chats,
                    shelfWorkspace = true,
                )
internal val Book.onShelf
    get() = !trash && !isShelfWorkspace

/** 整批操作都以同一份书库为准而不用工具参数重新拼出作品 */
internal fun Library.changeShelf(ids: Set<String>, restore: Boolean): Library {
    if (ids.isEmpty() || books.distinctBy { it.id }.size != books.size) return this
    val (targets, others) = books.partition { it.id in ids }
    if (targets.size != ids.size || targets.any { if (restore) !it.trash else !it.onShelf }) return this
    val timestamp = if (restore) 0L else System.currentTimeMillis()
    val changed = targets.map { it.copy(trash = !restore, trashedAt = timestamp, shelfWorkspace = false) }
    val keep = others.filter { it.onShelf }
    val workspace = others.filter { it.isShelfWorkspace }
    val bin = others.filter { it.trash }
    val active = if (restore) keep + changed else keep
    val fallback =
        if (active.isEmpty() && workspace.isEmpty()) listOf(Book(title = WORKSPACE_TITLE, shelfWorkspace = true))
        else workspace
    return copy(books = active + fallback + bin + if (restore) emptyList() else changed)
}

private const val LIST = "mcp_list_books"
private const val TRASH = "mcp_trash_books"
private const val RESTORE = "mcp_restore_books"
private const val PAGE_SIZE = 32

internal data class ShelfCommand(val name: String, val args: JSONObject)

// 只有作者单独发出完整指令时才走本地快捷操作
// 引文和附件以及卡片和正文里的话都不算指令也不执行否定或假设的说法
internal fun Chat.localShelfCommand(): ShelfCommand? {
    if (files.isNotEmpty() || cardIds.isNotEmpty() || draft.length > 256) return null
    val text = draft.trim().trimEnd('。', '！', '!').removePrefix("请").removePrefix("帮我").trim()
    return when (text) {
        "列出书架",
        "查看书架",
        "列出书架所有书籍",
        "列出书架上的所有书籍" -> ShelfCommand(LIST, JSONObject())
        "列出回收站",
        "查看回收站",
        "列出回收站所有书籍" -> ShelfCommand(LIST, JSONObject().put("trash", true))
        "清空书架",
        "删除书架",
        "删除书架所有书籍",
        "删除书架上的所有书籍",
        "删除书架的所有书籍",
        "删除书架全部书籍" -> ShelfCommand(TRASH, JSONObject().put("all", true))
        "恢复书架",
        "恢复书架所有书籍",
        "恢复回收站所有书籍",
        "恢复回收站里的所有书籍",
        "恢复所有书籍" -> ShelfCommand(RESTORE, JSONObject().put("all", true))
        else -> {
            val match = Regex("(删除|恢复)《([^《》\\r\\n]+)》").matchEntire(text) ?: return null
            ShelfCommand(
                if (match.groupValues[1] == "删除") TRASH else RESTORE,
                JSONObject().put("title", match.groupValues[2]),
            )
        }
    }
}

private fun shelfDefinition(name: String, description: String): JSONObject {
    val props = JSONObject()
    if (name == LIST) {
        props.put("trash", JSONObject().put("type", "boolean").put("description", "默认 false 查书架，true 查回收站中的整本作品。"))
        props.put("offset", JSONObject().put("type", "integer").put("description", "默认 0；续读用 nextOffset。"))
    } else {
        props.put(
            "ids",
            JSONObject()
                .put("type", "array")
                .put("items", JSONObject().put("type", "string"))
                .put("description", "列举结果中的一个或多个作品 ID。"),
        )
        props.put("title", JSONObject().put("type", "string").put("description", "唯一完整书名，不含外层书名号。"))
        props.put("all", JSONObject().put("type", "boolean").put("description", "仅明确要求全部时传 true，不得同时指定 ids 或 title。"))
    }
    return JSONObject()
        .put("name", name)
        .put("description", description)
        .put(
            "parameters",
            JSONObject()
                .put("type", "object")
                .put("properties", props)
                .put("required", JSONArray())
                .put("additionalProperties", false),
        )
}

internal val shelfDefinitions =
    listOf(
        shelfDefinition(LIST, "经本机确认，分页列举书架或回收站作品的 ID、书名、分组和章节数，不读取书稿。"),
        shelfDefinition(TRASH, "仅按作者明确要求删除书籍或清空书架，经确认移入回收站，可恢复。指定 ids、title 或 all 三选一。"),
        shelfDefinition(RESTORE, "仅按作者明确要求，经确认从回收站恢复作品到书架。指定 ids、title 或 all 三选一。"),
    )

private val unsafeLabel = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")

private fun String.shelfLabel() = extractEnds(120).replace(unsafeLabel, " ")

private fun Book.label() =
    "《${title.shelfLabel()}》" + (if (folder.isBlank()) "" else " · ${folder.shelfLabel()}") + " · ${chapters.size} 章"

// 每轮对话单独处理并在管理书库的线程上执行回调
// 确认框关闭后也要在这个线程上核对最新内容再保存
internal class ShelfTools(private val current: () -> Library, private val commit: (Library, String) -> Unit) {
    private var denied = false
    private var changed = false

    suspend fun invoke(
        command: ShelfCommand,
        confirm: suspend (McpApproval) -> Boolean,
        local: Boolean = false,
    ): JSONObject {
        fun error(text: String) = JSONObject().put("error", text)
        fun ok(text: String) = JSONObject().put("result", text)
        suspend fun allow(label: String, details: String, notice: String): Boolean {
            denied = !confirm(McpApproval("榴莲写作 · 本机工具", label, details, notice))
            currentCoroutineContext().ensureActive()
            return !denied
        }
        val refused = error("用户已拒绝，未操作，不得重试。")
        if (denied) return refused
        val (name, args) = command
        val before = current()
        if (name == LIST) {
            val offset = args.opt("offset") ?: 0
            val trash = args.opt("trash") ?: false
            if (
                args.keys().asSequence().any { it != "offset" && it != "trash" } ||
                    trash !is Boolean ||
                    offset !is Int ||
                    offset < 0
            )
                return error("列举参数无效。")
            val source = if (trash) "回收站" else "书架"
            val books = before.books.filter { if (trash) it.trash else it.onShelf }
            if (local) return ok(books.joinToString("\n", "$source · ${books.size} 本\n") { it.label() }.trimEnd())
            val page = books.drop(offset).take(PAGE_SIZE)
            if (
                page.isNotEmpty() &&
                    !allow(
                        "列出$source · ${page.size} 本",
                        page.joinToString("\n") { it.label() },
                        "作品清单及 ID 将发送给模型，不含正文",
                    )
            )
                return refused
            if (current() !== before) return error("书架已变化，请重新列举。")
            val rows = JSONArray()
            page.forEach {
                rows.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("title", it.title.shelfLabel())
                        .put("folder", it.folder.shelfLabel())
                        .put("chapters", it.chapters.size)
                        .put("current", it.id == before.book.id)
                )
            }
            return ok(
                JSONObject()
                    .put("source", source)
                    .put("total", books.size)
                    .put("books", rows)
                    .put("nextOffset", (offset + page.size).takeIf { it < books.size })
                    .toString()
            )
        }
        if (name != TRASH && name != RESTORE) return error("未启用此工具。")
        if (changed) return error("本轮已操作书架，如需再次变更请让作者另发指令。")
        val restore = name == RESTORE
        val source = before.books.filter { if (restore) it.trash else it.onShelf }
        val invalid = error("请选择唯一完整书名、有效作品 ID 列表或明确的 all=true，未操作。")
        if (args.length() != 1) return invalid
        val targets =
            when {
                args.opt("all") == true -> source
                args.opt("title") is String -> {
                    val title = args.getString("title")
                    if (title.isBlank()) return invalid
                    val matches = source.filter { it.title == title }
                    if (matches.size > 1) return error("书名重复，请列举后向作者核实作品 ID，未操作。")
                    matches
                }
                args.optJSONArray("ids") != null -> {
                    val rows = args.getJSONArray("ids")
                    if (rows.length() !in 1..source.size) return invalid
                    val ids = List(rows.length()) { rows.opt(it) as? String ?: return invalid }.toSet()
                    if (ids.size != rows.length() || ids.any { it.isBlank() }) return invalid
                    source.filter { it.id in ids }.also { if (it.size != ids.size) return invalid }
                }
                else -> return invalid
            }
        if (targets.isEmpty()) return ok(if (restore) "回收站没有符合条件的作品，未恢复。" else "书架没有符合条件的作品，未移入回收站。")
        val ids = targets.mapTo(hashSetOf()) { it.id }
        val preview = before.changeShelf(ids, restore)
        if (preview === before) return invalid
        val action = if (restore) "恢复到书架" else "移入回收站"
        val scope = if (args.opt("all") == true) "全部 " else ""
        val details =
            targets.joinToString("\n") {
                (if (it.id == before.book.id) "当前作品 · " else "") + it.label() + "\nID：${it.id.shelfLabel()}"
            }
        val switch = if (before.book.id == preview.book.id) "" else "，将切换到《${preview.book.title.shelfLabel()}》"
        val notice = if (restore) "保留章节、分组和对话" else "可从回收站恢复"
        if (!allow("$action · $scope${targets.size} 本", details, notice + switch)) return refused
        if (current() !== before) return error("书架或对话已变化，本次未操作，请重新确认。")
        // 回收时间以作者确认时为准，不能把等待确认的时间算进去。
        val next = if (restore) preview else before.changeShelf(ids, restore = false)
        val summary = "已将 ${targets.size} 本作品$action。"
        commit(next, summary)
        changed = true
        return ok(summary + if (next.book.isShelfWorkspace) "书架已空，可发送“恢复书架”。" else "")
    }
}
