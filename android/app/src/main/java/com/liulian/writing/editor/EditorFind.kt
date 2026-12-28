package com.liulian.writing

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 按原文查找互不重叠的结果并与光标和全部替换共用相同的位置算法 */
internal fun String.editorMatches(query: String): IntArray {
    if (query.isEmpty()) return IntArray(0)
    var offsets = IntArray(32)
    var count = 0
    var start = indexOf(query)
    while (start >= 0) {
        if (count == offsets.size) offsets = offsets.copyOf(count * 2)
        offsets[count++] = start
        start = indexOf(query, start + query.length)
    }
    return offsets.copyOf(count)
}

internal fun IntArray.editorMatchIndex(anchor: Int): Int {
    val result = binarySearch(anchor)
    return if (result >= 0) result else (-result - 1).takeIf { it < size } ?: 0
}

@Composable
private fun FindField(
    text: String,
    hint: String,
    label: String,
    modifier: Modifier,
    next: Boolean,
    submit: () -> Unit,
    change: (String) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface)
    BasicTextField(
        text,
        change,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(c.tertiary),
        modifier =
            modifier
                .padding(horizontal = 4.dp)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label }
                .heightIn(min = 48.dp)
                .background(LocalMist.current.field, MaterialTheme.shapes.medium)
                .border(
                    if (focused) 1.6.dp else 1.dp,
                    if (focused) c.tertiary else c.outline.copy(.64f),
                    MaterialTheme.shapes.medium,
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
        keyboardOptions = KeyboardOptions(imeAction = if (next) ImeAction.Next else ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        decorationBox = { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty())
                    Text(
                        hint,
                        style = style,
                        maxLines = 1,
                        color = c.onSurfaceVariant,
                        overflow = TextOverflow.Ellipsis,
                    )
                input()
            }
        },
    )
}

@Composable
internal fun EditorFind(
    value: TextFieldValue,
    book: Book,
    replace: (DraftBatch) -> Boolean,
    locate: (TextRange?) -> Unit,
    revise: (TextFieldValue, List<TextMark>) -> Unit,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val body = value.text
    val locked = book.chapter.finalized
    var whole by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    var query by rememberSaveable {
        mutableStateOf(
            if (value.selection.length in 1..128)
                body.substring(value.selection.min, value.selection.max).takeUnless { '\n' in it }.orEmpty()
            else ""
        )
    }
    var replacement by rememberSaveable { mutableStateOf("") }
    var anchor by rememberSaveable { mutableIntStateOf(value.selection.min) }
    var confirm by remember(body, query, replacement) { mutableStateOf(false) }
    val hits = remember(body, query) { body.editorMatches(query) }
    val index = hits.editorMatchIndex(anchor)
    val at = hits.getOrNull(index)
    val canReplace = !locked && at != null && replacement != query
    val resultSize = body.length.toLong() + hits.size.toLong() * (replacement.length - query.length)
    val tooLarge = resultSize > maxOf(2_000_000L, body.length.toLong())
    val c = MaterialTheme.colorScheme
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    LaunchedEffect(body, query, at) { locate(at?.let { TextRange(it, it + query.length) }) }
    fun move(step: Int) {
        if (hits.isNotEmpty()) anchor = hits[(index + step + hits.size) % hits.size]
    }
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    focus.clearFocus()
                    whole = true
                },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text("全书")
            }
            FindField(query, "查找内容", "在本章查找", Modifier.weight(1f).focusRequester(requester), !locked, { move(1) }) {
                query = it
                anchor = 0
            }
            if (!locked)
                FindField(replacement, "替换为（空则删）", "替换为", Modifier.weight(1f), false, { move(1) }) { replacement = it }
        }
        if (!locked && tooLarge)
            Text("替换后正文过长，请缩短内容或逐处替换。", color = c.error, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EditorIcon(InkIcon.ChevronLeft, "上一处", hits.size > 1) { move(-1) }
                if (!locked) {
                    TextButton(
                        enabled = canReplace,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = {
                            if (at != null) {
                                val updated = body.replaceRange(at, at + query.length, replacement)
                                anchor = at + replacement.length
                                revise(TextFieldValue(updated, TextRange(anchor)),
                                    book.chapter.marks.afterReplace(intArrayOf(at), query.length, replacement.length))
                                Toast.makeText(context, "已替换 1 处，可撤销", Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text("替换")
                    }
                    TextButton(
                        enabled = canReplace && !tooLarge,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = { confirm = true },
                    ) {
                        Text("全部替换")
                    }
                }
                EditorIcon(InkIcon.ChevronRight, "下一处", hits.size > 1) { move(1) }
                Text(
                    if (at == null) "0 / 0" else "${index + 1} / ${hits.size}",
                    Modifier.background(c.surfaceContainer, MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onSurfaceVariant,
                )
            }
            EditorIcon(InkIcon.X, "关闭查找", click = close)
        }
    }
    if (whole)
        WholeBookFind(
            book,
            query,
            replacement,
            {
                query = it
                anchor = 0
            },
            { replacement = it },
            replace = replace,
            dismiss = { whole = false },
            finish = close,
        )
    if (confirm)
        InkAlert(
            onDismissRequest = { confirm = false },
            title = { Text(if (replacement.isEmpty()) "删除全部匹配文字？" else "替换本章全部匹配文字？") },
            text = { Text("共 ${hits.size} 处。可在正文工具栏撤销此次操作。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        if (canReplace && !tooLarge) {
                            revise(TextFieldValue(body.replace(query, replacement), TextRange(hits.first())),
                                book.chapter.marks.afterReplace(hits, query.length, replacement.length))
                            anchor = 0
                            Toast.makeText(context, "已替换 ${hits.size} 处，可撤销", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("确定")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
}

@Composable
private fun WholeBookFind(
    book: Book,
    query: String,
    replacement: String,
    search: (String) -> Unit,
    change: (String) -> Unit,
    replace: (DraftBatch) -> Boolean,
    dismiss: () -> Unit,
    finish: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var results by remember(book.chapters, query) { mutableStateOf<List<ChapterHit>?>(null) }
    var checked by remember(book.chapters, query) { mutableStateOf(emptySet<String>()) }
    var confirm by remember(book.chapters, query, replacement) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(book.chapters, query) {
        if (query.isNotEmpty()) {
            delay(150)
            results = withContext(Dispatchers.Default) { book.findInChapters(query) }
        }
    }
    val hits = results.orEmpty()
    val selectable = remember(hits) { hits.filterNot { it.chapter.finalized }.map { it.chapter.id }.toSet() }
    val chosen = remember(hits, checked) { hits.filter { it.chapter.id in checked && !it.chapter.finalized } }
    val count = chosen.sumOf { it.count.toLong() }
    val large = chosen.tooLarge(query, replacement)
    val enabled = !busy && count > 0 && query != replacement && !large
    InkSheet(dismiss) {
        val focus = LocalFocusManager.current
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("全书查找", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = dismiss) { Text("返回本章") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FindField(query, "查找正文", "在全书查找", Modifier.weight(1f), true, {}, search)
                FindField(replacement, "替换为（空则删）", "全书替换为", Modifier.weight(1f), false, { focus.clearFocus() }, change)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        val status =
                            when {
                                query.isEmpty() -> "输入要查找的文字"
                                results == null -> "正在查找…"
                                hits.isEmpty() -> "全书正文中没有找到匹配文字"
                                else -> "${hits.size} 章 · ${hits.sumOf { it.count.toLong() }} 处"
                            }
                        Text(
                            status,
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                        if (selectable.isNotEmpty())
                            TextButton(
                                onClick = {
                                    checked = if (checked == selectable) emptySet() else selectable
                                }
                            ) {
                                Text(if (checked == selectable) "取消全选" else "全选")
                            }
                    }
                    InkRule()
                }
                items(hits, key = { it.chapter.id }) { hit ->
                    val id = hit.chapter.id
                    HitRow(hit, query, id in checked) { checked = if (it) checked + id else checked - id }
                    HorizontalDivider(color = c.outlineVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        large -> "替换后正文过长，请缩短内容或少选几章"
                        hits.isNotEmpty() && selectable.isEmpty() -> "定稿章节仅供查阅"
                        else -> "已选 ${chosen.size} 章 · $count 处"
                    },
                    Modifier.weight(1f),
                    color = if (large) c.error else c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                InkButton(
                    onClick = {
                        focus.clearFocus()
                        confirm = true
                    },
                    enabled = enabled,
                ) {
                    Text("批量替换")
                }
            }
        }
    }
    if (confirm)
        InkAlert(
            onDismissRequest = { if (!busy) confirm = false },
            title = { Text(if (replacement.isEmpty()) "删除已选章节的匹配文字？" else "替换已选章节的匹配文字？") },
            text = { Text("共 ${chosen.size} 章、$count 处。每章都会保存替换前的版本。切换章节前，可通过撤销恢复整批修改。") },
            confirmButton = {
                TextButton(
                    enabled = enabled,
                    onClick = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val batch =
                                    withContext(Dispatchers.Default) { chosen.replacementPlan(query, replacement) }
                                val done = batch != null && replace(batch)
                                confirm = false
                                busy = false
                                Toast.makeText(
                                        context,
                                        if (done) "已修改 ${chosen.size} 章、$count 处" else "正文或定稿状态已变化，请重新查找",
                                        Toast.LENGTH_SHORT,
                                    )
                                    .show()
                                if (done) finish()
                            }
                        }
                    },
                ) {
                    Text(if (busy) "处理中…" else "确定")
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirm = false }) { Text("取消") } },
        )
}

@Composable
private fun HitRow(hit: ChapterHit, query: String, checked: Boolean, check: (Boolean) -> Unit) {
    val ch = hit.chapter
    val c = MaterialTheme.colorScheme
    var expanded by remember(hit, query) { mutableStateOf(false) }
    var index by remember(hit, query) { mutableIntStateOf(0) }
    val offsets = remember(hit, query, expanded) { if (expanded) ch.body.editorMatches(query) else null }
    val at = offsets?.getOrNull(index) ?: hit.first
    val extent = if (expanded) 96 else 18
    val snippet = buildAnnotatedString {
        val start = (at - extent).coerceAtLeast(0)
        val end = minOf(ch.body.length, at + query.length + extent)
        if (start > 0) append("…")
        append(ch.body.substring(start, at).replace('\n', ' '))
        withStyle(SpanStyle(color = c.onPrimary, background = c.primary)) { append(query) }
        append(ch.body.substring(at + query.length, end).replace('\n', ' '))
        if (end < ch.body.length) append("…")
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.weight(1f)
                .clickable(onClickLabel = if (expanded) "收起上下文" else "查看上下文") {
                    expanded = !expanded
                    index = 0
                }
                .padding(vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ch.title.ifBlank { "未命名章节" },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${hit.count} 处", style = MaterialTheme.typography.labelMedium, color = c.primary)
            }
            Text(
                snippet,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
        }
        if (ch.finalized) Text("已定稿", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium)
        else Checkbox(checked, check, Modifier.semantics { contentDescription = "选择章节：${ch.title}" })
    }
    if (expanded && hit.count > 1)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorIcon(InkIcon.ChevronLeft, "上一条匹配") { index = (index + hit.count - 1) % hit.count }
            Text("${index + 1} / ${hit.count}", style = MaterialTheme.typography.labelMedium)
            EditorIcon(InkIcon.ChevronRight, "下一条匹配") { index = (index + 1) % hit.count }
        }
}
