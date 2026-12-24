package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ShelfThumbnail(book: Book) {
    Box(Modifier.size(39.dp, 52.dp).clip(MaterialTheme.shapes.extraSmall).clearAndSetSemantics {}) {
        BindingArt(book.cover, book.coverImage, book.title)
    }
}

internal fun Book.sameChat(other: Book) = id == other.id && chat.id == other.chat.id

internal fun Library.chatBooks(query: String): List<Book> {
    val term = query.trim()
    return books.filter { !it.trash && (it.title.contains(term, true) || it.folder.contains(term, true)) }
}

/** 点击时按标识从最新书架找书而不用显示列表时的旧副本 */
internal fun Library.selectChatBook(id: String, busy: Boolean): Library {
    if (busy || id == book.id) return this
    val target = books.firstOrNull { it.id == id && !it.trash } ?: return this
    return select(target)
}

@Composable
internal fun ChatBookPicker(vm: Notebook, modifier: Modifier = Modifier) {
    val book = vm.book
    val chat = book.chat
    val busy = vm.busy
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val title = book.title.ifBlank { "未命名作品" }
    var choosing by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .semantics {
                heading()
                contentDescription = "切换作品"
                stateDescription = if (busy) "《$title》正在生成，暂不能切换" else "当前作品《$title》"
            }
            .clickable(enabled = !busy, role = Role.Button) {
                focus.clearFocus()
                if (!vm.busy) choosing = true
            }
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.Start) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    busy -> "正在生成…"
                    chat.messages.isEmpty() -> "新对话"
                    else -> chat.title
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            if (busy) InkIcon.Lock else InkIcon.ChevronDown,
            null,
            Modifier.size(18.dp),
            tint = colors.onSurfaceVariant,
        )
    }
    if (choosing && !busy) {
        ChatBookSheet(vm.library, { choosing = false }) { id ->
            choosing = false
            val library = vm.library
            if (library.book.id == book.id) {
                val next = library.selectChatBook(id, vm.busy)
                if (next !== library) vm.save(next, now = true)
            }
        }
    }
    if (choosing && busy) LaunchedEffect(Unit) { choosing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatBookSheet(library: Library, close: () -> Unit, shelfOnly: Boolean = false, select: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val results =
        remember(library.books, query, shelfOnly) { library.chatBooks(query).filter { !shelfOnly || it.onShelf } }
    val list = rememberLazyListState()
    fun search(value: String) {
        query = value
        list.requestScrollToItem(0)
    }
    InkSheet(close) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭选书") } }) {
                Text("选择书架作品", style = MaterialTheme.typography.titleLarge)
            }
            InkSearch(query, ::search, "搜索书名或分组", Modifier.fillMaxWidth().padding(vertical = 8.dp))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(),
                state = list,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (results.isEmpty())
                    item {
                        Text(
                            if (query.isBlank()) "书架暂无作品，请先新建或恢复作品" else "没有匹配的作品，请换个关键词",
                            Modifier.padding(16.dp),
                            color = colors.onSurfaceVariant,
                        )
                    }
                items(results, key = { it.id }) { book ->
                    val active = book.id == library.book.id
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .selectable(active, role = Role.RadioButton) { select(book.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ShelfThumbnail(book)
                        Column(Modifier.weight(1f)) {
                            Text(
                                book.title.ifBlank { "未命名作品" },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (active) colors.tertiary else colors.onSurface,
                            )
                            val folder = if (book.folder.isBlank()) "" else "${book.folder} · "
                            Text(
                                folder + book.chapter.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
