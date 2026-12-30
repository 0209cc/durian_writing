package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PreferenceToggle(icon: ImageVector, label: String, hint: String, selected: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).toggleable(selected, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (hint.isNotBlank()) Secondary(hint)
        }
        Switch(selected, onCheckedChange = null)
    }
}

@Composable
private fun SettingChoice(title: String, info: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(vertical = 10.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        RadioButton(selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium,
                color = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            Secondary(info)
        }
    }
}

@Composable
internal fun WorkspaceOptions(vm: Notebook, close: () -> Unit) {
    val book = vm.book
    val ws = vm.workspace
    val initial = ws.options(book.id)
    var access by rememberSaveable(book.id) { mutableStateOf(initial.access) }
    var shelf by rememberSaveable(book.id) { mutableStateOf(initial.shelf) }
    var note by rememberSaveable(book.id) { mutableStateOf(initial.instructions) }
    var confirm by remember(book.id) { mutableStateOf(false) }
    fun save() {
        if (vm.book.id != book.id || vm.busy) return vm.notify("请在当前任务结束后设置")
        ws.save(book.id, DeskOptions(access, shelf, note))
        close()
    }
    PaperSheet("工作区设置", close) {
        Text("《${book.title.take(40)}》", style = MaterialTheme.typography.titleMedium)
        WorkspaceLocation(vm, book.id)
        FormRule()
        Text("修改权限", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.tertiary)
        Column(Modifier.selectableGroup()) {
            DraftAccess.entries.forEach { SettingChoice(it.label, it.hint, access == it) { access = it } }
        }
        FormRule()
        PreferenceToggle(InkIcon.LibraryBig, "书架工具", "移动、恢复作品需确认", shelf) { shelf = it }
        PaperField(note, { note = it.take(1000) }, Modifier.fillMaxWidth(), label = { Text("本书写作要求") },
            minLines = 2, maxLines = 5)
        if (vm.busy) Secondary("请在当前任务结束后设置")
        InkButton({ if (access == DraftAccess.Full && initial.access != access) confirm = true else save() },
            Modifier.fillMaxWidth(), enabled = !vm.busy) { Text("应用到本书") }
    }
    if (confirm) InkAlert(
        onDismissRequest = { confirm = false },
        icon = { Icon(InkIcon.ShieldCheck, null) },
        title = { Text("允许完整修改？") },
        text = { Text("允许后台改写未定稿正文、章纲、便签、素材和全局偏好。仅正文可恢复。联网和外部工具仍需确认。") },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } },
        confirmButton = { InkButton({ confirm = false; save() }) { Text("允许修改") } },
    )
}

@Composable
internal fun PluginOptions(ws: WritingWorkspace, close: () -> Unit) {
    PaperSheet("内置插件", close) {
        Secondary("匹配片段会发给当前模型")
        PreferenceToggle(InkIcon.TextSearch, "用词复现", "", ws.repetition) { ws.plugins(it, ws.characters) }
        FormRule()
        PreferenceToggle(InkIcon.UsersRound, "人物出场索引", "", ws.characters) { ws.plugins(ws.repetition, it) }
        InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
    }
}

private enum class SearchProvider(val title: String, val hint: String) {
    Wiki("中文维基百科", "无需密钥"),
    SearXNG("SearXNG 网页搜索", "需支持 JSON 的公网 HTTPS 接口"),
    DeepSeek(searchLabel(DEEPSEEK_SEARCH_URL), "需搜索密钥，可能收费"),
}

@Composable
internal fun SearchOptions(ws: WritingWorkspace, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(ws.search) }
    var provider by remember { mutableStateOf(SearchProvider.Wiki) }
    var savedWithKey by remember { mutableStateOf<SearchProvider?>(null) }
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var deepSeekKey by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(ws) {
        try {
            val source = ws.service()
            enabled = ws.search
            provider = when (source.url) {
                "" -> SearchProvider.Wiki
                DEEPSEEK_SEARCH_URL -> {
                    deepSeekKey = source.token
                    SearchProvider.DeepSeek
                }
                else -> {
                    address = source.url
                    token = source.token
                    SearchProvider.SearXNG
                }
            }
            savedWithKey = provider.takeIf { source.token.isNotEmpty() }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { enabled = false; error = "读取失败，请重新选择服务" }
        loading = false
    }
    PaperSheet("联网搜索", { if (!saving) close() }) {
        if (loading || saving) InkProgress(Modifier.fillMaxWidth())
        else {
            PreferenceToggle(InkIcon.Globe, "允许联网搜索", "每次确认网站和关键词", enabled) { enabled = it }
            FormRule()
            Column(Modifier.selectableGroup()) {
                SearchProvider.entries.forEach { option ->
                    SettingChoice(option.title, option.hint, provider == option) { provider = option }
                }
            }
            val service = when (provider) {
                SearchProvider.Wiki -> SearchService()
                SearchProvider.SearXNG -> SearchService(address.trim(), token.trim())
                SearchProvider.DeepSeek -> SearchService(DEEPSEEK_SEARCH_URL, deepSeekKey.trim())
            }
            val valid = (provider != SearchProvider.SearXNG || service.url !in setOf("", DEEPSEEK_SEARCH_URL)) &&
                validSearchService(service.url, service.token)
            if (provider == SearchProvider.SearXNG) {
                PaperField(address, { if (address != it) token = ""; address = it.take(2048) }, Modifier.fillMaxWidth(),
                    label = { Text("搜索地址") }, placeholder = { Text("https://example.org/search") }, singleLine = true)
                PaperField(token, { token = it.take(4096) }, Modifier.fillMaxWidth(), label = { Text("Bearer 令牌（可选）") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
                if (!valid) Text("请检查 HTTPS 地址和令牌，网址不能带查询参数。", color = MaterialTheme.colorScheme.error)
                Secondary("修改地址会清空令牌。")
            } else if (provider == SearchProvider.DeepSeek) {
                PaperField(deepSeekKey, { deepSeekKey = it }, Modifier.fillMaxWidth(),
                    label = { Text("DeepSeek 搜索 API 密钥") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), isError = !valid && deepSeekKey.isNotEmpty())
                if (!valid && deepSeekKey.isNotEmpty()) Text("请检查密钥长度，去掉空格和换行。", color = MaterialTheme.colorScheme.error)
                Secondary("仅用于 api.deepseek.com")
            }
            if (!enabled && !valid) Secondary("仅关闭搜索，保留原配置。")
            else if (savedWithKey != null && savedWithKey != provider) Secondary("保存后删除原凭据")
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            Secondary("搜索结果发给当前模型，不影响网页读取和 MCP。")
            InkButton({
                saving = true
                scope.launch {
                    try { ws.configure(enabled, service.takeIf { valid }); close() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "保存失败，请检查设备密钥库后重试。" }
                    finally { saving = false }
                }
            }, Modifier.fillMaxWidth(), enabled = !enabled || valid) { Text("保存搜索设置") }
        }
    }
}
