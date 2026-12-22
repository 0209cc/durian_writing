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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

// Opposite corners echo the turned page of a stitched book.
internal val NoteShape = RoundedCornerShape(4.dp, 14.dp, 4.dp, 14.dp)

/** No moving indicator or tint on the icon. Selection is also exposed to TalkBack. */
@Composable
internal fun InkChoice(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
                       modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null,
                       role: Role = Role.Tab) {
    val c = MaterialTheme.colorScheme
    val ink = if (enabled) c.onSurfaceVariant else c.onSurface.copy(.38f)
    Row(modifier.selectable(selected, enabled, role, onClick = onClick).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
        if (leadingIcon != null) CompositionLocalProvider(LocalContentColor provides ink, content = leadingIcon)
        CompositionLocalProvider(LocalContentColor provides if (selected && enabled) c.tertiary else ink) {
            ProvideTextStyle(MaterialTheme.typography.titleSmall, label)
        }
    }
}

/** Fold line on a letter. Keep the red registration mark away from titles and actions. */
@Composable
internal fun InkRule(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Spacer(modifier.fillMaxWidth().height(6.dp).drawBehind {
        val gap = 10.dp.toPx().coerceAtMost(center.x)
        val y = center.y
        drawLine(c.outlineVariant, Offset(0f, y), Offset(center.x - gap, y), 1.dp.toPx())
        drawLine(c.outlineVariant, Offset(center.x + gap, y), Offset(size.width, y), 1.dp.toPx())
        drawCircle(c.tertiary, 2.4.dp.toPx())
    })
}

@Composable
internal fun InkGrip() {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(.56f)
    Spacer(Modifier.size(44.dp, 22.dp).drawBehind {
        drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx(), cap = StrokeCap.Round)
    })
}

/** Retain Material's focus trap, back handling, and stacked actions at large font scales. */
@Composable
internal fun InkAlert(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
                      dismissButton: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
                      title: @Composable () -> Unit, text: (@Composable () -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton,
        icon = icon, title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(Modifier.size(4.dp, 20.dp).inkWash(c.tertiary))
                ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
            }
        }, text = text, shape = RoundedCornerShape(8.dp, 22.dp, 8.dp, 22.dp),
        containerColor = c.surface, titleContentColor = c.onSurface, textContentColor = c.onSurfaceVariant,
        tonalElevation = 0.dp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InkSheet(close: () -> Unit, showGrip: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = SheetShape, containerColor = c.surface, scrimColor = c.scrim.copy(.42f),
        dragHandle = if (showGrip) {{ InkGrip() }} else null, content = content)
}
