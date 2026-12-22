package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

@Composable
internal fun SectionCaption(label: String) = Text(label, Modifier.padding(start = 6.dp, top = 12.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Secondary(text: String, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) = Text(text, modifier,
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun ModelPicker(vm: Notebook, manage: (() -> Unit)?, close: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val book = vm.models
    if (manage != null) PaperHeader(actions = { IconButton(onClick = close) { Icon(InkIcon.X, "关闭模型选择") } }) {
        Text("选择模型", textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
    }
    if (book.providers.isEmpty()) {
        Text("还没有模型，请先添加渠道。", Modifier.fillMaxWidth().padding(vertical = 20.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        InkButton(manage ?: close, Modifier.fillMaxWidth()) { Text(if (manage == null) "返回模型管理" else "去配置模型") }
        return
    }
    var provider by remember(book) { mutableStateOf(book.current) }
    var model by remember(book) { mutableStateOf(book.option) }
    var depth by remember(book) { mutableStateOf(book.depth) }
    val index = book.providers.indexOf(book.current).coerceAtLeast(0)
    LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), state = rememberLazyListState(index), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(book.providers, key = { it.id }) { p ->
            val active = p.id == provider.id
            Box(Modifier
                .selectable(active, role = Role.Tab) {
                    if (!active) {
                        provider = p
                        model = if (p == book.current) book.option else p.models.first()
                        depth = if (p == book.current) book.depth else Depth.DEFAULT
                    }
                }.heightIn(min = 48.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text(p.name, style = MaterialTheme.typography.labelLarge, color = if (active) c.tertiary else c.onSurfaceVariant)
            }
        }
    }
    var query by remember(provider.id) { mutableStateOf("") }
    val filtered = remember(provider, query) { provider.models.filter { it.id.contains(query.trim(), true) || it.title.contains(query.trim(), true) } }
    if (provider.models.size > 3) PaperField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("搜索名称或模型 ID") })
    key(provider.id, query) {
        val initial = filtered.indexOf(model).coerceAtLeast(0)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 282.dp), state = rememberLazyListState(initial),
            contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (filtered.isEmpty()) item { Secondary("没有匹配的模型，换个关键词试试。") }
            items(filtered, key = { it.id }) { m ->
                val selected = m == model
                val shape = MaterialTheme.shapes.large
                Row(Modifier.fillMaxWidth().clip(shape).background(if (selected) c.primary.copy(alpha = .09f) else c.surface)
                    .border(if (selected) 1.6.dp else 1.dp, if (selected) c.primary else c.outline, shape)
                    .selectable(selected, role = Role.RadioButton) { if (!selected) { model = m; depth = if (book.option == m && book.current == provider) book.depth else Depth.DEFAULT } }
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(m.title, style = MaterialTheme.typography.titleMedium, color = if (selected) c.primary else c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (m.title != m.id) Secondary(m.id, lines = 1)
                        Secondary("${m.contextLimit} tokens" + if (m.supportsDepth) "  ·  思考 / ${m.protocol.label}" else "  ·  默认参数")
                    }
                    RadioButton(selected, null, Modifier.padding(start = 10.dp))
                }
            }
        }
    }
    if (model.supportsDepth) {
        SectionCaption("思考深度")
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Depth.entries.filterNot { it == Depth.MAX && model.protocol == Thinking.Toggle }.forEach { d ->
                Box(Modifier.weight(1f)
                    .selectable(d == depth, role = Role.RadioButton) { depth = d }.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(if (model.protocol == Thinking.Toggle && d == Depth.HIGH) "开启" else d.title, style = MaterialTheme.typography.labelLarge, color = if (d == depth) c.tertiary else c.onSurfaceVariant)
                }
            }
        }
    }
    if (provider.key.isBlank()) Secondary("此渠道尚未配置 API Key", Modifier.padding(8.dp))
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (manage != null) TextButton(onClick = manage, enabled = !vm.savingSettings) { Text("管理模型"); Icon(InkIcon.ChevronRight, null, Modifier.size(16.dp)) }
        InkButton({
            val next = book.copy(selected = provider.id, model = model.id, depth = depth)
            if (next == book) close() else vm.configure(next, close)
        }, Modifier.weight(1f), !vm.savingSettings && !vm.busy) { Text(if (vm.busy) "生成中" else "确认选择") }
    }
}

@Composable
internal fun ModelPage(vm: Notebook, back: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val book = vm.models
    var edit by remember { mutableStateOf<Provider?>(null) }
    var picker by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    edit?.let { provider ->
        ChannelEditor(vm, provider) { edit = null }
        return
    }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("模型管理", back) {}
        fun addChannel() { edit = Provider(UUID.randomUUID().toString(), "", "", emptyList()) }
        if (book.providers.isEmpty()) {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                InkMargin(Modifier.height(120.dp))
                Text("尚未添加模型", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
                Text("添加渠道后，即可获取模型列表或手动输入模型 ID。", Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                CreateButton("添加渠道", ::addChannel, Modifier.padding(top = 8.dp))
            }
        } else Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(c.primaryContainer).clickable { picker = true }.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("当前模型  ·  ${book.current.name}", style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer)
                    Text(book.option.title, style = MaterialTheme.typography.titleLarge, color = c.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(InkIcon.ChevronDown, null, tint = c.onPrimaryContainer)
            }
            SectionCaption("我的渠道")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    book.providers.forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = c.outlineVariant)
                        Row(Modifier.fillMaxWidth().clickable { edit = p }.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val active = p.id == book.selected
                            Box(Modifier.size(40.dp).border(1.dp, c.outlineVariant, CircleShape), contentAlignment = Alignment.Center) {
                                Text(p.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = if (active) c.tertiary else c.onSurfaceVariant)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Secondary("${p.models.size} 个模型")
                            }
                            Text(if (p.key.isBlank()) "未填密钥" else if (active) "使用中" else "已配置", color = c.primary, style = MaterialTheme.typography.labelMedium)
                            Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), c.onSurfaceVariant)
                        }
                    }
                }
            }
            CreateButton("添加渠道", ::addChannel, Modifier.fillMaxWidth().padding(top = 8.dp), tonal = true)
            Secondary("密钥仅在本机加密保存。请使用支持工具调用的 Chat Completions 接口。", Modifier.padding(6.dp))
        }
    }
    if (picker) PaperSheet("切换模型", { picker = false }) { ModelPicker(vm, null) { picker = false } }
}

@Composable
private fun ChannelEditor(vm: Notebook, original: Provider, close: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val adding = vm.models.providers.none { it.id == original.id }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(original.name) }
    var endpoint by remember { mutableStateOf(original.endpoint) }
    var secret by remember { mutableStateOf("") }
    var clear by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    var expand by remember { mutableStateOf(false) }
    var extra by remember { mutableStateOf(original.extra) }
    var models by remember { mutableStateOf(original.models) }
    var manual by remember { mutableStateOf<ModelOption?>(null) }
    var fetched by remember { mutableStateOf<List<ModelOption>?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var activate by remember { mutableStateOf(vm.models.selected == original.id || vm.route.key.isBlank()) }
    var deleting by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val changedAddress = endpoint.trim() != original.endpoint
    val key = when { secret.isNotBlank() -> secret.trim(); clear || changedAddress -> ""; else -> original.key }
    val candidate = original.copy(name = name.trim(), endpoint = endpoint.trim(), key = key, extra = extra.trim(), models = models)
    val route = Route(candidate.endpoint, key = key, extra = candidate.extra)
    val leave = { if (!vm.savingSettings) { if (candidate != original) discard = true else close() } }
    fun valid(): Boolean {
        message = when {
            runCatching { route.url() }.isFailure -> "请填写不含查询参数或凭据的 HTTPS 地址"
            changedAddress && original.key.isNotEmpty() && key.isBlank() && !clear -> "地址已变更，请重新输入密钥或清除旧密钥"
            runCatching { route.headers() }.isFailure -> "请检查密钥和请求头格式，勿覆盖认证或连接头"
            else -> ""
        }
        return message.isEmpty()
    }
    BackHandler(onBack = leave)
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader(if (adding) "添加渠道" else "编辑渠道", leave) {
            if (!adding) IconButton(onClick = { deleting = true }, enabled = !vm.savingSettings) { Icon(InkIcon.Trash2, "删除渠道", tint = c.error) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionCaption("基本信息")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PaperField(name, { name = it.take(32) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("渠道名称") })
                    Secondary("请使用支持工具调用的 Chat Completions 接口。", Modifier.padding(horizontal = 6.dp))
                }
            }
            SectionCaption("连接")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp)) {
                    PaperField(endpoint, {
                        if (it != endpoint) { secret = ""; extra = ""; fetched = null; message = "" }
                        endpoint = it.take(1024)
                    }, Modifier.fillMaxWidth(), label = { Text("接口地址（Base URL）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    if (adding && endpoint.isBlank() && secret.isBlank() && extra.isBlank()) {
                        var showUrls by remember { mutableStateOf(false) }
                        Box {
                            TextButton({ showUrls = true }) { Text("填入常用地址"); Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp)) }
                            DropdownMenu(expanded = showUrls, onDismissRequest = { showUrls = false }) {
                                listOf("https://api.deepseek.com", "https://api.openai.com/v1", "https://api.siliconflow.cn/v1").forEach { url ->
                                    DropdownMenuItem(text = { Text(url) }, onClick = { endpoint = url; message = ""; showUrls = false })
                                }
                            }
                        }
                    }
                    Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("API Key", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (original.key.isNotEmpty()) TextButton({ clear = !clear; secret = "" }) { Text(if (clear) "取消清除" else "清除") }
                        TextButton({
                            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                            secret = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty().take(4096)
                            if (secret.isNotEmpty()) clear = false
                        }) { Text("粘贴") }
                    }
                    PaperField(secret, { secret = it.take(4096); clear = false }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text(if (clear) "保存后清除密钥" else if (key.isNotBlank()) "已保存，留空不修改" else "输入 API Key") },
                        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), trailingIcon = {
                            IconButton({ reveal = !reveal }) { Icon(if (reveal) InkIcon.EyeOff else InkIcon.Eye, if (reveal) "隐藏密钥" else "显示输入的密钥") }
                        })
                    if (!adding && changedAddress) Secondary("地址变更后需重新填写密钥和请求头。", Modifier.padding(6.dp))
                }
            }
            PaperPanel(Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.fillMaxWidth().clickable { expand = !expand }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("请求头（可选）", Modifier.weight(1f)); Icon(if (expand) InkIcon.ChevronUp else InkIcon.ChevronDown, null)
                    }
                    if (expand) PaperField(extra, { extra = it.take(4096) }, Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(bottom = 12.dp), minLines = 2, maxLines = 5, label = { Text("每行一个，格式 Name: Value") })
                }
            }
            SectionCaption("模型 · ${models.size}")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column {
                    ActionLine(InkIcon.Download, if (fetching) "正在获取…" else "获取模型") {
                        if (!fetching && valid()) {
                            fetching = true
                            scope.launch {
                                try {
                                    val list = route.fetchModels()
                                    if (endpoint.trim() != route.endpoint) return@launch
                                    if (list.isEmpty()) message = "没有找到模型，请手动添加" else fetched = list
                                } catch (e: IOException) { message = e.message.orEmpty() }
                                finally { fetching = false }
                            }
                        }
                    }
                    models.forEach { model ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable { manual = model }.padding(12.dp)) {
                                Text(model.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Secondary("${model.contextLimit} tokens · ${model.thinking.label} · 点按编辑", lines = 2)
                            }
                            IconButton({ models = models - model }) { Icon(InkIcon.X, "移除 ${model.title}", Modifier.size(20.dp)) }
                        }
                    }
                    ActionLine(InkIcon.Plus, "手动添加") { manual = ModelOption("") }
                }
            }
            if (vm.models.providers.isNotEmpty() && vm.models.selected != original.id) Row(Modifier.fillMaxWidth().clickable { activate = !activate }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("保存后使用此渠道", Modifier.weight(1f)); Switch(activate, { activate = it })
            }
        }
        if (message.isNotEmpty()) Text(message, Modifier.padding(6.dp), color = c.error, style = MaterialTheme.typography.bodySmall)
        InkButton({
            if (valid()) when {
                candidate.name.isBlank() -> message = "请输入渠道名称"
                vm.models.providers.any { it.id != original.id && it.name.equals(candidate.name, true) } -> message = "渠道名称已存在"
                models.isEmpty() -> message = "请先获取或手动添加模型"
                else -> vm.configure(vm.models.update(candidate, activate), close)
            }
        }, Modifier.fillMaxWidth().padding(vertical = 10.dp), !vm.savingSettings && !fetching) { Text(if (vm.savingSettings) "保存中…" else "保存") }
    }
    if (discard) InkAlert(onDismissRequest = { discard = false }, title = { Text("放弃本次更改？") }, confirmButton = { TextButton(close) { Text("放弃") } }, dismissButton = { TextButton({ discard = false }) { Text("继续编辑") } })
    if (deleting) Confirm("删除渠道", "将删除该渠道的模型和本机密钥，不影响作品或对话。", { deleting = false }) {
        deleting = false; vm.configure(vm.models.remove(original.id), close)
    }
    manual?.let { m ->
        var id by remember { mutableStateOf(m.id) }
        var alias by remember { mutableStateOf(m.alias) }
        var window by remember { mutableStateOf(m.contextLimit.toString()) }
        var protocol by remember { mutableStateOf(m.thinking) }
        val validWindow = (window.toIntOrNull() ?: 0) in 8192..2_000_000
        PaperSheet(if (m.id.isBlank()) "手动添加" else "编辑模型", { manual = null }) {
            val duplicate = models.any { it != m && it.id == id.trim() }
            PaperField(id, { id = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("模型 ID") }, singleLine = true, isError = duplicate)
            PaperField(alias, { alias = it.take(48) }, Modifier.fillMaxWidth(), label = { Text("显示名称（可选）") }, singleLine = true)
            PaperField(window, { window = it.filter(Char::isDigit).take(7) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("上下文限制（tokens）") }, isError = !validWindow, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            Secondary("8192 至 2000000，请按服务商标注填写。超出窗口将自动压缩与分批。")
            SectionCaption("思考能力 · 接口协议")
            Thinking.entries.chunked(3).forEach { choices -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { choice -> InkChoice(choice == protocol, { protocol = choice }, { Text(choice.label) }) }
            } }
            Secondary(when (protocol) {
                Thinking.Auto -> "仅自动识别 DeepSeek V4，其他模型保持默认。"
                Thinking.None -> "不发送思考参数。"
                Thinking.DeepSeek -> "发送 thinking 和 reasoning_effort；请在选择模型时指定深度。"
                Thinking.Effort -> "发送 reasoning_effort：none / high / xhigh，请确认服务支持。"
                Thinking.Toggle -> "发送 enable_thinking 开关。"
            })
            if (duplicate) Text("模型 ID 已存在", color = c.error)
            InkButton({
                val next = ModelOption(id.trim(), alias.trim(), window.toInt(), protocol)
                models = if (m.id.isEmpty()) models + next else models.map { if (it == m) next else it }
                manual = null; message = ""
            }, Modifier.fillMaxWidth().padding(top = 8.dp), validWindow && id.isNotBlank() && !duplicate && id.none(Char::isISOControl)) { Text("确定") }
        }
    }
    fetched?.let { list ->
        var query by remember { mutableStateOf("") }
        var picked by remember { mutableStateOf(emptySet<ModelOption>()) }
        PaperSheet("获取模型", { fetched = null }) {
            PaperField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("搜索模型 ID") })
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(list.filter { it.id.contains(query, true) }, key = { it.id }) { item ->
                    val known = models.any { it.id == item.id }
                    Row(Modifier.fillMaxWidth().clickable(!known) { picked = if (item in picked) picked - item else picked + item }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(known || item in picked, null, Modifier.padding(horizontal = 8.dp), enabled = !known)
                        Text(item.id, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            InkButton({ models = models + picked; fetched = null }, Modifier.fillMaxWidth(), picked.isNotEmpty()) { Text("添加所选 · ${picked.size}") }
        }
    }
}
