package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal object PaperSpace {
    val inline = 8.dp
    val group = 12.dp
    val section = 16.dp
    val actions = Arrangement.spacedBy(inline, Alignment.CenterHorizontally)
    val fields = Arrangement.spacedBy(group)
}

@Composable
internal fun FormRule(modifier: Modifier = Modifier) =
    HorizontalDivider(
        modifier,
        thickness = .5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .72f),
    )

internal val DialogShape = RoundedCornerShape(20.dp)
internal val NoteShape = RoundedCornerShape(4.dp, 14.dp, 4.dp, 14.dp)

/** 图标不靠移动或变色提示选中状态并让读屏软件也能读出选择 */
@Composable
internal fun InkChoice(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    role: Role = Role.Tab,
) {
    val c = MaterialTheme.colorScheme
    val ink = if (enabled) c.onSurfaceVariant else c.onSurface.copy(.38f)
    Row(
        modifier
            .selectable(selected, enabled, role, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (leadingIcon != null) CompositionLocalProvider(LocalContentColor provides ink, content = leadingIcon)
        CompositionLocalProvider(LocalContentColor provides if (selected && enabled) c.tertiary else ink) {
            ProvideTextStyle(MaterialTheme.typography.titleSmall.copy(textAlign = TextAlign.Center), label)
        }
    }
}

/** 红色标记要避开标题和操作按钮 */
@Composable
internal fun InkRule(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Spacer(
        modifier.fillMaxWidth().height(6.dp).drawBehind {
            val gap = 10.dp.toPx().coerceAtMost(center.x)
            val y = center.y
            drawLine(c.outlineVariant, Offset(0f, y), Offset(center.x - gap, y), 1.dp.toPx())
            drawLine(c.outlineVariant, Offset(center.x + gap, y), Offset(size.width, y), 1.dp.toPx())
            drawCircle(c.tertiary, 2.4.dp.toPx())
        }
    )
}

@Composable
internal fun InkGrip() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(.56f)
    Spacer(
        Modifier.size(44.dp, 22.dp).drawBehind {
            drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx(), cap = StrokeCap.Round)
        }
    )
}

/** 保留对话框原有的焦点限制和返回操作以便放大字体后按钮也能竖排 */
@Composable
internal fun InkAlert(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: @Composable () -> Unit,
    scrollBody: Boolean = true,
    text: (@Composable () -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            val compact = maxHeight < 460.dp || maxWidth < 320.dp
            val limit = if (compact) maxHeight else minOf(maxHeight * .88f, 680.dp)
            val gap = if (compact) 8.dp else 16.dp
            Surface(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(max = limit),
                shape = DialogShape,
                border = BorderStroke(.7.dp, c.outlineVariant),
                shadowElevation = 6.dp,
                color = c.surface,
                contentColor = c.onSurface,
            ) {
                Column(
                    Modifier.padding(horizontal = if (compact) 14.dp else 22.dp, vertical = gap),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    Column(
                        Modifier.fillMaxWidth().semantics { heading() },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(PaperSpace.inline),
                    ) {
                        if (icon != null) CompositionLocalProvider(LocalContentColor provides c.tertiary, content = icon)
                        ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center), title)
                        if (!compact) InkRule()
                    }
                    if (text != null) {
                        val viewport = if (scrollBody) Modifier.verticalScroll(rememberScrollState()) else Modifier
                        Box(Modifier.weight(1f, fill = false).fillMaxWidth().then(viewport)) {
                            CompositionLocalProvider(LocalContentColor provides c.onSurfaceVariant) {
                                ProvideTextStyle(
                                    MaterialTheme.typography.bodyMedium.copy(
                                        lineHeight = MaterialTheme.typography.bodyLarge.lineHeight
                                    ),
                                    text,
                                )
                            }
                        }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(PaperSpace.group),
                    ) {
                        dismissButton?.invoke()
                        CompositionLocalProvider(LocalContentColor provides c.tertiary, content = confirmButton)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InkSheet(
    close: () -> Unit, showGrip: Boolean = true, preview: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SheetShape,
        containerColor = if (preview) Color.Transparent else c.surface,
        contentColor = c.onSurface,
        scrimColor = if (preview) Color.Transparent else c.scrim.copy(.42f),
        dragHandle =
            if (showGrip) {
                { Box(Modifier.keepSpaceWhenHidden(preview)) { InkGrip() } }
            } else null,
        content = content,
    )
}
