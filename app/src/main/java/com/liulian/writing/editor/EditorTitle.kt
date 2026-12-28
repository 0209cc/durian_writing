package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 输入法还没确认副标题的开头时也要显示分隔符
internal val headingSpacing = VisualTransformation { source ->
    val split = source.text.headingSplit()
    if (split == null) TransformedText(source, OffsetMapping.Identity)
    else {
        val suffix = source.text.substring(split).trimStart()
        val from = source.length - suffix.length
        val visible = AnnotatedString(source.text.take(split) + " " + suffix)
        TransformedText(
            visible,
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) =
                    if (offset < split) offset else split + 1 + (offset - from).coerceAtLeast(0)

                override fun transformedToOriginal(offset: Int) =
                    if (offset <= split) offset else from + offset - split - 1
            },
        )
    }
}

/** 空格和暂时清空的草稿只留在输入框里而有效改动按章节标识即时保存 */
@Composable
internal fun ChapterTitleField(
    chapter: Chapter,
    session: EditorSession,
    modifier: Modifier = Modifier,
    inList: Boolean = false,
    focusChanged: (Boolean) -> Unit = {},
) =
    key(chapter.id) {
        val c = MaterialTheme.colorScheme
        val focus = LocalFocusManager.current
        var focused by remember { mutableStateOf(false) }
        var draft by remember { mutableStateOf(chapter.title) }
        val style =
            if (inList) MaterialTheme.typography.titleMedium
            else
                MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 24.sp,
                    lineHeight = 34.sp,
                    textAlign = TextAlign.Left,
                )
        val value = if (focused) draft else chapter.title.spacedHeading()
        BasicTextField(
            value = value,
            visualTransformation = if (focused) headingSpacing else VisualTransformation.None,
            readOnly = chapter.finalized,
            onValueChange = { input ->
                draft = input.replace('\n', ' ').replace('\r', ' ')
                val next = draft.trim().spacedHeading()
                if (next.isNotEmpty() && (inList || session.chapter.id == chapter.id)) {
                    session.update(chapter.id) { current ->
                        if (current.finalized || current.title == next) current
                        else current.copy(title = next, modified = System.currentTimeMillis())
                    }
                }
            },
            modifier =
                modifier
                    .padding(end = 8.dp)
                    .heightIn(min = 48.dp)
                    .onFocusChanged {
                        if (focused != it.isFocused) {
                            focused = it.isFocused
                            if (focused) draft = chapter.title.spacedHeading()
                            focusChanged(focused)
                        }
                    }
                    .semantics { contentDescription = "章节标题" },
            singleLine = inList,
            maxLines = if (inList) 1 else 2,
            textStyle = style.copy(color = c.onSurface),
            cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(if (focused) "留空保留原名" else "未命名章节", style = style, color = c.onSurfaceVariant)
                    }
                    input()
                }
            },
        )
    }

@Composable
internal fun ChapterRenameRow(chapter: Chapter, session: EditorSession, finish: () -> Unit) {
    val requester = remember { FocusRequester() }
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChapterTitleField(
            chapter,
            session,
            Modifier.weight(1f).focusRequester(requester),
            inList = true,
            focusChanged = { if (!it) finish() },
        )
        IconButton(onClick = finish) { Icon(InkIcon.Check, "完成改名", tint = MaterialTheme.colorScheme.primary) }
    }
    LaunchedEffect(chapter.id) { requester.requestFocus() }
}
