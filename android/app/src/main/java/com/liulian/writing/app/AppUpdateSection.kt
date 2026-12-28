package com.liulian.writing

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

private data class Transfer(val source: String, val bytes: Long, val total: Long?)

@Composable
internal fun AppUpdateSection(latest: suspend () -> ReleaseInfo = ::checkRelease) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    var available by remember { mutableStateOf<AppUpdate?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var download by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf(MutableStateFlow<Transfer?>(null)) }
    val transfer by progress.collectAsState()
    // 授权时 Android 可能重建 Activity；只保留私有缓存文件名和待安装构建号。
    var cachedName by rememberSaveable { mutableStateOf("") }
    var cachedBuild by rememberSaveable { mutableIntStateOf(0) }
    var verifying by remember { mutableStateOf(false) }
    val busy = checking || verifying || download != null

    fun install() {
        if (cachedName.isEmpty() || verifying) return
        val apk = File(context.cacheDir, "updates/$cachedName")
        verifying = true
        message = "正在核对安装包…"
        scope.launch {
            try {
                withContext(Dispatchers.IO) { verifyUpdatePackage(context, apk, cachedBuild) }
                openUpdateInstaller(context, apk)
                message = "请在系统安装界面确认。如已取消，可再次安装。"
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                cachedName = ""
                message = "安装包已失效，请重新下载。"
            } catch (_: Exception) {
                message = "无法打开安装界面，请检查系统安装权限后重试。"
            } finally {
                verifying = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)) install()
        else message = "尚未允许安装此来源的应用。安装包已保留，可稍后重试。"
    }
    fun requestInstall() {
        try {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else {
                message = "请允许榴莲写作安装应用，返回后由系统确认安装。"
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
        } catch (_: Exception) {
            message = "请在系统设置中允许榴莲写作安装应用后重试。"
        }
    }
    fun startDownload(update: AppUpdate) {
        confirm = false
        if (download != null) return
        retry = true
        message = ""
        val flow = MutableStateFlow<Transfer?>(null)
        progress = flow
        download = scope.launch {
            try {
                val apk = downloadUpdate(context, update) { label, count, total -> flow.value = Transfer(label, count, total) }
                cachedName = apk.name
                cachedBuild = update.build
                message = "构建 $cachedBuild 已通过校验。请继续安装并在系统界面确认。"
            } catch (e: CancellationException) {
                message = "已取消下载。"
                throw e
            } catch (_: IOException) {
                message = "下载失败，请检查网络和可用空间后重试。"
            } catch (_: Exception) {
                message = "安装包校验失败，请确认安装来源与当前版本一致，或查看发布页。"
            } finally {
                download = null
            }
        }
    }
    fun check() {
        if (busy) return
        checking = true
        retry = false
        cachedName = ""
        available = null
        message = ""
        scope.launch {
            try {
                val release = latest()
                val current = BuildConfig.VERSION_CODE
                message = releaseStatus(release.tag, current)
                if ((releaseBuild(release.tag) ?: 0) > current) {
                    available = release.apk
                    if (release.apk != null) confirm = true
                    else message += "。未找到可安全更新的安装包，请查看发布页。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "暂时无法获取版本，请检查网络后重试，或查看发布页。"
            } finally {
                checking = false
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("应用更新", style = MaterialTheme.typography.titleMedium)
            Text("来自 GitHub Releases", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LineButton({ check() }, enabled = !busy) {
            Icon(InkIcon.RefreshCw, null, Modifier.size(16.dp))
            Text(if (checking) "检查中…" else "检查更新", Modifier.padding(start = 6.dp))
        }
    }
    if (message.isNotBlank()) {
        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
    }
    val update = available
    if (download != null) {
        val state = transfer
        val total = state?.total
        if (state == null || state.source.isEmpty()) {
            Text(if (state == null) "准备下载…" else "正在核对版本与签名…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val amount = Formatter.formatShortFileSize(context, state.bytes)
            val percent = if (total != null) " · ${state.bytes * 100 / total}%" else ""
            Text("${state.source} · $amount$percent", style = MaterialTheme.typography.bodyMedium)
            if (total == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { state.bytes.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        }
        TextButton({ download?.cancel() }) { Text("取消下载") }
    } else if (cachedName.isNotEmpty()) {
        LineButton({ requestInstall() }, enabled = !busy) { Text("继续安装") }
    } else if (update != null) {
        LineButton({ confirm = true }, enabled = !busy) { Text(if (retry) "重新下载" else "下载更新") }
    }
    if (confirm && update != null) {
        InkAlert(
            onDismissRequest = { confirm = false },
            title = { Text("下载构建 ${update.build}？") },
            text = {
                val size = update.size?.let { "（${Formatter.formatShortFileSize(context, it)}）" }.orEmpty()
                Text("将下载完整安装包$size。优先使用 gh-proxy.com、ghfast.top，失败后直连 GitHub。下载完成并通过校验后，需在系统界面确认安装。")
            },
            dismissButton = { TextButton({ confirm = false }) { Text("暂不更新") } },
            confirmButton = { TextButton({ startDownload(update) }) { Text("确认下载") } },
        )
    }
}
