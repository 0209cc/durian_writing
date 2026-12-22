package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ArtSettings(vm: Notebook, back: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    // Neither the saved nor typed key belongs in the Activity state bundle.
    var saved by remember { mutableStateOf<ArtRoute?>(null) }
    var form by remember { mutableStateOf(ArtRoute()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf(false) }
    var canRemove by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        try {
            saved = readArtRoute(context)
            canRemove = saved != null
            form = saved?.copy(key = "") ?: ArtRoute()
        } catch (e: CreationError) { error = e.message.orEmpty(); canRemove = true }
        finally { busy = false }
    }
    val keepKey = saved != null && form.endpoint.trim() == saved?.endpoint && form.key.isEmpty()
    fun change(route: ArtRoute) { error = ""; form = route }
    fun persist(clear: Boolean) {
        if (busy) return
        val next = form.copy(endpoint = form.endpoint.trim(), model = form.model.trim(), quality = form.quality.trim(),
            size = form.size.trim().lowercase().replace('×', 'x'), key = if (keepKey) saved!!.key else form.key.trim())
        if (!clear) try { next.validate() } catch (e: CreationError) { error = e.message.orEmpty(); return }
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val vault = Vault(context, images = true)
                    if (clear) vault.clear() else vault.store(next.encode())
                }
                vm.notify(if (clear) "已移除生图配置" else "已保存生图配置")
                back()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "无法写入本机安全存储，请重试" }
            finally { busy = false }
        }
    }
    BackHandler(busy) {}
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("生图 API", { if (!busy) back() }) {
            InkButton({ persist(false) }, enabled = !busy, compact = true) { Text("保存") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            val c = MaterialTheme.colorScheme
            if (error.isNotBlank()) Text(error, color = c.error, modifier = Modifier.padding(8.dp))
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("封面与角色头像", style = MaterialTheme.typography.titleLarge)
                Text("生成底图或角色头像只发送画面描述和构图要求。改图需支持 Images Edits，确认后才上传参考封面、所选底图和修改要求。服务商可能收费。润色与建书使用文本模型。",
                    style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                PaperField(form.endpoint, { change(form.copy(endpoint = it.trim().take(1024), key = "")) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("HTTPS 服务地址") }, placeholder = { Text("https://api.openai.com/v1") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Text("填基础地址或完整接口地址。按操作使用 /images/generations 或 /images/edits。更换地址需重新填写密钥。", color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                PaperField(form.model, { change(form.copy(model = it.take(200))) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("生图模型 ID") }, placeholder = { Text("例如 gpt-image-1") })
                PaperField(form.key, { change(form.copy(key = it.take(4096))) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (keepKey) "API Key（已保存，留空保留）" else "生图 API Key") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Text("可选参数", style = MaterialTheme.typography.titleMedium)
                Text("留空使用服务默认值。生图尺寸与最终封面裁切比例可以不同。", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                PaperField(form.size, { change(form.copy(size = it.take(16))) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("尺寸 · size") }, placeholder = { Text("1024x1536") })
                PaperField(form.quality, { change(form.copy(quality = it.take(48))) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("画质 · quality") }, placeholder = { Text("例如 high 或 standard") })
                Text("返回格式", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to "自动", "b64_json" to "Base64", "url" to "网址").forEach { (value, label) ->
                        InkChoice(form.format == value, { change(form.copy(format = value)) }, { Text(label) })
                    }
                }
                if (canRemove) TextButton(onClick = { remove = true }) { Text("移除生图配置", color = c.error) }
            }
        }
    }
    if (remove) Confirm("移除生图配置？", "删除本机保存的生图密钥和参数。已保存的封面、历史和文本模型不受影响。", { remove = false }) {
        remove = false; persist(true)
    }
}
