package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun EditorTypesetting(input: WritingInput, change: (WritingInput) -> Unit, close: () -> Unit) {
    PaperSheet("排版设置", close) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .toggleable(input.indent, role = Role.Switch) { change(input.copy(indent = it)) }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("段首缩进两字符", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(input.indent, onCheckedChange = null)
            }
            LayoutRule(
                "段落空行规则",
                listOf(true, false),
                input.doubleBreak,
                { if (it) "段间空一行" else "段间不空行" },
            ) {
                change(input.copy(doubleBreak = it))
            }
            LayoutRule("正文输入空格规则", SpaceRule.entries, input.spaceRule, { it.label }) {
                change(input.copy(spaceRule = it))
            }
            LayoutRule("删除缩进规则", EraseRule.entries, input.eraseRule, { it.label }) {
                change(input.copy(eraseRule = it))
            }
            InkRule(Modifier.padding(vertical = 8.dp))
            LayoutScale("行距", LINE_STEPS, input.linePercent, ::multiple) { change(input.copy(linePercent = it)) }
            LayoutScale("段间距", PARAGRAPH_STEPS, input.paragraphPercent, ::multiple) {
                change(input.copy(paragraphPercent = it))
            }
            LayoutScale("编辑区域宽度", WIDTH_STEPS, input.widthPercent, { "$it%" }) { change(input.copy(widthPercent = it)) }
            LayoutScale("顶部边距", TOP_STEPS, input.topDp, { "$it dp" }) { change(input.copy(topDp = it)) }
            LayoutScale("光标下方留白", BELOW_STEPS, input.belowPercent, { "$it%" }) { change(input.copy(belowPercent = it)) }
        }
        Text(
            "设置自动保存。空行规则用于回车和本章排版，不会自动改写已有正文。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
    }
}

private fun multiple(value: Int) = "${value / 100}.${(value % 100).toString().padStart(2, '0')} 倍"

@Composable
private fun <T> LayoutRule(title: String, choices: List<T>, current: T, label: (T) -> String, set: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(
                    label(current),
                    Modifier.weight(1.15f, fill = false).padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
                Icon(InkIcon.ChevronDown, null, Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { value ->
                DropdownMenuItem(
                    text = { Text(label(value)) },
                    trailingIcon = {
                        if (current == value) Icon(InkIcon.Check, null, Modifier.size(18.dp))
                    },
                    onClick = {
                        expanded = false
                        set(value)
                    },
                )
            }
        }
    }
}

@Composable
private fun LayoutScale(
    title: String,
    steps: IntProgression,
    current: Int,
    label: (Int) -> String,
    set: (Int) -> Unit,
) {
    val values = remember(steps) { steps.toList() }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (values.indexOf(current) - 1).coerceAtLeast(0))
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(label(current), color = colors.tertiary, style = MaterialTheme.typography.titleSmall)
    }
    LazyRow(
        Modifier.fillMaxWidth().selectableGroup(),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(values.size, key = { values[it] }) { i ->
            val value = values[i]
            val chosen = value == current
            val text = label(value)
            InkChoice(
                chosen,
                { set(value) },
                { Text(text, maxLines = 1) },
                modifier =
                    Modifier.clip(NoteShape)
                        .background(if (chosen) colors.primaryContainer else colors.surfaceContainerLow)
                        .semantics { contentDescription = "$title $text" },
                role = Role.RadioButton,
            )
        }
    }
}
