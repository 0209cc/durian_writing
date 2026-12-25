package com.liulian.writing

import android.content.Context
import android.os.BatteryManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.*

/** 翻页只依赖阅读位置；书稿预览不创建拆书会话，也不写在线书架。 */
internal interface PageNavigation {
    val anchor: Int
    val feedback: String get() = ""
    val webFace: android.graphics.Typeface? get() = null
    fun turn(volume: ReadingVolume, index: Int, last: Boolean = false)
    fun markPage(volume: ReadingVolume, offset: Int)
    fun exitPage()
}

@Composable
internal fun PagedChapter(
    reader: PageNavigation,
    book: ReadingVolume,
    chapter: Chapter,
    enabled: Boolean,
    notify: (String) -> Unit,
) {
    var body by remember { mutableStateOf(IntSize.Zero) }
    val metrics =
        with(LocalDensity.current) {
            LeafMetrics(
                body.width,
                body.height,
                18.sp.toPx(),
                22.sp.toPx(),
                15.dp.roundToPx(),
                reader.webFace,
                writingTypeface(),
            )
        }
    // 屏幕可用高度变化会重新分页，但不应把用户正在选的目录或书源一起关掉。
    var sources by rememberSaveable { mutableStateOf(false) }
    var directory by rememberSaveable { mutableStateOf(false) }
    if (sources && reader is StudyReader) ReadingSourcePicker(reader, book, enabled) { sources = false }
    if (directory) ReadingDirectory(book, { directory = false }) { index ->
        directory = false
        if (index != book.position) reader.turn(book, index)
    }
    val pickSource = { if (reader is StudyReader) sources = true else directory = true }
    // 换章时保留旧页，目标正文排好后才接着翻，避免「空纸 → 原页 → 正在排版」的闪动。
    key(metrics.copy(webFace = null)) {
        var leaves by remember { mutableStateOf<ReadingLeaves?>(null) }
        var failed by remember(chapter.id) { mutableStateOf(false) }
        var prepared by remember(chapter.id, book.position, metrics) { mutableStateOf(false) }
        LaunchedEffect(chapter.id, book.position, metrics) {
            if (metrics.width <= 0 || metrics.height <= 0) return@LaunchedEffect
            try {
                leaves = withContext(Dispatchers.Default) { paginateChapter(chapter, metrics) }
                prepared = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        val layout = leaves
        val measure: (IntSize) -> Unit = { body = it }
        if (layout == null || failed)
            ReaderSheet(Modifier.fillMaxSize(), reader, book, enabled, measure, pickSource) {
                Text(
                    if (failed) "排版失败，请返回目录重新打开" else "正在排版…",
                    Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        else TurningLeaf(layout, reader, book, enabled && prepared, notify, measure, pickSource) { directory = true }
    }
}

@Composable
private fun ReaderSheet(
    modifier: Modifier,
    reader: PageNavigation,
    book: ReadingVolume,
    enabled: Boolean,
    measure: (IntSize) -> Unit,
    pickSource: () -> Unit,
    bodyModifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val pos = book.position
    val gutter = Modifier.padding(horizontal = PaperSpace.section + 6.dp)
    Box(modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
        Row(Modifier.fillMaxWidth().then(gutter), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(interactionSource = null, indication = null, onClickLabel =
                        if (reader !is StudyReader) "关闭预览" else if (enabled) "返回目录" else "取消读取"
                    ) { reader.exitPage() }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(InkIcon.ChevronLeft, null, Modifier.size(18.dp), tint = secondary)
                Text(
                    book.title,
                    color = secondary,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (reader is StudyReader) {
                TextButton(pickSource, enabled = enabled) { Text("换书源", fontSize = 14.sp) }
                TextButton({ if (enabled) reader.analyzeChapter(book) else reader.exitPage() }) {
                    Text(if (enabled) "拆解本章" else "取消", color = secondary, fontSize = 14.sp)
                }
            } else {
                Text("只读预览", style = MaterialTheme.typography.labelMedium, color = secondary)
                IconButton(pickSource, enabled = enabled) { Icon(InkIcon.List, "打开目录", tint = secondary) }
                IconButton(reader::exitPage) { Icon(InkIcon.X, "关闭预览", tint = secondary) }
            }
        }
        // 点击区域包含纸张留白，分页仍按扣除页边距后的正文宽度计算。
        Box(Modifier.fillMaxWidth().weight(1f).then(bodyModifier).then(gutter).onSizeChanged(measure)) {
            content()
            if (reader.feedback.isNotBlank())
                Surface(
                    Modifier.fillMaxWidth().align(Alignment.BottomCenter),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Text(
                        reader.feedback,
                        Modifier.padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (enabled) MaterialTheme.colorScheme.error else secondary,
                        fontSize = 14.sp,
                    )
                }
        }
        ReaderFooter(pos + 1, book.titles.size, secondary, gutter)
    }
    }
}

@Composable
private fun ReaderFooter(chapter: Int, total: Int, ink: Color, modifier: Modifier) {
    val ctx = LocalContext.current.applicationContext
    var time by remember { mutableStateOf("") }
    var level by remember { mutableIntStateOf(-1) }
    LaunchedEffect(ctx) {
        val manager = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val format = DateTimeFormatter.ofPattern("HH:mm")
        while (isActive) {
            time = LocalTime.now().format(format)
            level = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1
            delay(60000L - System.currentTimeMillis() % 60000L)
        }
    }
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$chapter/$total",
            Modifier.weight(1f).semantics { contentDescription = "第 $chapter 章，共 $total 章" },
            fontSize = 14.sp,
            color = ink,
        )
        Text(time, fontSize = 14.sp, color = ink)
        Spacer(Modifier.width(12.dp))
        Canvas(
            Modifier.size(23.dp, 11.dp).semantics { contentDescription = if (level >= 0) "电量 $level%" else "电量未知" }
        ) {
            val unit = size.height / 11
            drawRoundRect(ink, Offset(unit, unit), Size(18 * unit, 9 * unit), CornerRadius(1.4f * unit), Stroke(unit))
            drawRect(ink, Offset(20.5f * unit, 3.5f * unit), Size(1.5f * unit, 4 * unit))
            if (level >= 0) drawRect(ink, Offset(2.5f * unit, 2.5f * unit), Size(15 * unit * level / 100, 6 * unit))
            else drawLine(ink, Offset(7 * unit, 5.5f * unit), Offset(13 * unit, 5.5f * unit), unit)
        }
    }
}

@Composable
private fun TurningLeaf(
    layout: ReadingLeaves,
    reader: PageNavigation,
    book: ReadingVolume,
    enabled: Boolean,
    notify: (String) -> Unit,
    measure: (IntSize) -> Unit,
    pickSource: () -> Unit,
    openDirectory: () -> Unit,
) {
    var visible by remember { mutableStateOf(layout) }
    var page by remember { mutableIntStateOf(layout.pageAt(reader.anchor)) }
    var drag by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    var crossing by remember { mutableIntStateOf(0) }
    var tilt by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val paper = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onSurface
    val front = remember(visible, ink) { LeafPaint(visible, ink) }
    val incoming = remember(layout, ink) { LeafPaint(layout, ink) }
    val labels =
        remember(visible, page) {
            visible.pages[page]
                .groupBy { it.heading }
                .values
                .map { lines ->
                    AnnotatedString(visible.text.substring(lines.first().start, lines.last().end).trimEnd())
                }
        }
    suspend fun finish(to: Float) {
        if (drag == to) return
        val ms = (190 * abs(to - drag)).toInt().coerceIn(75, 190)
        animate(drag, to, animationSpec = tween(ms, easing = LinearOutSlowInEasing)) { value, _ -> drag = value }
    }
    // 翻章请求成功与失败都从当前折痕继续；加载期间不清空正文、不重置手势。
    LaunchedEffect(layout, enabled, crossing) {
        if (!enabled || (crossing == 0 && layout === visible)) return@LaunchedEffect
        if (layout !== visible) {
            if (crossing != 0) finish(-crossing.toFloat())
            page = layout.pageAt(reader.anchor)
            visible = layout
        } else finish(0f)
        drag = 0f
        settling = false
        crossing = 0
    }
    fun settle(direction: Int) {
        if (!enabled || settling || visible !== layout) return
        val next = page + direction
        val cross = next !in layout.pages.indices
        val edge = cross && book.position + direction !in book.titles.indices
        settling = true
        if (cross && !edge) {
            crossing = direction
            reader.turn(book, book.position + direction, last = direction < 0)
            return
        }
        scope.launch {
            try {
                finish(if (edge) 0f else -direction.toFloat())
                when {
                    direction == 0 -> Unit
                    edge -> notify(if (direction < 0) "已经是第一页" else "已经是最后一页")
                    else -> {
                        page = next
                        reader.markPage(book, layout.pages[next].first().start)
                    }
                }
            } finally {
                drag = 0f
                settling = false
            }
        }
    }
    // ::settle 不按捕获值判等，换章后会让手势继续使用旧章节和旧排版。
    val change by rememberUpdatedState { direction: Int -> settle(direction) }
    val active by rememberUpdatedState(enabled && !settling && layout === visible)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var textOrigin by remember { mutableStateOf(Offset.Zero) }
    val fold = remember { PaperFold() }
    // 跨章未就绪时只掀起页边，不让整张纸先翻过去。记录真实拖距供松手判断。
    var raw by remember { mutableFloatStateOf(0f) }
    // 纸背与投影贯穿整个窗口；正文在自己的画布中精确对齐，页眉页脚只绘制一次。
    val sheet =
        Modifier.fillMaxSize()
            .testTag("reading-leaf")
            .onSizeChanged { fold.size = it }
            .onGloballyPositioned { origin = it.positionInRoot() }
            .drawWithContent {
                drawContent()
                if (drag != 0f) fold.shade(this, drag, tilt, paper, front, page, textOrigin - origin)
            }
            .pointerInput(enabled) {
                if (enabled)
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (active) {
                                raw = 0f
                                tilt = (it.y / size.height * 2f - 1f).coerceIn(-1f, 1f)
                            }
                        },
                        onDragCancel = { change(0) },
                        onDragEnd = {
                            change(
                                when {
                                    raw < -.12f -> 1
                                    raw > .12f -> -1
                                    else -> 0
                                }
                            )
                        },
                    ) { event, amount ->
                        event.consume()
                        if (active) {
                            raw = (raw + amount / size.width).coerceIn(-1f, 1f)
                            val target = page + if (raw < 0) 1 else -1
                            drag = if (target in visible.pages.indices) raw else raw / (1f + 6f * abs(raw))
                        }
                    }
            }
    // 全局按压效果会将整页缩到 98%，此处禁用，保留原生点击语义。
    val bodyModifier = Modifier.clickable(
        interactionSource = null, indication = null, enabled = active, onClickLabel = "打开书籍目录", onClick = openDirectory,
    )
    ReaderSheet(sheet, reader, book, enabled, measure, pickSource, bodyModifier) {
        Canvas(
            Modifier.fillMaxSize().onGloballyPositioned { textOrigin = it.positionInRoot() }.semantics {
                this[SemanticsProperties.Text] = labels
                stateDescription = "本章第 ${page+1} 页，共 ${visible.pages.size} 页"
                customActions =
                    listOf(
                        CustomAccessibilityAction("上一页") {
                            change(-1)
                            true
                        },
                        CustomAccessibilityAction("下一页") {
                            change(1)
                            true
                        },
                    )
            }
        ) {
            val next = page + if (drag < 0f) 1 else -1
            val cross = next !in visible.pages.indices
            if (drag == 0f || (cross && layout === visible)) front.draw(this, page)
            else {
                val offset = textOrigin - origin
                val mask = fold.frontMask(drag, tilt, offset)
                clipPath(mask) { front.draw(this, page) }
                clipPath(mask, ClipOp.Difference) {
                    if (cross) incoming.draw(this, if (drag < 0) 0 else layout.pages.lastIndex)
                    else front.draw(this, next)
                }
            }
        }
    }
}

private class LeafPaint(val layout: ReadingLeaves, ink: Color) {
    private val normal = layout.metrics.paint(false).apply { color = ink.toArgb() }
    private val bold = layout.metrics.paint(true).apply { color = ink.toArgb() }

    fun draw(scope: DrawScope, index: Int) {
        val canvas = scope.drawContext.canvas.nativeCanvas
        for (line in layout.pages[index]) {
            val end = if (layout.text[line.end - 1] == '\n') line.end - 1 else line.end
            canvas.drawText(layout.text, line.start, end, 0f, line.baseline, if (line.heading) bold else normal)
        }
    }
}

/** 正文裁剪和全屏折痕使用同一条轴。翻动仅重绘，不平移内容、不重复绘制 Compose 控件。 */
private class PaperFold {
    var size = IntSize.Zero
    private val mask = Path()
    private fun center(delta: Float) = (if (delta < 0) 1f + delta else delta) * size.width
    private fun radius(delta: Float) = minOf(size.width * .18f, size.height * .16f) * 4 * abs(delta) * (1 - abs(delta))

    fun frontMask(delta: Float, tilt: Float, offset: Offset): Path {
        val x = center(delta) - offset.x
        val skew = radius(delta) * tilt * .27f
        val edge = (if (delta < 0) 0f else size.width.toFloat()) - offset.x
        return mask.apply {
            reset()
            moveTo(edge, -offset.y)
            lineTo(x + skew, -offset.y)
            lineTo(x - skew, size.height - offset.y)
            lineTo(edge, size.height - offset.y)
            close()
        }
    }

    fun shade(scope: DrawScope, delta: Float, tilt: Float, paper: Color, front: LeafPaint, page: Int, offset: Offset) {
        val band = radius(delta)
        if (band < 1f) return
        val x = center(delta)
        val direction = if (delta < 0) 1f else -1f
        val h = size.height.toFloat()
        val angle = Math.toDegrees(kotlin.math.atan2((band * tilt * .54f).toDouble(), h.toDouble())).toFloat()
        val night = paper.luminance() < .35f
        with(scope) {
            // 将局部坐标系原点放到折线上，沿法线绘制纸背、压痕和落影。两端越过屏幕再裁切。
            translate(x, h / 2) {
                rotate(angle, Offset.Zero) {
                    scale(direction, 1f, Offset.Zero) {
                        val light = if (night) .09f else .38f
                        val shadow = if (night) .46f else .23f
                        val pos = Offset(0f, -h)
                        val sheet = Size(band, 2 * h)
                        drawRect(paper, pos, sheet)
                        clipRect(0f, -h, band, h) {
                            scale(-direction, 1f, Offset.Zero) {
                                rotate(-angle, Offset.Zero) {
                                    translate(offset.x - x, offset.y - h / 2) { front.draw(this, page) }
                                }
                            }
                            drawRect(paper.copy(alpha = if (night) .88f else .80f), pos, sheet)
                        }
                        val start = -band * .15f
                        val end = band * 1.56f
                        drawRect(
                            Brush.horizontalGradient(
                                0f to Color.Transparent, .0877f to Color.Black.copy(shadow),
                                .16f to Color.Black.copy(shadow * .28f), .38f to Color.White.copy(light),
                                .59f to Color.White.copy(light * .28f), .67f to Color.Black.copy(shadow * .32f),
                                .675f to Color.Black.copy(shadow), .8f to Color.Black.copy(shadow * .36f),
                                1f to Color.Transparent, startX = start, endX = end,
                            ), Offset(start, -h), Size(end - start, 2 * h),
                        )
                    }
                }
            }
        }
    }
}
