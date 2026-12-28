package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

internal val LINE_STEPS = 120..260 step 5
internal val PARAGRAPH_STEPS = 100..250 step 5
internal val WIDTH_STEPS = 60..100
internal val TOP_STEPS = 0..64
internal val BELOW_STEPS = 0..70 step 5

internal enum class SpaceRule(val label: String) {
    Free("正文随意按空格"),
    FullWidth("空格转全角"),
    Indent("空格转两格缩进"),
}

internal enum class EraseRule(val label: String) {
    Start("删除至段落开头"),
    Single("逐字删除"),
    Join("合并到上一段"),
}

internal data class WritingInput(
    val doubleBreak: Boolean = true,
    val dialogue: Boolean = true,
    val comma: Boolean = true,
    val period: Boolean = true,
    val exitPair: Boolean = true,
    val complete: Boolean = true,
    val indent: Boolean = true,
    val spaceRule: SpaceRule = SpaceRule.Free,
    val eraseRule: EraseRule = EraseRule.Start,
    val linePercent: Int = 150,
    val paragraphPercent: Int = 100,
    val widthPercent: Int = 88,
    val topDp: Int = 0,
    val belowPercent: Int = 25,
) {
    val paragraphBreak
        get() = if (doubleBreak) "\n\n" else "\n"

    val prefix
        get() = if (indent) "　　" else ""
}

internal class WritingInputStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("editor-input", Context.MODE_PRIVATE)
    var value by mutableStateOf(read())
        private set

    fun read(): WritingInput {
        val saved = prefs.all
        val defaults = WritingInput()
        fun flag(key: String) = saved[key] as? Boolean ?: true
        fun number(key: String, default: Int, range: IntProgression) =
            (saved[key] as? Int)?.takeIf { it in range } ?: default
        return WritingInput(
            doubleBreak = flag("double-break"),
            dialogue = flag("dialogue"),
            comma = flag("comma"),
            period = flag("period"),
            exitPair = flag("exit-pair"),
            complete = flag("complete-pair"),
            indent = flag("indent"),
            spaceRule = SpaceRule.entries.find { it.name == saved["space-rule"] } ?: defaults.spaceRule,
            eraseRule = EraseRule.entries.find { it.name == saved["erase-rule"] } ?: defaults.eraseRule,
            linePercent = number("line-percent", defaults.linePercent, LINE_STEPS),
            paragraphPercent = number("paragraph-percent", defaults.paragraphPercent, PARAGRAPH_STEPS),
            widthPercent = number("width-percent", defaults.widthPercent, WIDTH_STEPS),
            topDp = number("top-dp", defaults.topDp, TOP_STEPS),
            belowPercent = number("below-percent", defaults.belowPercent, BELOW_STEPS),
        )
    }

    fun write(input: WritingInput) {
        prefs.edit {
            putBoolean("double-break", input.doubleBreak)
            putBoolean("dialogue", input.dialogue)
            putBoolean("comma", input.comma)
            putBoolean("period", input.period)
            putBoolean("exit-pair", input.exitPair)
            putBoolean("complete-pair", input.complete)
            putBoolean("indent", input.indent)
            putString("space-rule", input.spaceRule.name)
            putString("erase-rule", input.eraseRule.name)
            putInt("line-percent", input.linePercent)
            putInt("paragraph-percent", input.paragraphPercent)
            putInt("width-percent", input.widthPercent)
            putInt("top-dp", input.topDp)
            putInt("below-percent", input.belowPercent)
        }
        value = input
    }
}

@Composable
internal fun WritingInputPanel(input: WritingInput, change: (WritingInput) -> Unit, close: () -> Unit) {
    PaperSheet("智能输入", close) {
        val c = MaterialTheme.colorScheme
        @Composable
        fun option(title: String, example: String, checked: Boolean, set: (Boolean) -> WritingInput) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .toggleable(checked, role = Role.Switch) { change(set(it)) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(example, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
                Switch(checked, onCheckedChange = null)
            }
        }
        Text("分段", color = c.primary, style = MaterialTheme.typography.labelLarge)
        option("回车换两行", "段落之间留一行空白", input.doubleBreak) { input.copy(doubleBreak = it) }
        option("逗号换句号", "在逗号后回车，把逗号改成句号", input.comma) { input.copy(comma = it) }
        option("换行补句号", "在文字后回车，为上一句补上句号", input.period) { input.copy(period = it) }
        HorizontalDivider()
        Text("对话与标点", color = c.primary, style = MaterialTheme.typography.labelLarge)
        option("对话标准句式", "在文字后输入冒号，自动进入双引号，回车结束对话", input.dialogue) { input.copy(dialogue = it) }
        option("换行跳出符号", "在右引号、右括号等符号前回车，换到符号外", input.exitPair) { input.copy(exitPair = it) }
        option("标点符号补全", "输入左引号、左括号等，自动补齐另一半", input.complete) { input.copy(complete = it) }
    }
}

private const val OPEN = "“‘（【《「『〈〔〖([{"
private const val CLOSE = "”’）】》」』〉〕〗)]}"

// 工具栏输入的成对符号和输入法共用补全设置
internal fun TextFieldValue.writingKey(token: String, input: WritingInput): TextFieldValue {
    val a = selection.min
    val b = selection.max
    fun replace(inserted: String, cursor: Int = inserted.length, start: Int = a, end: Int = b) =
        TextFieldValue(text.replaceRange(start, end, inserted), TextRange(start + cursor))
    val previous = text.getOrNull(a - 1)
    if (token == " " || token == "　")
        return replace(
            when (input.spaceRule) {
                SpaceRule.Free -> token
                SpaceRule.FullWidth -> "　"
                SpaceRule.Indent -> "　　"
            }
        )
    if (token == "\n") {
        var end = b
        // 即使关闭通用退出快捷键也要保留对话里的回车规则
        while (end < text.length && text[end] in CLOSE) {
            val opener = OPEN[CLOSE.indexOf(text[end])]
            val from = text.lastIndexOf(opener, a - 1)
            if (from < 0 || text.lastIndexOf(text[end], a - 1) > from) break
            val dialogue = opener == '“' && from > 0 && text[from - 1] in "：:" && input.dialogue
            if (!input.exitPair && !dialogue) break
            end++
        }
        val comma = input.comma && (previous == '，' || previous == ',')
        val period = input.period && a > 0 && Character.isLetterOrDigit(text.codePointBefore(a))
        val inserted = (if (comma || period) "。" else "") + text.substring(b, end) + input.paragraphBreak
        return replace(inserted, start = if (comma) a - 1 else a, end = end)
    }
    if (
        input.dialogue &&
            (token == "：" || token == ":") &&
            a > 0 &&
            previous != '\n' &&
            previous?.isWhitespace() == false &&
            !previous.isDigit() &&
            text.getOrNull(b) != '“'
    ) {
        return replace("$token“”", 2)
    }
    val pair = if (token.length in 1..2) OPEN.indexOf(token.first()) else -1
    if (pair >= 0 && (token.length == 1 || token.last() == CLOSE[pair])) {
        if (!input.complete) return replace(token.take(1))
        val wrapped = "${OPEN[pair]}${text.substring(a, b)}${CLOSE[pair]}"
        return replace(wrapped, if (a == b) 1 else wrapped.length)
    }
    if (input.complete && token.length == 1 && token[0] in CLOSE && a == b && text.getOrNull(a) == token[0]) {
        return copy(selection = TextRange(a + 1), composition = null)
    }
    return replace(token)
}

/** 只处理在原选区刚确认的单次按键而不改写整份草稿 */
internal fun TextFieldValue.smartCommit(next: TextFieldValue, input: WritingInput): TextFieldValue {
    if (composition != null || next.composition != null || !next.selection.collapsed) return next
    val a = selection.min
    val b = selection.max
    if (
        a == b &&
            a > 0 &&
            input.eraseRule != EraseRule.Single &&
            next.selection.start == a - 1 &&
            next.text.length == text.length - 1 &&
            text[a - 1] in " 　\t\n" &&
            next.text.regionMatches(0, text, 0, a - 1) &&
            next.text.regionMatches(a - 1, text, a, text.length - a)
    ) {
        // 只有在行首缩进里按退格删掉单个字符时才扩大删除范围
        // 不能误删词间空格或上行末字也不能扩大选区删除的范围
        var start = a
        while (start > 0 && text[start - 1] in " 　\t") start--
        if (start > 0 && text[start - 1] != '\n') return next
        if (input.eraseRule == EraseRule.Join) {
            while (start > 0 && text[start - 1] == '\n') {
                start--
                if (start > 0 && text[start - 1] == '\r') start--
            }
        }
        if (start < a - 1) return TextFieldValue(text.removeRange(start, a), TextRange(start))
        return next
    }
    if (next.selection.start != a + 1 || next.text.length != text.length - (b - a) + 1 || text == next.text) return next
    val key = next.text[a]
    if (key != ' ' && key != '　' && key != '\n' && key != '：' && key != ':' && key !in OPEN && key !in CLOSE)
        return next
    if ((key == ' ' || key == '　') && input.spaceRule == SpaceRule.Free) return next
    if (!next.text.regionMatches(0, text, 0, a) || !next.text.regionMatches(a + 1, text, b, text.length - b))
        return next
    return writingKey(key.toString(), input)
}

// 选字菜单通过 AndroidClipboard 查询原生管理器。保留这个接口，只标记真正的粘贴读取。
internal class ManuscriptClipboard(private val delegate: AndroidClipboard) : AndroidClipboard by delegate {
    private var pasting = false

    override suspend fun getClipEntry() = delegate.getClipEntry().also { pasting = it != null }

    fun consumePaste(): Boolean = pasting.also { pasting = false }
}
