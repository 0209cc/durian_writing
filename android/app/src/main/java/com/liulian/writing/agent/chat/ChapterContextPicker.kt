package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun LinkedChapterBar(vm: Notebook, open: () -> Unit) {
    val book = vm.book
    val linked = remember(book.chapters, book.chat.chapterIds) { book.linkedChapters() }
    if (linked.isEmpty()) return
    val c = MaterialTheme.colorScheme
    val warning = if (linked.any { it.index > book.current }) " · 将发送后文" else ""
    Row(
        Modifier.widthIn(max = 620.dp)
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .background(c.primaryContainer, MaterialTheme.shapes.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(enabled = !vm.busy, role = Role.Button, onClickLabel = "修改关联章节", onClick = open)
                .padding(start = 12.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(InkIcon.BookOpen, null, Modifier.size(19.dp), c.onPrimaryContainer)
            Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                Text(
                    "已关联 ${linked.size} 章$warning",
                    style = MaterialTheme.typography.labelLarge,
                    color = c.onPrimaryContainer,
                )
                Text(
                    linked.joinToString("、") { it.value.title.ifBlank { "第 ${it.index + 1} 章" } },
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(InkIcon.ChevronDown, null, Modifier.size(16.dp), c.onPrimaryContainer)
        }
        IconButton({ vm.linkChapters(book, emptyList()) }, enabled = !vm.busy) {
            Icon(InkIcon.X, "清除关联章节", Modifier.size(19.dp), c.onPrimaryContainer)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterContextPicker(vm: Notebook, close: () -> Unit) {
    val book = vm.book
    val owner = rememberSaveable { listOf(book.id, book.chat.id, book.chapter.id) }
    if (vm.busy || owner != listOf(book.id, book.chat.id, book.chapter.id)) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val c = MaterialTheme.colorScheme
    var pending by rememberSaveable { mutableStateOf(book.chat.chapterIds) }
    val selected = remember(book.chapters, pending) { book.linkedChapters(pending).map { it.value.id } }
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    fun search(value: String) {
        query = value
        list.requestScrollToItem(0)
    }
    val matches =
        remember(book.chapters, query) {
            val term = query.trim()
            book.chapters.indices.filter { book.chapters[it].title.contains(term, true) || (it + 1).toString() == term }
        }
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "取消关联选择") } }) {
                Text("关联章节", style = MaterialTheme.typography.titleLarge)
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                state = list,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    Text(
                        "《${book.title}》 · 写入目标不变",
                        Modifier.padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "每轮按目录顺序发送所选正文，包括勾选的后文。超长内容会分批阅读并汇总，可能产生多次费用。",
                        Modifier.padding(8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant,
                    )
                }
                if (book.chapters.size > 8)
                    item {
                        PaperField(
                            query,
                            ::search,
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            singleLine = true,
                            label = { Text("搜索章名或序号") },
                            leadingIcon = { Icon(InkIcon.Search, null) },
                            trailingIcon =
                                if (query.isEmpty()) null
                                else {
                                    { IconButton({ search("") }) { Icon(InkIcon.X, "清空搜索") } }
                                },
                        )
                    }
                if (matches.isEmpty()) item { Text("没有匹配的章节", Modifier.padding(16.dp), color = c.onSurfaceVariant) }
                items(matches, key = { book.chapters[it].id }) { index ->
                    val chapter = book.chapters[index]
                    val checked = chapter.id in selected
                    val count = remember(chapter.body) { chapter.body.editorCount() }
                    val enabled = checked || count > 0 && selected.size < MAX_LINKED_CHAPTERS
                    val label =
                        when {
                            index == book.current -> " · 写作目标"
                            index > book.current -> " · 后文"
                            else -> ""
                        }
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(if (checked) c.primaryContainer else c.surface)
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { on ->
                                pending =
                                    if (on) (pending + chapter.id).distinct().take(MAX_LINKED_CHAPTERS)
                                    else pending - chapter.id
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            (index + 1).toString().padStart(2, '0'),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (checked) c.onPrimaryContainer else c.onSurfaceVariant,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                chapter.title.ifBlank { "未命名章节" },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (checked) c.onPrimaryContainer else c.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                (if (count == 0) "暂无正文" else "$count 字") + label,
                                color = if (checked) c.onPrimaryContainer else c.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton({ pending = emptyList() }, enabled = selected.isNotEmpty()) { Text("清空") }
                InkButton(
                    {
                        vm.linkChapters(book, selected)
                        close()
                    },
                    Modifier.weight(1f),
                    compact = true,
                ) {
                    Text("完成（${selected.size}/$MAX_LINKED_CHAPTERS）")
                }
            }
        }
    }
}
