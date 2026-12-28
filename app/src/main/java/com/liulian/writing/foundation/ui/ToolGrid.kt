package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*

internal data class Tile(
    val icon: ImageVector,
    val label: String,
    val hint: String,
    val enabled: Boolean,
    val tap: () -> Unit,
)

internal class Palette {
    val items = mutableListOf<Tile>()

    fun tile(icon: ImageVector, label: String, hint: String = "", enabled: Boolean = true, action: () -> Unit) {
        items += Tile(icon, label, hint, enabled, action)
    }
}

// 用方印区分可能删除内容的操作和普通工具
@Composable
internal fun ToolGrid(
    modifier: Modifier = Modifier,
    columns: Int = 4,
    plain: Boolean = false,
    build: Palette.() -> Unit,
) {
    val items = Palette().apply(build).items
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val count = minOf(items.size, columns, (maxWidth.value / (67 * scale)).toInt()).coerceAtLeast(1)
        val cellWidth = (maxWidth - PaperSpace.inline * (count - 1)) / count
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = PaperSpace.fields) {
            items.chunked(count).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                    group.forEach { item ->
                        val danger = item.label.contains("删除") || item.label == "移入回收站"
                        val bg =
                            when {
                                !item.enabled -> scheme.surfaceContainerLow
                                danger -> scheme.error.copy(.08f)
                                else -> scheme.primary.copy(.055f)
                            }
                        val tint =
                            when {
                                !item.enabled -> scheme.outline
                                danger -> scheme.error
                                else -> scheme.primary
                            }
                        Column(
                            Modifier.width(cellWidth)
                                .clip(MaterialTheme.shapes.medium)
                                .clickable(enabled = item.enabled, role = Role.Button, onClick = item.tap)
                                .semantics { if (item.hint.isNotBlank()) stateDescription = item.hint }
                                .padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val shape = if (danger) MaterialTheme.shapes.small else CircleShape
                            Box(
                                Modifier.size(if (plain) 30.dp else 40.dp)
                                    .then(
                                        if (plain) Modifier
                                        else Modifier.background(bg, shape).border(.5.dp, tint.copy(.18f), shape)
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(item.icon, null, Modifier.size(20.dp), tint)
                            }
                            Text(
                                item.label,
                                Modifier.padding(top = PaperSpace.inline),
                                style = MaterialTheme.typography.titleSmall,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                color =
                                    if (!item.enabled) scheme.outline
                                    else if (danger) scheme.error else scheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}
