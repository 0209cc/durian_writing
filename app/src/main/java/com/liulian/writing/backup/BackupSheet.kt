package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READ_FAILURE = "读取或校验失败，请检查文件是否完整。当前书库未更改。"
private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

private fun Library.inventory(): String {
    val shelf = books.filter { it.onShelf }
    return "书架 ${shelf.size} 部 · ${shelf.sumOf { it.chapters.size }} 章　回收站 ${books.count { it.trash }} 部 · ${books.sumOf { it.removed.size }} 章"
}

@Composable
internal fun BackupSheet(vm: Notebook, close: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var remote by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    // 不使用 rememberSaveable，凭据不会进入 Activity 的状态包。
    var password by remember { mutableStateOf("") }
    var operation by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf("") }
    var success by remember { mutableStateOf("") }
    var upload by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    val idle = operation.isEmpty() && !vm.busy && vm.ready && !vm.loadError
    val destination = remember(address) { backupDestination(address) }
    val valid = !remote || (destination != null && user.isNotBlank() && ':' !in user && password.isNotEmpty())

    fun clearStatus() {
        failure = ""
        success = ""
    }

    fun runTask(label: String, fallback: String, task: suspend () -> Unit) {
        if (operation.isNotEmpty()) return
        clearStatus()
        if (vm.busy || !vm.ready || vm.loadError) {
            failure = "请等书库就绪、当前任务结束后再试。"
            return
        }
        operation = label
        scope.launch {
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupError) {
                failure = e.message ?: fallback
            } catch (_: Exception) {
                failure = fallback
            } finally {
                operation = ""
            }
        }
    }

    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) runTask("正在写入备份", "写入失败，请检查存储空间和文件权限。") {
            val current = vm.library
            withContext(Dispatchers.IO) { resolver.writeBackup(uri, current) }
            success = "书库已备份到所选位置。"
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runTask("正在校验备份", READ_FAILURE) {
            preview = withContext(Dispatchers.IO) { resolver.readBackup(uri) }
        }
    }
    fun local(export: Boolean) {
        clearStatus()
        try {
            if (export) save.launch("榴莲写作-${stamp.format(Instant.now()).replace(':', '-')}.llbk")
            else open.launch(arrayOf("*/*"))
        } catch (_: Exception) {
            failure = "无法打开系统文件选择器。"
        }
    }

    PaperSheet("书库备份与恢复", { if (operation.isEmpty()) close() }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(vm.library.inventory(), style = MaterialTheme.typography.titleMedium)
            var details by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("未加密，最大 32 MB", Modifier.weight(1f))
                TextButton({ details = !details }) { Text(if (details) "收起" else "备份范围") }
            }
            if (details) {
                Secondary("含书稿、设定、资料、旧稿、批注、回收站、对话、个人资料和书库偏好。")
                Secondary("不含账号密钥、附件原件、地图、参考书库和工作区配置。")
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            listOf("本地文件", "WebDAV").forEachIndexed { index, label ->
                val selected = remote == (index == 1)
                InkChoice(selected, {
                    if (!selected) {
                        clearStatus()
                        remote = !remote
                        password = ""
                    }
                }, { Text(label) }, Modifier.weight(1f), enabled = operation.isEmpty(), leadingIcon = {
                    if (selected) Icon(InkIcon.Check, null, Modifier.size(18.dp))
                })
            }
        }
        FormRule()
        if (remote) {
            PaperField(address, { if (it != address) password = ""; address = it.take(2048); clearStatus() },
                Modifier.fillMaxWidth(), label = { Text("WebDAV 目录或 .llbk 文件地址") },
                placeholder = { Text("https://example.com/dav/") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = address.isNotEmpty() && destination == null)
            Secondary(if (destination == null) "仅限 HTTPS，网址不能含账号、密码或查询参数。"
                else "目标文件：${destination.pathSegments.last()}（目录须已存在）", Modifier.fillMaxWidth())
            PaperField(user, { if (it != user) password = ""; user = it.take(256); clearStatus() },
                Modifier.fillMaxWidth(), label = { Text("账号") }, singleLine = true, isError = ':' in user)
            PaperField(password, { password = it.take(4096); clearStatus() }, Modifier.fillMaxWidth(),
                label = { Text("应用密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Secondary("凭据不保存。修改地址或账号会清空密码。", Modifier.fillMaxWidth())
        }
        val hint = when {
            failure.isNotBlank() -> failure
            !idle -> "请等书库就绪、当前任务结束后再操作。"
            else -> success
        }
        if (hint.isNotBlank() && operation.isEmpty()) Text(hint,
            Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (failure.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
        InkButton({ if (remote) upload = true else local(true) }, Modifier.fillMaxWidth(), idle && valid) {
            Text(if (remote) "上传书库备份" else "保存备份文件")
        }
        LineButton({
            if (remote) runTask("正在下载并校验", READ_FAILURE) {
                val dav = BackupDav(address, user, password)
                preview = dav.download()
            } else local(false)
        }, Modifier.fillMaxWidth(), idle && valid) {
            Text(if (remote) "下载并预览恢复" else "选择文件并预览恢复")
        }
        if (!remote) {
            FormRule()
            DailyBackupSettings(::clearStatus)
        }
    }

    if (operation.isNotEmpty()) InkAlert(onDismissRequest = {}, title = { Text(operation) },
        text = { InkProgress(Modifier.fillMaxWidth()) }, confirmButton = {})

    if (upload && destination != null) InkAlert(
        onDismissRequest = { upload = false },
        title = { Text("上传书库备份？") },
        text = { Text("备份未加密，会覆盖同名文件。请核对地址：\n$destination") },
        dismissButton = { TextButton({ upload = false }) { Text("取消") } },
        confirmButton = {
            InkButton({
                upload = false
                runTask("正在上传备份", "未能确认上传，请检查服务器和目标文件。") {
                    val current = vm.library
                    val dav = BackupDav(address, user, password)
                    withContext(Dispatchers.IO) { dav.upload(current) }
                    success = "已上传至 ${destination.host}。"
                }
            }, enabled = idle) { Text("确认上传") }
        },
    )
    preview?.let { backup ->
        val before = remember(backup) { vm.library }
        InkAlert(
            onDismissRequest = { preview = null },
            icon = { Icon(InkIcon.ArchiveRestore, null) },
            title = { Text("覆盖当前书库？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("备份时间　${stamp.format(Instant.ofEpochMilli(backup.created))}")
                    Text("备份　${backup.library.inventory()}")
                    Text("本机　${before.inventory()}")
                    Text("书库和回收站将被覆盖，旧附件原件可能被删除。旧地图和工作区权限不会自动关联。",
                        color = MaterialTheme.colorScheme.error)
                    Secondary("请先另存重要资料，只恢复自己的备份。")
                }
            },
            dismissButton = { TextButton({ preview = null }) { Text("取消") } },
            confirmButton = {
                InkButton({
                    preview = null
                    runTask("正在恢复书库", "恢复失败，未替换书库。请检查可用空间和后台任务。") {
                        if (before !== vm.library) throw BackupError("当前书库有变动，请重新预览。")
                        vm.restoreBackup(backup.forRestore())
                        vm.notify("书库已恢复")
                        close()
                    }
                }, enabled = idle) { Text("确认覆盖") }
            },
        )
    }
}

private object LocalBackupTree : OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?) =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
private fun DailyBackupSettings(clearStatus: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val prefs = remember(app) { app.dailyPrefs() }
    var state by remember(prefs) { mutableStateOf(prefs.all) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, _ -> state = source.all }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        state = prefs.all
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val scope = rememberCoroutineScope()
    var changing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val enabled = state.containsKey("tree")
    fun change(tree: Uri?) {
        if (changing) return
        changing = true
        problem = ""
        clearStatus()
        scope.launch {
            try {
                withContext(Dispatchers.IO) { selectDailyFolder(app, tree) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = (e as? BackupError)?.message ?: if (tree == null) "未能关闭自动备份，请重试。"
                    else "无法获得长期读写权限，请另选本机文件夹。"
            } finally {
                changing = false
            }
        }
    }
    val pick = rememberLauncherForActivityResult(LocalBackupTree) { tree ->
        if (tree != null) change(tree)
    }
    fun choose() {
        problem = ""
        clearStatus()
        try {
            pick.launch(null)
        } catch (_: Exception) {
            problem = "无法打开系统文件夹选择器。"
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InkSettingSwitch(enabled, { if (it) choose() else change(null) }) {
            Text("每日自动备份", style = MaterialTheme.typography.titleMedium)
            if (enabled) Secondary("备份到：${state["label"]}")
        }
        if (enabled) {
            Secondary("省电时可能延后。备份不自动删除，关闭后仍保留。")
            Secondary(state["last"]?.let { "最近成功：$it" } ?: "尚未完成首次备份。")
        }
        val error = problem.ifEmpty { state["error"] as? String ?: "" }
        if (error.isNotEmpty()) Text(error, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (enabled) LineButton(::choose, Modifier.fillMaxWidth(), !changing) { Text("重新选择备份文件夹") }
    }
    if (changing) InkAlert(onDismissRequest = {}, title = { Text("正在更新备份设置") },
        text = { InkProgress(Modifier.fillMaxWidth()) }, confirmButton = {})
}
