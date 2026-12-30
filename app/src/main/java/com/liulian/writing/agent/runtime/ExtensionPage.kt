package com.liulian.writing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray

@Composable
internal fun ConfirmMcp(request: McpApproval) =
    key(request) {
        val install = rememberApkPicker(request)
        val reject = {
            request.answer.complete(false)
            Unit
        }
        InkAlert(
            onDismissRequest = reject,
            title = { Text(when (request.server) {
                "榴莲写作 · 本机工具", "榴莲写作 · 智能体" -> "允许这次操作？"
                else -> "允许调用外部工具？"
            }) },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
                    Text(request.server, style = MaterialTheme.typography.titleSmall)
                    Text(request.tool)
                    Secondary(request.notice)
                    Text(request.arguments, style = MaterialTheme.typography.bodySmall)
                    request.cover?.let {
                        Box(Modifier.align(Alignment.CenterHorizontally).width(120.dp).aspectRatio(.75f)) {
                            BindingArt(it.style, it.image, it.title)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({ if (request.install) install() else request.answer.complete(true) }) {
                    Text(if (request.install) "选择安装包" else "允许这一次")
                }
            },
            dismissButton = { TextButton(reject) { Text("拒绝") } },
        )
    }

private fun <T> List<T>.changed(index: Int, item: T) =
    if (index < 0) this + item else toMutableList().apply { set(index, item) }

@Composable
internal fun ExtensionPage(vm: Notebook, back: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<Extensions?>(null) }
    var problem by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var remote by remember { mutableStateOf(false) }
    var index by remember { mutableIntStateOf(-1) }
    var selectedSkill by remember { mutableStateOf<SkillDoc?>(null) }
    var skill by remember { mutableStateOf<SkillDoc?>(null) }
    var server by remember { mutableStateOf<Connector?>(null) }
    var remove by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(vm.busy) {
        try {
            state = withContext(Dispatchers.IO) { readExtensions(context) }
        } catch (_: Exception) {
            problem = "无法读取加密配置，原数据未被覆盖。"
        }
    }
    val picker =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    try {
                        val doc =
                            withContext(Dispatchers.IO) {
                                require(uri.scheme == "content")
                                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use {
                                    reader ->
                                    val buf = CharArray(20001)
                                    var length = 0
                                    while (length < buf.size) {
                                        val n = reader.read(buf, length, buf.size - length)
                                        if (n < 0) break
                                        length += n
                                    }
                                    require(length < buf.size)
                                    importSkill(String(buf, 0, length))
                                }
                            }
                        index = -1
                        skill = doc
                        error = ""
                    } catch (_: Exception) {
                        vm.notify("请检查 SKILL.md，正文须在 1 至 16000 字之间")
                    }
                }
        }
    fun close() {
        if (!saving) {
            server = null
            skill = null
            remove = false
            error = ""
        }
    }
    fun persist(next: Extensions) {
        if (saving || vm.busy) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Vault(context, extensions = true).store(next.encode()) }
                state = next
                saving = false
                close()
            } catch (_: Exception) {
                saving = false
                error = "安全存储失败，设置未更改"
                vm.notify(error)
            }
        }
    }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("Skill 与 MCP", back) {}
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
        val data = state ?: return@Column
        val ready = !saving && !vm.busy
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InkChoice(!remote, { remote = false }, { Text("写作技能 · ${data.skills.size + protectedSkills.size}") })
                InkChoice(remote, { remote = true }, { Text("MCP 服务 · ${data.connectors.size}") })
            }
            if (vm.busy) Secondary("生成中，设置暂不可改")
            if (!remote) {
                Secondary("内置 · 始终启用 · 只读")
                PaperPanel(Modifier.fillMaxWidth()) {
                    Column {
                        protectedSkills.forEachIndexed { i, builtin ->
                            if (i > 0) FormRule(Modifier.padding(horizontal = 14.dp))
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(onClickLabel = "查看技能简介") { selectedSkill = builtin }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(PaperSpace.inline),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(builtin.name, style = MaterialTheme.typography.titleMedium)
                                    Secondary(builtin.description, lines = 2)
                                }
                                Icon(
                                    InkIcon.ChevronRight,
                                    null,
                                    Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.outline,
                                )
                            }
                        }
                    }
                }
                Secondary("自定义 · ${data.skills.size} / 32")
                data.editableSkills.forEachIndexed { i, doc ->
                    ExtensionRow(
                        doc.name,
                        doc.description,
                        doc.enabled,
                        ready,
                        {
                            index = i
                            skill = doc
                        },
                        {
                            persist(data.copy(skills = data.skills.changed(i, data.skills[i].copy(enabled = it))))
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkButton(
                        {
                            index = -1
                            skill = SkillDoc()
                        },
                        Modifier.weight(1f),
                        ready && data.skills.size < 32,
                    ) {
                        Text("新建技能")
                    }
                    LineButton({ picker.launch(arrayOf("*/*")) }, Modifier.weight(1f), ready && data.skills.size < 32) {
                        Text("导入 SKILL.md")
                    }
                }
            } else {
                Secondary("外部工具每次调用前需确认参数")
                data.connectors.forEachIndexed { i, item ->
                    ExtensionRow(
                        item.label,
                        "${item.endpoint().host} · ${JSONArray(item.tools).length()} 个工具",
                        item.enabled,
                        ready,
                        {
                            index = i
                            server = item
                        },
                        {
                            persist(data.copy(connectors = data.connectors.changed(i, item.copy(enabled = it))))
                        },
                    )
                }
                InkButton(
                    {
                        index = -1
                        server = Connector()
                    },
                    Modifier.fillMaxWidth(),
                    ready && data.connectors.size < 4,
                ) {
                    Text("添加 MCP 服务")
                }
            }
        }
        val viewed = selectedSkill
        if (viewed != null) SkillSummary(viewed) { selectedSkill = null }
        else if (remove)
            InkAlert(
                onDismissRequest = { remove = false },
                title = { Text("删除「${skill?.name ?: server?.label}」？") },
                text = { Text("删除后无法恢复") },
                confirmButton = {
                    TextButton(
                        {
                            persist(
                                if (skill != null) data.copy(skills = data.skills.filterIndexed { i, _ -> i != index })
                                else data.copy(connectors = data.connectors.filterIndexed { i, _ -> i != index })
                            )
                        },
                        enabled = ready,
                    ) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton({ remove = false }) { Text("取消") } },
            )
        else if (skill != null || server != null) {
            InkAlert(
                onDismissRequest = ::close,
                title = { Text(if (skill != null) "写作技能" else "MCP 服务") },
                text = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
                        skill?.let { doc ->
                            PaperField(
                                doc.name,
                                { skill = doc.copy(name = it.take(48)) },
                                Modifier.fillMaxWidth(),
                                label = { Text("技能名称") },
                                singleLine = true,
                            )
                            PaperField(
                                doc.description,
                                { skill = doc.copy(description = it.take(240)) },
                                Modifier.fillMaxWidth(),
                                label = { Text("适用情景") },
                                maxLines = 4,
                            )
                            PaperField(
                                doc.body,
                                { skill = doc.copy(body = it.take(16000)) },
                                Modifier.fillMaxWidth(),
                                label = { Text("技能正文") },
                                minLines = 5,
                                maxLines = 10,
                            )
                            Secondary("${doc.body.length} / 16000 字")
                        }
                        server?.let { item ->
                            PaperField(
                                item.label,
                                { server = item.copy(label = it.take(40)) },
                                Modifier.fillMaxWidth(),
                                label = { Text("服务名称") },
                                singleLine = true,
                            )
                            PaperField(
                                item.url,
                                {
                                    server =
                                        item.copy(url = it.trim().take(1024), token = "", tools = "[]", enabled = false)
                                },
                                Modifier.fillMaxWidth(),
                                label = { Text("HTTPS 端点（Streamable HTTP）") },
                                placeholder = { Text("https://example.org/mcp") },
                                singleLine = true,
                            )
                            PaperField(
                                item.token,
                                { server = item.copy(token = it.trim().take(4096), tools = "[]", enabled = false) },
                                Modifier.fillMaxWidth(),
                                label = { Text("Bearer 令牌（可选）") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                            )
                            Secondary("仅连接可信服务")
                            LineButton(
                                {
                                    if (runCatching { item.endpoint() }.isFailure)
                                        error = "请检查令牌和 HTTPS 地址，不含账号、查询参数或片段。"
                                    else {
                                        saving = true
                                        error = ""
                                        scope.launch {
                                            try {
                                                val catalog = McpClient(item).discover()
                                                if (server == item) server = item.copy(tools = catalog, enabled = false)
                                            } catch (_: Exception) {
                                                error = "连接失败或无兼容工具，请检查端点、认证和协议。"
                                            } finally {
                                                saving = false
                                            }
                                        }
                                    }
                                },
                                Modifier.fillMaxWidth(),
                                ready,
                            ) {
                                Text(if (saving) "请稍候…" else "连接并读取工具")
                            }
                            val list = JSONArray(item.tools)
                            if (list.length() > 0) {
                                Secondary("可用工具 ${list.length()} / 24")
                                repeat(list.length()) { i ->
                                    Text(
                                        list.getJSONObject(i).getString("name"),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                        if (index >= 0)
                            TextButton({ remove = true }, enabled = ready) {
                                Text("删除配置", color = MaterialTheme.colorScheme.error)
                            }
                    }
                },
                confirmButton = {
                    TextButton(
                        {
                            skill?.let { doc ->
                                val clean = doc.copy(name = doc.name.trim(), description = doc.description.trim())
                                if (!clean.valid()) error = "请填写名称、适用情景和正文。"
                                else if (!data.nameAvailable(clean.name, index)) error = "技能名称已被使用"
                                else persist(data.copy(skills = data.skills.changed(index, clean)))
                            }
                            server?.let { item ->
                                if (item.label.isBlank() || JSONArray(item.tools).length() == 0) error = "请填写名称并先读取工具。"
                                else persist(data.copy(connectors = data.connectors.changed(index, item)))
                            }
                        },
                        enabled = ready,
                    ) {
                        Text("保存")
                    }
                },
                dismissButton = { TextButton(::close, enabled = !saving) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun SkillSummary(doc: SkillDoc, close: () -> Unit) {
    var notices by remember(doc) { mutableStateOf(false) }
    val context = LocalContext.current
    val polish = doc == polishSkill
    if (notices) {
        val notice =
            remember(doc) {
                if (polish) "榴莲写作 · 原创精修指引 · GPL-3.0-only\n\n" +
                    context.assets.open("GPL-3.0.txt").bufferedReader().use { it.readText() }
                else novelSkillSources
            }
        InkAlert(
            { notices = false },
            title = { Text("来源与许可") },
            text = {
                androidx.compose.foundation.text.selection.SelectionContainer { Secondary(notice) }
            },
            confirmButton = { TextButton({ notices = false }) { Text("返回") } },
        )
        return
    }
    InkAlert(
        close,
        title = { Text(doc.name) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
                Text(doc.description, color = MaterialTheme.colorScheme.onSurface)
                if (polish) Secondary("榴莲写作 · GPL-3.0-only")
            }
        },
        dismissButton =
            if (polish || doc == novelWritingSkill) {
                {
                    TextButton({ notices = true }) { Text("来源与许可") }
                }
            } else null,
        confirmButton = {
            InkButton(close, tonal = true, compact = true) { Text("关闭") }
        },
    )
}

@Composable
private fun ExtensionRow(
    name: String,
    detail: String,
    enabled: Boolean,
    ready: Boolean,
    edit: () -> Unit,
    toggle: (Boolean) -> Unit,
) {
    PaperPanel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = ready, onClick = edit).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Secondary(detail)
            }
            Switch(enabled, toggle, enabled = ready)
        }
    }
}
