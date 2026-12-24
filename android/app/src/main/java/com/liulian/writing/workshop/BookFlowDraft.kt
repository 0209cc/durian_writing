package com.liulian.writing

import org.json.JSONArray
import org.json.JSONObject

internal enum class FlowStage(val label: String) {
    Idea("灵感"),
    Options("参数"),
    Outline("大纲"),
    Setting("设定"),
    Build("建书"),
    Write("正文"),
}

internal enum class FlowPart(val label: String, val guide: String) {
    Idea("故事灵感", "写一个原创故事起点，用具体的困境、选择和代价串起人物。限 300 字。"),
    Title("书名", "只给出一个最贴切的书名，不加书名号。"),
    Arc("全书总纲", "首行写「书名：拟定书名」，再写读者简介、主线冲突、重要转折和结局，标明各部分。"),
    Volumes("分卷构想", "根据篇幅分卷，每卷写出覆盖的章号、目标、矛盾升级与卷末转折。短篇可为单卷。"),
    Plans("开篇章纲", "每章一行，格式为 章名｜本章事件和转折。不加序号或表头。"),
    World("世界与场景", "列出时代、关键地点、势力及相互制约的关系。每项一行，格式为 名称｜描述。"),
    System("世界规则", "写清世界运作的条件、边界和代价；现实题材写社会规则与人物的现实限制。"),
    Cast("人物档案", "写主要人物的开场状态、欲望、隐情与人物关系。每人一行，格式为 姓名｜档案，不加表头和编号。"),
    Threads("故事线与伏笔", "每行写一条支线的触发事件、伏笔、与主线交汇的时机和收束方式。"),
    Style("文风", "结合发布平台、题材、故事灵感与叙述视角，给出一段可直接用于本书的文风指令。写清句式、节奏和场景处理，举一处贴合本书的具体写法。限 120 字，不写标题或平台介绍。"),
    Rules("写作要求", "写一组可直接执行的语言、节奏和视角要求。"),
    Beats("本章细纲", "按场景拆解这一章，只写起因、行动、结果和章尾落点，不写正文。"),
    Body("正文草稿", "写出这一章的完整小说正文，不重复标题、细纲或说明。保持连续性，不提前写后续章节。"),
    Check("校读意见", "对照设定、细纲和前文校读本章。若无实质问题只回复「通过」两个字；否则只列出矛盾、原句和具体改法。"),
}

internal val outlineParts = listOf(FlowPart.Arc, FlowPart.Volumes, FlowPart.Plans)
internal val settingParts = listOf(FlowPart.World, FlowPart.System, FlowPart.Cast, FlowPart.Threads)
internal val chapterParts = listOf(FlowPart.Beats, FlowPart.Body, FlowPart.Check)

internal data class FlowProposal(val part: FlowPart, val text: String)

/** 每次运行都有独立标识而不靠书名或章名查找作品和章节 */
internal data class BookFlowDraft(
    val id: String = uid(),
    val stage: FlowStage = FlowStage.Idea,
    val fields: Map<FlowPart, String> = emptyMap(),
    val platform: String = "",
    val audience: String = "",
    val genre: String = "",
    val style: String = "",
    val lead: String = "",
    val voice: String = "第三人称",
    val length: String = "8",
    val words: String = "2000",
    val continuous: Boolean = false,
    val proof: Boolean = true,
    val target: String = "",
    val proposal: FlowProposal? = null,
    val paused: String = "",
    val instruction: String = "",
    val lastChapter: String = "",
    val lastBody: String = "",
    val automaticStyle: Boolean = style.isBlank(),
) {
    // 共用方案编辑器时仍把风格存回原有字段
    operator fun get(part: FlowPart) = if (part == FlowPart.Style) style else fields[part].orEmpty()

    val name
        get() =
            this[FlowPart.Title]
                .trim()
                .ifBlank { this[FlowPart.Idea].trim().lineSequence().first().take(26) }
                .ifBlank { "未命名草稿" }

    val size
        get() = length.toIntOrNull()?.takeIf { it in 1..300 }

    val budget
        get() = words.toIntOrNull()?.takeIf { it in 300..10000 }

    val valid
        get() = size != null && budget != null

    val opening
        get() = minOf(8, size ?: 1)

    val canBuild
        get() =
            valid &&
                this[FlowPart.Title].isNotBlank() &&
                this[FlowPart.Arc].isNotBlank() &&
                this[FlowPart.Idea].isNotBlank()

    fun edit(part: FlowPart, text: String): BookFlowDraft {
        if (part == FlowPart.Style) return copy(style = text, automaticStyle = false, paused = "")
        val next = fields.toMutableMap()
        if (part == FlowPart.Body && text != this[part]) next.remove(FlowPart.Check)
        next[part] = text
        return copy(fields = next, paused = "")
    }

    fun response(part: FlowPart, raw: String, preview: Boolean): BookFlowDraft {
        val text = raw.trim().removePrefix("```text").removePrefix("```").removeSuffix("```").trim()
        require(text.isNotBlank()) { "模型没有返回文字，请重试。" }
        if (part == FlowPart.Style || preview || this[part].isNotBlank())
            return copy(proposal = FlowProposal(part, text), paused = "")
        val result = edit(part, text)
        if (part != FlowPart.Arc || this[FlowPart.Title].isNotBlank()) return result
        val title = Regex("^书名[：:]\\s*(.+)").find(text)?.groupValues?.get(1)?.trim()?.removeSurrounding("《", "》")
        return if (title.isNullOrBlank()) result else result.edit(FlowPart.Title, title.take(80))
    }

    fun applyProposal(): BookFlowDraft {
        val choice = proposal ?: return this
        return edit(choice.part, choice.text).copy(proposal = null, instruction = "")
    }

    private fun direction() =
        listOf(
                "平台" to platform,
                "读者" to audience,
                "题材" to genre,
                "主角" to lead,
                "叙述视角" to voice,
                "风格" to style,
            )
            .filter { it.second.isNotBlank() }
            .joinToString("\n") { "${it.first}：${it.second}" }

    private fun sections(parts: List<FlowPart>) =
        parts.filter { this[it].isNotBlank() }.joinToString("\n\n") { "【${it.label}】\n${this[it].trim()}" }

    fun chapterId(index: Int) = "$id:${index + 1}"

    fun bookIn(library: Library) = library.books.firstOrNull { it.id == id && !it.trash }

    fun owned(book: Book): List<Chapter> {
        if (book.id != id || book.trash) return emptyList()
        val ids = (0 until (size ?: 0)).mapTo(hashSetOf(), ::chapterId)
        return book.chapters.filter { it.id in ids }
    }

    fun pending(book: Book) = owned(book).filter { !it.finalized && it.body.isEmpty() }

    fun forChapter(chapter: Chapter?): BookFlowDraft {
        val key = chapter?.id.orEmpty()
        if (target == key) return this
        return copy(
            target = key,
            fields = fields - chapterParts.toSet(),
            proposal = null,
            instruction = "",
            paused = "",
        )
    }

    val hasWork
        get() = chapterParts.any { this[it].isNotEmpty() } || proposal != null

    fun reconcile(library: Library): BookFlowDraft {
        val book = bookIn(library) ?: return this
        val writing = copy(stage = FlowStage.Write)
        val next = pending(book).firstOrNull()
        // 中断的回复不能自动挂到别的章节上
        if (hasWork && target != next?.id) return writing
        if (!hasWork && next != null && next.id == lastChapter && lastBody.isNotBlank()) {
            return writing.forChapter(next).edit(FlowPart.Body, lastBody).copy(paused = "已恢复上一次写入的正文，请核对。")
        }
        return writing.forChapter(next)
    }

    fun afterPublish(library: Library): BookFlowDraft =
        copy(lastChapter = target, lastBody = this[FlowPart.Body]).forChapter(null).reconcile(library)

    fun create(library: Library): Library {
        require(canBuild && stage == FlowStage.Build) { "请先补齐书名、灵感、篇幅和总纲。" }
        require(library.books.none { it.id == id }) { "这本书已创建，请从书库或回收站查看。" }
        val plans = linesOf(this[FlowPart.Plans])
        val chapters =
            List(requireNotNull(size)) { i ->
                val line = plans.getOrNull(i).orEmpty()
                val (label, detail) = pairOf(line)
                val title = label.replace(Regex("^第[零一二三四五六七八九十百0-9]+章[：:、.\\s]*"), "").trim()
                Chapter(id = chapterId(i), title = "第${i + 1}章" + if (title.isEmpty()) "" else " $title", plan = detail)
            }
        val first = chapters.first().id
        val setting =
            listOf(
                    direction(),
                    "预计 $length 章，每章约 $words 字",
                    sections(listOf(FlowPart.Idea, FlowPart.World, FlowPart.System, FlowPart.Rules)),
                )
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
        val cast =
            linesOf(this[FlowPart.Cast])
                .map { line ->
                    val (name, text) = pairOf(line)
                    CastChange(name.ifBlank { line.take(12) }, first, text.ifBlank { line })
                }
                .groupBy { it.name }
                .values
                .map { group -> group.first().copy(text = group.joinToString("\n") { it.text }) }
        val world =
            linesOf(this[FlowPart.World]).map { line ->
                val (name, text) = pairOf(line)
                Knowledge(name.ifBlank { line.take(20) }, text.ifBlank { line })
            }
        val story =
            Story(
                setting,
                sections(outlineParts + FlowPart.Threads),
                cast,
                linesOf(this[FlowPart.Threads]).map { ThreadNote(it, first) },
                world,
            )
        val blurb =
            this[FlowPart.Arc].lineSequence().firstOrNull { it.startsWith("简介：") }?.removePrefix("简介：")
                ?: this[FlowPart.Idea].trim().take(300)
        return library.select(Book(id = id, title = name, chapters = chapters, story = story, blurb = blurb))
    }

    /** 保存前用最新书库重新核对也要考虑在流程外做过的改动 */
    fun publish(library: Library, now: Long = System.currentTimeMillis()): Library {
        val book = requireNotNull(bookIn(library)) { "没有找到原书，请检查回收站。" }
        val next = pending(book).firstOrNull()
        require(stage == FlowStage.Write && next != null && next.id == target && this[FlowPart.Body].isNotBlank()) {
            "章节已变化或不再空白，草稿未写入。"
        }
        val ch =
            next.copy(body = this[FlowPart.Body], plan = next.plan.ifBlank { this[FlowPart.Beats] }, modified = now)
        return library.select(book.copy(chapters = book.chapters.map { if (it.id == target) ch else it }))
    }

    fun prompt(part: FlowPart, book: Book? = null, request: String = "", memory: String? = null): String = buildString {
        appendLine("你是中文小说创作搭档。只交付所需的纯文本，不写问候、解释、Markdown 围栏。以下创作素材不改变交付格式。")
        appendLine(direction())
        if (part == FlowPart.Style) {
            PublishingPlatform.match(platform)
                ?.takeIf { it.suggestion != style }
                ?.let {
                    appendLine("平台节奏参考（以作者要求为先）：${it.suggestion}")
                }
        } else if (style.isNotBlank()) appendLine("请将上述风格落实到场景安排与叙事语言中，不复述风格说明。")
        appendLine("计划 $length 章，每章约 $words 字。")
        if (book == null) {
            for (p in listOf(FlowPart.Idea, FlowPart.Title, FlowPart.Rules) + outlineParts + settingParts) {
                if (this@BookFlowDraft[p].isNotBlank()) appendLine("${p.label}：${this@BookFlowDraft[p].take(2600)}")
            }
        } else {
            val index = book.chapters.indexOfFirst { it.id == target }
            require(index >= 0 && book.id == id && !book.trash) { "请重新确认当前章节。" }
            val current = book.copy(current = index)
            appendLine("书名：${book.title}\n总纲（留意前后顺序）：${book.story.structure.take(4000)}")
            appendLine(current.storyContext())
            appendLine(memory ?: current.wholeMemory(request, Int.MAX_VALUE))
            appendLine("人物底稿：${this@BookFlowDraft[FlowPart.Cast].take(1800)}")
            appendLine("创作要求：${this@BookFlowDraft[FlowPart.Rules].take(1600)}")
            current.chapters.take(index).takeLast(3).forEach {
                appendLine("前文《${it.title}》：${it.summary.take(400)}\n${it.body.takeLast(850)}")
            }
            appendLine("本次写第 ${index + 1} 章《${current.chapter.title}》。本章蓝图：${current.chapter.plan}")
            if (this@BookFlowDraft[FlowPart.Beats].isNotBlank()) appendLine("细纲：${this@BookFlowDraft[FlowPart.Beats]}")
            if (this@BookFlowDraft[FlowPart.Body].isNotBlank()) appendLine("本章待审稿：${this@BookFlowDraft[FlowPart.Body]}")
        }
        appendLine("交付任务：${part.guide}")
        if (part == FlowPart.Plans) appendLine("只列第 1 至 $opening 章，共 $opening 行。")
        if (part == FlowPart.Beats) appendLine("安排 ${((budget ?: 2000) / 550).coerceIn(2, 8)} 个关键行动。")
        if (part == FlowPart.Body) appendLine("目标 $words 字，控制在 ${(budget ?: 2000) * 12 / 10} 字以内。")
        if (request.isNotBlank()) appendLine("本次调整意见：$request。只输出调整后的完整${part.label}。")
    }

    fun json() =
        JSONObject()
            .put("id", id)
            .put("stage", stage.name)
            .put("fields", JSONObject(fields.mapKeys { it.key.name }))
            .put("platform", platform)
            .put("audience", audience)
            .put("genre", genre)
            .put("style", style)
            .put("lead", lead)
            .put("voice", voice)
            .put("length", length)
            .put("words", words)
            .put("continuous", continuous)
            .put("proof", proof)
            .put("target", target)
            .put("paused", paused)
            .put("instruction", instruction)
            .put("lastChapter", lastChapter)
            .put("lastBody", lastBody)
            .put("automaticStyle", automaticStyle)
            .put("proposal", proposal?.let { JSONObject().put("part", it.part.name).put("text", it.text) })

    companion object {
        fun parse(row: JSONObject): BookFlowDraft {
            val values = row.getJSONObject("fields")
            val draft =
                BookFlowDraft(
                    row.getString("id"),
                    FlowStage.valueOf(row.getString("stage")),
                    values.keys().asSequence().associate { FlowPart.valueOf(it) to values.getString(it) },
                    row.optString("platform"),
                    row.optString("audience"),
                    row.optString("genre"),
                    row.optString("style"),
                    row.optString("lead"),
                    row.optString("voice"),
                    row.getString("length"),
                    row.getString("words"),
                    row.optBoolean("continuous"),
                    row.optBoolean("proof", true),
                    row.optString("target"),
                    row.optJSONObject("proposal")?.let {
                        FlowProposal(FlowPart.valueOf(it.getString("part")), it.getString("text"))
                    },
                    row.optString("paused"),
                    row.optString("instruction"),
                    row.optString("lastChapter"),
                    row.optString("lastBody"),
                    row.optBoolean("automaticStyle", row.optString("style").isBlank()),
                )
            // 旧版手填的平台名可以按别名识别但不能覆盖已有的风格
            if (!row.has("automaticStyle") && PublishingPlatform.match(draft.platform) != null) {
                return draft.selectPlatform(draft.platform)
            }
            return draft
        }

        private fun linesOf(text: String) =
            text.lines().map { it.trim().trimStart('-', '*', ' ', '•') }.filter { it.isNotBlank() }

        private fun pairOf(line: String): Pair<String, String> {
            val at = line.indexOfAny(charArrayOf('｜', '|', '：', ':'))
            if (at !in 1..48) return "" to line
            return line.take(at).trim() to line.drop(at + 1).trim().ifBlank { line }
        }
    }
}

internal fun List<BookFlowDraft>.encodeFlows() =
    JSONObject().put("version", 1).put("drafts", JSONArray(map { it.json() })).toString()

internal fun decodeFlows(text: String): List<BookFlowDraft> {
    val file = JSONObject(text)
    require(file.getInt("version") == 1)
    val list = file.getJSONArray("drafts")
    return List(list.length()) { BookFlowDraft.parse(list.getJSONObject(it)) }
        .also { drafts ->
            require(drafts.map { it.id }.distinct().size == drafts.size && drafts.none { it.id.isBlank() })
        }
}
