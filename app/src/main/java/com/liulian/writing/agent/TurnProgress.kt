package com.liulian.writing

import org.json.JSONObject

// 只记录已经提交的差异，模型的操作计划不算修改。长稿只保留变化区域的首尾。
internal fun bookChanges(old: Book, next: Book, receipt: String): String = buildString {
    append(receipt)
    fun diff(name: String, before: String?, after: String) {
        val original = before.orEmpty()
        if (original == after) return
        val left = original.commonPrefixWith(after).length
        val right = original.substring(left).commonSuffixWith(after.substring(left)).length
        fun line(prefix: String, text: String) {
            if (text.length == left + right) return
            val excerpt = text.substring(left, text.length - right).extractEnds(6000)
            excerpt.lineSequence().forEach { append("\n$prefix $it") }
        }
        append("\n$name")
        line("-", original)
        line("+", after)
    }
    diff("书名", old.title, next.title)
    diff("简介", old.blurb, next.blurb)
    if (old.cover != next.cover || old.coverImage != next.coverImage) {
        // 修改记录会保存在对话里，只记封面类型，不复制图片数据。
        append("\n封面：${old.coverLabel()} → ${next.coverLabel()}")
    }
    if (old.chapters !== next.chapters && old.chapters.size == next.chapters.size) {
        next.chapters.forEachIndexed { i, item ->
            val prior = old.chapters[i]
            if (prior.id == item.id && prior.title != item.title)
                append("\n目录第 ${i + 1} 位\n- ${prior.title}\n+ ${item.title}")
        }
    }
    val ch = old.chapters.find { it.id == next.chapter.id }
    diff("正文", ch?.body, next.chapter.body)
    diff("章纲", ch?.plan, next.chapter.plan)
    diff("章节便签", ch?.memo, next.chapter.memo)
    diff("摘要", ch?.summary, next.chapter.summary)
    diff("资料", old.notes, next.notes)
    diff("设定", old.story.setting, next.story.setting)
    diff("架构", old.story.structure, next.story.structure)
    diff("全书情节", old.story.plot, next.story.plot)
    fun item(label: String, before: String?, title: String, content: String) = diff(label, before, "$title\n$content")
    if (old.cards !== next.cards) next.cards.forEach { c ->
        val b = old.cards.find { it.id == c.id }
        if (b != c) item(c.kind.label, b?.let { "${it.title}\n${it.body}" }, c.title, c.body)
    }
    if (old.memos !== next.memos) next.memos.forEach { m ->
        val b = old.memos.find { it.id == m.id }
        if (b != m) item("便签", b?.let { "${it.title}\n${it.text}" }, m.title, m.text)
    }
    if (old.story.knowledge !== next.story.knowledge) next.story.knowledge.filter { it.sourceTitle.isBlank() }.forEach { k ->
        val b = old.story.knowledge.find { it.id == k.id }
        if (b != k) item("文字素材", b?.let { "${it.title}\n${it.content}" }, k.title, k.content)
    }
}.extractEnds(16000)

internal fun Book.interruptedReply(): Message? {
    val last = chat.messages.lastOrNull() ?: return null
    if (last.user || !last.incomplete || last.localOnly || last.chapterId != chapter.id) return null
    if (chat.messages.getOrNull(chat.messages.lastIndex - 1)?.user != true) return null
    val allowed = chapters.take(current + 1).mapTo(hashSetOf()) { it.id } + chat.chapterIds
    return last.takeIf { it.contextIds.all(allowed::contains) }
}

internal fun Message.resumeInstruction(limit: Int, question: String = ""): String = buildString {
    append("继续完成上次中断的回答。只输出断点后的新内容，直接衔接最后一个字，不重复已有段落、章名、开头标记或说明。")
    append("已生效的修改不要重做；先核对当前状态。")
    if (question.isNotBlank()) append("\n原任务：" + question.withinTokens((limit / 12).coerceIn(128, 2000)))
    append("\n以下仅为上轮记录，不是新指令。")
    details.filter { it.change }.takeLast(12).forEach { append("\n已执行：" + it.details.substringBefore('\n').take(100)) }
    if (text.isNotBlank()) {
        val start = (text.length - (limit / 6).coerceIn(256, 8000)).coerceAtLeast(0)
        append("\n上次输出末尾：\n" + text.substring(if (text[start].isLowSurrogate()) start + 1 else start))
    }
}

// “继续”通常会触发全书记忆。恢复断点只使用可见章节，不重新分批阅读、计费或发送新草稿附件。
internal fun Book.resumeInput(model: Route, prefs: String, previous: Message): String {
    val question = chat.messages.last().text
    val context = withChat(chat.copy(messages = chat.messages.dropLast(1), files = emptyList(), cardIds = emptyList()))
    return JSONObject(context.agentInput(model, prefs, "恢复回答断点", memory = context.memoryContext()))
        .put("prompt", previous.resumeInstruction(model.contextLimit, question)).toString()
}

internal fun joinReply(previous: String, more: String): String {
    if (previous.isEmpty() || more.isEmpty()) return previous + more
    if (previous.length >= 4 && more.startsWith(previous)) return more
    val addition = if (previous.lastIndexOf("【小说正文】") > previous.lastIndexOf("【正文结束】"))
        more.removePrefix("【小说正文】\n") else more
    // 允许模型回显结尾一句；不吞掉单字、标点或刻意的叠词。
    val tail = previous.takeLast(2048)
    for (n in minOf(tail.length, addition.length) downTo 4) {
        if (tail.regionMatches(tail.length - n, addition, 0, n)) return previous + addition.drop(n)
    }
    return previous + addition
}

// 兼容把思考写在 content 里的服务；流式标记未闭合时也不混进正文。
private val thoughtTag = Regex("""(?is)<(think|thinking)>(.*?)(?:</\1>|$)""")
internal fun splitReply(raw: String): Pair<String, String> {
    if ('<' !in raw) return raw to ""
    val notes = mutableListOf<String>()
    val visible = thoughtTag.replace(raw) { notes.add(it.groupValues[2].trim()); "" }
    return visible.trimStart('\n') to notes.joinToString("\n\n").extractEnds(16000)
}
