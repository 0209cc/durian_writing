package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// 只有作者明确保存的副本才能交给地图编辑器打开且只交接一次
internal class AtlasArrival : ViewModel() {
    var savedId: String = ""
}

@Composable
internal fun AtlasPage(vm: Notebook, back: () -> Unit, open: (Page) -> Unit) {
    val owner = vm.book.id
    key(owner) { AtlasLibrary(vm, owner, back, open) }
}

@Composable
private fun AtlasLibrary(vm: Notebook, owner: String, back: () -> Unit, navigate: (Page) -> Unit) {
    val c = MaterialTheme.colorScheme
    val filesDir = LocalContext.current.filesDir
    val store = remember(owner) { AtlasStore(filesDir, owner) }
    val scope = rememberCoroutineScope()
    var shelf by remember { mutableStateOf<AtlasShelf?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    val arrival = viewModel<AtlasArrival>(key = "atlas-arrival:$owner")
    var active by rememberSaveable { mutableStateOf(arrival.savedId) }
    SideEffect { arrival.savedId = "" }
    var choosing by remember { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf("") }
    var generating by rememberSaveable { mutableStateOf(false) }
    var target by remember { mutableStateOf<AtlasMap?>(null) }
    LaunchedEffect(store, retry) {
        failure = ""
        try {
            shelf = withContext(atlasIO) { store.list() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failure = "图册读取失败，请检查存储空间。"
        }
    }
    fun replace(id: String, next: AtlasMap?) {
        val old = shelf ?: return
        shelf = old.copy(maps = listOfNotNull(next) + old.maps.filterNot { it.id == id })
    }
    fun change(id: String, next: AtlasMap?, open: Boolean = false) {
        if (busy) return
        busy = true
        failure = ""
        scope.launch {
            try {
                withContext(atlasIO) { if (next == null) store.remove(id) else store.save(next) }
                replace(id, next)
                panel = ""
                generating = false
                if (open) active = id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = "未能修改图册，请检查存储空间后重试。"
            } finally {
                busy = false
            }
        }
    }
    val map = shelf?.maps?.find { it.id == active }
    if (map != null) {
        key(map.id) {
            AtlasEditor(vm, store, map) { saved ->
                if (saved != null) replace(map.id, saved)
                active = ""
            }
        }
        return
    }
    BackHandler { if (!busy) back() }
    if (choosing && !vm.busy)
        ChatBookSheet(vm.library, { choosing = false }) { id ->
            choosing = false
            val library = vm.library
            val next = library.selectChatBook(id, vm.busy)
            if (next !== library) vm.save(next, now = true)
        }
    fun dismiss() {
        if (!busy) {
            panel = ""
            failure = ""
        }
    }
    if (generating && shelf != null)
        StudioGenerator(
            vm,
            navigate,
            {
                generating = false
                failure = ""
            },
            busy,
            failure,
        ) { draft ->
            val fresh = draft.copy(id = UUID.randomUUID().toString(), updated = System.currentTimeMillis())
            change(fresh.id, fresh, open = true)
        }
    val selected = target
    when (panel) {
        "new" -> AtlasDetails(null, busy, failure, ::dismiss) { next -> change(next.id, next, open = true) }
        "edit" -> if (selected != null) AtlasDetails(selected, busy, failure, ::dismiss) { next -> change(next.id, next) }
        "menu" ->
            if (selected != null)
                PaperSheet(selected.name, ::dismiss) {
                    TextButton({ panel = "edit" }, enabled = !busy) { Text("修改图名与题记") }
                    TextButton(
                        {
                            val copy =
                                selected.copy(
                                    name = selected.name.coverLimit(36) + " · 副本",
                                    id = UUID.randomUUID().toString(),
                                    updated = System.currentTimeMillis(),
                                )
                            change(copy.id, copy)
                        },
                        enabled = !busy,
                    ) {
                        Text("复制为新地图")
                    }
                    TextButton({ panel = "remove" }, enabled = !busy) { Text("删除地图", color = c.error) }
                    if (failure.isNotEmpty()) Text(failure, color = c.error)
                }
        "remove" ->
            if (selected != null)
                InkAlert(
                    onDismissRequest = ::dismiss,
                    title = { Text("删除《${selected.name}》？") },
                    text = { Text(failure.ifEmpty { "此图的所有笔迹、标记和题记将永久删除。" }) },
                    confirmButton = {
                        TextButton({ change(selected.id, null) }, enabled = !busy) { Text("永久删除", color = c.error) }
                    },
                    dismissButton = { TextButton(::dismiss, enabled = !busy) { Text("取消") } },
                )
    }
    val maps = shelf?.maps.orEmpty()
    val date = remember { SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.CHINA) }
    Column(Modifier.widthIn(max = 740.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        PaperHeader(
            Modifier.padding(vertical = 8.dp),
            leading = { NavIcon(InkIcon.ArrowLeft, "返回创意工坊", !busy, back) },
            actions = {
                CreateButton(
                    "新图",
                    {
                        target = null
                        panel = "new"
                    },
                    enabled = shelf != null && !busy,
                )
            },
        ) {
            Text("地图绘制", style = MaterialTheme.typography.titleLarge)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(
                    !vm.busy && !busy,
                    onClickLabel = "切换作品",
                    role = Role.Button,
                ) {
                    choosing = true
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    vm.book.title,
                    Modifier.weight(1f, false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
                Icon(if (vm.busy) InkIcon.Lock else InkIcon.ChevronDown, "切换作品", Modifier.size(18.dp))
            }
            Text("本书图册 · ${maps.size} 幅", color = c.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
        InkRule()
        when {
            shelf == null && failure.isNotEmpty() -> {
                Text(failure, color = c.error)
                TextButton({ retry++ }) { Text("重新读取") }
            }
            shelf == null -> InkProgress(Modifier.fillMaxWidth())
            else ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                    item {
                        LineButton(
                            {
                                failure = ""
                                generating = true
                            },
                            Modifier.fillMaxWidth(),
                            !busy,
                        ) {
                            Icon(InkIcon.Map, null, Modifier.size(16.dp))
                            Text("AI 生成地图", Modifier.padding(start = 8.dp))
                        }
                    }
                    if ((shelf?.unreadable ?: 0) > 0)
                        item {
                            Text(
                                "有 ${shelf?.unreadable} 幅图无法读取，已保留原文件。",
                                color = c.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    if (maps.isEmpty())
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 52.dp, bottom = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(InkIcon.Map, null, Modifier.size(42.dp), c.tertiary)
                                Text("为故事画一张舆图", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "先生成山河或疆域，再按故事改画。",
                                    color = c.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                InkButton({
                                    target = null
                                    panel = "new"
                                }) {
                                    Text("绘制第一幅地图")
                                }
                            }
                        }
                    items(maps, key = { it.id }) { entry ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(!busy, role = Role.Button, onClickLabel = "编辑地图") { active = entry.id }
                                .padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val renderer = remember(entry.id) { AtlasRenderer() }
                            Canvas(
                                Modifier.size(96.dp)
                                    .clip(NoteShape)
                                    .background(c.surfaceVariant.copy(alpha = .46f))
                                    .border(1.dp, c.outlineVariant, NoteShape)
                            ) {
                                val scale = minOf(size.width / entry.paper.width, size.height / entry.paper.height)
                                val canvas = drawContext.canvas.nativeCanvas
                                val token = canvas.save()
                                canvas.translate(
                                    center.x - entry.paper.width * scale / 2,
                                    center.y - entry.paper.height * scale / 2,
                                )
                                canvas.scale(scale, scale)
                                renderer.draw(canvas, entry)
                                canvas.restoreToCount(token)
                            }
                            Column(
                                Modifier.padding(start = 14.dp).weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    entry.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.note.isNotEmpty())
                                    Text(
                                        entry.note,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                Text(
                                    "${entry.paper.label}  ·  ${date.format(Date(entry.updated))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant,
                                )
                            }
                            NavIcon(InkIcon.Ellipsis, "管理${entry.name}", !busy) {
                                target = entry
                                panel = "menu"
                            }
                        }
                        HorizontalDivider()
                    }
                }
        }
    }
}

@Composable
internal fun AtlasDetails(
    map: AtlasMap?,
    busy: Boolean,
    failure: String,
    close: () -> Unit,
    accept: (AtlasMap) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(map?.name.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(map?.note.orEmpty()) }
    var paper by rememberSaveable { mutableStateOf(map?.paper ?: AtlasPaper.Landscape) }
    var template by rememberSaveable { mutableStateOf(AtlasTemplate.Relief) }
    var seed by rememberSaveable { mutableIntStateOf(kotlin.random.Random.nextInt()) }
    val generated = map == null && template != AtlasTemplate.Blank
    val draft = when {
        map != null -> map
        !generated -> remember(paper) { AtlasMap("", paper = paper) }
        else -> key(template, paper, seed) {
            val style = template
            val format = paper
            val number = seed
            produceState<AtlasMap?>(null) {
                value = withContext(Dispatchers.Default) { style.create(format, number) }
            }.value
        }
    }
    val title = name.trim().ifEmpty { if (generated) draft?.name.orEmpty() else "" }
    val c = MaterialTheme.colorScheme
    PaperSheet(if (map == null) "新建地图" else "修改图名与题记", close) {
        if (map == null) {
            Row(Modifier.fillMaxWidth()) {
                AtlasTemplate.entries.forEach { option ->
                    val active = template == option
                    InkChoice(active, { template = option }, { Text(option.label) },
                        Modifier.weight(1f).then(if (active) Modifier.background(c.primaryContainer, NoteShape) else Modifier), !busy)
                }
            }
            if (generated) {
                Box(Modifier.fillMaxWidth().height(200.dp).clip(NoteShape).background(c.surfaceVariant.copy(alpha = .45f)),
                    contentAlignment = Alignment.Center) {
                    if (draft == null) InkProgress(Modifier.fillMaxWidth())
                    else AtlasSample(draft, Modifier.fillMaxSize().semantics { contentDescription = "${template.label}地图预览，${paper.label}" })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("可点选区域改色，拖动地名。", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton({ seed++ }, enabled = !busy && draft != null) { Text("换一张") }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                AtlasPaper.entries.forEach {
                    InkChoice(it == paper, { paper = it }, { Text(it.label) }, Modifier.weight(1f), !busy)
                }
            }
        }
        PaperField(
            name,
            { name = it.coverLimit(42) },
            Modifier.fillMaxWidth(),
            enabled = !busy,
            label = { Text("图名") },
            placeholder = { Text(if (generated) draft?.name ?: "生成中…" else "如：云州水陆图") },
            singleLine = true,
        )
        PaperField(
            note,
            { note = it.coverLimit(300) },
            Modifier.fillMaxWidth(),
            enabled = !busy,
            label = { Text("题记（选填）") },
            maxLines = 4,
        )
        if (map == null) {
            Text("${paper.width} × ${paper.height} 像素 · 编辑时自动保存到本书图册", style = MaterialTheme.typography.bodySmall)
        }
        if (failure.isNotEmpty()) Text(failure, color = MaterialTheme.colorScheme.error)
        InkButton(
            {
                accept(
                    requireNotNull(draft).copy(
                        name = title,
                        note = note.trim(),
                        updated = System.currentTimeMillis(),
                    )
                )
            },
            Modifier.fillMaxWidth(),
            enabled = !busy && draft != null && title.isNotEmpty(),
        ) {
            Text(if (generated) "使用此图并编辑" else if (map == null) "铺纸开绘" else "保存")
        }
    }
}
