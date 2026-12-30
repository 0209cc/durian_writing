package com.liulian.writing

import androidx.activity.compose.LocalActivity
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.*

@Composable
internal fun ReadingStatusBar() {
    val view = LocalView.current
    val window = (view.parent as? DialogWindowProvider)?.window ?: LocalActivity.current?.window ?: return
    DisposableEffect(window, view) {
        val bars = WindowCompat.getInsetsController(window, view)
        val status = WindowInsetsCompat.Type.statusBars()
        val visible = ViewCompat.getRootWindowInsets(view)?.isVisible(status) != false
        val previous = bars.systemBarsBehavior
        // 只隐藏顶部状态栏，不改底部导航。退出正文时还原进入前的设置。
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(status)
        onDispose {
            bars.systemBarsBehavior = previous
            if (visible) bars.show(status)
        }
    }
}

@Composable
internal fun ReadingDirectory(book: ReadingVolume, close: () -> Unit, choose: (Int) -> Unit) {
    val list = rememberLazyListState(book.position)
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    InkSheet(close, showGrip = false) {
        // 底部弹层有独立窗口，保持正文的沉浸状态，不改宿主窗口的系统栏。
        val view = LocalView.current
        LaunchedEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            val bars = WindowCompat.getInsetsController(window, view)
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.statusBars())
        }
        Column(Modifier.fillMaxWidth().fillMaxHeight(.74f).safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "收起目录", role = Role.Button, onClick = close)
                    .heightIn(min = 52.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                Text(
                    book.title.ifBlank { "未命名书籍" },
                    Modifier.weight(1f),
                    color = colors.onSurfaceVariant,
                    style = type.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("共${book.titles.size}章", color = colors.onSurfaceVariant, style = type.bodySmall)
            }
            FormRule(Modifier.padding(horizontal = 20.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
                itemsIndexed(book.titles, key = { i, _ -> book.local?.chapters?.get(i)?.id ?: i }) { i, title ->
                    val current = i == book.position
                    val ink = if (current) colors.tertiary else colors.onSurface
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) { choose(i) }
                            .semantics { selected = current }
                            .heightIn(min = 60.dp)
                            .padding(horizontal = 28.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (title.headingSplit() == null) Text("第${i + 1}章", color = ink, style = type.titleMedium)
                        Text(
                            title.ifBlank { "正文" }.spacedHeading(),
                            Modifier.weight(1f),
                            color = ink,
                            style = type.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (book.online?.offline?.contains(i) == true)
                            Text("已离线", style = type.bodySmall, color = colors.onSurfaceVariant)
                        if (current) Icon(InkIcon.Check, "当前章节", Modifier.size(20.dp), tint = ink)
                    }
                    if (i < book.titles.lastIndex) FormRule(Modifier.padding(horizontal = 20.dp))
                }
            }
            FormRule()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 24.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(InkIcon.List, null, Modifier.size(20.dp), tint = colors.onSurface)
                Text("书籍目录", Modifier.weight(1f).semantics { heading() }, style = type.titleMedium)
                TextButton(close) { Text("继续阅读", style = type.titleSmall) }
            }
        }
    }
}

@Composable
internal fun ReadingSourcePicker(reader: StudyReader, book: ReadingVolume, enabled: Boolean, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var author by rememberSaveable { mutableStateOf(book.author) }
    val sources = remember(book) { reader.availableSources(book) }
    val saved = remember(book, author) { reader.alternatives(book, author) }
    var results by remember { mutableStateOf(emptyList<StudyHit>()) }
    val choices = remember(saved, results) { (saved + results).distinctBy { it.storageKey } }
    var chosen by remember { mutableStateOf<StudyHit?>(null) }
    var finding by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val canSearch = !finding && enabled && sources.isNotEmpty() && author.isNotBlank() && book.title.isNotBlank()
    fun search() {
        if (!canSearch) return
        focus.clearFocus()
        finding = true
        chosen = null
        results = emptyList()
        feedback = "正在查找同名同作者版本…"
        // 这里只发送书名，不上传本地正文，也不改动「在线找书」原来的搜索结果。
        scope.launch {
            try {
                var done = 0
                var failed = 0
                searchTogether(sources, book.title.take(80)) { _, hits ->
                    if (hits == null) failed++ else results = results + hits.filter { book.accepts(it, author) }
                    feedback = "已查找 ${++done}/${sources.size} 个书源"
                }
                feedback =
                    when {
                        failed == sources.size -> "书源均未响应，请重试"
                        results.isEmpty() && saved.isEmpty() -> "未找到同名同作者版本"
                        failed > 0 -> "$failed 个书源未响应"
                        else -> ""
                    }
            } finally {
                finding = false
            }
        }
    }
    InkAlert(
        onDismissRequest = close,
        title = { Text("换书源") },
        scrollBody = false,
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
                item {
                    Text("《${book.title}》", style = MaterialTheme.typography.titleMedium)
                    Text("当前：${book.online?.hit?.source?.label ?: "本地书"}")
                    if (book.author.isEmpty()) {
                        OutlinedTextField(
                            author,
                            {
                                author = it.take(90)
                                chosen = null
                                feedback = ""
                                results = emptyList()
                            },
                            Modifier.fillMaxWidth(),
                            enabled = !finding,
                            label = { Text("原书作者") },
                            singleLine = true,
                        )
                    } else Text("作者：${book.author}")
                }
                if (sources.isNotEmpty())
                    item {
                        Text("仅向 ${sources.size} 个书源发送书名，保留原书和进度。")
                        LineButton(::search, Modifier.fillMaxWidth(), enabled = canSearch) { Text("查找其他书源") }
                    }
                else if (choices.isEmpty()) item { Text("请在书源管理中添加或启用其他书源") }
                if (feedback.isNotBlank())
                    item {
                        Text(feedback, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                items(choices, key = { it.storageKey }) { hit ->
                    val selected = chosen == hit
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected, role = Role.RadioButton) { chosen = hit }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected, onClick = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(hit.source.label, style = MaterialTheme.typography.titleSmall)
                            Text("${hit.title} · ${hit.detail}")
                            Text(
                                hit.url,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                {
                    chosen?.let {
                        close()
                        reader.switchSource(book, author, it)
                    }
                },
                enabled = enabled && chosen != null && reader.ready,
            ) {
                Text("确认换源")
            }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}
