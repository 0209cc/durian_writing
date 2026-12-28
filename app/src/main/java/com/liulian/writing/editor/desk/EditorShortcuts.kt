package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun EditorShortcuts(keys: List<String>, edit: (String?) -> Unit, close: () -> Unit) {
    PaperSheet("快捷输入", close) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("常用短语  ${keys.size} / 24", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            CreateButton("新建", { edit(null) }, enabled = keys.size < 24)
        }
        if (keys.isEmpty())
            Text(
                "添加常用的人名或短语，写作时点按插入。",
                Modifier.padding(horizontal = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        keys.forEach { token ->
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button) { edit(token) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(token, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(InkIcon.Pencil, "编辑快捷输入 $token", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShortcutEditor(keys: List<String>, original: String?, change: (List<String>) -> Unit, close: () -> Unit) {
    var draft by rememberSaveable(original) { mutableStateOf(original.orEmpty()) }
    var deleting by remember { mutableStateOf(false) }
    val count = draft.codePointCount(0, draft.length)
    val duplicate = (draft != original && draft in keys) || draft in editorPunctuation
    val valid = draft.isNotBlank() && !duplicate && (original != null || keys.size < 24)
    fun save() {
        if (!valid) return
        change(if (original == null) listOf(draft) + keys else keys.map { if (it == original) draft else it })
        close()
    }
    val c = MaterialTheme.colorScheme
    val requester = remember { FocusRequester() }
    InkSheet(close, showGrip = false) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = close) { Text("取消") }
                Text(
                    if (original == null) "新建快捷输入" else "编辑快捷输入",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = ::save, enabled = valid) { Text("完成") }
            }
            HorizontalDivider()
            PaperField(
                draft,
                { if (it.codePointCount(0, it.length) <= 30) draft = it },
                singleLine = true,
                modifier =
                    Modifier.fillMaxWidth().focusRequester(requester).padding(vertical = 8.dp).semantics {
                        contentDescription = "快捷输入内容"
                    },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                placeholder = { Text("输入常用的人名或短语") },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (original != null) TextButton(onClick = { deleting = true }) { Text("删除", color = c.error) }
                Spacer(Modifier.weight(1f))
                if (duplicate) Text("已在输入栏", color = c.error, style = MaterialTheme.typography.bodySmall)
                Text(
                    "$count / 30",
                    Modifier.padding(start = 12.dp),
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        LaunchedEffect(Unit) { requester.requestFocus() }
    }
    if (deleting && original != null)
        InkAlert(
            onDismissRequest = { deleting = false },
            title = { Text("删除快捷输入？") },
            text = { Text(original) },
            confirmButton = {
                TextButton(
                    onClick = {
                        change(keys - original)
                        close()
                    }
                ) {
                    Text("确认删除", color = c.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } },
        )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EditorInputBar(
    keys: List<String>,
    compact: Boolean,
    insert: (String) -> Unit,
    edit: (String?) -> Unit,
    manage: () -> Unit,
    layout: DeskLayout,
    enabled: (DeskKey) -> Boolean,
    run: (DeskKey) -> Unit,
) {
    val showPhrases = layout.phrases && !compact
    val inline = if (layout.phrases && compact) keys else emptyList()
    if (!showPhrases && inline.isEmpty() && layout.keyboard.isEmpty()) return
    val c = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    LaunchedEffect(keys) { scroll.scrollTo(0) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        if (showPhrases) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(scroll).padding(start = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (keys.isEmpty())
                        Text(
                            "点击右侧加号添加快捷输入",
                            Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                    keys.forEach { token ->
                        Box(
                            Modifier.widthIn(min = 48.dp, max = 176.dp)
                                .heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .combinedClickable(
                                    role = Role.Button,
                                    onClickLabel = "插入$token",
                                    onLongClickLabel = "编辑快捷输入",
                                    onLongClick = { edit(token) },
                                    onClick = { insert(token) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                token,
                                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = c.onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                EditorIcon(InkIcon.CirclePlus, "添加快捷输入", keys.size < 24) { edit(null) }
                EditorIcon(InkIcon.Ellipsis, "管理快捷输入", click = manage)
            }
            if (layout.keyboard.isNotEmpty()) HorizontalDivider()
        }
        KeyboardStrip(layout.keyboard, inline, insert, enabled, run)
    }
}
