package com.liulian.writing

/** 这些是应用提供的编辑建议而非平台公布的要求 */
internal enum class PublishingPlatform(
    val title: String,
    val icon: Int,
    val suggestion: String,
    private vararg val aliases: String,
) {
    Fanqie(
        "番茄免费小说",
        R.drawable.platform_fanqie,
        "开场就让主角撞上难题。用短段落和口语对白推进冲突，每章兑现一个小期待，再留下一个迫切的选择。",
        "番茄",
        "番茄小说",
        "番茄小说网",
    ),
    Qidian(
        "起点中文网",
        R.drawable.platform_qidian,
        "用清晰的阶段目标串起长线成长。让主角在行动中试出世界规则，写清每次突破的代价，分卷回收早期伏笔。",
        "起点",
        "起点读书",
    ),
    Jinjiang(
        "晋江文学城",
        R.drawable.platform_jinjiang,
        "贴近人物视角，给每个人不同的说话习惯。用停顿、动作和言外之意写出关系变化，让情感转折落在一次具体的选择上。",
        "晋江",
        "晋江小说阅读",
    ),
    Qimao(
        "七猫免费小说",
        R.drawable.platform_qimao,
        "从一场切身的利益冲突切入，少铺陈背景。对话交锋要有来有往，让每次反击都改变局面，并引出新的阻力。",
        "七猫",
        "七猫小说",
        "七猫中文网",
    ),
    Zongheng(
        "纵横中文网",
        R.drawable.platform_zongheng,
        "从个人抉择铺开各方博弈。用有层次的场面调度写出强弱变化，关键交锋收紧句子，转场交代胜负对全局的影响。",
        "纵横",
        "纵横小说",
    ),
    QQ(
        "QQ阅读",
        R.drawable.platform_qq,
        "用鲜明的人物声音带入故事。让轻快的日常互动与紧张事件交替出现，在连载转场时用一处熟悉的细节接回前情。",
        "QQ 阅读",
    );

    companion object {
        fun match(value: String): PublishingPlatform? {
            val name = value.trim()
            return entries.firstOrNull {
                it.title.equals(name, true) || it.aliases.any { alias -> alias.equals(name, true) }
            }
        }
    }
}

/** 切换投稿平台时不能覆盖作者的用词或已采纳的模型草稿 */
internal fun BookFlowDraft.selectPlatform(name: String): BookFlowDraft {
    val platform = PublishingPlatform.match(name)
    val follow = automaticStyle || style.isBlank()
    return copy(
        platform = platform?.title ?: name.trim(),
        automaticStyle = follow,
        style = if (follow) platform?.suggestion.orEmpty() else style,
    )
}
