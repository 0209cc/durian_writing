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
    get() =
        listOf(
            taskDefinition,
            descriptor(
                "mcp_subagent",
                "确有分工需要时，委派只读子代理，等待并返回独立回答。每轮至多3个，额外模型请求需作者确认。name 为分工名称，prompt 含任务和必要材料，最多6000字，不会自动读取原稿。",
                "name",
                "prompt",
            ),
            descriptor(
                "mcp_write_book",
                "仅作者要求实际写入时提交预览，由作者确认。mode 选 追加正文、新建章节、保存摘要、加入资料、保存设定、保存架构、保存蓝图；text 为要写入的纯文本，每轮一次。",
                "mode",
                "text",
            ),
        )

/** 每轮对话重新创建并在主线程按当前归属查找作品而不用旧副本 */
internal class AgentDesk(
    private val snapshot: Book,
    private val current: () -> Book,
    private val tasks: (List<AgentTask>) -> Unit,
    private val record: (AgentThread) -> Unit,
    private val write: (Book, String) -> Unit,
    private val access: DraftAccess = DraftAccess.Ask,
    private val delegate: suspend (AgentThread) -> String,
) {
    private var delegates = 0
    private var wrote = false
    private var denied = false

    suspend fun invoke(name: String, args: JSONObject, confirm: suspend (McpApproval) -> Boolean): String {
        fun error(text: String) = JSONObject().put("error", text).toString()
        fun ok(text: String) = JSONObject().put("result", text).toString()
        fun matches() = current().sameChat(snapshot) && current().chapter == snapshot.chapter
        suspend fun allow(title: String, text: String, hint: String): Boolean {
            denied = !confirm(McpApproval("榴莲写作 · 智能体", title, text, hint))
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
            if (!allow("委派 · $title", prompt, "仅发送以下任务给当前模型，会另计用量。子代理无法改动书稿。")) return refused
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
        if (access == DraftAccess.Read) return error("当前工作区为只读。")
        if (name != "mcp_write_book" || wrote) return error("本轮不可再写入。")
        if (!matches()) return stale
        val mode = args.getString("mode")
        val text = args.getString("text").trim()
        if (
            mode !in setOf("替换正文", "追加正文", "新建章节", "保存摘要", "加入资料", "保存设定", "保存架构", "保存蓝图") ||
                text.length !in 1..60000 ||
                '\u0000' in text
        )
            return error("写入目标或文字无效。")
        val before = current()
        val bodyEdit = mode == "追加正文" || mode == "替换正文"
        if (bodyEdit && before.chapter.finalized) return error("本章已定稿，不能修改正文。")
        if (mode == "替换正文" && access != DraftAccess.Full) return error("替换正文需要完整修改权限。")
        val target = if (mode == "新建章节") before.nextChapterTitle() else before.chapter.title
        val title = "$mode · 《${before.title.take(60)}》 · ${target.take(60)}"
        if (access != DraftAccess.Full && !allow(title, text, if (mode.startsWith("保存")) "将替换该项原有内容，请核对后确认。" else "将以下文字写入作品，确认后立即生效。"))
            return refused
        if (current() != before) return stale
        val receipt = "已写入 · $title · ${text.length} 字"
        currentCoroutineContext().ensureActive()
        val next = if (bodyEdit && access == DraftAccess.Full) {
            val body = if (mode == "替换正文") text else before.applyAnswer(text, mode).chapter.body
            if (body == before.chapter.body) return error("正文没有变化。")
            before.copy(chapters = before.chapters.mapIndexed { index, chapter ->
                if (index == before.current) chapter.replaceDraft(body, "智能体修改前") else chapter
            })
        } else before.applyAnswer(text, mode)
        write(next, receipt)
        wrote = true
        return ok(receipt + "。本轮查阅工具仍为写入前快照。")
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
