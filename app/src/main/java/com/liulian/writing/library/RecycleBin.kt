package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 用最新书库核对作品和章节而不改变当前作品或净增字数 */
internal fun Library.updateRecycled(bookId: String, chapterId: String?, purge: Boolean): Library {
    val target = books.singleOrNull { it.id == bookId } ?: return this
    val updated =
        if (chapterId == null) {
            if (!target.trash) return this
            if (purge) return copy(books = books - target)
            target.copy(trash = false, trashedAt = 0L)
        } else {
            if (target.trash || target.removed.none { it.chapter.id == chapterId }) return this
            val session = EditorSession(target) {}
            if (purge) session.purge(chapterId) else session.restore(chapterId)
            session.book
        }
    return copy(books = books.map { if (it.id == bookId) updated else it })
}

/** 只清除确认时看到的整本书。确认期间有作品移入或恢复时，需要重新确认。 */
internal fun Library.emptyBookBin(confirmed: List<Book>): Library {
    val (trashed, kept) = books.partition { it.trash }
    if (trashed.isEmpty() || kept.isEmpty() || trashed != confirmed) return this
    return copy(books = kept)
}

private val binTime = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss", Locale.ROOT)

@Composable
private fun RecycledBookRow(book: Book, enabled: Boolean, restore: () -> Unit, delete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val count = remember(book.chapters) { book.chapters.sumOf { it.body.editorCount().toLong() } }
    val time = if (book.trashedAt > 0) binTime.format(Instant.ofEpochMilli(book.trashedAt).atZone(ZoneId.systemDefault()))
        else "未记录"
    var menu by remember(book.trashedAt, enabled) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(6.dp))) {
            BindingArt(book.cover, book.coverImage, book.title)
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(
                book.title,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            ProvideTextStyle(MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant)) {
                Text("书籍字数：${count}字")
                Text("回收时间：$time", Modifier.padding(top = 3.dp))
            }
        }
        Box {
            NavIcon(InkIcon.Ellipsis, "${book.title}的更多操作", enabled) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("恢复") },
                    leadingIcon = { Icon(InkIcon.ArchiveRestore, null) },
                    onClick = {
                        menu = false
                        restore()
                    },
                )
                DropdownMenuItem(
                    text = { Text("彻底删除", color = colors.error) },
                    leadingIcon = { Icon(InkIcon.Trash, null, tint = colors.error) },
                    onClick = {
                        menu = false
                        delete()
                    },
                )
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
internal fun RecycleBin(vm: Notebook, back: () -> Unit) {
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Book?>(null) }
    var clearing by remember { mutableStateOf<List<Book>?>(null) }
    val clear = {
        search = false
        query = ""
    }
    BackHandler(search, onBack = clear)
    val colors = MaterialTheme.colorScheme
    val books = vm.library.books
    val bin = remember(books) { books.filter { it.trash } }
    val entries = remember(bin, query) {
        val term = query.trim()
        bin.filter { it.title.contains(term, true) || it.folder.contains(term, true) }.sortedByDescending { it.trashedAt }
    }
    fun update(message: String, change: (Library) -> Library) {
        if (vm.busy) return vm.notify("请先停止生成")
        val library = vm.library
        val next = change(library)
        if (next === library) return vm.notify("回收站已变更，请重新选择")
        vm.save(next, true)
        vm.notify(message)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
            HomeHeader("书籍回收站", if (search) clear else back) {
                if (!search) {
                    NavIcon(InkIcon.Search, "搜索回收站") { search = true }
                    NavIcon(InkIcon.Broom, "全部删除", bin.isNotEmpty() && !vm.busy) { clearing = bin }
                }
            }
            if (search) InkSearch(query, { query = it }, "搜索书名或分组", Modifier.fillMaxWidth())
            if (vm.busy) Text("生成中，停止后可恢复或删除", color = colors.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
                if (entries.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth().padding(top = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(InkIcon.Trash, null, Modifier.size(32.dp), colors.onSurfaceVariant)
                        Text(
                            if (query.isBlank()) "回收站是空的" else "没有匹配的书籍",
                            Modifier.padding(12.dp),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                items(entries, key = { it.id }) { book ->
                    RecycledBookRow(
                        book,
                        enabled = !vm.busy,
                        restore = { update("已恢复到书架") { it.updateRecycled(book.id, null, false) } },
                        delete = { deleting = book },
                    )
                }
            }
        }
    }
    val warning = "正文、已回收章节、资料和对话将永久删除。"
    deleting?.let { book ->
        Confirm("彻底删除《${book.title.take(48)}》？", warning, { deleting = null }) {
            deleting = null
            update("已彻底删除") { if (book in it.books) it.updateRecycled(book.id, null, true) else it }
        }
    }
    clearing?.let { snapshot ->
        Confirm("删除回收站中的全部 ${snapshot.size} 本书？", warning, { clearing = null }) {
            clearing = null
            update("已清空书籍回收站") { it.emptyBookBin(snapshot) }
        }
    }
}
