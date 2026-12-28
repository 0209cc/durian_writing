package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ReportChecklist(chapter: Chapter, report: String, close: () -> Unit, draft: (String) -> Unit) {
    val items = remember(report) { reviewItems(report) }
    val selected = remember(report) { mutableStateListOf<Int>() }
    var guidance by rememberSaveable { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.imePadding().padding(12.dp).widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight(.94f),
            shape = DialogShape,
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("审稿意见", Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.titleLarge)
                Caption("《${chapter.title}》 · 勾选意见生成指令，不改原文。")
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(items) { i, advice ->
                        val checked = i in selected
                        Row(
                            Modifier.fillMaxWidth()
                                .toggleable(checked, role = Role.Checkbox) {
                                    if (it) selected.add(i) else selected.remove(i)
                                }
                                .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked, null)
                            Text(advice, style = MaterialTheme.typography.bodyLarge)
                        }
                        FormRule()
                    }
                    item {
                        PaperField(
                            guidance,
                            { guidance = it.take(2000) },
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            label = { Text("补充修改要求（可选）") },
                            maxLines = 4,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = PaperSpace.actions,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = close) { Text("返回") }
                    InkButton(
                        enabled = selected.isNotEmpty(),
                        onClick = {
                            draft(revisionRequest(selected.sorted().map { items[it] }, guidance))
                        },
                    ) {
                        Text("按 ${selected.size} 条意见修稿")
                    }
                }
            }
        }
    }
}

@Composable
fun Review(book: Book, answer: String?, selection: String, save: (Book) -> Unit, close: () -> Unit) {
    val chapter = book.chapter
    val update: (Chapter) -> Unit = { next ->
        save(book.copy(chapters = book.chapters.toMutableList().apply { set(book.current, next) }))
    }
    key(book.id, chapter.id, chapter.body, answer) {
        var version by remember { mutableStateOf<Manuscript?>(null) }
        var preview by remember { mutableStateOf<String?>(null) }
        var compare by remember { mutableStateOf(!answer.isNullOrBlank()) }
        val back: () -> Unit = {
            when {
                preview != null -> preview = null
                compare && version != null -> compare = false
                version != null -> version = null
                else -> close()
            }
        }
        val title =
            when {
                preview != null -> "合稿预览"
                compare -> if (version == null) "逐段审稿" else "版本对照"
                version != null -> "版本预览"
                else -> "版本与批注"
            }
        Dialog(
            onDismissRequest = back,
            properties =
                DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnClickOutside = false,
                ),
        ) {
            Surface(
                modifier =
                    Modifier.imePadding().padding(12.dp).widthIn(max = 620.dp).fillMaxWidth().fillMaxHeight(.95f),
                shape = DialogShape,
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = LocalWritingFont.current,
                            )
                            Caption(chapter.title, oneLine = true)
                        }
                        TextButton(onClick = back) { Text(if (preview != null || version != null) "返回" else "关闭") }
                    }
                    Spacer(Modifier.height(8.dp))
                    FormRule()
                    val prior = version
                    val merged = preview
                    if (compare) {
                        CompareDrafts(
                            chapter.body,
                            prior?.body ?: answer.orEmpty(),
                            prior != null,
                            merged,
                            onPreview = { preview = it },
                            back = back,
                            locked = chapter.finalized,
                        ) { text ->
                            update(chapter.replaceDraft(text, if (prior == null) "合稿前" else "版本合稿前"))
                            close()
                        }
                    } else if (prior != null) {
                        ReadProof(prior.body, prior.label)
                        if (chapter.finalized) Caption("本章已定稿，重新打开修改后才能恢复。")
                        else if (prior.body == chapter.body && prior.marks == chapter.marks) Caption("与当前正文相同。") else Caption("恢复只替换本章正文和标记，当前稿会自动存入版本历史。")
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = PaperSpace.actions,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { compare = true }) { Text("对照当前稿") }
                            InkButton(
                                enabled = !chapter.finalized && (chapter.body != prior.body || chapter.marks != prior.marks),
                                onClick = {
                                    update(chapter.snapshot("恢复前").copy(body = prior.body, marks = prior.marks))
                                    close()
                                },
                            ) {
                                Text("确认恢复")
                            }
                        }
                    } else {
                        RecordBook(chapter, selection, update) { version = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.RecordBook(
    chapter: Chapter,
    selection: String,
    update: (Chapter) -> Unit,
    view: (Manuscript) -> Unit,
) {
    val history = chapter.revision
    var annotating by rememberSaveable { mutableStateOf(selection.isNotBlank()) }
    var label by rememberSaveable { mutableStateOf("") }
    var request by rememberSaveable { mutableStateOf("") }
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        InkChoice(!annotating, onClick = { annotating = false }, label = { Text("版本 ${history.versions.size}") })
        InkChoice(
            annotating,
            onClick = { annotating = true },
            label = { Text("批注 ${history.notes.count { !it.resolved }} 待处理") },
        )
    }
    key(annotating) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            if (!annotating) {
                item {
                    PaperField(
                        label,
                        { if (it.length <= 60) label = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("版本名称（可选）") },
                        singleLine = true,
                    )
                    InkButton(
                        onClick = {
                            update(chapter.snapshot(label))
                            label = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("保存当前版本")
                    }
                }
                if (history.versions.isEmpty()) item { Caption("保存本章正文后，可以在这里对照、恢复旧稿。") }
                itemsIndexed(history.versions, key = { i, _ -> history.versions.size - i }) { _, v ->
                    FormRule()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(top = 8.dp)) {
                            Text(v.label, fontWeight = FontWeight.Medium)
                            Caption("${dates.format(Date(v.time))} · ${remember(v.body) { v.body.editorCount() }} 字")
                        }
                        TextButton(onClick = { view(v) }) { Text("预览") }
                    }
                    Text(
                        v.body,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                item {
                    if (selection.isBlank()) Caption("当前为整章批注。给某一段加批注，请先在正文中选中文字。")
                    else
                        Text(
                            "“${selection}”",
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = LocalWritingFont.current,
                        )
                    Spacer(Modifier.height(8.dp))
                    PaperField(
                        request,
                        { if (it.length <= 2000) request = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("修改要求") },
                        minLines = 2,
                        maxLines = 5,
                    )
                    InkButton(
                        onClick = {
                            val note = MarginNote(selection.ifBlank { "" }, request.trim())
                            update(chapter.copy(revision = history.copy(notes = listOf(note) + history.notes)))
                            request = ""
                        },
                        enabled = request.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("添加批注")
                    }
                }
                itemsIndexed(history.notes, key = { i, _ -> history.notes.size - i }) { i, note ->
                    FormRule()
                    Spacer(Modifier.height(8.dp))
                    if (note.quote.isBlank()) Caption("整章")
                    else {
                        Caption(if (chapter.body.contains(note.quote)) "原文摘录" else "原文已更改，以下是旧稿摘录")
                        Text("“${note.quote}”", fontFamily = LocalWritingFont.current)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(note.request, style = MaterialTheme.typography.bodyLarge)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Caption(if (note.resolved) "已处理" else "待处理")
                        TextButton(
                            onClick = {
                                val notes =
                                    history.notes.toMutableList().apply { set(i, note.copy(resolved = !note.resolved)) }
                                update(chapter.copy(revision = history.copy(notes = notes)))
                            }
                        ) {
                            Text(if (note.resolved) "重新打开" else "标为已处理")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Caption(text: String, oneLine: Boolean = false) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        maxLines = if (oneLine) 1 else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ColumnScope.ReadProof(text: String, label: String) {
    val paragraphs = remember(text) { text.lines() }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Caption("$label · ${text.editorCount()} 字")
            Spacer(Modifier.height(12.dp))
        }
        if (text.isBlank()) item { Text("此版本的正文为空。") }
        else
            items(paragraphs.size, key = { it }) { i ->
                Text(paragraphs[i], fontFamily = LocalWritingFont.current, fontSize = 17.sp, lineHeight = 28.sp)
            }
    }
}

@Composable
private fun ColumnScope.CompareDrafts(
    body: String,
    answer: String,
    historical: Boolean,
    preview: String?,
    onPreview: (String) -> Unit,
    back: () -> Unit,
    locked: Boolean,
    apply: (String) -> Unit,
) {
    val review by
        produceState<ParagraphReview?>(null, body, answer) {
            value = withContext(Dispatchers.Default) { ParagraphReview(body, answer) }
        }
    val diff = review
    if (diff == null) {
        InkProgress(Modifier.fillMaxWidth())
        return
    }
    val accepted = remember(diff) { mutableStateMapOf<Int, Boolean>() }
    val list = rememberLazyListState()
    var onlyChanges by remember { mutableStateOf(diff.changes.isNotEmpty()) }
    if (preview != null) {
        val removed = accepted.keys.count { diff.rows[it].suggestion == null }
        ReadProof(preview, "采用 ${accepted.size} 处，删除 $removed 段")
        when {
            locked -> Caption("本章已定稿，请先重新打开修改。")
            preview.isBlank() -> Caption("不能清空整章，请返回保留原文。")
            preview == body -> Caption("与当前正文相同。")
            else -> Caption("应用后只替换本章正文，原稿会自动存入版本历史。")
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = PaperSpace.actions,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = back) { Text("调整取舍") }
            InkButton(enabled = !locked && preview.isNotBlank() && preview != body, onClick = { apply(preview) }) {
                Text("确认应用")
            }
        }
        return
    }
    val visible = remember(diff, onlyChanges) { if (onlyChanges) diff.changes else diff.rows.indices.toList() }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Caption(if (diff.changes.isEmpty()) "段落内容相同，沿用当前排版。" else "共 ${diff.changes.size} 处差异。未选的段落保留原稿，删除需逐段勾选。")
            if (diff.changes.isNotEmpty()) {
                TextButton(onClick = { onlyChanges = !onlyChanges }) { Text(if (onlyChanges) "查看全文" else "只看差异") }
                Row {
                    TextButton(
                        onClick = {
                            diff.changes.forEach { if (diff.rows[it].suggestion != null) accepted[it] = true }
                        }
                    ) {
                        Text("采用增改")
                    }
                    TextButton(enabled = accepted.isNotEmpty(), onClick = { accepted.clear() }) { Text("全部保留原稿") }
                }
            }
        }
        items(visible, key = { it }) { index ->
            val row = diff.rows[index]
            val selected = index in accepted
            val original = row.original
            val proposed = row.suggestion
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (original != null) {
                    Caption("原稿第 ${original.number} 段" + if (!row.changed) " · 未改动" else "")
                    Text(
                        original.text,
                        lineHeight = 25.sp,
                        fontFamily = LocalWritingFont.current,
                        color = if (selected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (row.changed) {
                    if (proposed != null) {
                        Column(
                            Modifier.fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    MaterialTheme.shapes.medium,
                                )
                                .padding(12.dp)
                        ) {
                            Text(
                                (if (historical) "旧稿" else "修稿") + "第 ${proposed.number} 段",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Text(
                                proposed.text,
                                lineHeight = 25.sp,
                                fontFamily = LocalWritingFont.current,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    val action =
                        when {
                            proposed == null -> "删除原稿第 ${original!!.number} 段"
                            original == null -> "插入此段"
                            else -> "替换原稿第 ${original.number} 段"
                        }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(selected, role = Role.Checkbox) {
                            if (it) accepted[index] = true else accepted.remove(index)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(selected, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            action,
                            color =
                                if (proposed == null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            FormRule()
        }
    }
    if (diff.changes.isNotEmpty()) {
        InkButton(
            onClick = { onPreview(diff.preview(accepted.keys)) },
            enabled = accepted.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("预览合稿（${accepted.size}）")
        }
    }
}
