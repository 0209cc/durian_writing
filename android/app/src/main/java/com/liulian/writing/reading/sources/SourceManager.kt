package com.liulian.writing

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.*

internal class SourceCatalog {
    var sources by mutableStateOf(emptyList<StudySource>())
        private set

    val active by derivedStateOf { sources.searchableSources() }
    var current by mutableStateOf<StudySource?>(null)
        private set

    var managing by mutableStateOf(false)
    var original by mutableStateOf<StudySource?>(null)
    var edit by mutableStateOf<StudySource?>(null)
    var importing by mutableStateOf(false)
    var pasted by mutableStateOf("")
    var address by mutableStateOf(SOURCE_EXAMPLE)
    var summary by mutableStateOf<SourceBatch?>(null)
    var warning by mutableStateOf("")
    var loaded by mutableStateOf(false)
        private set

    var saving by mutableStateOf(false)

    private fun prefs(context: Context) = context.getSharedPreferences("study-sources", Context.MODE_PRIVATE)

    private fun store(context: Context) = File(context.applicationContext.filesDir, "study-sources.jsonl")

    fun load(context: Context) {
        if (loaded) return
        val db = prefs(context)
        try {
            val file = store(context)
            sources =
                if (file.exists()) {
                    file.bufferedReader().use { reader ->
                        reader.lineSequence().map { parseStudySource(org.json.JSONObject(it)) }.toList()
                    }
                } else db.getString("sources", null)?.takeIf { it.isNotEmpty() }?.let(::parseStudySources).orEmpty()
        } catch (_: Exception) {
            warning = "书源读取失败，请重新导入"
        }
        val selected = db.all["selected"] as? String
        current = sources.find { it.enabled && it.url == selected } ?: sources.firstOrNull { it.enabled }
        loaded = true
    }

    fun commit(context: Context, list: List<StudySource>, preferred: StudySource?) {
        if (list.distinctBy { it.url }.size != list.size) throw StudyError("书源地址重复")
        val selected = list.find { it.url == preferred?.url && it.enabled } ?: list.firstOrNull { it.enabled }
        val file = store(context)
        try {
            file.replaceReadingFile { tmp ->
                tmp.bufferedWriter().use { writer ->
                    for (source in list) writer.appendLine(source.json().toString())
                }
            }
        } catch (_: Exception) {
            throw StudyError("未能保存书源，请检查剩余空间")
        }
        prefs(context).edit().remove("sources").putString("selected", selected?.url).apply()
        sources = list
        current = selected
        loaded = true
    }
}

@Composable
internal fun SourceManager(s: StudySession) {
    val context = LocalContext.current.applicationContext
    val catalog = s.catalog
    val draft = catalog.edit
    val importing = catalog.importing
    val saving = catalog.saving
    var delete by remember { mutableStateOf<StudySource?>(null) }
    var expanded by remember { mutableStateOf(false) }
    fun back() {
        when {
            draft != null -> catalog.edit = null
            importing -> {
                catalog.importing = false
                catalog.pasted = ""
            }
            else -> {
                catalog.managing = false
                catalog.summary = null
            }
        }
        catalog.warning = ""
    }
    BackHandler { if (!saving) back() }
    fun save(
        next: List<StudySource>,
        pick: StudySource? = catalog.current,
        close: Boolean = false,
        batch: SourceBatch? = null,
    ) {
        if (catalog.saving) return
        catalog.saving = true
        s.viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { catalog.commit(context, next, pick) }
                s.lookup.clear()
                s.error = ""
                catalog.warning = ""
                catalog.summary = batch
                if (batch != null) expanded = false
                if (close) back()
            } catch (e: StudyError) {
                catalog.warning = e.message.orEmpty()
            } finally {
                catalog.saving = false
            }
        }
    }
    if (saving) {
        InkProgress(Modifier.fillMaxWidth())
        Text("正在保存书源…")
        return
    }
    val heading =
        when {
            importing -> "导入书源"
            draft == null -> "书源管理"
            catalog.original == null -> "新建书源"
            else -> "编辑书源"
        }
    HomeHeader(
        heading,
        ::back,
        actions = {
            if (draft != null)
                TextButton({
                    val normalized =
                        try {
                            parseStudySources(
                                    draft
                                        .copy(searchOnly = draft.searchOnly && draft.content.isBlank())
                                        .json()
                                        .toString()
                                )
                                .single()
                        } catch (e: StudyError) {
                            catalog.warning = e.message.orEmpty()
                            return@TextButton
                        }
                    val next = catalog.sources.filterNot { it == catalog.original } + normalized
                    save(
                        next,
                        if (catalog.current == catalog.original || catalog.original == null) normalized
                        else catalog.current,
                        true,
                    )
                }) {
                    Text("保存")
                }
        },
    )
    FormRule()
    if (catalog.warning.isNotEmpty())
        Text(
            catalog.warning,
            Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
    when {
        draft != null ->
            SourceForm(draft) {
                catalog.edit = it
                catalog.warning = ""
            }
        importing ->
            SourceImportPanel(catalog) { batch ->
                if (batch.additions.isNotEmpty()) save(catalog.sources + batch.additions, close = true, batch = batch)
                else {
                    back()
                    catalog.summary = batch
                    expanded = false
                }
            }
        else ->
            LazyColumn(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 16.dp),
                verticalArrangement = PaperSpace.fields,
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                        LineButton(
                            {
                                catalog.warning = ""
                                catalog.summary = null
                                catalog.importing = true
                            },
                            Modifier.weight(1f),
                        ) {
                            Text("导入书源")
                        }
                        InkButton(
                            {
                                catalog.original = null
                                catalog.edit = StudySource()
                            },
                            Modifier.weight(1f),
                        ) {
                            Text("新建书源")
                        }
                    }
                }
                catalog.summary?.let { result ->
                    item {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                result.summary,
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (result.duplicates > 0) Text("重复地址已保留本机规则", style = MaterialTheme.typography.bodySmall)
                            if (result.skipped.isNotEmpty())
                                TextButton({ expanded = !expanded }) {
                                    Text(if (expanded) "收起原因" else "查看跳过原因")
                                }
                        }
                    }
                    if (expanded)
                        items(result.skipped) { reason ->
                            Text(
                                reason,
                                Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                }
                items(catalog.sources, key = { it.url }) { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f)
                                .clickable(role = Role.Button, onClickLabel = "编辑书源") {
                                    catalog.original = row
                                    catalog.edit = row
                                }
                                .heightIn(min = 48.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                row.label,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                row.url,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (row.searchOnly)
                                Text(
                                    "仅搜索 · 可复制链接",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                        }
                        Switch(
                            row.enabled,
                            { on -> save(catalog.sources.map { if (it == row) row.copy(enabled = on) else it }) },
                            Modifier.semantics { contentDescription = "启用${row.label}" },
                        )
                        NavIcon(InkIcon.Trash, "删除${row.label}") { delete = row }
                    }
                    FormRule(Modifier.padding(top = 12.dp))
                }
            }
    }
    delete?.let { row ->
        InkAlert(
            onDismissRequest = { delete = null },
            title = { Text("删除书源？") },
            text = { Text(row.label) },
            confirmButton = {
                TextButton({
                    save(catalog.sources - row)
                    delete = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ delete = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun SourceForm(d: StudySource, change: (StudySource) -> Unit) {
    @Composable
    fun field(label: String, value: String, hint: String, update: (String) -> StudySource) {
        PaperField(
            value,
            { change(update(it.take(2048))) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(label) },
            placeholder = { Text(hint) },
        )
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
        verticalArrangement = PaperSpace.fields,
    ) {
        field("书源名称", d.label, "自定义名称") { d.copy(label = it) }
        field("站点地址", d.url, "https://…") { d.copy(url = it) }
        field("搜索地址", d.search, "/search?q={{key}}") { d.copy(search = it) }
        FormRule()
        Text("搜索规则", style = MaterialTheme.typography.titleMedium)
        field("结果列表", d.list, ".book 或 $.books[*]") { d.copy(list = it) }
        field("书名", d.name, "a@text 或 $.title") { d.copy(name = it) }
        field("作者（选填）", d.author, ".author@text 或 $.author") { d.copy(author = it) }
        field("书籍链接", d.link, "a@href 或 $.url") { d.copy(link = it) }
        field("封面（选填）", d.cover, "img@src 或 $.cover") { d.copy(cover = it) }
        field("详情页封面（选填）", d.detailCover, ".cover img@src") { d.copy(detailCover = it) }
        field("简介（选填）", d.intro, ".summary@text 或 $.intro") { d.copy(intro = it) }
        field("详情页简介（选填）", d.detailIntro, "#intro@text") { d.copy(detailIntro = it) }
        FormRule()
        Text("正文与目录", style = MaterialTheme.typography.titleMedium)
        field("正文规则", d.content, "#content 或 $.text，纯文本留空") { d.copy(content = it) }
        field("章节列表（单页留空）", d.toc, ".chapters a") { d.copy(toc = it) }
        if (d.toc.isNotBlank() || d.chapterName.isNotBlank() || d.chapterLink.isNotBlank()) {
            field("章名", d.chapterName, "text") { d.copy(chapterName = it) }
            field("章节链接", d.chapterLink, "href") { d.copy(chapterLink = it) }
            field("独立目录链接（选填）", d.tocUrl, ".catalog@href") { d.copy(tocUrl = it) }
            field("目录下一页（选填）", d.nextTocUrl, ".more@href") { d.copy(nextTocUrl = it) }
            field("章内下一页（选填）", d.nextContentUrl, ".next@href") { d.copy(nextContentUrl = it) }
        }
    }
}
