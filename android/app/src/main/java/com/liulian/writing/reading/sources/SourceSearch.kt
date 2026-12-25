package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun ResultCover(title: String, url: String, modifier: Modifier) {
    if (url.isNotBlank()) RemoteStudyCover(title, url, modifier)
    else {
        val colors = MaterialTheme.colorScheme
        Row(modifier.background(colors.primaryContainer)) {
            Spacer(Modifier.width(4.dp).fillMaxHeight().background(colors.primary.copy(alpha = .32f)))
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Icon(InkIcon.BookOpen, null, Modifier.size(24.dp), colors.onPrimaryContainer)
            }
        }
    }
}

internal fun LazyListScope.onlineBooks(session: StudySession, enabled: Boolean) {
    val active = session.catalog.active
    val lookup = session.lookup
    val rows = lookup.rows
    if (active.isEmpty()) {
        item {
            Column(Modifier.padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = PaperSpace.fields) {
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
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            session.rankedSearch?.let { Secondary("仅显示《${it.title}》中作者为「${it.author}」的版本。") }
            InkSearch(session.query, {
                lookup.clear()
                session.rankedSearch = null
                session.query = it.take(80)
                session.error = ""
            }, "书名或作者", enabled = enabled, submit = {
                focus.clearFocus()
                session.search()
            })
            if (lookup.progress.isEmpty() && lookup.message.isBlank()) {
                Secondary(if (active.size == 1) "搜索范围：${active.single().label}" else "关键词将发送到 ${active.size} 个已启用的书源。")
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${rows.size} 本", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.tertiary)
                    val hint = if (lookup.running) "已查 ${lookup.progress}" else lookup.message.ifBlank { "已查 ${lookup.progress}" }
                    Secondary(hint, Modifier.weight(1f).padding(start = 12.dp))
                    if (lookup.running) TextButton(lookup::stop) { Text("停止") }
                }
            }
        }
    }
    items(rows, key = { it.key }) { work ->
        val hit = work.best.hit
        val colors = MaterialTheme.colorScheme
        val cover = work.editions.firstOrNull { it.hit.coverUrl.isNotBlank() }?.hit?.coverUrl.orEmpty()
        val author = hit.detail.ifBlank { "作者未注明" }
        Column(Modifier.fillMaxWidth().clickable(enabled, onClickLabel = "查看作品详情", role = Role.Button) {
            lookup.show(work.key)
        }) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ResultCover(hit.title, cover, Modifier.size(58.dp, 80.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(hit.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Secondary(author, lines = 1)
                    Text("${work.sourceCount} 个书源  ·  ${work.best.status}", style = MaterialTheme.typography.bodySmall,
                        color = if (work.best.priority == 0) colors.tertiary else colors.onSurfaceVariant)
                }
                Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
            FormRule()
        }
    }
    if (!lookup.running && lookup.more.isNotBlank()) item {
        LineButton({ lookup.next() }, enabled = enabled) { Text(lookup.more) }
    }
}

@Composable
internal fun SearchBookDetail(session: StudySession, work: SearchWork, enabled: Boolean) {
    val lookup = session.lookup
    val reader = session.reader
    val selected = work.editions.find { it.hit.url == lookup.chosenUrl } ?: work.best
    val hit = selected.hit
    val saved = reader.books.find { it.hit.storageKey == hit.storageKey }
    val available = reader.ready && enabled
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ResultCover(hit.title, hit.coverUrl, Modifier.size(88.dp, 122.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(hit.title, style = MaterialTheme.typography.titleLarge)
                    Secondary(hit.detail.ifBlank { "作者未注明" })
                    Secondary(hit.source.label, lines = 2)
                    Text(selected.status, color = colors.tertiary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item {
            if (hit.source.searchOnly) {
                Secondary("这个书源只提供搜索链接。可在下方选择其他版本。")
                LineButton({ context.copyPlainText(hit.url, "已复制链接") }, Modifier.fillMaxWidth()) { Text("复制链接") }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InkButton({
                        lookup.choose(hit)
                        reader.open(hit, resume = saved?.titles?.isNotEmpty() == true)
                    }, Modifier.fillMaxWidth(), available) {
                        Text(when {
                            saved?.complete == true -> "离线阅读"
                            saved?.titles?.isNotEmpty() == true -> "继续阅读"
                            else -> "在线阅读"
                        })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        LineButton({
                            if (saved == null) {
                                lookup.choose(hit)
                                reader.add(hit)
                            } else {
                                lookup.show(null)
                                session.tab = 2
                            }
                        }, Modifier.weight(1f), available) { Text(if (saved == null) "加入书架" else "已在书架") }
                        LineButton({
                            lookup.choose(hit)
                            reader.download(hit)
                        }, Modifier.weight(1f), available && saved?.complete != true) {
                            Text(saved?.downloadLabel() ?: "下载整书")
                        }
                    }
                    Secondary("仅下载有权使用的作品。")
                }
            }
        }
        if (hit.intro.isNotBlank()) item { BookIntroduction(hit.intro) }
        item {
            StudyCaption("选择书源（${work.sourceCount}）")
            if (lookup.running) Secondary("仍在搜索，已查 ${lookup.progress}")
        }
        items(work.editions, key = { it.hit.url }) { edition ->
            val version = edition.hit
            val checked = selected.hit.url == version.url
            Row(Modifier.fillMaxWidth().selectable(checked, enabled, Role.RadioButton) { lookup.choose(version) }
                .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(checked, onClick = null, enabled = enabled)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(version.source.label, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Secondary("${version.detail.ifBlank { "作者未注明" }} · ${edition.status}", lines = 2)
                }
            }
        }
    }
}
