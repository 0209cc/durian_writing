package com.liulian.writing

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

data class AgentTask(val content: String, val status: String) {
    internal fun json() = JSONObject().put("content", content).put("status", status)
}

internal val taskDefinition
    get() =
        JSONObject(
            """{
    "name":"mcp_todo_write","description":"仅多步工作需要计划时调用。每次提交完整清单，随进展更新，完成后如实标记；空数组收起。最多12项，每项1到100字。",
    "parameters":{"type":"object","additionalProperties":false,"required":["todos"],"properties":{"todos":{"type":"array","items":{"type":"object","required":["content","status"],"additionalProperties":false,"properties":{"content":{"type":"string"},"status":{"type":"string","enum":["pending","in_progress","completed"]}}}}}}
}"""
        )

internal fun parseTasks(args: JSONObject): List<AgentTask> {
    val rows = args.getJSONArray("todos")
    require(rows.length() <= 12)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val content = (row.get("content") as String).trim()
        val status = row.getString("status")
        require(
            content.length in 1..100 &&
                content.none(Char::isISOControl) &&
                status in setOf("pending", "in_progress", "completed")
        )
        AgentTask(content, status)
    }
}

internal fun JSONObject.savedTasks() = runCatching {
    parseTasks(JSONObject().put("todos", getJSONArray("tasks")))
}.getOrDefault(emptyList())

data class AgentLine(val user: Boolean, val text: String)

data class AgentThread(
    val name: String,
    val lines: List<AgentLine>,
    val id: String = uid(),
    val state: String = "运行中",
    val tasks: List<AgentTask> = emptyList(),
    val error: String = "",
    val updated: Long = System.currentTimeMillis(),
) {
    val running
        get() = state == "运行中"

    internal fun json() =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("state", state)
            .put("error", error)
            .put("updated", updated)
            .put("lines", JSONArray(lines.map { JSONObject().put("user", it.user).put("text", it.text) }))
            .put("tasks", JSONArray(tasks.map { it.json() }))

    internal fun finish(text: String) =
        copy(
            state = "已完成",
            error = "",
            updated = System.currentTimeMillis(),
            lines = lines + AgentLine(false, text),
        )

    internal fun failed(reason: String) = copy(state = "已中断", error = reason, updated = System.currentTimeMillis())
}

internal fun JSONObject.savedAgents(fresh: Boolean): List<AgentThread> {
    val rows = optJSONArray("agents") ?: return emptyList()
    return (0 until rows.length())
        .mapNotNull { i ->
            runCatching {
                val row = rows.getJSONObject(i)
                val messages = row.getJSONArray("lines")
                val lines =
                    List(messages.length()) { j ->
                        messages.getJSONObject(j).let { AgentLine(it.getBoolean("user"), it.getString("text")) }
                    }
                require(lines.isNotEmpty())
                val child =
                    AgentThread(
                        row.getString("name").take(36),
                        lines,
                        if (fresh) uid() else row.getString("id"),
                        row.getString("state"),
                        row.savedTasks(),
                        row.optString("error"),
                        row.optLong("updated"),
                    )
                if (child.running) child.failed("上次运行已中断，可以继续提问。") else child
            }
                .getOrNull()
        }
        .distinctBy { it.id }
}

internal val agentDefinitions
    get() = agentDefinitionsFor(DraftAccess.Full)

internal fun agentDefinitionsFor(access: DraftAccess) =
    listOf(
        taskDefinition,
        descriptor(
            "mcp_subagent",
            "确有分工需要时，委派只读子代理，等待并返回独立回答。每轮至多3个，额外模型请求需作者确认。name 为分工名称，prompt 含任务和必要材料，最多6000字，不会自动读取原稿。",
            "name",
            "prompt",
        ),
    ) + bookDefinitions(access)

/** 每轮对话重新创建并在主线程按当前归属查找作品而不用旧副本 */
internal class AgentDesk(
    private val snapshot: Book,
    private val current: () -> Book,
    private val tasks: (List<AgentTask>) -> Unit,
    private val record: (AgentThread) -> Unit,
    private val write: (Book, String) -> Unit,
    private val access: DraftAccess = DraftAccess.Ask,
    private val attachmentCover: suspend (ChatFile) -> String = { error("当前没有可用图片。") },
    private val delegate: suspend (AgentThread) -> String,
) {
    private var delegates = 0
    private var denied = false
    private var expected = snapshot
    // 新建章节会切到书尾，但不能因此把发送时未授权的后文资料一并开放。
    private val visible = snapshot.chapters.take(snapshot.current + 1).mapTo(hashSetOf()) { it.id }
    private val writes = mutableSetOf<List<String?>>()

    // 保存后统计会更新时间，后台还可能补齐记忆；两者均不属于要覆盖的书稿。
    private fun Book.matchesDraft() =
        current == expected.current && title == expected.title && blurb == expected.blurb &&
            cover == expected.cover && coverImage == expected.coverImage &&
            chapter.copy(memory = expected.chapter.memory, modified = expected.chapter.modified) == expected.chapter &&
            notes == expected.notes && story == expected.story && cards == expected.cards && memos == expected.memos &&
            chapters.size == expected.chapters.size && chapters.indices.all { i ->
                val old = expected.chapters[i]
                val live = chapters[i]
                live.id == old.id && live.title == old.title && live.finalized == old.finalized
            }

    suspend fun invoke(name: String, args: JSONObject, confirm: suspend (McpApproval) -> Boolean): String {
        fun error(text: String) = JSONObject().put("error", text).toString()
        fun ok(text: String) = JSONObject().put("result", text).toString()
        suspend fun allow(title: String, text: String, hint: String, cover: CoverPreview? = null): Boolean {
            denied = !confirm(McpApproval("榴莲写作 · 智能体", title, text, hint, cover = cover))
            currentCoroutineContext().ensureActive()
            return !denied
        }
        val refused = error("作者已拒绝，不得再次尝试。")
        val stale = error("作品、章节或对话已变化，本轮不能继续操作。")
        if (!current().sameChat(snapshot)) return stale
        if (name == "mcp_todo_write") {
            tasks(parseTasks(args))
            return ok("任务已更新")
        }
        if (denied) return refused
        if (name == "mcp_subagent") {
            val title = args.getString("name").trim()
            val prompt = args.getString("prompt").trim()
            if (title.length !in 1..36 || title.any(Char::isISOControl) || prompt.length !in 1..6000 || delegates >= 3)
                return error("委派超出限制")
            if (!allow("委派 · $title", prompt, "任务将发送给当前模型，另计用量")) return refused
            if (!current().sameChat(snapshot)) return stale
            delegates++
            val child = AgentThread(title, listOf(AgentLine(true, prompt)))
            record(child)
            return try {
                val answer = delegate(child)
                record(child.finish(answer))
                ok(answer.withinTokens(1800))
            } catch (e: CancellationException) {
                record(child.failed("本轮已停止"))
                throw e
            } catch (_: Exception) {
                record(child.failed("请求失败，请检查模型后继续。"))
                error("子代理未完成，不得声称已完成。")
            }
        }
        val before = current()
        if (!before.sameChat(snapshot) || before.trash || before.chapter.id != expected.chapter.id) return stale
        val edit = try {
            if (name == "mcp_read_book")
                return JSONObject().put("result", before.readBookPart(args, visible)).toString()
            if (access == DraftAccess.Read) return error("当前工作区为只读。")
            if (!before.matchesDraft()) return stale
            when (name) {
                "mcp_write_book" -> before.prepareBookEdit(args, access)
                "mcp_write_catalog" -> before.prepareCatalogEdit(args)
                "mcp_write_profile" -> before.prepareProfileEdit(args, snapshot.chat.files, attachmentCover)
                "mcp_write_material" -> before.prepareMaterialEdit(args, visible)
                else -> return error("未授权的工具。")
            }
        } catch (e: IllegalArgumentException) {
            return error(e.message ?: "参数无效。")
        }
        if (edit.next == before) return error("内容没有变化。")
        // 追加空白章后目录长度会变化，不能拿动态生成的插入位置做重试标识。
        val key = if (name == "mcp_write_catalog" && args.optString("mode") == "新增")
            listOf(edit.action, args.stringArg("title").trim().spacedHeading(), args.optString("position"))
        else listOf(edit.action, args.optString("id"), args.optString("title"), args.optString("oldText"), edit.text)
        if (key in writes) return error("本轮已写入相同内容，请勿重复。")
        val title = "${edit.action} · 《${before.title.coverLimit(60)}》 · ${edit.target.coverLimit(60)}"
        val hint = when {
            name == "mcp_write_catalog" -> "仅修改目录"
            edit.action.startsWith("保存") || edit.action.startsWith("修改") -> "将替换原有内容"
            else -> "确认后立即写入作品"
        }
        val preview = if (before.cover != edit.next.cover || before.coverImage != edit.next.coverImage)
            CoverPreview(edit.next.cover, edit.next.coverImage, edit.next.title) else null
        if (access == DraftAccess.Ask) {
            if (current() != before) return stale // 图片解码期间作品可能已变更。
            if (!allow(title, edit.text, hint, preview)) return refused
        }
        if (current() != before) return stale
        val receipt = "已写入 · ${edit.action} · ${edit.target.coverLimit(36)}"
        currentCoroutineContext().ensureActive()
        write(edit.next, receipt)
        expected = edit.next
        visible += expected.chapter.id
        writes += key
        return ok(receipt + (edit.id?.let { " · id=$it" } ?: ""))
    }
}

/** 子助手只能看到自己的任务和对话而拿不到上级的工具和笔记或后文 */
internal fun AgentThread.followUpInput(model: Route): String {
    val history = JSONArray()
    lines.dropLast(1).takeLast(14).forEach { line ->
        history.put(
            JSONObject()
                .put("role", if (line.user) "user" else "assistant")
                .put("content", line.text.withinTokens(2000))
        )
    }
    return JSONObject()
        .put("model", model.model)
        .put(
            "system",
            "你是只读子代理，负责${name}。只根据本对话作答，看不到其他书稿或主对话。必要时用 mcp_todo_write 管理多步工作。不要调用文件或章节工具。最初任务（仅作背景）：${lines.first().text.withinTokens(1000)}",
        )
        .put("history", history)
        .put("prompt", lines.last().text)
        .put("notes", "")
        .put("chapters", JSONArray())
        .put("currentIndex", -1)
        .put("remote", JSONArray().put(taskDefinition))
        .toString()
}
