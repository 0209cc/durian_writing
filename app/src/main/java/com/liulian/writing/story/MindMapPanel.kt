package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// 未输入的叶子只参与排版；继续向下建分支时才把它保留为可改名的「空」节点。
private class InlineNode(val index: Int, initial: String, var expected: String, val parent: Int? = null) {
    var field by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    var pending by mutableStateOf(parent != null)
}

@Composable
internal fun MindMapPanel(
    title: String,
    text: String,
    layout: Int,
    onLayout: (Int) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
    fullOnly: Boolean = false,
    onClose: () -> Unit = {},
    onTitle: ((String) -> Unit)? = null,
) {
    val source = remember(text) { MindOutline(text) }
    var editing by remember(readOnly) { mutableStateOf<InlineNode?>(null) }
    // 智能体或外部编辑器替换了章纲时，旧的行号不再有效。
    val active = editing?.takeIf { it.expected == text && !readOnly }
    if (editing != null && active == null) SideEffect { editing = null }
    val outline =
        remember(source, active?.parent, active?.pending) {
            if (active != null && active.pending) MindOutline(source.add(checkNotNull(active.parent), "空")) else source
        }
    fun start(i: Int, add: Boolean) {
        if (readOnly) return
        if (add && active != null && active.pending && i == active.index) {
            val next = source.add(checkNotNull(active.parent), "空")
            editing = InlineNode(i + 1, "", next, i)
            onText(next)
            return
        }
        if (i !in source.nodes.indices) return
        editing =
            if (add || (i == 0 && onTitle == null)) InlineNode(source.nodes[i].last + 1, "", text, i)
            else InlineNode(i, if (i == 0) title else source.nodes[i].label, text)
    }
    fun input(value: TextFieldValue) {
        val edit = active ?: return
        if (edit !== editing || edit.expected != text || '\n' in value.text || '\r' in value.text) return
        edit.field = value
        val label = value.text.trim()
        if (label.isEmpty()) return
        if (edit.index == 0) {
            if (label != title) onTitle?.invoke(label)
            return
        }
        val next = if (edit.pending) source.add(checkNotNull(edit.parent), label) else source.rename(edit.index, label)
        if (next == text) return
        edit.pending = false
        edit.expected = next
        onText(next)
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val full = expanded || fullOnly
    fun toggle() {
        editing = null
        if (fullOnly) onClose() else expanded = !expanded
    }
    var structure by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf(false) }
    var preview by remember(readOnly, layout, title) { mutableIntStateOf(layout) }
    val current = if (readOnly) preview else layout
    var node by remember(source, title, readOnly) { mutableIntStateOf(-1) }
    val board =
        @Composable { area: Modifier ->
            MindBoard(
                title,
                outline,
                current,
                readOnly,
                full,
                { toggle() },
                {
                    editing = null
                    structure = true
                },
                {
                    editing = null
                    list = true
                },
                {
                    editing = null
                    node = it
                },
                area,
                active,
                { i, add -> start(i, add) },
                { input(it) },
                { editing = null },
            )
        }
    if (full) {
        Spacer(modifier.fillMaxSize())
        Dialog(
            { toggle() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(Modifier.fillMaxSize()) {
                ThemePaper()
                board(Modifier.safeDrawingPadding().imePadding())
            }
        }
    } else board(modifier)
    if (structure)
        MindStructures(current, { structure = false }) {
            structure = false
            if (readOnly) preview = it else if (it != layout) onLayout(it)
        }
    if (list)
        MindIndex(source, { list = false }) {
            list = false
            node = it
        }
    if (node >= 0)
        key(node, outline) {
            MindEdit(outline, node, readOnly, { node = -1 }) {
                node = -1
                if (it != text && !readOnly) onText(it)
            }
        }
}

@Composable
private fun MindBoard(
    title: String,
    outline: MindOutline,
    layout: Int,
    readOnly: Boolean,
    full: Boolean,
    toggle: () -> Unit,
    structure: () -> Unit,
    list: () -> Unit,
    select: (Int) -> Unit,
    modifier: Modifier,
    active: InlineNode?,
    start: (Int, Boolean) -> Unit,
    input: (TextFieldValue) -> Unit,
    finish: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measure = rememberTextMeasurer(cacheSize = 128)
    val style = MaterialTheme.typography.bodyMedium
    val rootStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
    val labels =
        remember(title, outline, active?.field?.text) {
            outline.nodes.mapIndexed { i, node ->
                val name =
                    if (i == active?.index) active.field.text else if (i == 0) title.ifBlank { "大纲" } else node.label
                if (name.length > 128) name.take(127).dropLastWhile { it.isHighSurrogate() } + "…" else name
            }
        }
    val gap = with(density) { 16.dp.toPx() }
    val sizes =
        remember(labels, density, style, rootStyle, measure, active?.index) {
            with(density) {
                // 长纲只精确测量正在输入的节点，避免每次按键对整本书排版。
                labels.mapIndexed { i, label ->
                    val font = if (i == 0) rootStyle else style
                    val width =
                        if (labels.size <= 128 || active?.index == i)
                            measure.measure(label, style = font, maxLines = 1, softWrap = false).size.width.toFloat()
                        else label.sumOf { if (it.code < 128) .65 else 1.0 }.toFloat() * font.fontSize.toPx()
                    Size(
                        (width + 28.dp.toPx()).coerceIn(52.dp.toPx(), 360.dp.toPx()),
                        maxOf(40.dp.toPx(), font.lineHeight.toPx() + 14.dp.toPx()),
                    )
                }
            }
        }
    val graph = remember(outline, sizes, layout) { MindLayout(outline, layout, sizes, gap) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    val fit =
        minOf(
            1.2f,
            (viewport.width - gap).coerceAtLeast(1f) / graph.bounds.width,
            (viewport.height - gap).coerceAtLeast(1f) / graph.bounds.height,
        )
    // 小图优先完整显示末端节点；长篇大纲则从可读的根节点开始。
    // 只读面板拉伸时保留中心节点与手动缩放，宽度变化时才重新定位。
    val resetHeight = if (readOnly) 0 else viewport.height
    var zoom by remember(layout, viewport.width, resetHeight) { mutableFloatStateOf(if (fit >= .5f) minOf(fit, 1f) else .68f) }
    var offset by
        remember(layout, viewport.width, resetHeight) {
            // 超长树保留可读字号，将根停在生长方向的起点，避免空掉半屏。
            val focus = graph.bounds.center * zoom
            val rootRoom =
                Offset(
                    (center.x - graph.boxes.first().width * zoom / 2 - gap / 2).coerceAtLeast(0f),
                    (center.y - graph.boxes.first().height * zoom / 2 - gap / 2).coerceAtLeast(0f),
                )
            mutableStateOf(
                center - Offset(focus.x.coerceIn(-rootRoom.x, rootRoom.x), focus.y.coerceIn(-rootRoom.y, rootRoom.y))
            )
        }
    val selected = active?.index ?: 0
    val box = graph.boxes[selected]
    val direction = graph.growth(selected)
    val pad = with(density) { 24.dp.toPx() }
    val editingWidth = minOf(box.width, (viewport.width - 2 * pad).coerceAtLeast(1f))
    LaunchedEffect(active, box, viewport) {
        if (active == null || viewport.width == 0) return@LaunchedEffect
        // 输入时保持字号可读，必要时平移画布，使光标和下一次添加的按钮都可见。
        val anchor = offset + box.center * zoom
        zoom = 1f
        val room =
            Offset(
                ((viewport.width - editingWidth) / 2 - pad).coerceAtLeast(0f),
                ((viewport.height - box.height) / 2 - pad).coerceAtLeast(0f),
            )
        val target = center - direction * pad
        offset =
            Offset(
                anchor.x.coerceIn(target.x - room.x, target.x + room.x),
                anchor.y.coerceIn(target.y - room.y, target.y + room.y),
            ) - box.center
    }
    fun transform(at: Offset, pan: Offset, change: Float) {
        val next = (zoom * change).coerceIn(minOf(.25f, fit), 4f)
        offset = at + pan + (offset - at) * (next / zoom)
        zoom = next
    }
    val open by rememberUpdatedState(select)
    val edit by rememberUpdatedState(start)
    val stop by rememberUpdatedState(finish)
    Column(modifier.fillMaxSize().background(c.surface.copy(.68f))) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().onSizeChanged { size ->
            if (readOnly && viewport.width == size.width && viewport.height > 0) {
                offset += Offset(0f, (size.height - viewport.height) / 2f)
            }
            viewport = size
        }) {
            Canvas(
                Modifier.fillMaxSize()
                    .semantics {
                        contentDescription = "思维导图画布"
                        stateDescription = "${labels.size - 1} 个节点，缩放 ${(zoom * 100).toInt()}%"
                        if (labels.size > 1)
                            onClick("浏览节点") {
                                list()
                                true
                            }
                        else if (!readOnly)
                            onClick("添加一级节点") {
                                edit(0, true)
                                true
                            }
                    }
                    .pointerInput(graph, viewport) {
                        detectTransformGestures { at, pan, scale, _ ->
                            stop()
                            transform(at, pan, scale)
                        }
                    }
                    .pointerInput(graph, viewport, readOnly, active) {
                        fun hit(tap: Offset): Int {
                            val at = (tap - offset) / zoom
                            val index = graph.boxes.indexOfFirst { it.inflate(gap * .4f).contains(at) }
                            return if (active?.pending == true && index > selected) index - 1 else index
                        }
                        detectTapGestures(
                            onLongPress = { tap ->
                                val i = hit(tap)
                                if (i > 0) open(i)
                            }
                        ) { tap ->
                            val i = hit(tap)
                            when {
                                i < 0 -> stop()
                                !readOnly -> edit(i, false)
                                i > 0 -> open(i)
                            }
                        }
                    }
            ) {
                val visible = Rect(-offset / zoom, Size(size.width / zoom, size.height / zoom))
                val radius = CornerRadius(6.dp.toPx())
                val stroke = Stroke(maxOf(.75f / zoom, 1.2.dp.toPx()))
                val path = Path()
                withTransform({
                    translate(offset.x, offset.y)
                    scale(zoom, zoom, Offset.Zero)
                }) {
                    for (i in 1..graph.boxes.lastIndex) {
                        val parent = graph.boxes[outline.nodes[i].parent]
                        val child = graph.boxes[i]
                        val a: Offset
                        val b: Offset
                        if (graph.vertical) {
                            val down = child.top > parent.bottom
                            a = if (down) parent.bottomCenter else parent.topCenter
                            b = if (down) child.topCenter else child.bottomCenter
                        } else {
                            val right = child.left > parent.right
                            a = if (right) parent.centerRight else parent.centerLeft
                            b = if (right) child.centerLeft else child.centerRight
                        }
                        if (
                            maxOf(a.x, b.x) < visible.left ||
                                minOf(a.x, b.x) > visible.right ||
                                maxOf(a.y, b.y) < visible.top ||
                                minOf(a.y, b.y) > visible.bottom
                        )
                            continue
                        val bend = if (graph.vertical) Offset(0f, (b.y - a.y) / 2) else Offset((b.x - a.x) / 2, 0f)
                        path.moveTo(a.x, a.y)
                        path.cubicTo(a.x + bend.x, a.y + bend.y, b.x - bend.x, b.y - bend.y, b.x, b.y)
                    }
                    drawPath(path, c.outline.copy(.70f), style = stroke)
                    graph.boxes.forEachIndexed { i, box ->
                        if (i == active?.index) return@forEachIndexed
                        if (!box.overlaps(visible)) return@forEachIndexed
                        val root = i == 0
                        drawRoundRect(if (root) c.primary else c.surfaceContainerHigh, box.topLeft, box.size, radius)
                        if (zoom * box.height < 5f) return@forEachIndexed
                        val line =
                            measure.measure(
                                labels[i],
                                style = if (root) rootStyle else style,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                constraints =
                                    Constraints(maxWidth = (box.width - 20.dp.toPx()).toInt().coerceAtLeast(1)),
                            )
                        drawText(
                            line,
                            color = if (root) c.onPrimary else c.onSurface,
                            topLeft = box.center - Offset(line.size.width / 2f, line.size.height / 2f),
                        )
                    }
                }
            }
            val position = offset + box.center * zoom
            if (active != null)
                key(active) {
                    val focus = remember { FocusRequester() }
                    val shape = MaterialTheme.shapes.small
                    BasicTextField(
                        active.field,
                        input,
                        Modifier.offset { (position - Offset(editingWidth / 2, box.height / 2)).round() }
                            .size(with(density) { editingWidth.toDp() }, with(density) { box.height.toDp() })
                            .background(c.surface, shape)
                            .border(1.5.dp, c.tertiary, shape)
                            .padding(horizontal = 10.dp)
                            .focusRequester(focus)
                            .semantics { contentDescription = "导图节点内容" },
                        textStyle = (if (selected == 0) rootStyle else style).copy(color = c.onSurface),
                        cursorBrush = SolidColor(c.tertiary),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { finish() }),
                        decorationBox = { field ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                                if (active.field.text.isEmpty()) Text("空", color = c.onSurfaceVariant, style = style)
                                field()
                            }
                        },
                    )
                    LaunchedEffect(focus) { focus.requestFocus() }
                }
            if (!readOnly && zoom >= .45f) {
                val half =
                    if (graph.vertical) box.height * zoom / 2
                    else if (active != null) editingWidth / 2 else box.width * zoom / 2
                val scale = minOf(1f, zoom)
                val plus = position + direction * (half + pad * scale)
                IconButton(
                    { start(selected, true) },
                    Modifier.offset { (plus - Offset(pad, pad)).round() }.size(48.dp),
                ) {
                    Icon(
                        InkIcon.Plus,
                        "添加子节点",
                        Modifier.size(24.dp * scale.coerceAtLeast(.72f))
                            .background(c.tertiary, CircleShape)
                            .padding(3.dp),
                        c.onTertiary,
                    )
                }
            }
        }
        FormRule()
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = structure) {
                Text("结构")
                Icon(InkIcon.ChevronDown, null, Modifier.size(16.dp))
            }
            IconButton(onClick = toggle) {
                if (full) Icon(InkIcon.X, "退出全屏导图") else Icon(InkIcon.SelectText, "全屏导图")
            }
            IconButton(
                onClick = {
                    finish()
                    zoom = fit
                    offset = center - graph.bounds.center * fit
                }
            ) {
                Icon(InkIcon.Map, "适配全图")
            }
            if (!readOnly)
                IconButton(onClick = { start(0, true) }) { Icon(InkIcon.SquarePlus, "添加一级节点", tint = c.tertiary) }
            IconButton(onClick = list, enabled = labels.size > 1) { Icon(InkIcon.Menu, "节点列表") }
            IconButton(
                onClick = {
                    finish()
                    transform(center, Offset.Zero, .75f)
                }
            ) {
                Icon(InkIcon.Minus, "缩小导图")
            }
            IconButton(
                onClick = {
                    finish()
                    transform(center, Offset.Zero, 1.33f)
                }
            ) {
                Icon(InkIcon.Plus, "放大导图")
            }
        }
    }
}
