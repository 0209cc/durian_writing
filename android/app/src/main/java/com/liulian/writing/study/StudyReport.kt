package com.liulian.writing

/** 最终笔记在编辑器和纯文本文件里也要像在卡片里那样方便阅读 */
internal enum class StudyTopic(val title: String, val focus: String) {
    Overview("总览", "主线、冲突与阶段变化"),
    Advantage("金手指", "主角独有的能力、资源或信息差，触发条件、代价和限制，不强求系统或异能"),
    Appeal("核心看点", "读者期待与兑现"),
    Cast("核心人设", "欲望、阻力和关键选择"),
    Hook("开篇钩子", "起手异常、读者比主角多知道或少知道什么、留下的追读问题"),
    World("世界观", "时代、空间、势力与资源分配，影响人物选择的世界规则及后果"),
    Opening("黄金开篇", "分段说明开场行动、首次碰壁、局面反转、章末悬念的顺序和作用"),
    Language("金句赏析", "只评句式、意象和效果，不摘抄、不仿写、不推测热度"),
}

internal val studyCardTask = buildString {
    appendLine("只按下列顺序输出八节。每节第一行只写【栏目名】，第二行写具体判断，第三行写「证据：目录 1 · 事件概述」（1 换成实际目录序号，事件用自己的话概述），末行写「借鉴：技法与适用边界」。")
    appendLine(
        "判断可分两三个要点，每个要点独立换行，以短标题加中文冒号开头。世界观和金手指分别列出。证据不足的栏目只写「材料不足」。正文分析未见目录 1 的开头，不评开篇钩子和黄金开篇；番茄资料则遵从选题推演要求。不得补造情节、数据或作者，不引用原句，不复刻原作。"
    )
    append(StudyTopic.entries.joinToString("；") { "【${it.title}】${it.focus}" })
}

internal data class StudyCard(val topic: StudyTopic, val analysis: String, val evidence: String, val method: String) {
    fun copyText(title: String, scope: String) = buildString {
        appendLine("《$title》 · $scope · ${topic.title}")
        appendLine(analysis)
        append("证据：$evidence")
        if (method.isNotEmpty()) append("\n借鉴：$method")
    }
}

private val noteHeader = Regex("""^(?:正文|资料) [0-9]+/([0-9]+) · ([0-9]+) · """)
private val headingLine = Regex("""^(?:#{1,6}\s*)?(?:[0-9]+[.、]\s*)?【?([^【】]{2,5})】?[:：]?$""")
private val fieldLine = Regex("""^(证据|依据|借鉴|技法|分析|判断)\s*[:：]\s*(.*)$""")
private val citation = Regex("""^目录\s*([0-9]+)\s*[·:：、，,\-—]\s*(\S.*)$""")

// 只有最终汇总或无需汇总的单篇笔记才算报告
// 不能把局部笔记当成全书结论也不能凭空补齐缺少的部分
internal fun studyCards(notes: List<StudyPart>): List<StudyCard> {
    val text = notes.lastOrNull()?.body ?: return emptyList()
    val covered = notes.mapNotNull { noteHeader.find(it.label)?.groupValues?.get(2)?.toIntOrNull() }.toSet()
    val sections = mutableMapOf<StudyTopic, MutableList<String>>()
    var current: MutableList<String>? = null
    for (raw in text.lineSequence()) {
        val line = raw.trim().removePrefix("- ").trim()
        val plain = line.replace("**", "").trim()
        val name = headingLine.matchEntire(plain)?.groupValues?.get(1)?.trim()
        val topic = StudyTopic.entries.firstOrNull { it.title == name }
        if (topic != null) {
            current = mutableListOf<String>().also { sections[topic] = it }
        } else if (line.isNotEmpty()) current?.add(line)
    }
    return StudyTopic.entries.mapNotNull { topic ->
        if (1 !in covered && (topic == StudyTopic.Hook || topic == StudyTopic.Opening)) return@mapNotNull null
        val lines = sections[topic] ?: return@mapNotNull null
        val analysis = mutableListOf<String>()
        var evidence = ""
        var method = ""
        for (line in lines) {
            val field = fieldLine.matchEntire(line.removePrefix("- ").replace("**", ""))?.groupValues
            when (field?.get(1)) {
                "证据",
                "依据" -> evidence = field[2].trim()
                "借鉴",
                "技法" -> method = field[2].trim()
                "判断",
                "分析" -> analysis.add(field[2].trim())
                else -> analysis.add(line)
            }
        }
        val ref = citation.matchEntire(evidence)?.groupValues ?: return@mapNotNull null
        val body = analysis.joinToString("\n").trim()
        if (ref[1].toIntOrNull() !in covered || body.isEmpty() || body.startsWith("材料不足") || ref[2].startsWith("材料不足"))
            return@mapNotNull null
        StudyCard(topic, body, evidence, method)
    }
}

internal data class StudyReport(val title: String, val scope: String, val calls: Int, val notes: List<StudyPart>) {
    val complete
        get() = notes.size == calls

    val cards by lazy {
        if (!complete) emptyList()
        else
            studyCards(notes).filterNot {
                scope == "番茄公开资料" &&
                    (it.topic == StudyTopic.Language ||
                        (it.topic == StudyTopic.Hook || it.topic == StudyTopic.Opening) &&
                            !it.analysis.startsWith("选题推演："))
            }
    }

    fun toBook(source: Book): Book {
        val label = if (complete) "拆书笔记" else "拆书笔记（未完成 ${notes.size}/$calls）"
        return Book(
            title = "$title · $scope · $label",
            cover = source.cover,
            coverImage = source.coverImage,
            blurb = source.blurb,
            chapters = notes.map { Chapter(title = it.label, body = it.body) },
        )
    }
}

// 继续按旧版本可直接阅读的文字格式打开报告
// 不在笔记或章节备忘和提示词里藏数据也不依赖原书来还原报告
private val savedTitle =
    Regex("""^([\s\S]{1,160}?) · ((?:全书 · )?目录 [0-9]+–[0-9]+|番茄公开资料) · 拆书笔记(?:（未完成 ([0-9]+)/([0-9]+)）)?$""")

internal fun Book.savedStudy(): StudyReport? {
    if (title.length > 240) return null
    val fields = savedTitle.matchEntire(title)?.groupValues ?: return null
    val first = chapters.firstOrNull() ?: return null
    val leaves = noteHeader.find(first.title)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val calls =
        if (fields[4].isEmpty()) {
            if (leaves == 1 && chapters.size != 1 || leaves > 1 && chapters.last().title != "${fields[2]} · 综合研读")
                return null
            chapters.size
        } else {
            if (fields[3].toIntOrNull() != chapters.size) return null
            fields[4].toIntOrNull()?.takeIf { it > chapters.size } ?: return null
        }
    return StudyReport(fields[1], fields[2], calls, chapters.map { StudyPart(it.title, it.body) })
}
