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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.*

@Composable
internal fun ReadingStatusBar() {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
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
    InkAlert(
        onDismissRequest = close,
        title = { Text("书籍目录") },
        scrollBody = false,
        text = {
            LazyColumn(state = list) {
                itemsIndexed(book.titles) { i, title ->
                    val current = i == book.position
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { choose(i) }
                            .heightIn(min = 48.dp)
                            .semantics { selected = current },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium)
                        Text(title.ifBlank { "正文" }, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                        if (current) Icon(InkIcon.Bookmark, "当前章节", Modifier.size(18.dp))
                        else if (book.online?.offline?.contains(i) == true)
                            Text("已离线", style = MaterialTheme.typography.labelSmall)
                    }
                    FormRule()
                }
            }
        },
        confirmButton = { TextButton(close) { Text("继续阅读") } },
    )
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
        feedback = "正在查找同名、同作者的版本…"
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
                        failed == sources.size -> "书源都未响应，请稍后重试。"
                        results.isEmpty() && saved.isEmpty() -> "没找到书名和作者都一致的版本，请核对后重试。"
                        failed > 0 -> "有 $failed 个书源未响应。"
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
                            label = { Text("请填写原书作者以核对版本") },
                            singleLine = true,
                        )
                    } else Text("作者：${book.author}")
                }
                if (sources.isNotEmpty())
                    item {
                        Text("只向 ${sources.size} 个启用的书源发送书名，原书和进度保留。")
                        LineButton(::search, Modifier.fillMaxWidth(), enabled = canSearch) { Text("查找其他书源") }
                    }
                else if (choices.isEmpty()) item { Text("没有其他可读书源，请先在书源管理中添加或启用。") }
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
