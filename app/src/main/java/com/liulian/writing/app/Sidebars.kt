package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch

internal enum class Sidebar {
    Conversations,
    Chapters,
}

@Composable
internal fun WritingDrawer(
    vm: Notebook,
    page: Page,
    open: (Page) -> Unit,
    content: @Composable ((Sidebar) -> Unit) -> Unit,
) {
    val state = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val default = if (page == Page.Chat) Sidebar.Conversations else Sidebar.Chapters
    var side by rememberSaveable(page) { mutableStateOf(default) }
    val show: (Sidebar) -> Unit = {
        side = it
        focus.clearFocus()
        scope.launch { state.open() }
    }
    val close: () -> Unit = { scope.launch { state.close() } }
    // 慢慢滑动时侧栏已经露出但系统可能仍判定它处于关闭状态
    // 只要侧栏边缘进入屏幕就显示内容
    var drawerWidth by remember { mutableIntStateOf(0) }
    val visible by
        remember(state) {
            derivedStateOf {
                state.isOpen ||
                    state.targetValue == DrawerValue.Open ||
                    state.isAnimationRunning ||
                    (drawerWidth > 0 && state.currentOffset > -drawerWidth + .5f)
            }
        }
    LaunchedEffect(visible, page) {
        if (visible) focus.clearFocus() else side = default
    }
    ModalNavigationDrawer(
        drawerState = state,
        gesturesEnabled = visible || page == Page.Chat || page == Page.Editor || page == Page.Catalog,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.widthIn(max = 368.dp).fillMaxWidth(.86f).onSizeChanged { drawerWidth = it.width },
                drawerShape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp),
                drawerContainerColor = MaterialTheme.colorScheme.surface,
            ) {
                if (visible)
                    key(vm.book.id, side) {
                        if (side == Sidebar.Conversations)
                            ConversationList(vm, close) {
                                close()
                                if (page != Page.Chat) open(Page.Chat)
                            }
                        else
                            EditorChapters(
                                vm.book, EditorSession(vm.book, vm::edit), close, vm.busy,
                                openTrash = { close(); open(Page.ChapterTrash) },
                                openPlans = { close(); open(Page.ChapterPlans) },
                            ) {
                                close()
                                if (page == Page.Catalog) open(Page.Editor)
                            }
                    }
            }
        },
    ) {
        if (!visible && page == Page.Editor) WritingClock(vm)
        Box(Modifier.fillMaxSize().then(if (visible) Modifier.clearAndSetSemantics {} else Modifier)) { content(show) }
    }
    BackHandler(enabled = visible, onBack = close)
}

@Composable
private fun ConversationList(vm: Notebook, close: () -> Unit, choose: () -> Unit) {
    val book = vm.book
    val c = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Chat?>(null) }
    val cards = vm.cards
    val results =
        remember(book.chats, cards, query) {
            val matchingIds = cards.filter { it.title.contains(query, true) }.mapTo(hashSetOf()) { it.id }
            book.chats.filter { chat ->
                query.isBlank() ||
                    chat.draft.contains(query, true) ||
                    chat.cardIds.any { it in matchingIds } ||
                    chat.messages.any { m ->
                        m.text.contains(query, true) || m.cardLabels.any { it.contains(query, true) }
                    }
            }
        }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        PaperHeader(actions = { EditorIcon(InkIcon.X, "关闭对话侧栏", click = close) }) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("本书对话", style = MaterialTheme.typography.titleLarge)
                Text(
                    book.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        PaperField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            leadingIcon = { Icon(InkIcon.Search, null) },
            singleLine = true,
            placeholder = { Text("搜索本书对话") },
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                CreateButton(
                    "开始新对话",
                    {
                        vm.newChat()
                        choose()
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !vm.busy,
                )
                Text(
                    if (vm.busy) "生成中，停止后可切换" else "最近对话  ${results.size}",
                    Modifier.padding(10.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onSurfaceVariant,
                )
            }
            if (results.isEmpty()) item { Text("没有匹配的对话", Modifier.padding(10.dp)) }
            items(results, key = { it.id }) { chat ->
                val active = chat.id == book.chat.id
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f)
                            .selectable(active, enabled = !vm.busy, role = Role.Button) {
                                vm.edit(vm.book.withChat(chat))
                                choose()
                            }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(InkIcon.MessageCircle, null, Modifier.size(18.dp), c.onSurfaceVariant)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(
                                chat.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (active) c.tertiary else c.onSurface,
                            )
                            val subtitle =
                                when {
                                    chat.cardIds.isNotEmpty() ->
                                        "草稿 · " + cards.resolve(chat.cardIds).joinToString("、") { it.title }
                                    chat.hasDraft -> "草稿"
                                    else -> "${chat.messages.size} 条消息"
                                }
                            Text(
                                subtitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSurfaceVariant,
                            )
                        }
                    }
                    EditorIcon(InkIcon.Trash, "删除对话：${chat.title}", !vm.busy) { deleting = chat }
                }
            }
        }
    }
    deleting?.let { target ->
        Confirm("删除这段对话？", "「${target.title}」不会再出现在历史里，已写入作品的内容不受影响。", { deleting = null }) {
            if (!vm.busy)
                vm.edit(vm.book.copy(chats = vm.book.chats.filterNot { it.id == target.id }.ifEmpty { listOf(Chat()) }))
            deleting = null
        }
    }
}
