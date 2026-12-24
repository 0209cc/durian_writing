package com.liulian.writing

import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

internal enum class DeskBar(val title: String) {
    Top("顶部导航栏"),
    Keyboard("键盘工具栏");

    val other
        get() = if (this == Top) Keyboard else Top
}

internal enum class DeskGroup(val title: String) {
    Basic("基础功能"),
    Writing("写作工具"),
    Marks("常用标点"),
}

// 偏好设置按固定名称识别工具以免排序或显示文字改变后认错
internal enum class DeskKey(
    val label: String,
    val hint: String,
    val group: DeskGroup = DeskGroup.Basic,
    val panel: EditorPanel? = null,
) {
    Undo("撤销", "撤销上次编辑"),
    Redo("重做", "恢复已撤销的内容"),
    Left("左移", "光标向左一字"),
    Right("右移", "光标向右一字"),
    Start("移至段首", "跳到本段开头"),
    End("移至段尾", "跳到本段末尾"),
    Previous("上一章", "切换到上一章"),
    Next("下一章", "切换到下一章"),
    First("返回顶部", "跳到正文开头"),
    Last("返回底部", "跳到正文末尾"),
    Enter("回车", "在光标处换行"),
    Erase("退格", "删除选区或前一字"),
    Copy("复制", "复制选区或本章"),
    Find("查找替换", "搜索本章正文", panel = EditorPanel.Find),
    SelectAll("全选", "选中本章正文"),
    Indent("缩进", "插入两个全角空格"),
    Chapters("章节目录", "查看或切换章节", DeskGroup.Writing, EditorPanel.Chapters),
    Format("排版", "整理缩进与空行", DeskGroup.Writing),
    Assistant("AI 写作", "打开写作智能体", DeskGroup.Writing, EditorPanel.Assistant),
    Outline("本章大纲", "快速编辑大纲", DeskGroup.Writing, EditorPanel.Quick),
    Blueprint("章节蓝图", "规划本章情节", DeskGroup.Writing, EditorPanel.Blueprint),
    Clues("伏笔管理", "查看和回收伏笔", DeskGroup.Writing, EditorPanel.Clues),
    Notes("本书资料", "查看作品资料", DeskGroup.Writing, EditorPanel.Notes),
    Review("版本与批注", "回看历史与批注", DeskGroup.Writing, EditorPanel.Review),
    Preview("书籍预览", "只读浏览全书", DeskGroup.Writing, EditorPanel.Preview),
    Layout("码字设置", "字号、背景与输入", DeskGroup.Writing, EditorPanel.Layout),
    Shortcuts("快捷输入", "管理常用短语", DeskGroup.Writing, EditorPanel.Shortcuts),
    Export("导出本书", "选择导出格式", DeskGroup.Writing),
    Comma("，", "逗号", DeskGroup.Marks),
    Period("。", "句号", DeskGroup.Marks),
    Exclamation("！", "感叹号", DeskGroup.Marks),
    Question("？", "问号", DeskGroup.Marks),
    Colon("：", "冒号", DeskGroup.Marks),
    Quotes("“”", "双引号", DeskGroup.Marks),
    Ellipsis("……", "省略号", DeskGroup.Marks),
    Dash("——", "破折号", DeskGroup.Marks),
    Pause("、", "顿号", DeskGroup.Marks),
    Title("《》", "书名号", DeskGroup.Marks),
    Surprise("？！", "问叹号", DeskGroup.Marks),
    Semicolon("；", "分号", DeskGroup.Marks),
    Parentheses("（）", "圆括号", DeskGroup.Marks),
    Corner("「」", "直角引号", DeskGroup.Marks),
    Brackets("【】", "方括号", DeskGroup.Marks),
    Single("‘’", "单引号", DeskGroup.Marks);

    val description
        get() = if (group == DeskGroup.Marks) hint else label

    val inserts
        get() =
            when (this) {
                Enter -> "\n"
                Indent -> "　　"
                else -> label.takeIf { group == DeskGroup.Marks }
            }
}

internal val editorPunctuation = DeskKey.entries.filter { it.group == DeskGroup.Marks }.map { it.label }

internal data class DeskLayout(val top: List<DeskKey>, val keyboard: List<DeskKey>, val phrases: Boolean) {
    operator fun get(bar: DeskBar) = if (bar == DeskBar.Top) top else keyboard

    private fun update(bar: DeskBar, keys: List<DeskKey>) =
        if (bar == DeskBar.Top) copy(top = keys) else copy(keyboard = keys)

    fun remove(bar: DeskBar, key: DeskKey) = update(bar, this[bar] - key)

    fun place(bar: DeskBar, key: DeskKey, replace: DeskKey? = null): DeskLayout {
        val items = this[bar].toMutableList()
        val index = items.indexOf(replace)
        val old = items.indexOf(key)
        if (index < 0) {
            if (old < 0) items.add(key)
        } else {
            if (old >= 0) items[old] = items[index]
            items[index] = key
        }
        return update(bar, items)
    }

    fun move(bar: DeskBar, key: DeskKey, to: Int): DeskLayout {
        val items = this[bar].toMutableList()
        if (!items.remove(key)) return this
        items.add(to.coerceIn(0, items.size), key)
        return update(bar, items)
    }

    fun transfer(bar: DeskBar, key: DeskKey): DeskLayout =
        if (key in this[bar]) remove(bar, key).place(bar.other, key) else this

    fun encode() =
        JSONObject()
            .put("top", JSONArray(top.map { it.name }))
            .put("keyboard", JSONArray(keyboard.map { it.name }))
            .put("phrases", phrases)
            .toString()

    companion object {
        val default =
            DeskLayout(
                listOf(DeskKey.Chapters, DeskKey.Copy, DeskKey.Find, DeskKey.Undo, DeskKey.Redo),
                listOf(DeskKey.Format) + DeskKey.entries.filter { it.group == DeskGroup.Marks } + DeskKey.Assistant,
                true,
            )

        fun decode(raw: String?): DeskLayout {
            val obj = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return default
            fun keys(field: String, fallback: List<DeskKey>): List<DeskKey> {
                val array = obj.optJSONArray(field) ?: return fallback
                return List(array.length()) { i -> array.optString(i) }
                    .mapNotNull { id -> DeskKey.entries.find { it.name == id } }
                    .distinct()
            }
            return DeskLayout(
                keys("top", default.top),
                keys("keyboard", default.keyboard),
                obj.optBoolean("phrases", true),
            )
        }
    }
}

internal class DeskStore(context: Context) {
    private val prefs = context.getSharedPreferences("editor-input", Context.MODE_PRIVATE)

    fun read() = DeskLayout.decode(prefs.getString("workspace-v1", null))

    fun write(layout: DeskLayout) = prefs.edit { putString("workspace-v1", layout.encode()) }
}

/** 移动位置时要跨过完整的生僻字以免从中间断开 */
internal fun TextFieldValue.deskEdit(key: DeskKey, input: WritingInput = WritingInput()): TextFieldValue {
    val a = selection.min
    val b = selection.max
    fun left() = if (a == 0) 0 else text.offsetByCodePoints(a, -1)
    fun right() = if (b == text.length) b else text.offsetByCodePoints(b, 1)
    val at =
        when (key) {
            DeskKey.Left -> if (a == b) left() else a
            DeskKey.Right -> if (a == b) right() else b
            DeskKey.Start -> text.lastIndexOf('\n', a - 1) + 1
            DeskKey.End -> text.indexOf('\n', b).let { if (it < 0) text.length else it }
            DeskKey.First -> 0
            DeskKey.Last -> text.length
            DeskKey.SelectAll -> return copy(selection = TextRange(0, text.length), composition = null)
            DeskKey.Erase -> {
                val from = if (a == b) left() else a
                return smartCommit(TextFieldValue(text.removeRange(from, b), TextRange(from)), input)
            }
            else -> return this
        }
    return copy(selection = TextRange(at), composition = null)
}
