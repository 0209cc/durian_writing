package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun MemoPage(
    id: String,
    title: String,
    body: String,
    chapter: String?,
    setTitle: (String) -> Unit,
    change: (String) -> Unit,
    close: () -> Unit,
    inkIndex: Int,
    setInk: (Int) -> Unit,
    remove: (() -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val buffer = rememberSaveable(id, saver = EditorBuffer.saver(body)) { EditorBuffer(body, TextRange(body.length)) }
    SideEffect { buffer.sync(body) }
    var preview by rememberSaveable(id) { mutableStateOf(false) }
    var choosingInk by remember(id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    BackHandler {
        when {
            choosingInk -> choosingInk = false
            preview -> preview = false
            else -> close()
        }
    }
    fun commit(value: TextFieldValue, typing: Boolean = false) {
        val changed = buffer.value.text != value.text
        buffer.edit(value, typing)
        if (changed) change(value.text)
    }
    fun history(forward: Boolean) {
        buffer.step(forward)
        change(buffer.value.text)
    }
    val field = buffer.value
    val colors = remember(c, inkIndex) { MemoColors(c, inkIndex) }
    val ink =
        remember(colors) {
            VisualTransformation { text ->
                val styled = AnnotatedString.Builder(text)
                var start = 0
                for (line in text.text.lineSequence()) {
                    val end = start + line.length
                    if (line.isNotEmpty())
                        styled.addStyle(colors.style(line.memoStyle()), start, end)
                    start = end + 1
                }
                TransformedText(styled.toAnnotatedString(), OffsetMapping.Identity)
            }
        }
    // 纸面由外层铺到系统栏下，便签只补上与素材库相同的页眉山景。
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(close) { Icon(InkIcon.ArrowLeft, "返回") }
                Text(
                    "灵感便签",
                    Modifier.weight(1f),
                    style = type.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (remove != null) IconButton({ deleting = true }) { Icon(InkIcon.Trash2, "删除便签") }
                IconButton({ history(false) }, enabled = buffer.canUndo) { Icon(InkIcon.Undo2, "撤销便签内容") }
                IconButton({ history(true) }, enabled = buffer.canRedo) { Icon(InkIcon.Redo2, "重做便签内容") }
                TextButton({
                    choosingInk = false
                    focus.clearFocus()
                    preview = !preview
                }) {
                    Text(if (preview) "编辑" else "预览")
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 22.dp)) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (chapter == null) InkIcon.Lightbulb else InkIcon.BookOpen,
                        null,
                        Modifier.size(16.dp),
                        c.tertiary,
                    )
                    Text(
                        chapter?.let { "同步至 $it" } ?: "独立便签",
                        Modifier.weight(1f).padding(horizontal = 6.dp),
                        style = type.labelMedium,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${remember(body) { body.editorCount() }} 字",
                        style = type.bodySmall,
                        color = c.onSurfaceVariant,
                    )
                }
                BasicTextField(
                    title,
                    setTitle,
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "便签标题" },
                    singleLine = true,
                    readOnly = preview,
                    textStyle = type.headlineLarge.copy(color = colors.text),
                    cursorBrush = SolidColor(c.tertiary),
                    decorationBox = { input ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (title.isEmpty())
                                Text(
                                    if (preview) "未命名便签" else "写下标题",
                                    style = type.headlineLarge,
                                    color = c.onSurfaceVariant,
                                )
                            input()
                        }
                    },
                )
                if (preview) {
                    MemoPreview(field.text, colors, Modifier.weight(1f)) { commit(field.toggleMemoTask(it)) }
                } else
                    BasicTextField(
                        field,
                        { next -> commit(buffer.value.continueMemo(next), true) },
                        Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp).semantics {
                            contentDescription = "便签内容"
                        },
                        textStyle = type.bodyLarge.copy(color = colors.text, lineHeight = 30.sp),
                        cursorBrush = SolidColor(c.tertiary),
                        visualTransformation = ink,
                        decorationBox = { input ->
                            Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
                                if (field.text.isEmpty())
                                    Text("记下想法，或用下方工具列出待办…", style = type.bodyLarge, color = c.onSurfaceVariant)
                                input()
                            }
                        },
                    )
            }
            if (!preview) {
                HorizontalDivider(color = c.outlineVariant)
                if (choosingInk) {
                    MemoPalette(inkIndex) {
                        setInk(it)
                        choosingInk = false
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    IconButton({ choosingInk = !choosingInk }, Modifier.size(48.dp)) {
                        Icon(InkIcon.Palette, "字体颜色", tint = colors.text)
                    }
                    MemoToolbar(field) { commit(it) }
                }
            }
        }
    }
    if (deleting && remove != null)
        Confirm(
            "删除便签？",
            if (chapter == null) "删除后无法恢复。" else "本章悬浮便签也会清空，正文不会改变。",
            { deleting = false },
        ) {
            deleting = false
            remove()
        }
}

internal fun ColorScheme.memoColor(index: Int): Color =
    if (index in characterInks.indices) characterColor(index, surface.luminance() < .45f) else onSurface

@Composable
private fun MemoPalette(current: Int, choose: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (index in DEFAULT_MEMO_INK..characterInks.lastIndex) {
            val ink = c.memoColor(index)
            val selected = current == index
            Column(
                Modifier.widthIn(min = 48.dp).selectable(selected, role = Role.RadioButton) { choose(index) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(Modifier.size(24.dp).background(ink, CircleShape), contentAlignment = Alignment.Center) {
                    if (selected) Icon(InkIcon.Check, null, Modifier.size(17.dp), tint = c.surface)
                }
                Text(characterInks.getOrNull(index) ?: "默认", color = ink, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private class MemoColors(c: ColorScheme, index: Int) {
    val text = c.memoColor(index)
    private val accent = if (index == DEFAULT_MEMO_INK) c.tertiary else text
    private val muted = if (index == DEFAULT_MEMO_INK) c.onSurfaceVariant else text

    fun style(style: MemoStyle) =
    when (style) {
        MemoStyle.Heading -> SpanStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold)
        MemoStyle.Subheading -> SpanStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        MemoStyle.Small -> SpanStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        MemoStyle.Quote -> SpanStyle(color = accent)
        MemoStyle.Done -> SpanStyle(color = muted, textDecoration = TextDecoration.LineThrough)
        else -> SpanStyle()
    }
}

@Composable
private fun MemoToolbar(field: TextFieldValue, update: (TextFieldValue) -> Unit) {
    val at = field.text.lastIndexOf('\n', field.selection.min - 1) + 1
    val active =
        field.text.substring(at, field.text.indexOf('\n', at).let { if (it < 0) field.text.length else it }).memoStyle()
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        for (style in MemoStyle.entries) {
            val task = active == MemoStyle.Task || active == MemoStyle.Done
            if (style == MemoStyle.Done && !task) continue
            val selected = style == active || style == MemoStyle.Task && task
            val label = if (style != MemoStyle.Done) style.label else if (active == MemoStyle.Done) "取消勾选" else "勾选当前项"
            IconButton(
                { update(if (style == MemoStyle.Done) field.toggleMemoTask(at) else field.styleMemo(style)) },
                Modifier.size(48.dp).semantics {
                    contentDescription = label
                    this.selected = selected
                },
                colors = IconButtonDefaults.iconButtonColors(contentColor = if (selected) c.tertiary else c.onSurface),
            ) {
                when (style) {
                    MemoStyle.Heading -> Text("H1")
                    MemoStyle.Subheading -> Text("H2")
                    MemoStyle.Small -> Text("H3")
                    MemoStyle.Quote -> Text("❞", fontSize = 22.sp)
                    MemoStyle.Task -> Icon(InkIcon.ListChecks, null)
                    MemoStyle.Done -> Icon(InkIcon.CircleCheck, null)
                    MemoStyle.Ordered -> Icon(InkIcon.ListOrdered, null)
                    MemoStyle.Bullet -> Icon(InkIcon.List, null)
                    MemoStyle.Plain -> Icon(InkIcon.TextAlignStart, null)
                }
            }
        }
    }
}

@Composable
private fun MemoPreview(body: String, colors: MemoColors, modifier: Modifier, toggle: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val lines =
        remember(body) {
            var at = 0
            body.split('\n').map { line -> (at to line).also { at += line.length + 1 } }
        }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
        itemsIndexed(lines) { _, (at, line) ->
            val style = line.memoStyle()
            val checked = style == MemoStyle.Done
            val task = checked || style == MemoStyle.Task
            val text = line.drop(line.memoMark().length)
            Row(
                Modifier.fillMaxWidth()
                    .then(
                        if (task)
                            Modifier.heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) { toggle(at) }
                        else Modifier
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (style) {
                    MemoStyle.Done,
                    MemoStyle.Task -> Checkbox(checked, null, Modifier.padding(end = 10.dp))
                    MemoStyle.Ordered,
                    MemoStyle.Bullet -> Text(line.memoMark(), Modifier.widthIn(min = 30.dp), color = c.tertiary)
                    MemoStyle.Quote ->
                        Text(
                            "“",
                            Modifier.width(24.dp),
                            color = c.tertiary,
                            style = MaterialTheme.typography.headlineLarge,
                        )
                    else -> Unit
                }
                Text(
                    buildAnnotatedString { withStyle(colors.style(style)) { append(text) } },
                    Modifier.padding(vertical = 4.dp),
                    color = colors.text,
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 30.sp),
                )
            }
        }
    }
}
