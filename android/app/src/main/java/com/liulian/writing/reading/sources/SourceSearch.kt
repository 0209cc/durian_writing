package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal suspend fun searchTogether(
    sources: List<StudySource>,
    query: String,
    fetch: suspend (StudySource, String) -> List<StudyHit> = ::searchStudyBooks,
    emit: (StudySource, List<StudyHit>?) -> Unit,
) = coroutineScope {
    val gates = Semaphore(6)
    sources.searchableSources().forEach { source ->
        launch {
            val batch = gates.withPermit {
                try {
                    withTimeoutOrNull(16000) { fetch(source, query) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            ensureActive()
            emit(source, batch)
        }
    }
}

internal fun StudySession.findText(book: RankedBook) {
    rankedSearch = book
    query = book.title
    results = emptyList()
    searchPages = null
    tab = 0
    error = ""
    if (catalog.sources.any { it.enabled }) search()
}

internal suspend fun StudySession.searchAll() {
    val active = catalog.sources.searchableSources()
    if (query.isBlank() || active.isEmpty()) throw StudyError("请启用书源并输入关键词")
    if (query.trim().length > 80) throw StudyError("关键词最多 80 字")
    val pages = StudySearchPages(active, query, rankedSearch)
    searchPages = pages
    loadSearchPage(pages)
}

private fun StudySession.currentPages() = searchPages?.takeIf {
    it.term == query && it.ranked == rankedSearch && it.sources == catalog.sources.searchableSources()
}

private suspend fun StudySession.loadSearchPage(pages: StudySearchPages) {
    if (currentPages() !== pages) return
    val pending = pages.pending
    val failed = mutableListOf<String>()
    var done = 0
    searchTogether(
        pending.keys.toList(),
        pages.term,
        { source, term ->
            searchStudyPage(source, term, pending.getValue(source))
        },
    ) { source, batch ->
        if (batch == null) failed += source.label
        else {
            pages.accept(source, batch)
            results = pages.results()
        }
        status = "已检索 ${++done}/${pending.size} 个书源 · ${results.size} 条结果"
    }
    error =
        when {
            failed.isNotEmpty() ->
                "${failed.size} 个书源未响应或规则不匹配：" + failed.take(3).joinToString("、") + if (failed.size > 3) "等" else ""
            rankedSearch != null && results.isEmpty() && pages.pending.isNotEmpty() -> "本页没有书名和作者都一致的版本，可继续加载。"
            rankedSearch != null && results.isEmpty() -> "未找到书名和作者都一致的版本。请在番茄原页核对，或换书源再试。"
            results.isEmpty() -> "未找到作品，请换个关键词"
            else -> ""
        }
}

internal fun LazyListScope.onlineBooks(session: StudySession, enabled: Boolean) {
    val active = session.catalog.sources.searchableSources()
    val pages = session.currentPages()
    if (active.isEmpty()) {
        item {
            Column(
                Modifier.padding(top = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = PaperSpace.fields,
            ) {
                Icon(InkIcon.BookOpen, null, Modifier.size(36.dp), MaterialTheme.colorScheme.tertiary)
                val empty = session.catalog.sources.isEmpty()
                Text(if (empty) "还没有书源" else "书源均已停用", style = MaterialTheme.typography.titleLarge)
                InkButton({ session.catalog.managing = true }, enabled = enabled, compact = true) {
                    Text(if (empty) "添加或导入" else "启用书源")
                }
            }
        }
        return
    }
    item {
        val focus = LocalFocusManager.current
        Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
            StudyCaption("全部启用书源 · ${active.size}")
            if (active.size == 1) Text(active.single().label, style = MaterialTheme.typography.titleMedium)
            session.rankedSearch?.let { Secondary("仅显示与《${it.title}》和作者「${it.author}」一致的结果。正文由书源提供，请先核对目录。") }
            InkSearch(
                session.query,
                {
                    session.rankedSearch = null
                    session.query = it.take(80)
                    session.results = emptyList()
                    session.searchPages = null
                    session.error = ""
                },
                "书名或作者",
                enabled = enabled,
                submit = {
                    focus.clearFocus()
                    session.search()
                },
            )
            Secondary(
                if (session.results.isEmpty()) "关键词将发送至所有启用的站点。可在书源管理中停用。"
                else "${session.results.size} 条结果 · 仅下载有权使用的作品"
            )
        }
    }
    items(session.results, key = { it.url }) { primary ->
        val versions = pages?.versions(primary) ?: listOf(primary)
        var selected by remember(primary) { mutableStateOf(primary) }
        val hit = selected.takeIf { it in versions } ?: primary
        val context = LocalContext.current
        var copyMessage by remember(hit) { mutableStateOf("") }
        if (copyMessage.isNotEmpty())
            LaunchedEffect(copyMessage) {
                delay(2000)
                copyMessage = ""
            }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = PaperSpace.actions,
        ) {
            RemoteStudyCover(hit.title, hit.coverUrl)
            Column(Modifier.weight(1f)) {
                Text(hit.title, style = MaterialTheme.typography.titleMedium)
                Secondary(listOf(hit.detail, hit.source.label).filter(String::isNotBlank).joinToString(" · "))
                if (hit.intro.isNotBlank())
                    Text(
                        hit.intro,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
            if (hit.source.searchOnly)
                TextButton({
                    context.copyPlainText(hit.url, "已复制") { copyMessage = if (it == "已复制") it else "复制失败" }
                }) {
                    Text(copyMessage.ifEmpty { "复制链接" }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
        }
        if (versions.size > 1) {
            var choosing by remember { mutableStateOf(false) }
            Box {
                TextButton({ choosing = true }, enabled = enabled) { Text("切换书源（${versions.size}）") }
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    versions.forEach { version ->
                        DropdownMenuItem(
                            text = { Text(version.source.label + if (version.source.searchOnly) " · 仅搜索" else "") },
                            onClick = {
                                selected = version
                                choosing = false
                            },
                        )
                    }
                }
            }
        }
        if (!hit.source.searchOnly) {
            val reader = session.reader
            val saved = reader.books.find { it.hit.storageKey == hit.storageKey }
            val ready = enabled && reader.ready
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton({ if (saved == null) reader.add(hit) else session.tab = 2 }, enabled = ready) {
                    Text(if (saved == null) "加入书架" else "已在书架")
                }
                TextButton({ reader.open(hit) }, enabled = ready) {
                    Text(if (saved?.complete == true) "离线阅读" else "在线阅读")
                }
                LineButton({ reader.download(hit) }, enabled = ready && saved?.complete != true) {
                    Text(saved?.downloadLabel() ?: "下载整书")
                }
            }
        }
        FormRule()
    }
    if (pages != null && enabled && pages.pending.isNotEmpty())
        item {
            LineButton({ session.work("正在加载搜索结果") { session.loadSearchPage(pages) } }) {
                Text(if (pages.pending.values.all { it == 1 }) "重试未响应的书源" else "加载下一页")
            }
        }
}
