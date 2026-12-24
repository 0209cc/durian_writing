package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun EditorChapters(
    book: Book,
    session: EditorSession,
    close: () -> Unit,
    locked: Boolean,
    selectedChapter: () -> Unit,
) {
    var trash by rememberSaveable { mutableStateOf(false) }
    var purgeId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var reverse by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val total = remember(book.chapters) { book.chapters.sumOf { it.body.editorCount().toLong() } }
    val matches =
        remember(book.chapters, query, reverse, renameId) {
            // 标题改到不再符合搜索条件时也要保留正在输入的文本框
            val result = book.chapters.filter { it.id == renameId || it.title.contains(query.trim(), true) }
            if (reverse) result.asReversed() else result
        }
    Column(Modifier.fillMaxSize().imePadding().padding(12.dp)) {
        PaperHeader(
            leading = {
                if (book.removed.isNotEmpty()) EditorIcon(InkIcon.Trash, "章节回收站", !locked) { trash = true }
            },
            actions = { EditorIcon(InkIcon.X, "关闭目录", click = close) },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("章节目录", style = MaterialTheme.typography.titleLarge)
                Text(
                    book.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PaperField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(top = 10.dp),
            singleLine = true,
            leadingIcon = { Icon(InkIcon.Search, null) },
            placeholder = { Text("搜索章节") },
        )
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (locked) "生成时暂不可切章" else "${book.chapters.size} 章 · $total 字",
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            EditorIcon(InkIcon.ArrowDownWideNarrow, if (reverse) "切换为正序" else "切换为倒序") { reverse = !reverse }
        }
        key(query, reverse) {
            val list =
                rememberLazyListState(
                    if (query.isBlank()) (if (reverse) book.chapters.lastIndex - book.current else book.current) else 0
                )
            val revealed = remember(book.id, locked, renameId, trash) { mutableStateOf<String?>(null) }
            LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (matches.isEmpty()) item { Text("没有匹配的章节", Modifier.padding(12.dp)) }
                itemsIndexed(matches, key = { _, item -> item.id }) { _, item ->
                    val active = item.id == book.chapter.id
                    if (!locked && !item.finalized && item.id == renameId) {
                        ChapterRenameRow(item, session) { if (renameId == item.id) renameId = null }
                        return@itemsIndexed
                    }
                    ChapterSwipe(
                        item.id,
                        revealed,
                        !locked && renameId == null,
                        recycle = { session.delete(item.id) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.surface),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f)
                                    .semantics { selected = active }
                                    .clickable(enabled = !locked, role = Role.Button) {
                                        if (revealed.value != null) revealed.value = null
                                        else {
                                            session.select(item.id)
                                            selectedChapter()
                                        }
                                    }
                                    .padding(12.dp)
                            ) {
                                Text(
                                    item.title.ifBlank { "未命名章节" },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (active) colors.tertiary else colors.onSurface,
                                    fontWeight = FontWeight.Medium,
                                )
                                val count = remember(item.body) { item.body.editorCount() }
                                Text(
                                    "$count 字" + if (item.finalized) " · 已定稿" else if (active) " · 当前" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            var expanded by remember { mutableStateOf(false) }
                            Box {
                                EditorIcon(InkIcon.Ellipsis, "${item.title}的操作", !locked) { expanded = true }
                                DropdownMenu(expanded, { expanded = false }) {
                                    DropdownMenuItem(
                                        { Text("修改标题") },
                                        {
                                            expanded = false
                                            renameId = item.id
                                        },
                                        enabled = !item.finalized,
                                    )
                                    DropdownMenuItem(
                                        { Text("移入回收站") },
                                        {
                                            expanded = false
                                            deleteId = item.id
                                        },
                                        enabled = !locked,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        CreateButton(
            "新建章节",
            {
                session.add()
                selectedChapter()
            },
            Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).semantics { contentDescription = "新建章节" },
            enabled = !locked,
        )
    }
    if (trash)
        EditorDialog("章节回收站", { trash = false }) {
            book.removed.forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.chapter.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(
                        onClick = {
                            session.restore(entry.chapter.id)
                            trash = false
                            close()
                        }
                    ) {
                        Text("恢复")
                    }
                    EditorIcon(InkIcon.Trash2, "永久删除${entry.chapter.title}") { purgeId = entry.chapter.id }
                }
            }
        }
    purgeId?.let { id ->
        InkAlert(
            onDismissRequest = { purgeId = null },
            title = { Text("永久删除本章？") },
            text = { Text("本章正文、版本、批注、章纲、便签、摘要和绑定本章的人物、伏笔及知识库记录将永久删除，无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        session.purge(id)
                        purgeId = null
                        if (session.book.removed.isEmpty()) trash = false
                    }
                ) {
                    Text("永久删除", color = colors.error)
                }
            },
            dismissButton = { TextButton(onClick = { purgeId = null }) { Text("取消") } },
        )
    }
    book.chapters
        .firstOrNull { it.id == deleteId }
        ?.let { item ->
            InkAlert(
                onDismissRequest = { deleteId = null },
                title = { Text("删除这一章？") },
                text = { Text("「${item.title.take(48)}」将移入章节回收站，可在目录顶部恢复。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            session.delete(item.id)
                            deleteId = null
                        }
                    ) {
                        Text("删除", color = colors.error)
                    }
                },
                dismissButton = { TextButton(onClick = { deleteId = null }) { Text("取消") } },
            )
        }
}

// 快捷操作只定位已有标题或补上缺少的标题而不改动自由书写的笔记
private fun noteSection(text: String, heading: String): TextFieldValue {
    val label = "【$heading】"
    val match = Regex("(?m)^${Regex.escape(label)}[ \\t]*\\r?$").find(text)
    if (match != null) {
        val start = match.range.last + 1
        if (start < text.length && text[start] == '\n') return TextFieldValue(text, TextRange(start + 1))
        return TextFieldValue(text + "\n", TextRange(text.length + 1))
    }
    val separator =
        when {
            text.isEmpty() || text.endsWith("\n\n") -> ""
            text.endsWith('\n') -> "\n"
            else -> "\n\n"
        }
    val updated = "$text$separator$label\n"
    return TextFieldValue(updated, TextRange(updated.length))
}

@Composable
internal fun EditorNotes(
    book: Book,
    chapter: Chapter,
    session: EditorSession,
    ask: (String) -> Unit,
    close: () -> Unit,
) {
    var summary by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(8.dp).widthIn(max = 720.dp).fillMaxSize(),
            shape = MaterialTheme.shapes.large,
            color = colors.surface,
            contentColor = colors.onSurface,
        ) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
                val compact = maxHeight < 220.dp
                Column(Modifier.fillMaxSize()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            InkChoice(selected = !summary, onClick = { summary = false }, label = { Text("本书资料") })
                            InkChoice(selected = summary, onClick = { summary = true }, label = { Text("本章摘要") })
                        }
                        EditorIcon(InkIcon.X, "完成编辑", click = close)
                    }
                    key(summary) {
                        val source = if (summary) chapter.summary else book.notes
                        val editingSummary = summary
                        val buffer = remember { EditorBuffer(source) }
                        SideEffect { buffer.sync(source) }
                        val requester = remember { FocusRequester() }
                        fun write(next: TextFieldValue) {
                            if (session.chapter.id != chapter.id) return
                            val old = if (editingSummary) session.chapter.summary else session.book.notes
                            if (old != buffer.value.text) return
                            buffer.edit(next, typing = true)
                            if (next.text == old) return
                            if (editingSummary) session.update(chapter.id) { it.copy(summary = next.text) }
                            else session.notes(next.text)
                        }
                        if (!compact) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                if (summary) {
                                    Text(
                                        chapter.title,
                                        Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    TextButton(
                                        enabled = chapter.body.isNotBlank(),
                                        onClick = { ask(EDITOR_SUMMARY_PROMPT) },
                                    ) {
                                        Text("AI 提炼")
                                    }
                                } else {
                                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                                        for (label in listOf("人物", "大纲", "世界观", "伏笔")) {
                                            TextButton(
                                                onClick = {
                                                    write(noteSection(buffer.value.text, label))
                                                    requester.requestFocus()
                                                }
                                            ) {
                                                Text(label)
                                            }
                                        }
                                    }
                                }
                                EditorIcon(InkIcon.History, "撤销上次编辑", buffer.canUndo) {
                                    if (session.chapter.id == chapter.id) {
                                        buffer.step(false)
                                        if (editingSummary)
                                            session.update(chapter.id) { it.copy(summary = buffer.value.text) }
                                        else session.notes(buffer.value.text)
                                    }
                                }
                            }
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
                        }
                        val style = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
                        BasicTextField(
                            value = buffer.value,
                            onValueChange = ::write,
                            modifier =
                                Modifier.weight(1f)
                                    .fillMaxWidth()
                                    .focusRequester(requester)
                                    .padding(horizontal = 14.dp, vertical = if (compact) 0.dp else 12.dp)
                                    .semantics { contentDescription = if (editingSummary) "本章摘要" else "本书资料" },
                            textStyle = style,
                            cursorBrush = SolidColor(colors.primary),
                            decorationBox = { field ->
                                Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
                                    if (buffer.value.text.isEmpty()) {
                                        Text(
                                            if (editingSummary) "记录本章的重要事件、人物变化和伏笔…"
                                            else "点上方分类插入小节，或直接记录人物关系、故事大纲和灵感…",
                                            style = style,
                                            color = colors.onSurfaceVariant,
                                        )
                                    }
                                    field()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
