package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 用最新书库核对作品和章节而不改变当前作品或净增字数 */
internal fun Library.updateRecycled(bookId: String, chapterId: String?, purge: Boolean): Library {
    val target = books.singleOrNull { it.id == bookId } ?: return this
    val updated =
        if (chapterId == null) {
            if (!target.trash) return this
            if (purge) return copy(books = books - target)
            target.copy(trash = false)
        } else {
            if (target.trash || target.removed.none { it.chapter.id == chapterId }) return this
            val session = EditorSession(target) {}
            if (purge) session.purge(chapterId) else session.restore(chapterId)
            session.book
        }
    return copy(books = books.map { if (it.id == bookId) updated else it })
}

private data class BinItem(val bookId: String, val bookName: String, val chapter: Chapter?, val detail: String) {
    val title
        get() = chapter?.title ?: bookName
}

@Composable
internal fun RecycleBin(vm: Notebook, back: () -> Unit) {
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<BinItem?>(null) }
    val clear = {
        search = false
        query = ""
    }
    BackHandler(search, onBack = clear)
    val colors = MaterialTheme.colorScheme
    val books = vm.library.books
    val entries =
        remember(books, query) {
            val term = query.trim()
            val chapters =
                books
                    .filterNot { it.trash }
                    .flatMap { b ->
                        b.removed
                            .filter { b.title.contains(term, true) || it.chapter.title.contains(term, true) }
                            .map {
                                BinItem(b.id, b.title, it.chapter, "《${b.title}》  ·  原第 ${it.position + 1} 章")
                            }
                    }
            val works =
                books
                    .filter { it.trash && (it.title.contains(term, true) || it.folder.contains(term, true)) }
                    .map {
                        BinItem(
                            it.id,
                            it.title,
                            null,
                            "${it.chapters.size} 章" +
                                if (it.removed.isEmpty()) "" else "  ·  含 ${it.removed.size} 个已回收章节",
                        )
                    }
            chapters + works
        }
    fun update(item: BinItem, purge: Boolean) {
        if (vm.busy) return vm.notify("请先停止生成")
        val library = vm.library
        val next = library.updateRecycled(item.bookId, item.chapter?.id, purge)
        if (next === library) return vm.notify("内容已变更，请重新选择")
        vm.save(next, true)
        vm.notify(
            when {
                purge -> "已彻底删除"
                item.chapter != null -> "已恢复到《${item.bookName}》"
                else -> "作品已恢复到书架"
            }
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().imePadding().padding(horizontal = 18.dp)) {
            HomeHeader("回收站", if (search) clear else back) {
                if (!search) MistIcon(InkIcon.Search, "搜索回收站") { search = true }
            }
            if (search) FormRule(Modifier.padding(bottom = PaperSpace.inline))
            if (search) InkSearch(query, { query = it }, "搜索章节、书名或分组", Modifier.fillMaxWidth())
            if (vm.busy) Text("生成中，停止后可恢复或删除", color = colors.onSurfaceVariant)
            if (entries.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(InkIcon.Trash, null, Modifier.size(32.dp), colors.onSurfaceVariant)
                    Text(
                        if (query.isBlank()) "回收站是空的" else "没有匹配的章节或作品",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (query.isBlank())
                        Text("左滑目录章节可回收", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(entries, key = { "${it.bookId.length}:${it.bookId}:${it.chapter?.id ?: "book"}" }) { item ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(top = 16.dp)) {
                        Text(
                            if (item.chapter == null) "作品" else "章节",
                            color = colors.tertiary,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            item.title,
                            Modifier.padding(vertical = 4.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            item.detail,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                            TextButton({ update(item, false) }, enabled = !vm.busy) {
                                Icon(InkIcon.ArchiveRestore, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("恢复")
                            }
                            TextButton(
                                { deleting = item },
                                enabled = !vm.busy,
                                colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                            ) {
                                Text("彻底删除")
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                }
            }
        }
    }
    deleting?.let { item ->
        Confirm(
            "彻底删除「${item.title.take(48)}」？",
            if (item.chapter == null) "作品中的所有章节、已回收章节、资料和对话将永久删除，无法恢复。"
            else "《${item.bookName}》中本章的正文、版本、批注及关联规划将永久删除，无法恢复。",
            { deleting = null },
        ) {
            deleting = null
            update(item, true)
        }
    }
}
