package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

@Composable
internal fun DeskConfig(initial: DeskLayout, close: () -> Unit, save: (DeskLayout) -> Unit) {
    val saver = remember {
        androidx.compose.runtime.saveable.Saver<DeskLayout, String>(
            save = { it.encode() },
            restore = { DeskLayout.decode(it) },
        )
    }
    var layout by rememberSaveable(stateSaver = saver) { mutableStateOf(initial) }
    var reveal by remember { mutableStateOf<DeskKey?>(null) }
    var active by rememberSaveable { mutableStateOf(DeskBar.Top) }
    var picked by rememberSaveable { mutableStateOf<DeskKey?>(null) }
    var group by rememberSaveable { mutableStateOf(DeskGroup.Basic) }
    var discard by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    val selected = picked?.takeIf { it in layout[active] }
    val exit = { if (layout == initial) close() else discard = true }
    fun change(next: DeskLayout, key: DeskKey? = null, bar: DeskBar = active, show: DeskKey? = key) {
        reveal = show
        layout = next
        active = bar
        picked = key
    }
    val c = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = exit,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = c.background) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                val scale = LocalDensity.current.fontScale
                val split = maxWidth >= 680.dp && maxHeight < 540.dp
                val short = maxHeight < 550.dp * scale.coerceAtLeast(1f)
                val preview: @Composable () -> Unit = {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DeskBar.entries.forEach { bar ->
                            DeskPreview(
                                bar,
                                layout[bar],
                                active == bar,
                                selected.takeIf { active == bar },
                                reveal = reveal.takeIf { active == bar },
                                pick = { change(layout, it, bar) },
                                move = { key, to -> change(layout.move(bar, key, to), key, bar) },
                            )
                        }
                        if (selected == null) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "点栏名切换，长按按钮排序",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant,
                                )
                                TextButton(onClick = { reset = true }, enabled = layout != DeskLayout.default) {
                                    Text("恢复默认")
                                }
                            }
                        } else {
                            val index = layout[active].indexOf(selected)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    selected.description,
                                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = c.primary,
                                )
                                EditorIcon(InkIcon.ChevronLeft, "向左移动", index > 0) {
                                    change(layout.move(active, selected, index - 1), selected)
                                }
                                EditorIcon(InkIcon.ChevronRight, "向右移动", index < layout[active].lastIndex) {
                                    change(layout.move(active, selected, index + 1), selected)
                                }
                                EditorIcon(
                                    if (active == DeskBar.Top) InkIcon.ArrowDown else InkIcon.ArrowUp,
                                    "移到${active.other.title}",
                                ) {
                                    change(layout.transfer(active, selected), selected, active.other)
                                }
                                IconButton(
                                    onClick = {
                                        val next = layout.remove(active, selected)
                                        change(next, show = next[active].getOrNull(index) ?: next[active].lastOrNull())
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(InkIcon.Trash2, "移除按钮", Modifier.size(21.dp), tint = c.error)
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Switch) {
                                    change(layout.copy(phrases = !layout.phrases), selected)
                                }
                                .semantics { stateDescription = if (layout.phrases) "已显示" else "已隐藏" },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("显示快捷短语栏", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = layout.phrases, onCheckedChange = null)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                val catalog: @Composable (Modifier, Boolean) -> Unit = { modifier, scrollAll ->
                    DeskCatalog(
                        modifier,
                        if (scrollAll) preview else null,
                        group,
                        { group = it },
                        layout[active],
                        selected,
                    ) { key ->
                        if (selected == null && key in layout[active]) change(layout, key)
                        else change(layout.place(active, key, selected), show = key)
                    }
                }
                Column(Modifier.widthIn(max = 900.dp).fillMaxSize()) {
                    PaperHeader(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        leading = { EditorIcon(InkIcon.ArrowLeft, "退出工作区配置", click = exit) },
                        actions = {
                            TextButton(onClick = { save(layout) }) { Text("保存", fontWeight = FontWeight.SemiBold) }
                        },
                    ) {
                        Text("工作区配置", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    }
                    if (split)
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { preview() }
                            catalog(Modifier.weight(1f), false)
                        }
                    else {
                        if (!short) preview()
                        catalog(Modifier.weight(1f), short)
                    }
                }
            }
        }
        if (reset || discard)
            InkAlert(
                onDismissRequest = {
                    reset = false
                    discard = false
                },
                title = { Text(if (reset) "恢复默认布局？" else "放弃本次修改？") },
                text = { Text(if (reset) "将恢复两栏按钮和短语栏显示设置，不会删除已存短语。保存后生效。" else "原来的工作区布局将保留。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (reset) {
                                change(DeskLayout.default, bar = DeskBar.Top)
                                reset = false
                            } else close()
                        }
                    ) {
                        Text(if (reset) "恢复默认布局" else "放弃修改")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            reset = false
                            discard = false
                        }
                    ) {
                        Text("取消")
                    }
                },
            )
    }
}

@Composable
private fun DeskPreview(
    bar: DeskBar,
    items: List<DeskKey>,
    active: Boolean,
    picked: DeskKey?,
    reveal: DeskKey?,
    pick: (DeskKey?) -> Unit,
    move: (DeskKey, Int) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val scroll = rememberScrollState()
    val step = with(LocalDensity.current) { DeskKeySize.roundToPx().toFloat() }
    var dragged by remember { mutableStateOf<DeskKey?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val target = (items.indexOf(dragged) + (offset / step).roundToInt()).coerceIn(0, items.lastIndex.coerceAtLeast(0))
    val latestMove by rememberUpdatedState(move)
    val focusIndex = items.indexOf(picked ?: reveal)
    LaunchedEffect(focusIndex, items, active, scroll.viewportSize) {
        if (!active || focusIndex < 0 || scroll.viewportSize == 0) return@LaunchedEffect
        val x = (step * focusIndex).roundToInt()
        if (x < scroll.value) scroll.scrollTo(x)
        else if (x + step > scroll.value + scroll.viewportSize)
            scroll.scrollTo((x + step - scroll.viewportSize).roundToInt())
    }
    Column {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(shape)
                .clickable(role = Role.Tab) { pick(null) }
                .semantics {
                    selected = active
                    contentDescription = "选择${bar.title}"
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (active) InkIcon.Check else InkIcon.ChevronRight,
                null,
                Modifier.padding(end = 6.dp).size(18.dp),
                if (active) c.tertiary else c.onSurfaceVariant,
            )
            Text(
                bar.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (active) c.primary else c.onSurfaceVariant,
            )
            Text("  ${items.size}", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(
                if (bar == DeskBar.Top) "返回与更多固定" else "首尾固定，中间滑动",
                Modifier.weight(2f, fill = false),
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .background(c.surface, shape)
                .border(
                    if (active) 1.5.dp else 1.dp,
                    if (active) c.primary else c.outlineVariant,
                    shape,
                )
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (items.isEmpty())
                Box(
                    Modifier.fillMaxWidth().height(DeskKeySize).clickable { pick(null) },
                    contentAlignment = Alignment.Center,
                ) {
                    Secondary(if (active) "从下方选择功能" else "点此选择${bar.title}")
                }
            Row(Modifier.weight(1f).horizontalScroll(scroll)) {
                items.forEachIndexed { index, item ->
                    key(item) {
                        val from = items.indexOf(dragged)
                        val shift =
                            when {
                                dragged == item -> offset
                                from < 0 -> 0f
                                index > from && index <= target -> -step
                                index < from && index >= target -> step
                                else -> 0f
                            }
                        val marked = picked == item || dragged == item
                        Box(
                            Modifier.size(DeskKeySize)
                                .zIndex(if (dragged == item) 1f else 0f)
                                .graphicsLayer { translationX = shift }
                                .clip(CircleShape)
                                .background(if (marked) c.primary else Color.Transparent)
                                .pointerInput(items, item) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            dragged = item
                                            offset = 0f
                                        },
                                        onDragCancel = {
                                            dragged = null
                                            offset = 0f
                                        },
                                        onDragEnd = {
                                            latestMove(item, index + (offset / step).roundToInt())
                                            dragged = null
                                            offset = 0f
                                        },
                                    ) { change, delta ->
                                        change.consume()
                                        offset =
                                            (offset + delta.x).coerceIn(-index * step, (items.lastIndex - index) * step)
                                    }
                                }
                                .clickable(role = Role.Button) { pick(if (picked == item) null else item) }
                                .semantics {
                                    contentDescription = "${bar.title}：${item.description}"
                                    selected = marked
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (marked) c.onPrimary else c.onSurface
                            ) {
                                DeskGlyph(item)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskCatalog(
    modifier: Modifier,
    preview: (@Composable () -> Unit)?,
    group: DeskGroup,
    choose: (DeskGroup) -> Unit,
    items: List<DeskKey>,
    picked: DeskKey?,
    add: (DeskKey) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = (maxWidth.value / (166 * scale.coerceAtLeast(1f))).toInt().coerceIn(1, 3)
        val rows = DeskKey.entries.filter { it.group == group }.chunked(columns)
        val tabs: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                DeskGroup.entries.forEach { entry ->
                    val active = group == entry
                    Column(
                        Modifier.heightIn(min = 50.dp)
                            .clickable(role = Role.Tab) { choose(entry) }
                            .semantics { selected = active }
                            .padding(horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            entry.title,
                            color = if (active) c.tertiary else c.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
            Text(
                if (picked == null) "点已勾选的功能可定位按钮" else "点下方功能替换「${picked.description}」，已添加的会互换位置",
                Modifier.padding(start = 18.dp, end = 12.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
        }
        Column(
            Modifier.fillMaxSize().then(if (preview == null) Modifier.background(c.surface, SheetShape) else Modifier)
        ) {
            if (preview == null) tabs()
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp)) {
                if (preview != null) {
                    item("preview") { preview() }
                    item("tabs") { Column(Modifier.background(c.surface, SheetShape)) { tabs() } }
                }
                items(rows.size, key = { rows[it].first().name }) { index ->
                    Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp)) {
                        rows[index].forEach { key ->
                            val checked = key in items
                            Row(
                                Modifier.weight(1f)
                                    .heightIn(min = 74.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(role = Role.Button) { add(key) }
                                    .semantics { stateDescription = if (checked) "已添加" else "未添加" }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(42.dp)
                                        .background(
                                            if (checked) c.primaryContainer else c.surfaceContainer,
                                            CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CompositionLocalProvider(
                                        LocalContentColor provides if (checked) c.onPrimaryContainer else c.onSurface
                                    ) {
                                        DeskGlyph(key)
                                    }
                                    if (checked)
                                        Icon(
                                            InkIcon.Check,
                                            null,
                                            Modifier.align(Alignment.BottomEnd)
                                                .size(16.dp)
                                                .background(c.primary, CircleShape)
                                                .padding(2.dp),
                                            tint = c.onPrimary,
                                        )
                                }
                                Column(Modifier.padding(start = 9.dp)) {
                                    Text(
                                        key.description,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        if (group == DeskGroup.Marks) "插入 ${key.label}" else key.hint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = c.onSurfaceVariant,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (rows[index].size < columns) Spacer(Modifier.weight((columns - rows[index].size).toFloat()))
                    }
                }
            }
        }
    }
}
