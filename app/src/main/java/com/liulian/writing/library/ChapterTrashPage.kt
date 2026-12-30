package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val chapterTrashTime = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss", Locale.ROOT)

@Composable
internal fun ChapterTrashPage(vm: Notebook, back: () -> Unit) {
    val book = vm.book
    val bin = book.removed
    val colors = MaterialTheme.colorScheme
    val enabled = !vm.busy && !book.trash
    var deleting by remember(book.id, bin, enabled) { mutableStateOf<RemovedChapter?>(null) }
    var clearing by remember(book.id, bin, enabled) { mutableStateOf(false) }

    fun update(message: String, change: (Book) -> Book): Boolean {
        if (vm.busy) {
            vm.notify("请先停止生成")
            return false
        }
        val library = vm.library
        val current = library.book
        val next = if (current.id == book.id && !current.trash) change(current) else current
        if (next === current) {
            vm.notify("回收站已变更，请重新选择")
            return false
        }
        vm.save(library.select(next), true)
        vm.notify(message)
        return true
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            HomeHeader("章节回收站", back) {
                TextButton(
                    onClick = { clearing = true },
                    enabled = enabled && bin.isNotEmpty(),
                    modifier = Modifier.semantics { contentDescription = "全部删除" },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                ) { Text("清空") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = colors.onSurfaceVariant)) {
                    Text(book.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("共 ${bin.size} 章", Modifier.padding(start = 12.dp))
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            if (vm.busy) Text("生成中，停止后可恢复或删除", Modifier.padding(8.dp), color = colors.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
                if (bin.isEmpty()) item {
                    Column(Modifier.fillMaxWidth().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(InkIcon.Trash, null, Modifier.size(32.dp), colors.onSurfaceVariant)
                        Text("暂无删除的章节", Modifier.padding(12.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
                items(bin, key = { it.chapter.id }) { entry ->
                    TrashedChapterRow(
                        entry,
                        enabled,
                        restore = {
                            val restored = update("已恢复章节") {
                                if (entry in it.removed) it.restoreChapter(entry.chapter.id) else it
                            }
                            if (restored) back()
                        },
                        delete = { deleting = entry },
                    )
                }
            }
        }
    }
    val warning = "正文、版本、批注和章节专属资料将永久删除，全书资料保留。"
    deleting?.let { entry ->
        val title = entry.chapter.title.ifBlank { "未命名章节" }
        Confirm("永久删除「${title.take(48)}」？", warning, { deleting = null }) {
            deleting = null
            update("已永久删除章节") { it.purgeChapters(bin, entry.chapter.id) }
        }
    }
    if (clearing) {
        Confirm("删除回收站中的全部 ${bin.size} 章？", warning, { clearing = false }) {
            clearing = false
            update("已清空章节回收站") { it.purgeChapters(bin) }
        }
    }
}

@Composable
private fun TrashedChapterRow(entry: RemovedChapter, enabled: Boolean, restore: () -> Unit, delete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = entry.chapter.title.ifBlank { "未命名章节" }
    val count = remember(entry.chapter.body) { entry.chapter.body.editorCount() }
    val time = if (entry.trashedAt > 0L) {
        chapterTrashTime.format(Instant.ofEpochMilli(entry.trashedAt).atZone(ZoneId.systemDefault()))
    } else "未记录"
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = restore,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = "恢复$title" },
            ) {
                Text("恢复")
            }
            Spacer(Modifier.width(8.dp))
            NavIcon(InkIcon.Trash2, "永久删除$title", enabled, delete)
        }
        ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(color = colors.onSurfaceVariant)) {
            Text("章节字数：${count}字")
            Text("回收时间：$time", Modifier.padding(top = 4.dp))
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}
