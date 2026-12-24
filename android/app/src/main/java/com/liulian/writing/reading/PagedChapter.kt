package com.liulian.writing

import android.content.Context
import android.os.BatteryManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.*

@Composable
internal fun PagedChapter(
    reader: StudyReader,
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
    if (sources) ReadingSourcePicker(reader, book, enabled) { sources = false }
    if (directory) ReadingDirectory(book, { directory = false }) { index ->
        directory = false
        if (index != book.position) reader.turn(book, index)
    }
    val pickSource = { sources = true }
    key(metrics, chapter.id) {
        var leaves by remember { mutableStateOf<ReadingLeaves?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (metrics.width <= 0 || metrics.height <= 0) return@LaunchedEffect
            try {
                leaves = withContext(Dispatchers.Default) { paginateChapter(chapter, metrics) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
        }
        val layout = leaves
        val measure: (IntSize) -> Unit = { body = it }
        if (layout == null)
            ReaderSheet(Modifier.fillMaxSize(), reader, book, enabled, measure, pickSource) {
                Text(
                    if (failed) "排版失败，请返回目录重新打开" else "正在排版…",
                    Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        else TurningLeaf(layout, reader, book, enabled, notify, measure, pickSource) { directory = true }
    }
}

@Composable
private fun ReaderSheet(
    modifier: Modifier,
    reader: StudyReader,
    book: ReadingVolume,
    enabled: Boolean,
    measure: (IntSize) -> Unit,
    pickSource: () -> Unit,
    measureHeader: (IntSize) -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val pos = book.position
    Column(modifier.padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth().onSizeChanged(measureHeader), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(onClickLabel = if (enabled) "返回目录" else "取消读取") { reader.exitPage() }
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
            TextButton(pickSource, enabled = enabled) { Text("换书源", fontSize = 14.sp) }
            if (enabled && reader.webFace != null) Text("仅供阅读", color = secondary, fontSize = 14.sp)
            else
                TextButton({ if (enabled) reader.analyzeChapter(book) else reader.exitPage() }) {
                    Text(if (enabled) "拆解本章" else "取消", color = secondary, fontSize = 14.sp)
                }
        }
        Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged(measure)) {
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
        ReaderFooter(pos + 1, book.titles.size, secondary)
    }
}

@Composable
private fun ReaderFooter(chapter: Int, total: Int, ink: Color) {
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
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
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
    reader: StudyReader,
    book: ReadingVolume,
    enabled: Boolean,
    notify: (String) -> Unit,
    measure: (IntSize) -> Unit,
    pickSource: () -> Unit,
    openDirectory: () -> Unit,
) {
    var page by remember { mutableIntStateOf(layout.pageAt(reader.anchor)) }
    var drag by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    var tilt by remember { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    val width = layout.metrics.width.toFloat()
    val paper = MaterialTheme.colorScheme.background
    val ink = MaterialTheme.colorScheme.onSurface
    val normal = remember(layout, ink) { layout.metrics.paint(false).apply { color = ink.toArgb() } }
    val bold = remember(layout, ink) { layout.metrics.paint(true).apply { color = ink.toArgb() } }
    val labels =
        remember(page) {
            layout.pages[page]
                .groupBy { it.heading }
                .values
                .map { lines ->
                    AnnotatedString(layout.text.substring(lines.first().start, lines.last().end).trimEnd())
                }
        }
    fun settle(direction: Int) {
        if (!enabled || settling) return
        val next = page + direction
        val cross = next !in layout.pages.indices
        val edge = cross && book.position + direction !in book.titles.indices
        settling = true
        scope.launch {
            try {
                animate(drag, if (edge) 0f else -direction.toFloat(), animationSpec = tween(185)) { value, _ ->
                    drag = value
                }
                when {
                    direction == 0 -> Unit
                    edge -> notify(if (direction < 0) "已经是第一页" else "已经是最后一页")
                    cross -> reader.turn(book, book.position + direction, last = direction < 0)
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
    val change by rememberUpdatedState(::settle)
    var top by remember { mutableIntStateOf(0) }
    fun DrawScope.drawPage(index: Int) {
        val lines = layout.pages.getOrNull(index) ?: return
        val canvas = drawContext.canvas.nativeCanvas
        for (line in lines) canvas.drawText(layout.slice(line), 0f, line.baseline, if (line.heading) bold else normal)
    }
    // 同一章的相邻页共用页眉和页脚。折痕按整张纸裁剪，正文仍按实际可用高度分页。
    val sheet =
        Modifier.fillMaxSize()
            .testTag("reading-leaf")
            .drawWithContent {
                if (drag == 0f) drawContent()
                else {
                    val target = page + if (drag < 0) 1 else -1
                    drawFold(drag, tilt, paper, { drawContent() }) {
                        if (target in layout.pages.indices) {
                            val y = top.toFloat()
                            clipRect(top = y, bottom = y + layout.metrics.height, clipOp = ClipOp.Difference) {
                                this@drawWithContent.drawContent()
                            }
                            translate((size.width - width) / 2f, y) { drawPage(target) }
                        }
                    }
                }
            }
            .pointerInput(enabled) {
                if (enabled)
                    detectHorizontalDragGestures(
                        onDragStart = { if (!settling) tilt = if (it.y < size.height / 2) -1f else 1f },
                        onDragCancel = { change(0) },
                        onDragEnd = {
                            change(
                                when {
                                    drag < -.12f -> 1
                                    drag > .12f -> -1
                                    else -> 0
                                }
                            )
                        },
                    ) { event, amount ->
                        event.consume()
                        if (!settling) drag = (drag + amount / size.width).coerceIn(-1f, 1f)
                    }
            }
    ReaderSheet(sheet, reader, book, enabled, measure, pickSource, { top = it.height }) {
        Canvas(
            // 轻点正文只开浮层；整页横滑一旦接管手势，点击就会自动取消。
            Modifier.fillMaxSize().clickable(enabled && !settling, onClickLabel = "打开书籍目录", onClick = openDirectory).semantics {
                this[SemanticsProperties.Text] = labels
                stateDescription = "本章第 ${page+1} 页，共 ${layout.pages.size} 页"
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
            drawPage(page)
        }
    }
}

/** 沿移动的折痕裁剪书页再把正面靠近折痕的窄条翻到背面 */
private fun DrawScope.drawFold(delta: Float, tilt: Float, paper: Color, current: () -> Unit, adjacent: () -> Unit) {
    val w = size.width
    val h = size.height
    val t = abs(delta)
    val dir = if (delta < 0) 1f else -1f
    val x = if (delta < 0) (1 - t) * w else t * w
    val band = w * .14f * (4 * t * (1 - t))
    val skew = band * tilt * .45f
    val start = if (dir > 0) 0f else w
    val fold =
        Path().apply {
            moveTo(start, 0f)
            lineTo(x + skew, 0f)
            lineTo(x - skew, h)
            lineTo(start, h)
            close()
        }
    clipPath(fold) { current() }
    clipPath(fold, ClipOp.Difference) { adjacent() }
    if (band < 1f) return
    val back =
        Path().apply {
            moveTo(x + skew, 0f)
            lineTo(x + skew + dir * band * .7f, 0f)
            lineTo(x - skew + dir * band, h)
            lineTo(x - skew, h)
            close()
        }
    val a = Offset(x + skew, 0f)
    val b = a + Offset(dir * band, dir * band * 2 * skew / h)
    clipPath(back) {
        drawRect(paper)
        scale(-1f, 1f, Offset(x, h / 2)) { current() }
        drawRect(paper.copy(alpha = .9f))
        drawRect(
            Brush.linearGradient(listOf(Color.Black.copy(.24f), Color.White.copy(.23f), Color.Black.copy(.12f)), a, b)
        )
    }
    clipPath(back, ClipOp.Difference) {
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Color.Black.copy(.24f), Color.Transparent),
                a,
                b + (b - a) * .35f,
            )
        )
    }
}
