package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.*

internal class AtlasDesk(private val store: AtlasStore, initial: AtlasMap, private val scope: CoroutineScope) {
    val history = AtlasHistory(initial)
    var map by mutableStateOf(initial)
        private set

    var saved by mutableStateOf(initial)
        private set

    var brush by mutableStateOf(AtlasMark(AtlasTool.Pen, emptyList()))
    var selected by mutableIntStateOf(-1)
    var letter by mutableStateOf<AtlasMark?>(null)
    var view by mutableStateOf(AtlasView())
    var grid by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var error by mutableStateOf("")
    var sheet by mutableStateOf("")
    private var pending: Job? = null
    private val presets = mutableMapOf<AtlasTool, AtlasMark>()

    fun pick(tool: AtlasTool) {
        selected = -1
        presets[brush.tool] = brush
        brush =
            presets[tool]
                ?: AtlasMark(
                    tool,
                    emptyList(),
                    when (tool) {
                        AtlasTool.River -> 0xff467e98.toInt()
                        AtlasTool.Road -> 0xff966039.toInt()
                        AtlasTool.Land -> 0xffb3c799.toInt()
                        AtlasTool.Stamp -> 0xffa43928.toInt()
                        else -> 0xff243433.toInt()
                    },
                    when (tool) {
                        AtlasTool.Erase -> 54f
                        AtlasTool.Stamp -> 100f
                        AtlasTool.Text -> 52f
                        AtlasTool.River -> 18f
                        else -> 7f
                    },
                )
    }

    fun edit(next: AtlasMap, index: Int = -1) {
        history.push(next)
        publish(index)
    }

    fun add(mark: AtlasMark) = edit(map.copy(marks = map.marks + mark))

    fun update(mark: AtlasMark) = edit(map.replace(selected, mark), selected)

    fun publish(index: Int = -1) {
        selected = index
        if (map == history.current) return
        map = history.current.copy(updated = System.currentTimeMillis())
        save()
    }

    fun save(after: (() -> Unit)? = null) {
        val snapshot = map
        pending?.cancel()
        failed = false
        if (after != null) busy = true
        // 保存和随后读取列表的任务按顺序执行
        // 每次落笔就安排保存以免旋转屏幕时丢掉最后的笔画
        pending = scope.launch {
            try {
                withContext(atlasIO + NonCancellable) { store.save(snapshot) }
                ensureActive()
                saved = snapshot
                after?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isActive) failed = true
            } finally {
                if (after != null) busy = false
            }
        }
    }

    fun work(message: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                error = "内存不足，请关闭其他应用后重试。"
            } catch (_: Exception) {
                error = message
            } finally {
                busy = false
            }
        }
    }

    fun fill(point: AtlasPoint) {
        val source = map
        val color = brush.color or 0xff000000.toInt()
        work("区域过于复杂，无法填色。") {
            val next = withContext(Dispatchers.Default) { source.bucket(point, color) }
            if (next !== source) edit(next)
        }
    }
}

@Composable
internal fun AtlasEditor(vm: Notebook, store: AtlasStore, initial: AtlasMap, leave: (AtlasMap?) -> Unit) {
    val scope = rememberCoroutineScope()
    val desk = remember { AtlasDesk(store, initial, scope) }
    val c = MaterialTheme.colorScheme
    val resolver = LocalContext.current.contentResolver
    val export =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            if (uri != null)
                desk.work("导出失败，请检查写入权限和可用空间。") {
                    val snapshot = desk.map
                    withContext(Dispatchers.IO) {
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { snapshot.writePng(it) }
                    }
                    vm.notify("地图已导出为 PNG")
                }
        }
    fun close() {
        desk.sheet = ""
    }
    fun exit() {
        when {
            desk.busy -> Unit
            desk.failed -> desk.sheet = "failed"
            desk.saved == desk.map -> leave(desk.saved)
            else -> desk.save { leave(desk.saved) }
        }
    }
    BackHandler { exit() }
    val picked = desk.map.marks.getOrNull(desk.selected)
    val tool = desk.brush.tool
    val status =
        when {
            desk.failed -> "未保存 · 重试"
            desk.busy -> "处理中…"
            desk.saved == desk.map -> "已保存"
            else -> "保存中…"
        }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NavIcon(InkIcon.ArrowLeft, "返回图册", !desk.busy, ::exit)
            Column(Modifier.weight(1f).clickable(!desk.busy, onClickLabel = "保存地图") { desk.save() }) {
                Text(
                    initial.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (desk.failed) c.error else c.onSurfaceVariant,
                )
            }
            NavIcon(InkIcon.Undo2, "撤销", desk.history.canUndo && !desk.busy) {
                desk.history.undo()
                desk.publish()
            }
            NavIcon(InkIcon.Redo2, "重做", desk.history.canRedo && !desk.busy) {
                desk.history.redo()
                desk.publish()
            }
            NavIcon(InkIcon.Ellipsis, "图纸与导出", !desk.busy) { desk.sheet = "page" }
        }
        if (desk.busy) InkProgress(Modifier.fillMaxWidth())
        AtlasCanvas(desk, Modifier.weight(1f).fillMaxWidth())
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (picked == null) {
                if (tool != AtlasTool.Pan && tool != AtlasTool.Select) {
                    TextButton({ desk.sheet = "ink" }, enabled = !desk.busy) {
                        if (tool != AtlasTool.Erase)
                            Box(
                                Modifier.size(20.dp)
                                    .background(Color(desk.brush.color), CircleShape)
                                    .border(1.dp, c.outline, CircleShape)
                            )
                        Text(
                            "  ${if (tool == AtlasTool.Stamp) desk.brush.seal.label else tool.label} · ${if (tool == AtlasTool.Bucket) "配色" else desk.brush.size.roundToInt().toString()}"
                        )
                    }
                } else
                    Text(
                        if (tool == AtlasTool.Pan) "单指平移" else "点选或拖动图元",
                        Modifier.padding(horizontal = 10.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                NavIcon(InkIcon.Minus, "缩小画面") { desk.zoom(.8f) }
                TextButton({ desk.view = AtlasView() }) { Text("${(desk.view.zoom * 100).roundToInt()}% · 复位") }
                NavIcon(InkIcon.Plus, "放大画面") { desk.zoom(1.25f) }
            } else {
                TextButton({ desk.sheet = "ink" }) { Text("${picked.tool.label}样式") }
                if (picked.tool == AtlasTool.Text) TextButton({ desk.letter = picked }) { Text("改字") }
                NavIcon(InkIcon.Trash2, "删除图元") { desk.edit(desk.map.replace(desk.selected, null)) }
                NavIcon(InkIcon.Copy, "复制图元") {
                    val mark = picked.moved(AtlasPoint(46f, 46f), desk.map.paper)
                    desk.edit(desk.map.copy(marks = desk.map.marks + mark), desk.map.marks.size)
                }
                NavIcon(InkIcon.Minus, "缩小图元") { desk.update(picked.scaled(.85f)) }
                NavIcon(InkIcon.Plus, "放大图元") { desk.update(picked.scaled(1.18f)) }
                TextButton({ desk.update(picked.copy(angle = (picked.angle + 15f) % 360f)) }) { Text("旋转 15°") }
                TextButton({
                    desk.edit(
                        desk.map.replace(desk.selected, null).let { it.copy(marks = it.marks + picked) },
                        desk.map.marks.lastIndex,
                    )
                }) {
                    Text("置顶")
                }
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NavIcon(InkIcon.Palette, "全部工具与配色", !desk.busy) { desk.sheet = "tools" }
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                val priority =
                    listOf(
                        AtlasTool.Pen,
                        AtlasTool.Select,
                        AtlasTool.Erase,
                        AtlasTool.Stamp,
                        AtlasTool.Text,
                        AtlasTool.Pan,
                    )
                (priority + AtlasTool.entries.filterNot { it in priority }).forEach { item ->
                    InkChoice(
                        tool == item,
                        {
                            if (tool == item && tool != AtlasTool.Select && tool != AtlasTool.Pan) desk.sheet = "ink"
                            else desk.pick(item)
                        },
                        { Text(item.label) },
                        if (tool == item) Modifier.background(c.primaryContainer, NoteShape) else Modifier,
                        !desk.busy,
                    )
                }
            }
        }
    }
    when (desk.sheet) {
        "page" ->
            PaperSheet("图纸与导出", ::close) {
                Text("${initial.paper.label} · ${initial.paper.width} × ${initial.paper.height} 像素")
                if (initial.note.isNotEmpty()) Text(initial.note, style = MaterialTheme.typography.bodyMedium)
                Text("纸色", style = MaterialTheme.typography.titleMedium)
                AtlasColors(desk.map.background) { desk.edit(desk.map.copy(background = it)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(desk.grid, { desk.grid = it })
                    Text("  辅助格线（不导出）")
                }
                InkButton(
                    {
                        close()
                        export.launch(initial.name.replace(Regex("[/\\\\:*?\"<>|]"), "_") + ".png")
                    },
                    Modifier.fillMaxWidth(),
                ) {
                    Text("导出完整地图 · PNG")
                }
                TextButton({
                    close()
                    desk.save()
                }) {
                    Text("立即保存")
                }
                TextButton({ desk.sheet = "clear" }, enabled = desk.map.marks.isNotEmpty()) {
                    Text("清空画布", color = c.error)
                }
            }
        "tools" ->
            PaperSheet("绘图工具", ::close) {
                AtlasTool.entries.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { item ->
                            InkChoice(
                                tool == item,
                                {
                                    desk.pick(item)
                                    desk.sheet = if (item == AtlasTool.Select || item == AtlasTool.Pan) "" else "ink"
                                },
                                { Text(item.label) },
                                Modifier.weight(1f),
                            )
                        }
                    }
                }
                Text("双指平移、缩放，点百分比复位。底栏左右滑动切换工具，再点当前工具调色。选择工具可移动、缩放和旋转图元。", style = MaterialTheme.typography.bodyMedium)
            }
        "ink" ->
            AtlasStyle(picked ?: desk.brush, ::close) { mark ->
                if (picked != null) desk.update(mark) else desk.brush = mark
                close()
            }
        "failed",
        "clear" -> {
            val failure = desk.sheet == "failed"
            InkAlert(
                onDismissRequest = ::close,
                title = { Text(if (failure) "仍有更改未保存" else "清空画布？") },
                text = { Text(if (failure) "请检查存储空间。若直接离开，未保存的内容会丢失。" else "保留纸色，清除全部图元，可撤销。") },
                confirmButton = {
                    TextButton({
                        close()
                        if (failure) desk.save { leave(desk.saved) } else desk.edit(desk.map.copy(marks = emptyList()))
                    }) {
                        Text(if (failure) "重试保存" else "清空")
                    }
                },
                dismissButton = {
                    TextButton({
                        close()
                        if (failure) leave(desk.saved)
                    }) {
                        Text(if (failure) "放弃未保存内容" else "取消")
                    }
                },
            )
        }
    }
    desk.letter?.let { source ->
        var text by remember(source) { mutableStateOf(source.text) }
        InkAlert(
            onDismissRequest = { desk.letter = null },
            title = { Text("地图题字") },
            text = { PaperField(text, { text = it.coverLimit(120) }, label = { Text("地名或注释") }, maxLines = 5) },
            confirmButton = {
                TextButton(
                    {
                        val mark = source.copy(text = text.trim())
                        if (picked == null) desk.add(mark) else desk.update(mark)
                        desk.letter = null
                    },
                    enabled = text.isNotBlank(),
                ) {
                    Text("落字")
                }
            },
            dismissButton = { TextButton({ desk.letter = null }) { Text("取消") } },
        )
    }
    if (desk.error.isNotBlank())
        InkAlert(
            onDismissRequest = { desk.error = "" },
            title = { Text("地图操作失败") },
            text = { Text(desk.error) },
            confirmButton = { TextButton({ desk.error = "" }) { Text("知道了") } },
        )
}

private fun AtlasDesk.zoom(factor: Float) {
    val scale = (view.zoom * factor).coerceIn(.5f, 12f)
    view = AtlasView(scale, view.pan * (scale / view.zoom))
}

@Composable
private fun AtlasColors(current: Int, select: (Int) -> Unit) {
    val c = MaterialTheme.colorScheme
    val palette =
        listOf(
            0xff243433,
            0xffa43928,
            0xff965e37,
            0xffcb9139,
            0xff476850,
            0xff467e98,
            0xff485481,
            0xff80547c,
            0xffbe7582,
            0xffb3c799,
            0xffbdddda,
            0xffdae5f1,
            0xfff8f1dd,
            0xffe8d5b0,
            0xffefe8d9,
            0xffffffff,
            0xff6e7571,
            0xff101c29,
        )
    palette.chunked(6).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            row.forEach { item ->
                val color = item.toInt()
                Box(
                    Modifier.weight(1f).height(48.dp).clickable(
                        role = Role.Button,
                        onClickLabel = "配色 ${item.toString(16).takeLast(6)}",
                    ) {
                        select(color)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val chosen = (current or 0xff000000.toInt()) == color
                    Box(
                        Modifier.size(34.dp)
                            .border(
                                if (chosen) 2.dp else 1.dp,
                                if (chosen) c.tertiary else c.outlineVariant,
                                CircleShape,
                            )
                            .padding(if (chosen) 5.dp else 1.dp)
                            .background(Color(color), CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
private fun AtlasStyle(original: AtlasMark, close: () -> Unit, accept: (AtlasMark) -> Unit) {
    val tool = original.tool
    var mark by remember(original) { mutableStateOf(original) }
    val tint = MaterialTheme.colorScheme.onSurface.toArgb()
    PaperSheet("${tool.label} · 笔墨", close) {
        if (tool == AtlasTool.Stamp)
            AtlasSeal.entries.chunked(5).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { seal ->
                        val sample =
                            remember(seal, tint) {
                                AtlasMap(
                                    "",
                                    paper = AtlasPaper.Square,
                                    background = 0,
                                    marks =
                                        listOf(
                                            AtlasMark(tool, listOf(AtlasPoint(800f, 800f)), tint, 1480f, seal = seal)
                                        ),
                                )
                            }
                        val renderer = remember { AtlasRenderer() }
                        InkChoice(
                            mark.seal == seal,
                            { mark = mark.copy(seal = seal) },
                            {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Canvas(Modifier.size(30.dp)) {
                                        val canvas = drawContext.canvas.nativeCanvas
                                        val token = canvas.save()
                                        canvas.scale(size.width / 1600, size.height / 1600)
                                        renderer.draw(canvas, sample)
                                        canvas.restoreToCount(token)
                                    }
                                    Text(seal.label, style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            Modifier.weight(1f)
                                .then(
                                    if (mark.seal == seal)
                                        Modifier.background(MaterialTheme.colorScheme.primaryContainer, NoteShape)
                                    else Modifier
                                ),
                        )
                    }
                }
            }
        if (tool != AtlasTool.Erase)
            AtlasColors(mark.color) { mark = mark.copy(color = (mark.color and -0x1000000) or (it and 0xffffff)) }
        if (tool != AtlasTool.Bucket && tool != AtlasTool.Land) {
            Text("${if (tool.single) "大小" else "笔宽"}  ${mark.size.roundToInt()} px")
            Slider(
                mark.size,
                { mark = mark.copy(size = it) },
                valueRange =
                    when {
                        tool.single -> 12f..280f
                        tool == AtlasTool.Erase -> 4f..240f
                        else -> 1f..80f
                    },
            )
        }
        if (tool != AtlasTool.Erase && tool != AtlasTool.Bucket) {
            Text("不透明度  ${((mark.color ushr 24) * 100 / 255)}%")
            Slider(
                (mark.color ushr 24).toFloat(),
                { mark = mark.copy(color = (it.roundToInt() shl 24) or (mark.color and 0xffffff)) },
                valueRange = 20f..255f,
            )
        }
        if (tool.closed)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(mark.filled, { mark = mark.copy(filled = it) })
                Text("  实心填充")
            }
        if (tool == AtlasTool.Bucket) Text("轻点封闭区域填色。填色与橡皮按落笔顺序生效，不能单独移动。")
        InkButton({ accept(mark) }, Modifier.fillMaxWidth()) { Text("应用") }
    }
}
