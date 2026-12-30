package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class MindAction(val heading: String) {
    Edit("编辑节点"), Child("添加子节点"), Sibling("添加同级节点"), Delete("删除节点")
}

@Composable
internal fun MindEdit(outline: MindOutline, i: Int, readOnly: Boolean, close: () -> Unit, save: (String) -> Unit) {
    val node = outline.nodes[i]
    var action by rememberSaveable { mutableStateOf(if (i == 0) MindAction.Child else MindAction.Edit) }
    var draft by rememberSaveable(action) { mutableStateOf(if (action == MindAction.Edit) node.label else "") }
    val c = MaterialTheme.colorScheme
    val title = if (readOnly) "节点内容" else if (i == 0) "添加一级节点" else action.heading
    PaperSheet(title, close) {
        when {
            readOnly -> Text(node.label.ifEmpty { "空白节点" }, Modifier.fillMaxWidth())
            action == MindAction.Delete -> {
                Text(node.label.ifEmpty { "空白节点" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (node.last > i) "将同时删除 ${node.last - i} 个下级节点。" else "确认删除这个节点？", color = c.error)
                Row(horizontalArrangement = PaperSpace.actions) {
                    TextButton({ action = MindAction.Edit }) { Text("取消") }
                    InkButton({ save(outline.remove(i)) }) { Text("确认删除") }
                }
            }
            else -> {
                PaperField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text("节点内容") }, minLines = 2, maxLines = 6)
                val invalid = '\n' in draft || '\r' in draft
                if (invalid) Text("请删除节点内的换行", color = c.error)
                val edited = action == MindAction.Edit && draft != node.label
                Row(horizontalArrangement = PaperSpace.actions) {
                    TextButton(if (action == MindAction.Edit || i == 0) close else ({ action = MindAction.Edit })) { Text("取消") }
                    InkButton(
                        onClick = {
                            save(if (action == MindAction.Edit) outline.rename(i, draft)
                            else outline.add(i, draft, sibling = action == MindAction.Sibling))
                        },
                        enabled = !invalid,
                    ) { Text("保存节点") }
                }
                if (action == MindAction.Edit) {
                    FormRule()
                    Row(horizontalArrangement = PaperSpace.actions) {
                        TextButton({ action = MindAction.Child }, enabled = !edited) { Text("添加子节点") }
                        TextButton({ action = MindAction.Sibling }, enabled = !edited) { Text("添加同级节点") }
                    }
                    Row(horizontalArrangement = PaperSpace.actions) {
                        TextButton({ save(outline.shift(i, false)) }, enabled = !edited && node.parent != 0) { Text("升一级") }
                        TextButton({ save(outline.shift(i, true)) }, enabled = !edited && outline.canIndent(i)) { Text("降一级") }
                        TextButton({ action = MindAction.Delete }, enabled = !edited) { Text("删除", color = if (edited) LocalContentColor.current else c.error) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MindStructures(layout: Int, close: () -> Unit, select: (Int) -> Unit) {
    val names = listOf("向右逻辑图", "向左逻辑图", "向下分类图", "向上分类图", "思维导图")
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    PaperSheet("结构", close) {
        for (row in 0..1) {
            Row(Modifier.widthIn(max = 540.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) { col ->
                    val i = row * 3 + col
                    if (i >= names.size) Spacer(Modifier.weight(1f))
                    else {
                        val selected = layout == i
                        Column(
                            Modifier.weight(1f).clip(shape).selectable(selected, role = Role.RadioButton, onClick = { select(i) }),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.fillMaxWidth().height(76.dp).background(if (selected) c.tertiaryContainer.copy(.4f) else c.surfaceContainer, shape)
                                .then(if (selected) Modifier.border(1.5.dp, c.tertiary, shape) else Modifier)) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val ink = c.onSurface
                                    val d = 1.dp.toPx()
                                    rotate(listOf(0f, 180f, 90f, -90f, 0f)[i]) {
                                        val origin = center - Offset(if (i == 4) 0f else 13 * d, 0f)
                                        drawCircle(ink, 4.5f * d, origin)
                                        for (side in (if (i == 4) listOf(-1, 1) else listOf(1))) {
                                            val reach = side * (if (i == 4) 19f else 26f) * d
                                            val fork = origin + Offset(reach * .6f, 0f)
                                            drawLine(ink, origin, fork, 1.5f * d)
                                            for (branch in listOf(-1, 1)) {
                                                val point = origin + Offset(reach, branch * 11f * d)
                                                val corner = Offset(fork.x, point.y)
                                                drawLine(ink, fork, corner, 1.5f * d)
                                                drawLine(ink, corner, point, 1.5f * d)
                                                drawRoundRect(ink, point - Offset(5 * d, 3 * d), Size(10 * d, 6 * d), CornerRadius(2 * d))
                                            }
                                        }
                                    }
                                }
                                if (selected) Icon(InkIcon.Check, null, Modifier.align(Alignment.TopEnd).padding(6.dp).size(16.dp), tint = c.tertiary)
                            }
                            Text(names[i], Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
                                color = if (selected) c.tertiary else c.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MindIndex(outline: MindOutline, close: () -> Unit, select: (Int) -> Unit) {
    InkSheet(close) {
        PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭节点列表") } }) { Text("节点列表") }
        FormRule()
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(outline.nodes.lastIndex) { index ->
                val node = outline.nodes[index + 1]
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { select(index + 1) }.heightIn(min = 48.dp)
                    .padding(start = 16.dp * node.depth.coerceAtMost(6), end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(node.label.ifEmpty { "空白节点" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp))
                }
            }
        }
    }
}
