package com.liulian.writing

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val GET = "mcp_get_preferences"
private const val SET = "mcp_set_preferences"

// 只把可选项和数值暴露给模型，不序列化书库、SharedPreferences 或本地资源。
private data class Preferences(
    val theme: InkTheme,
    val fontSize: Int,
    val paper: PaperKind,
    val strength: Int,
    val font: WritingFace,
    val motion: PaperMotion,
    val reducedMotion: Boolean,
    val sound: Ambience,
    val volume: Int,
    val input: WritingInput,
)

// 同一张白名单生成工具参数、读取结果、严格校验和审批差异。先在不可变副本上整批试改。
private class Setting(
    val title: String,
    val schema: JSONObject,
    val read: (Preferences) -> Any,
    val update: (Preferences, Any) -> Preferences?,
) {
    fun display(p: Preferences) = when (val value = read(p)) {
        true -> "开启"
        false -> "关闭"
        else -> value.toString()
    }
}

private fun <T : Enum<T>> choice(
    title: String,
    options: List<T>,
    label: (T) -> String,
    read: (Preferences) -> T,
    set: Preferences.(T) -> Preferences,
): Setting {
    val labels = options.associateBy(label)
    val schema = JSONObject().put("type", "string").put("enum", JSONArray(labels.keys.toList()))
    return Setting(title, schema, { label(read(it)) }) { p, value ->
        if (value is String) labels[value]?.let { p.set(it) } else null
    }
}

private fun number(
    title: String,
    steps: IntProgression,
    read: (Preferences) -> Int,
    set: Preferences.(Int) -> Preferences,
): Setting {
    val schema = JSONObject().put("type", "integer").put("minimum", steps.first).put("maximum", steps.last)
    if (steps.step > 1) schema.put("multipleOf", steps.step)
    return Setting(title, schema, read) { p, value -> if (value is Int && value in steps) p.set(value) else null }
}

private fun flag(title: String, read: (Preferences) -> Boolean, set: Preferences.(Boolean) -> Preferences) =
    Setting(title, JSONObject().put("type", "boolean"), read) { p, value -> if (value is Boolean) p.set(value) else null }

private val settings = linkedMapOf(
    "theme" to choice("应用主题", InkTheme.entries, InkTheme::label, Preferences::theme) { copy(theme = it) },
    "paper" to choice("页面背景", PaperKind.entries, PaperKind::label, Preferences::paper) { copy(paper = it) },
    "strength" to number("自定义图片浓度 (%)", 0..100, Preferences::strength) { copy(strength = it) },
    "motion" to choice("动态背景", PaperMotion.entries, PaperMotion::label, Preferences::motion) { copy(motion = it) },
    "reducedMotion" to flag("减弱动态（只留静态图案）", Preferences::reducedMotion) { copy(reducedMotion = it) },
    "font" to choice("全局字体", WritingFace.entries, WritingFace::label, Preferences::font) { copy(font = it) },
    "fontSize" to number("正文字号 (sp)", 14..26, Preferences::fontSize) { copy(fontSize = it) },
    "sound" to choice("环境音", Ambience.entries, Ambience::label, Preferences::sound) { copy(sound = it) },
    "volume" to number("环境音量 (%)", 0..100, Preferences::volume) { copy(volume = it) },
    "linePercent" to number("行距 (%)", LINE_STEPS, { it.input.linePercent }) { copy(input = input.copy(linePercent = it)) },
    "paragraphPercent" to number("段间距 (%)", PARAGRAPH_STEPS, { it.input.paragraphPercent }) {
        copy(input = input.copy(paragraphPercent = it))
    },
    "widthPercent" to number("编辑区域宽度 (%)", WIDTH_STEPS, { it.input.widthPercent }) {
        copy(input = input.copy(widthPercent = it))
    },
    "topDp" to number("顶部边距 (dp)", TOP_STEPS, { it.input.topDp }) { copy(input = input.copy(topDp = it)) },
    "belowPercent" to number("光标下方留白 (%)", BELOW_STEPS, { it.input.belowPercent }) {
        copy(input = input.copy(belowPercent = it))
    },
    "indent" to flag("段首缩进两字符", { it.input.indent }) { copy(input = input.copy(indent = it)) },
    "doubleBreak" to flag("段间空一行", { it.input.doubleBreak }) { copy(input = input.copy(doubleBreak = it)) },
    "spaceRule" to choice("正文输入空格规则", SpaceRule.entries, SpaceRule::label, { it.input.spaceRule }) {
        copy(input = input.copy(spaceRule = it))
    },
    "eraseRule" to choice("删除缩进规则", EraseRule.entries, EraseRule::label, { it.input.eraseRule }) {
        copy(input = input.copy(eraseRule = it))
    },
    "dialogue" to flag("对话标准句式", { it.input.dialogue }) { copy(input = input.copy(dialogue = it)) },
    "comma" to flag("逗号换句号", { it.input.comma }) { copy(input = input.copy(comma = it)) },
    "period" to flag("换行补句号", { it.input.period }) { copy(input = input.copy(period = it)) },
    "exitPair" to flag("换行跳出符号", { it.input.exitPair }) { copy(input = input.copy(exitPair = it)) },
    "complete" to flag("标点符号补全", { it.input.complete }) { copy(input = input.copy(complete = it)) },
)

private fun definition(name: String, description: String): JSONObject {
    val props = JSONObject()
    val params = JSONObject().put("type", "object").put("properties", props)
        .put("additionalProperties", false).put("required", JSONArray())
    if (name == SET) {
        params.put("minProperties", 1)
        for ((key, field) in settings) props.put(key, field.schema.put("description", field.title))
    }
    return JSONObject().put("name", name).put("description", description).put("parameters", params)
}

internal val preferenceDefinitions: List<JSONObject> =
    listOf(
        definition(GET, "读取当前主题、纸张、动态、字体、排版、智能输入与环境音设置，不读取文件内容。"),
        definition(SET, "仅按本轮作者明确要求修改应用设置，只传要改的字段。自定义图片、导入字体仅能切换到已导入项；不改正文或系统音量。"),
    )

/** 每轮创建一次，由 DeviceTools 在主线程调用。审批期间不保留可变的工具参数或待写入书库。 */
internal class PreferenceTools(
    private val current: () -> Library,
    private val commit: (Library, String) -> Unit,
    private val access: DraftAccess,
    private val paper: PaperStore,
    private val atmosphere: AtmosphereStore,
    private val input: WritingInputStore,
) {
    private var denied = false
    private var observed: Preferences? = null

    private fun snapshot(library: Library) = Preferences(
        InkTheme.fromId(library.theme), library.font, paper.kind, paper.strength, atmosphere.face, atmosphere.motion,
        atmosphere.reduced, atmosphere.sound, atmosphere.volume, input.read(),
    )

    private fun unavailable(keys: Set<String>, next: Preferences): String? = when {
        ("paper" in keys || "strength" in keys) && paper.loading -> "背景正在加载，请稍后重试。"
        "strength" in keys && next.paper != PaperKind.Custom -> "图片浓度仅适用于自定义图片。"
        ("paper" in keys || "strength" in keys) && next.paper == PaperKind.Custom && paper.picture == null ->
            "请先在页面背景中导入图片。"
        "font" in keys && atmosphere.loading -> "字体正在加载，请稍后重试。"
        "font" in keys && next.font == WritingFace.Local && !atmosphere.hasFont -> "请先在字体设置中导入字体。"
        else -> null
    }

    suspend fun invoke(name: String, args: JSONObject, confirm: suspend (McpApproval) -> Boolean): String {
        fun error(message: String) = JSONObject().put("error", message).toString()
        fun ok(message: String) = JSONObject().put("result", message).toString()
        currentCoroutineContext().ensureActive()
        if (name == GET) {
            if (args.length() != 0) return error("读取设置不接受参数。")
            val state = snapshot(current())
            observed = state
            val values = JSONObject()
            for ((key, field) in settings) values.put(key, field.read(state))
            return ok(values.toString())
        }
        if (name != SET) return error("未启用此工具。")
        if (access == DraftAccess.Read) return error("当前工作区为只读，不可修改设置。")
        val refused = error("作者已拒绝修改设置，本轮不得重试。")
        if (denied) return refused
        if (args.length() !in 1..settings.size) return error("请指定需要修改的设置。")
        val patch = args.keys().asSequence().associateWith { args.get(it) }
        if (!settings.keys.containsAll(patch.keys)) return error("包含不支持的设置，未作任何修改。")
        val before = snapshot(current())
        var next = before
        for ((key, value) in patch) {
            val field = settings.getValue(key)
            next = field.update(next, value) ?: return error("${field.title}参数无效，未作任何修改。")
        }
        unavailable(patch.keys, next)?.let { return error(it) }
        val fields = settings.filterKeys { it in patch }.values
        val stale = error("设置已变化，未作任何修改。请重新读取并向作者核实。")
        val previous = observed
        if (previous != null && fields.any { it.read(previous) != it.read(before) }) return stale
        val changes = fields.filter { it.read(before) != it.read(next) }
        if (changes.isEmpty()) return ok(fields.joinToString("；", "无需修改：") { "${it.title}已为${it.display(before)}" })
        val details = changes.joinToString("\n") { "${it.title}：${it.display(before)} → ${it.display(next)}" }
        if (access == DraftAccess.Ask) {
            denied = !confirm(McpApproval("榴莲写作 · 本机工具", "修改应用设置", details, "影响所有作品，环境音可能立即播放"))
            currentCoroutineContext().ensureActive()
            if (denied) return refused
        }
        val library = current()
        val latest = snapshot(library)
        if (fields.any { it.read(latest) != it.read(before) }) return stale
        // 合并其他字段的并发改动，尤其不能用挂起前整份 WritingInput 或 Library 覆盖新稿。
        var merged = latest
        for ((key, value) in patch) merged = settings.getValue(key).update(merged, value) ?: return stale
        unavailable(patch.keys, merged)?.let { return error(it) }
        val receipt = "已修改应用设置：\n$details"
        val updated = if (merged.theme == latest.theme && merged.fontSize == latest.fontSize) library else
            library.copy(theme = if (merged.theme == latest.theme) library.theme else merged.theme.id, font = merged.fontSize)
        // 先由宿主验证当前对话和任务仍有效，之后在同一主线程无挂起地应用差异。
        commit(updated, receipt)
        if (merged.paper != latest.paper) paper.select(merged.paper)
        if (merged.strength != latest.strength) paper.adjust(merged.strength)
        if (merged.font != latest.font) atmosphere.selectFace(merged.font)
        if (merged.motion != latest.motion) atmosphere.selectMotion(merged.motion)
        if (merged.reducedMotion != latest.reducedMotion) atmosphere.reduceMotion(merged.reducedMotion)
        if (merged.volume != latest.volume) atmosphere.adjustVolume(merged.volume)
        if (merged.sound != latest.sound) atmosphere.selectSound(merged.sound)
        if (merged.input != latest.input) input.write(merged.input)
        observed = merged
        return ok(receipt)
    }
}
