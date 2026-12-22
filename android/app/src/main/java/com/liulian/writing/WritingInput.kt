package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

internal data class WritingInput(
    val doubleBreak: Boolean = true,
    val dialogue: Boolean = true,
    val comma: Boolean = true,
    val period: Boolean = true,
    val exitPair: Boolean = true,
    val complete: Boolean = true
)

internal class WritingInputStore(context: Context) {
    private val prefs = context.getSharedPreferences("editor-input", Context.MODE_PRIVATE)
    fun read() = WritingInput(
        prefs.getBoolean("double-break", true), prefs.getBoolean("dialogue", true),
        prefs.getBoolean("comma", true), prefs.getBoolean("period", true),
        prefs.getBoolean("exit-pair", true), prefs.getBoolean("complete-pair", true)
    )
    fun write(input: WritingInput) = prefs.edit {
        putBoolean("double-break", input.doubleBreak)
        putBoolean("dialogue", input.dialogue)
        putBoolean("comma", input.comma)
        putBoolean("period", input.period)
        putBoolean("exit-pair", input.exitPair)
        putBoolean("complete-pair", input.complete)
    }
}

@Composable
internal fun WritingInputPanel(input: WritingInput, change: (WritingInput) -> Unit, close: () -> Unit) {
    PaperSheet("智能输入", close) {
        val c = MaterialTheme.colorScheme
        @Composable fun option(title: String, example: String, checked: Boolean, set: (Boolean) -> WritingInput) {
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                .toggleable(checked, role = Role.Switch) { change(set(it)) }.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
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

// The toolbar sends a two-character pair. It follows the same completion setting as the IME.
internal fun TextFieldValue.writingKey(token: String, input: WritingInput): TextFieldValue {
    val a = selection.min
    val b = selection.max
    fun replace(inserted: String, cursor: Int = inserted.length, start: Int = a, end: Int = b) =
        TextFieldValue(text.replaceRange(start, end, inserted), TextRange(start + cursor))
    val previous = text.getOrNull(a - 1)
    if (token == "\n") {
        var end = b
        // Dialogue has its own Enter behavior even when the general exit shortcut is off.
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
        val inserted = (if (comma || period) "。" else "") + text.substring(b, end) +
            if (input.doubleBreak) "\n\n" else "\n"
        return replace(inserted, start = if (comma) a - 1 else a, end = end)
    }
    if (input.dialogue && (token == "：" || token == ":") && a > 0 &&
        previous != '\n' && previous?.isWhitespace() == false && !previous.isDigit() && text.getOrNull(b) != '“') {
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

/** Only transform a committed single keystroke at the old selection. Never normalize the draft. */
internal fun TextFieldValue.smartCommit(next: TextFieldValue, input: WritingInput): TextFieldValue {
    if (composition != null || next.composition != null || !next.selection.collapsed) return next
    val a = selection.min
    val b = selection.max
    if (next.selection.start != a + 1 || next.text.length != text.length - (b - a) + 1 || text == next.text) return next
    val key = next.text[a]
    if (key != '\n' && key != '：' && key != ':' && key !in OPEN && key !in CLOSE) return next
    if (!next.text.regionMatches(0, text, 0, a) || !next.text.regionMatches(a + 1, text, b, text.length - b)) return next
    return writingKey(key.toString(), input)
}

// Compose paste uses getClipEntry, including for Ctrl+V. Don't poll or read clipboard data on typing.
internal class ManuscriptClipboard(private val delegate: Clipboard) : Clipboard by delegate {
    private var pasting = false
    override suspend fun getClipEntry() = delegate.getClipEntry().also { pasting = it != null }
    fun consumePaste(): Boolean = pasting.also { pasting = false }
}
