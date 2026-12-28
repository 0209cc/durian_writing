package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

// 选区由正文给出根坐标，不使用 Popup 父节点的位置（父节点可能随整章内容滚动）。
internal class SelectionPosition(
    private val anchor: Rect?,
    private val safe: IntRect,
    private val gap: Int,
    private val handles: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val right = minOf(safe.right, windowSize.width)
        val bottom = minOf(safe.bottom, windowSize.height)
        val center = anchor?.center?.x?.roundToInt() ?: (safe.left + right) / 2
        val x = (center - popupContentSize.width / 2)
            .coerceIn(safe.left, maxOf(safe.left, right - popupContentSize.width))
        val last = maxOf(safe.top, bottom - popupContentSize.height)
        if (anchor == null) return IntOffset(x, safe.top)
        val above = anchor.top.roundToInt() - gap - popupContentSize.height
        val below = anchor.bottom.roundToInt() + handles
        val y = when {
            above >= safe.top -> above
            below <= last -> below
            // 全选或跨屏时，停靠到遮挡选文较少的一侧。
            anchor.top - safe.top >= bottom - anchor.bottom -> safe.top
            else -> last
        }
        return IntOffset(x, y.coerceIn(safe.top, last))
    }
}

@Composable
internal fun SelectionMenu(
    value: TextFieldValue,
    anchor: Rect?,
    active: TextMark,
    onAction: (String) -> Unit,
    onStyle: (TextMark) -> Unit,
    readOnly: Boolean = false,
) {
    val range = value.selection
    if (range.collapsed) return
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val window = LocalWindowInfo.current.containerSize
    val insets = WindowInsets.safeDrawing
    val gap = with(density) { 8.dp.roundToPx() }
    val handles = with(density) { 32.dp.roundToPx() }
    val safe = IntRect(
        insets.getLeft(density, direction) + gap,
        insets.getTop(density) + gap,
        window.width - insets.getRight(density, direction) - gap,
        window.height - insets.getBottom(density) - gap,
    )
    if (safe.width <= 0 || safe.height <= 0) return
    val position = remember(anchor, safe, gap, handles) { SelectionPosition(anchor, safe, gap, handles) }
    val width = with(density) { minOf(safe.width.toDp(), if (readOnly) 216.dp else 360.dp) }
    val height = with(density) { safe.height.toDp() }
    var expanded by remember(range, readOnly) { mutableStateOf(false) }
    val style = active.copy(start = range.min, end = range.max)
    // 点击菜单不能让输入框失焦；点选正文、拖动手柄仍交给原输入框处理。
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        val colors = MaterialTheme.colorScheme
        Column(
            Modifier.width(width).heightIn(max = height).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (expanded) {
                Surface(shape = MaterialTheme.shapes.medium, color = colors.inverseSurface, contentColor = colors.inverseOnSurface) {
                    MarkTools(style, onStyle) { onAction("clear") }
                }
            }
            Surface(shape = MaterialTheme.shapes.medium, color = colors.inverseSurface, contentColor = colors.inverseOnSurface) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (!readOnly) MenuLabel("剪切") { onAction("cut") }
                    MenuLabel("复制") { onAction("copy") }
                    if (!readOnly) MenuLabel("粘贴") { onAction("paste") }
                    MenuLabel("全选") { onAction("selectAll") }
                    MenuLabel("新建伏笔") { onAction("clue") }
                    if (!readOnly) MenuLabel("标记", expanded) { expanded = !expanded }
                }
            }
        }
    }
}

@Composable
private fun MenuLabel(label: String, active: Boolean? = null, click: () -> Unit) {
    val modifier = if (active == null) Modifier.clickable(role = Role.Button, onClick = click)
        else Modifier.selectable(active, role = Role.Button, onClick = click)
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 3.dp), Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        if (active == true) {
            Spacer(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(20.dp, 2.dp)
                .background(LocalContentColor.current, CircleShape))
        }
    }
}

@Composable
private fun MarkTools(mark: TextMark, change: (TextMark) -> Unit, clear: () -> Unit) {
    var highlight by remember(mark.start, mark.end) { mutableStateOf(false) }
    val current = if (highlight) mark.highlight else mark.ink
    val dark = MaterialTheme.colorScheme.inverseSurface.luminance() < .45f
    Column {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            characterInks.forEachIndexed { index, name ->
                val id = index + 1
                val selected = current == id
                val color = characterColor(index, dark)
                val label = (if (highlight) "高亮色" else "文字色") + "：" + name
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = label }
                        .selectable(selected, role = Role.Button) {
                            val next = if (selected) 0 else id
                            change(if (highlight) mark.copy(highlight = next) else mark.copy(ink = next))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(24.dp).background(color, CircleShape), Alignment.Center) {
                        if (selected) Icon(InkIcon.Check, null, Modifier.size(18.dp), tint = if (dark) Color.Black else Color.White)
                    }
                }
            }
        }
        HorizontalDivider(color = LocalContentColor.current.copy(alpha = .16f))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MenuLabel("文字色", !highlight) { highlight = false }
            MenuLabel("高亮色", highlight) { highlight = true }
            // 窄屏下整组换行，避免只剩一个“清除”落在下一行。
            FlowRow(horizontalArrangement = Arrangement.Center) {
                FormatToggle("粗体", "B", mark.bold) { change(mark.copy(bold = it)) }
                FormatToggle("斜体", "I", mark.italic) { change(mark.copy(italic = it)) }
                FormatToggle("下划线", "U", mark.underline) { change(mark.copy(underline = it)) }
                FormatToggle("删除线", "S", mark.strike) { change(mark.copy(strike = it)) }
                MenuLabel("清除", click = clear)
            }
        }
    }
}

@Composable
private fun FormatToggle(label: String, letter: String, active: Boolean, change: (Boolean) -> Unit) {
    val ink = LocalContentColor.current
    val paper = MaterialTheme.colorScheme.inverseSurface
    Box(
        Modifier.size(48.dp).clip(MaterialTheme.shapes.small).semantics { contentDescription = label }
            .toggleable(active, role = Role.Checkbox, onValueChange = change),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                .background(if (active) ink else Color.Transparent, MaterialTheme.shapes.small),
            Alignment.Center,
        ) {
            Text(
                letter, Modifier.clearAndSetSemantics {}, color = if (active) paper else ink,
                fontSize = 20.sp, fontWeight = if (letter == "B") FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (letter == "I") FontStyle.Italic else FontStyle.Normal,
                textDecoration = when (letter) {
                    "U" -> TextDecoration.Underline
                    "S" -> TextDecoration.LineThrough
                    else -> null
                },
            )
        }
    }
}
