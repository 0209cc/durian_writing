package com.liulian.writing

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

internal val DeskKeySize = 48.dp

@Composable
internal fun DeskGlyph(key: DeskKey, label: String? = null) {
    val vector =
        when (key) {
            DeskKey.Undo -> InkIcon.Undo2
            DeskKey.Redo -> InkIcon.Redo2
            DeskKey.Left -> InkIcon.ChevronLeft
            DeskKey.Right -> InkIcon.ChevronRight
            DeskKey.Start -> InkIcon.ParagraphStart
            DeskKey.End -> InkIcon.ParagraphEnd
            DeskKey.Previous -> InkIcon.ChapterBefore
            DeskKey.Next -> InkIcon.ChapterAfter
            DeskKey.First -> InkIcon.ArrowUp
            DeskKey.Last -> InkIcon.ArrowDown
            DeskKey.Enter -> InkIcon.EnterLine
            DeskKey.Erase -> InkIcon.Backspace
            DeskKey.Copy -> InkIcon.Copy
            DeskKey.SelectAll -> InkIcon.SelectText
            DeskKey.Indent -> InkIcon.Indent
            DeskKey.Find -> InkIcon.Search
            DeskKey.Chapters -> InkIcon.Panel
            DeskKey.Format -> InkIcon.TextAlignStart
            DeskKey.Assistant -> InkIcon.Sparkles
            DeskKey.Outline -> InkIcon.Link
            DeskKey.Blueprint -> InkIcon.Map
            DeskKey.Clues -> InkIcon.Bookmark
            DeskKey.Notes -> InkIcon.FolderOpen
            DeskKey.Review -> InkIcon.History
            DeskKey.Preview -> InkIcon.Eye
            DeskKey.Layout -> InkIcon.SlidersHorizontal
            DeskKey.Shortcuts -> InkIcon.Keyboard
            DeskKey.Export -> InkIcon.Upload
            else -> null
        }
    if (vector != null) Icon(vector, label, Modifier.size(22.dp))
    else {
        // 引号和逗号的留白方向不同所以按实际笔画居中
        val px = with(LocalDensity.current) { 20.dp.toPx() }
        val tint = LocalContentColor.current
        // 按键只显示代表符号但输入时仍插入完整的标点组合
        val text =
            when (key) {
                DeskKey.Quotes,
                DeskKey.Single,
                DeskKey.Dash,
                DeskKey.Ellipsis,
                DeskKey.Corner,
                DeskKey.Title,
                DeskKey.Parentheses,
                DeskKey.Brackets -> key.label.take(1)
                DeskKey.Surprise -> "?!"
                else -> key.label
            }
        val face = writingTypeface()
        val paint =
            remember(px, tint, face) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = face
                    textSize = px
                    color = tint.toArgb()
                    isFakeBoldText = true
                }
            }
        val bounds = remember(text, paint) { Rect().apply { paint.getTextBounds(text, 0, text.length, this) } }
        Canvas(Modifier.size(40.dp).clearAndSetSemantics { if (label != null) contentDescription = label }) {
            drawContext.canvas.nativeCanvas.drawText(
                text,
                center.x - bounds.exactCenterX(),
                center.y - bounds.exactCenterY(),
                paint,
            )
        }
    }
}

@Composable
internal fun DeskButton(key: DeskKey, enabled: Boolean, run: (DeskKey) -> Unit, expanded: Boolean = false) {
    val action = { run(key) }
    when {
        expanded && key == DeskKey.Format ->
            TextButton(
                onClick = action,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.heightIn(min = DeskKeySize),
            ) {
                Icon(InkIcon.TextAlignStart, null, Modifier.size(18.dp))
                Text(key.label, Modifier.padding(start = 4.dp), maxLines = 1)
            }
        else ->
            IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(DeskKeySize)) {
                DeskGlyph(key, key.description)
            }
    }
}

/** 两端的按钮始终可见所以调整顺序也会改变固定的工具 */
@Composable
internal fun KeyboardStrip(
    items: List<DeskKey>,
    inlinePhrases: List<String>,
    insert: (String) -> Unit,
    enabled: (DeskKey) -> Boolean,
    run: (DeskKey) -> Unit,
) {
    if (items.isEmpty() && inlinePhrases.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth >= 272.dp * scale.coerceAtLeast(1f)
        val pinned = maxWidth >= DeskKeySize * 3 && items.isNotEmpty()
        val scroll = key(items, inlinePhrases) { rememberScrollState() }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (pinned) DeskButton(items.first(), enabled(items.first()), run, wide)
            val middle = if (pinned) items.drop(1).dropLast(1) else items
            BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                // 固定按钮之间只放完整的按键以免停下时只露出半个字
                val slots = (maxWidth / DeskKeySize).toInt().coerceAtLeast(1)
                val cell = if (middle.size >= slots && inlinePhrases.isEmpty()) maxWidth / slots else DeskKeySize
                Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
                    inlinePhrases.forEach { phrase ->
                        TextButton(onClick = { insert(phrase) }) { Text(phrase, maxLines = 1) }
                    }
                    middle.forEach { key ->
                        Box(Modifier.width(cell), contentAlignment = Alignment.Center) {
                            DeskButton(key, enabled(key), run)
                        }
                    }
                }
            }
            if (pinned && items.size > 1) DeskButton(items.last(), enabled(items.last()), run, wide)
        }
    }
}
