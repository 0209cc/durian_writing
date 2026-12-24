package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun ModelEditor(
    original: ModelOption,
    models: List<ModelOption>,
    close: () -> Unit,
    save: (ModelOption) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val adding = original.id.isEmpty()
    var editId by remember { mutableStateOf(adding) }
    var id by remember { mutableStateOf(original.id) }
    var alias by remember { mutableStateOf(original.alias) }
    var window by remember { mutableStateOf(original.contextLimit.toString()) }
    var output by remember { mutableStateOf(original.maxOutput.takeIf { it > 0 }?.toString().orEmpty()) }
    var vision by remember { mutableStateOf(original.vision) }
    var protocol by remember { mutableStateOf(original.thinking) }
    var levels by remember { mutableStateOf(original.levels) }
    var discard by remember { mutableStateOf(false) }
    val duplicate = models.any { it != original && it.id == id.trim() }
    val limit = window.toIntOrNull() ?: 0
    val validWindow = limit in 8192..2_000_000
    val cap = output.toIntOrNull() ?: 0
    val validOutput = output.isEmpty() || cap in 1 until limit
    val option = ModelOption(id.trim(), alias.trim(), limit, protocol, cap, vision, levels)
    val valid =
        !duplicate &&
            id.isNotBlank() &&
            id.none(Char::isISOControl) &&
            validWindow &&
            validOutput &&
            levels?.isEmpty() != true
    val leave = { if (option == original) close() else discard = true }
    BackHandler(onBack = leave)
    val threshold = with(LocalDensity.current) { 36.dp.roundToPx() }
    val collapsed by remember(scroll, threshold) { derivedStateOf { scroll.value > threshold } }
    val title = option.title.ifBlank { "手动添加" }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        PaperHeader(Modifier.padding(vertical = 6.dp), leading = { Orb(InkIcon.ArrowLeft, "返回", leave) }) {
            if (collapsed)
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(bottom = 24.dp)) {
            Text(
                title,
                Modifier.padding(horizontal = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!editId)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = "修改模型 ID") { editId = true }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        id,
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(InkIcon.Pencil, "修改模型 ID", Modifier.padding(start = 8.dp).size(15.dp), c.onSurfaceVariant)
                }
            ModelSection("基本信息") {
                if (editId) {
                    ModelField(
                        "模型 ID",
                        id,
                        "服务商提供的模型标识",
                        when {
                            duplicate -> "模型 ID 已存在"
                            id.isNotEmpty() && (id.isBlank() || id.any(Char::isISOControl)) -> "请填写有效的模型 ID"
                            else -> null
                        },
                    ) {
                        id = it.take(200)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                ModelField("名称", alias, "默认使用模型 ID") { alias = it.take(48) }
            }
            ModelSection("Token 上限") {
                LimitPicker(
                    "上下文长度",
                    window,
                    "8192 – 2000000",
                    listOf(32, 64, 128, 200, 256, 1024),
                    if (!validWindow) "请填写 8192 至 2000000" else null,
                ) {
                    window = it
                }
                Spacer(Modifier.height(10.dp))
                LimitPicker(
                    "最大输出",
                    output,
                    "默认使用接口上限",
                    listOf(8, 16, 32, 64, 128),
                    if (!validOutput) "须为正整数且小于上下文长度，或留空" else null,
                ) {
                    output = it
                }
            }
            ModelSection("能力") {
                ModelLabel("输入类型")
                Row(Modifier.fillMaxWidth().selectableGroup().background(c.surfaceContainer, NoteShape).padding(3.dp)) {
                    listOf("文本", "文本和图片").forEachIndexed { index, label ->
                        val selected = (index == 1) == vision
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(NoteShape).selectable(
                                selected,
                                role = Role.RadioButton,
                            ) {
                                vision = index == 1
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                Modifier.fillMaxWidth()
                                    .then(
                                        if (selected)
                                            Modifier.background(c.surface, NoteShape)
                                                .border(.8.dp, c.outline, NoteShape)
                                        else Modifier
                                    )
                                    .padding(vertical = 8.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = ButtonLabel,
                                color = if (selected) c.onSurface else c.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .heightIn(min = 48.dp)
                        .toggleable(option.supportsDepth, role = Role.Switch) { enable ->
                            protocol =
                                when {
                                    !enable -> Thinking.None
                                    original.supportsDepth -> original.thinking
                                    ModelOption(id.trim()).supportsDepth -> Thinking.Auto
                                    else -> Thinking.Effort
                                }
                            levels = if (protocol == original.thinking) original.levels else null
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("思考", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Switch(
                        option.supportsDepth,
                        null,
                        colors =
                            SwitchDefaults.colors(checkedTrackColor = c.tertiary, checkedThumbColor = c.onTertiary),
                        thumbContent =
                            if (option.supportsDepth) ({ Icon(InkIcon.Check, null, Modifier.size(16.dp), c.tertiary) })
                            else null,
                    )
                }
                if (option.supportsDepth && option.protocol != Thinking.Toggle) {
                    ModelLabel("可选档位")
                    val allowed = option.protocol.levels()
                    val picked = levels ?: allowed
                    Depth.entries.drop(2).forEach { d ->
                        val supported = d in allowed
                        val checked = d in picked && supported
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(checked, enabled = supported, role = Role.Checkbox) {
                                    levels = (if (it) picked + d else picked - d).takeUnless { set -> set == allowed }
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(21.dp)
                                    .border(1.dp, if (checked) c.tertiary else c.outlineVariant, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (checked)
                                    Icon(
                                        InkIcon.Check,
                                        null,
                                        Modifier.fillMaxSize().background(c.tertiary, CircleShape).padding(3.dp),
                                        c.onTertiary,
                                    )
                            }
                            Text(
                                d.title,
                                Modifier.padding(start = 12.dp),
                                color = if (supported) c.onSurface else c.onSurfaceVariant,
                            )
                            if (!supported) Secondary("协议不支持", Modifier.padding(start = 10.dp))
                        }
                    }
                    if (picked.isEmpty()) Text("请至少保留一个档位，或关闭思考", Modifier.padding(10.dp), color = c.error)
                }
                var menu by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { menu = true }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("接口协议", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        Text(protocol.label, color = c.tertiary, style = MaterialTheme.typography.bodyMedium)
                        Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp), c.tertiary)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        Thinking.entries.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(item.label) },
                                onClick = {
                                    if (item != protocol) {
                                        protocol = item
                                        levels = null
                                    }
                                    menu = false
                                },
                            )
                        }
                    }
                }
                Secondary(
                    when (protocol) {
                        Thinking.Auto -> "自动识别 DeepSeek V4，其他模型不传思考参数。"
                        Thinking.None -> "不传思考参数，模型仍可能按服务商默认策略思考。"
                        Thinking.Toggle -> "仅发送 enable_thinking 开关。"
                        Thinking.DeepSeek -> "使用 thinking 和 reasoning_effort。"
                        Thinking.Effort -> "仅勾选服务商支持的 reasoning_effort 档位。"
                    },
                    Modifier.padding(horizontal = 14.dp),
                )
            }
        }
        InkButton(
            { save(option) },
            Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp).widthIn(max = 220.dp).fillMaxWidth(),
            enabled = valid,
            compact = true,
        ) {
            Text("保存")
        }
    }
    if (discard)
        InkAlert(
            onDismissRequest = { discard = false },
            title = { Text("放弃模型更改？") },
            confirmButton = { TextButton(close) { Text("放弃") } },
            dismissButton = { TextButton({ discard = false }) { Text("继续编辑") } },
        )
}

@Composable
private fun ModelSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    FormRule(Modifier.padding(top = PaperSpace.section))
    Text(
        title,
        Modifier.padding(start = PaperSpace.inline, top = PaperSpace.group, bottom = PaperSpace.group).semantics {
            heading()
        },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PaperPanel(Modifier.fillMaxWidth(), 16) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = PaperSpace.group, vertical = PaperSpace.section),
            content = content,
        )
    }
}

@Composable
private fun ModelLabel(title: String) =
    Text(title, Modifier.padding(bottom = PaperSpace.inline), style = MaterialTheme.typography.labelLarge)

@Composable
private fun ModelField(
    label: String,
    value: String,
    hint: String,
    error: String? = null,
    numeric: Boolean = false,
    change: (String) -> Unit,
) {
    ModelLabel(label)
    PaperField(
        value,
        change,
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        singleLine = true,
        placeholder = { Text(hint) },
        isError = error != null,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
    )
    if (error != null)
        Text(
            error,
            Modifier.padding(start = 14.dp, top = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
}

@Composable
private fun LimitPicker(
    label: String,
    value: String,
    hint: String,
    options: List<Int>,
    error: String?,
    change: (String) -> Unit,
) {
    ModelField(label, value, hint, error, true) { text -> change(text.filter { it in '0'..'9' }.take(7)) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val width = maxOf(48.dp, (48 * LocalDensity.current.fontScale).dp)
        val slots = (maxWidth / width).toInt().coerceIn(1, options.size)
        // 让布局统一分配不足整点的像素以免每个选项都向上取整后挤不下
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), maxItemsInEachRow = slots) {
            options.forEach { k ->
                val n = (k * 1024).toString()
                val selected = value == n
                val c = MaterialTheme.colorScheme
                val text = if (k == 1024) "1M" else "${k}K"
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).selectable(
                        selected,
                        role = Role.RadioButton,
                    ) {
                        change(n)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 2.dp)
                            .heightIn(min = 32.dp)
                            .background(if (selected) c.tertiaryContainer else c.surfaceContainer, CircleShape)
                            .then(if (selected) Modifier.border(1.dp, c.tertiary, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) c.onTertiaryContainer else c.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
