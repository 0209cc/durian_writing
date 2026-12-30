package com.liulian.writing

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun WorkspaceLocation(vm: Notebook, id: String) {
    val store = vm.workspace.output
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var feedback by remember(id) { mutableStateOf("") }
    var exporting by rememberSaveable(id) { mutableStateOf("") }
    var recent by remember(id) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(expanded, id, vm.busy) {
        if (expanded) recent = withContext(Dispatchers.IO) {
            store.folder(id).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.map { it.name }.orEmpty()
        }
    }
    fun change(uri: Uri?) {
        if (vm.book.id != id || vm.busy || saving) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.select(id, uri) }
                feedback = "保存位置已更新。"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback = "没有获得该目录的持续写入权限，请另选文件夹。" }
            finally { saving = false }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { it?.let(::change) }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri != null && exporting in recent) {
            val name = exporting
            scope.launch {
                feedback = try {
                    withContext(Dispatchers.IO) {
                        store.folder(id).resolve(name).inputStream().use { input ->
                            checkNotNull(resolver.openOutputStream(uri)).use { input.copyTo(it) }
                        }
                    }
                    "已另存 $name"
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { "另存失败，请检查存储空间与文件权限。" }
            }
        }
    }
    PaperPanel(Modifier.fillMaxWidth(), radius = 14) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            ActionLine(InkIcon.FolderOpen, "文件保存位置", store.label(id)) { expanded = !expanded }
            if (expanded) Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Secondary("仅保存本书新生成的文件，不读取其他文件。")
                LineButton({
                    try { picker.launch(null) } catch (_: android.content.ActivityNotFoundException) { feedback = "未找到系统文件管理器" }
                }, Modifier.fillMaxWidth(), enabled = !vm.busy && !saving) { Text("选择文件夹") }
                if (store.custom(id)) TextButton({ change(null) }, enabled = !vm.busy && !saving) { Text("改用应用内工作区") }
                if (feedback.isNotBlank()) Text(feedback, color = MaterialTheme.colorScheme.tertiary)
                if (recent.isNotEmpty()) {
                    FormRule()
                    Secondary("应用内文件 · 点击另存副本")
                    var count by remember { mutableIntStateOf(5) }
                    recent.take(count).forEach { name ->
                        ActionLine(InkIcon.FileText, name) {
                            exporting = name
                            try { save.launch(name) } catch (_: android.content.ActivityNotFoundException) { feedback = "无法打开系统文件管理器" }
                        }
                    }
                    if (count < recent.size) TextButton({ count += 10 }) { Text("更多文件") }
                }
            }
        }
    }
}
