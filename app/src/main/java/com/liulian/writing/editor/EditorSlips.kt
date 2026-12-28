package com.liulian.writing

import android.content.Context
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class Slip(val label: String, val hint: String) {
    Plan("章纲", "本章目标、转折和悬念…"),
    Memo("便签", "记下这一章的灵感…");

    fun text(chapter: Chapter) = if (this == Plan) chapter.plan else chapter.memo

    fun edit(session: EditorSession, chapter: Chapter, value: String, cursor: Int? = null) {
        if (session.chapter.id == chapter.id)
            session.update(chapter.id) {
                if (this == Plan) it.copy(plan = value) else it.updateMemo(text = value, cursor = cursor)
            }
    }
}

/** 是否固定只影响本机显示而便签内容跟着章节保存 */
internal class SlipPins(context: Context) {
    private val store = context.getSharedPreferences("editor-input", Context.MODE_PRIVATE)
    var visible by mutableStateOf(Slip.entries.filter { store.getBoolean("pin-${it.name}", true) })
        private set

    fun set(slip: Slip, show: Boolean) {
        store.edit { putBoolean("pin-${slip.name}", show) }
        visible = Slip.entries.filter { if (it == slip) show else it in visible }
    }
}

@Composable
internal fun SlipSettings(chapter: Chapter, session: EditorSession, pins: SlipPins, close: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf(Slip.Plan) }
    val focus = LocalFocusManager.current
    EditorDialog("章纲与便签", close) {
        Slip.entries.forEach { item ->
            val shown = item in pins.visible
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        shown,
                        role = Role.Switch,
                        onValueChange = { pins.set(item, it) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${item.label}悬浮在顶部", Modifier.weight(1f))
                Switch(shown, onCheckedChange = null)
            }
        }
        Row {
            Slip.entries.forEach { item ->
                TextButton(
                    {
                        focus.clearFocus()
                        selected = item
                    },
                    Modifier.semantics { this.selected = selected == item },
                ) {
                    Text(
                        "编辑${item.label}",
                        color =
                            if (selected == item) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        key(selected) {
            val item = selected
            PaperField(
                item.text(chapter),
                { item.edit(session, chapter, it) },
                Modifier.fillMaxWidth().semantics { contentDescription = "${item.label}内容" },
                placeholder = { Text(item.hint) },
                visualTransformation = if (item == Slip.Memo) memoTransformation(MaterialTheme.colorScheme, chapter.memoInk, chapter.memoInks) else VisualTransformation.None,
                minLines = 3,
                maxLines = 6,
            )
        }
        Text(
            if (selected == Slip.Plan) "与本章蓝图同步，自动保存" else "与素材库的灵感便签同步，不随正文发给智能体",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
    }
}

// 拖动时只更新布局以免手指每动一下都要改写书稿
// 再次拖动时从画面上停住的位置接着移动
internal class SlipMotion(private val scope: CoroutineScope, val small: Float, val tall: Float, open: Boolean) {
    var height by mutableFloatStateOf(if (open) small else 0f)
        private set

    var enlarged by mutableStateOf(false)
        private set

    private var motion: Job? = null
    private var origin = 0f
    private var travel = 0f

    fun reset() {
        motion?.cancel()
        height = 0f
        enlarged = false
    }

    fun grab() {
        motion?.cancel()
        origin = height
        travel = 0f
    }

    fun drag(delta: Float, resize: Boolean) {
        travel += delta
        height = (origin + travel).coerceIn(if (resize) small else 0f, if (resize || enlarged) tall else small)
    }

    // 导图按实际可见高度接着拖，抵达边界后反向移动也能立即响应，松手不吸附。
    fun resizeMap(delta: Float, minimum: Float) {
        height = (height + delta).coerceIn(minimum, tall)
        enlarged = height > small
    }

    fun release(resize: Boolean, velocity: Float, threshold: Float, done: () -> Unit = {}) {
        val low = if (resize) small else 0f
        val high = if (resize || enlarged) tall else small
        val up =
            when {
                kotlin.math.abs(velocity) >= threshold * 35 -> velocity > 0f
                kotlin.math.abs(travel) >= threshold -> travel > 0f
                else -> height > (low + high) / 2f
            }
        settle(if (up) high else low, velocity, done)
    }

    fun settle(target: Float, velocity: Float = 0f, done: () -> Unit = {}) {
        motion?.cancel()
        enlarged = target > small
        motion = scope.launch {
            animate(height, target, velocity, spring(dampingRatio = 1f, stiffness = 850f)) { value, _ ->
                height = value.coerceIn(0f, tall)
            }
            height = target
            if (target == 0f) done()
        }
    }
}

@Composable
internal fun SlipTab(item: Slip, expanded: Boolean, motion: SlipMotion, show: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    val active = if (expanded) c.tertiary else c.onSurfaceVariant
    val onShow by rememberUpdatedState(show)
    val threshold = with(LocalDensity.current) { 10.dp.toPx() }
    val drag = rememberDraggableState { motion.drag(it, false) }
    Row(
        Modifier.heightIn(min = 48.dp)
            .draggable(
                drag,
                Orientation.Vertical,
                onDragStarted = {
                    motion.grab()
                    if (!expanded) onShow(true)
                },
                onDragStopped = { speed -> motion.release(false, speed, threshold) { onShow(false) } },
            )
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(role = Role.Button, onClickLabel = if (expanded) "收起" else "展开") {
                if (expanded) motion.settle(0f) { onShow(false) }
                else {
                    show(true)
                    motion.settle(motion.small)
                }
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (item == Slip.Plan) InkIcon.ListOrdered else InkIcon.NotebookText, null, Modifier.size(16.dp), active)
        Text(
            item.label,
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = active,
        )
        Icon(if (expanded) InkIcon.ChevronUp else InkIcon.ChevronDown, null, Modifier.size(14.dp), active)
    }
}

@Composable
internal fun SlipPanel(
    item: Slip,
    chapter: Chapter,
    session: EditorSession,
    motion: SlipMotion,
    focusChanged: (Boolean) -> Unit,
    expandEditor: () -> Unit,
    hide: () -> Unit,
    unpin: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val value = item.text(chapter)
    var graph by rememberSaveable(chapter.id, item) { mutableStateOf(false) }
    var fieldValue by remember(chapter.id, item) { mutableStateOf(TextFieldValue(value)) }
    val field = if (fieldValue.text == value) fieldValue else fieldValue.copy(text = value, composition = null)
    val threshold = with(LocalDensity.current) { 8.dp.toPx() }
    val resize = rememberDraggableState { motion.drag(it, true) }
    // 头栏、导图工具栏、手柄各占 48 dp，至少再留一行节点。正文预留量由编辑器的 tall 限制。
    val mapMinimum = with(LocalDensity.current) { 192.dp.toPx() }
    val fullOnly = motion.tall <= mapMinimum
    LaunchedEffect(graph, motion) {
        // 键盘或窗口尺寸变化会重建 motion；从中间高度起步，给上下两个方向都留出余量。
        if (graph && !fullOnly) motion.settle((mapMinimum + motion.tall) / 2f)
    }
    Column(
        Modifier.fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val visible = motion.height.roundToInt().coerceIn(0, constraints.maxHeight)
                // 输入框刚露出边缘时就要按正常高度排版
                val h = maxOf(visible, motion.small.roundToInt()).coerceAtMost(constraints.maxHeight)
                val content = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                layout(content.width, visible) { content.placeRelative(0, 0) }
            }
            .background(c.surfaceContainerHigh, NoteShape)
            .padding(horizontal = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(expandEditor) {
                    Text(if (item == Slip.Plan) "章节蓝图" else chapter.memoTitle.ifBlank { "灵感便签" },
                        Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(InkIcon.ChevronRight, null, Modifier.size(16.dp))
                }
            }
            if (item == Slip.Plan) MapSwitch(graph) {
                graph = !graph
                if (!graph) motion.settle(motion.small)
            }
            TextButton(unpin) { Text("取消悬浮", style = MaterialTheme.typography.labelMedium) }
            IconButton(hide) { Icon(InkIcon.ChevronUp, "收起${item.label}", Modifier.size(20.dp)) }
        }
        if (graph && item == Slip.Plan) MindMapPanel(
            chapter.title, value, chapter.planLayout,
            onLayout = {}, onText = {},
            modifier = Modifier.weight(1f).fillMaxWidth(),
            readOnly = true,
            // 横屏或键盘弹出时不挤掉正文。关闭全屏后回到原来的文字章纲。
            fullOnly = fullOnly,
            onClose = { graph = false },
        )
        else BasicTextField(
            field,
            { next ->
                fieldValue = next
                if (next.text != value) item.edit(session, chapter, next.text, next.selection.end)
            },
            Modifier.weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .onFocusChanged { focusChanged(it.isFocused) }
                .semantics { contentDescription = "${item.label}内容" },
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface),
            visualTransformation = if (item == Slip.Memo) memoTransformation(c, chapter.memoInk, chapter.memoInks) else VisualTransformation.None,
            cursorBrush = SolidColor(c.tertiary),
            decorationBox = { field ->
                Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
                    if (value.isEmpty())
                        Text(item.hint, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    field()
                }
            },
        )
        if (graph && !fullOnly) MapHeightHandle(motion, mapMinimum)
        else if (motion.tall > motion.small) {
            Box(
                Modifier.fillMaxWidth()
                    .height(32.dp)
                    .draggable(
                        resize,
                        Orientation.Vertical,
                        onDragStarted = { motion.grab() },
                        onDragStopped = { motion.release(true, it, threshold) },
                    )
                    .clickable(role = Role.Button) { motion.settle(if (motion.enlarged) motion.small else motion.tall) }
                    .semantics { contentDescription = if (motion.enlarged) "缩小${item.label}" else "放大${item.label}" },
                contentAlignment = Alignment.Center,
            ) {
                Spacer(
                    Modifier.size(38.dp, 3.dp)
                        .background(c.onSurfaceVariant.copy(alpha = .48f), RoundedCornerShape(2.dp))
                )
            }
        } else Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun MapHeightHandle(motion: SlipMotion, minimum: Float) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val resize = rememberDraggableState { motion.resizeMap(it, minimum) }
    Box(
        Modifier.fillMaxWidth()
            .height(48.dp)
            .draggable(resize, Orientation.Vertical, onDragStarted = { motion.grab() })
            .clickable(role = Role.Button, onClickLabel = "切换最大或最小高度") {
                motion.settle(if (motion.height < motion.tall) motion.tall else minimum)
            }
            .semantics {
                contentDescription = "调整导图高度"
                stateDescription = "${(motion.height / motion.tall * 100).roundToInt()}%"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("只读", Modifier.align(Alignment.CenterStart).padding(start = 8.dp), color = ink,
            style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.size(48.dp, 4.dp).background(ink, RoundedCornerShape(2.dp)))
    }
}
