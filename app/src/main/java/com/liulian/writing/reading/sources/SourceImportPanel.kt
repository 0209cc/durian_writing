package com.liulian.writing

import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*

@Composable
internal fun SourceImportPanel(catalog: SourceCatalog, finish: (SourceBatch) -> Unit) {
    val context = LocalContext.current.applicationContext
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var loading by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf("") }
    val idle = loading.isEmpty()
    fun start(label: String, operation: suspend () -> Unit) {
        if (loading.isNotEmpty()) return
        focus.clearFocus()
        catalog.warning = ""
        hint = ""
        loading = label
        scope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: StudyError) {
                catalog.warning = e.message.orEmpty()
            } catch (_: SecurityException) {
                catalog.warning = "无权读取，请重新选择文件或图片"
            } catch (_: Exception) {
                catalog.warning = "读取失败，请检查文件或网络后重试"
            } finally {
                loading = ""
            }
        }
    }
    fun submit(read: suspend (List<StudySource>) -> SourceBatch) =
        start("正在读取并检查书源…") {
            val existing = catalog.sources
            finish(withContext(Dispatchers.IO) { read(existing) })
        }
    fun acceptQr(result: String) {
        val raw = result.trim().removePrefix("\uFEFF").trim()
        if (raw.startsWith('{') || raw.startsWith('[')) {
            submit { readSourceBatch(raw, it) }
            return
        }
        catalog.address = ""
        catalog.warning = ""
        hint = ""
        try {
            catalog.address = sourceAddress(raw).toString()
            hint = "已识别二维码，请核对地址后点「网络导入」"
        } catch (_: StudyError) {
            catalog.warning = "二维码中没有有效的 HTTPS 书源地址或 JSON"
        }
        focus.clearFocus()
        scope.launch { scroll.scrollTo(0) }
    }
    fun open(uri: Uri) =
        uri.takeIf { it.scheme == "content" }?.let(context.contentResolver::openInputStream)
            ?: throw StudyError("无法打开所选文件")
    val file =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) submit { existing -> open(uri).use { readSourceBatch(it, existing) } }
        }
    val photo =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                start("正在识别二维码…") {
                    val result = withContext(Dispatchers.IO) { open(uri).use(::readSourceQr) }
                    loading = ""
                    acceptQr(result)
                }
        }
    val scan =
        rememberLauncherForActivityResult(ScanContract()) { result ->
            result.contents?.let(::acceptQr)
                ?: run {
                    if (
                        context.checkSelfPermission(android.Manifest.permission.CAMERA) !=
                            PackageManager.PERMISSION_GRANTED
                    )
                        catalog.warning = "未获得相机权限，仍可从图片识别二维码"
                }
        }
    if (!idle) {
        Text(
            loading,
            Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
        )
        InkProgress(Modifier.fillMaxWidth())
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        @Composable
        fun section(title: String) =
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        section("网络地址")
        PaperField(
            catalog.address,
            {
                catalog.address = it
                catalog.warning = ""
                hint = ""
            },
            Modifier.fillMaxWidth(),
            label = { Text("书源 URL") },
            placeholder = { Text("https://…") },
            enabled = idle,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            maxLines = 4,
            trailingIcon = {
                if (catalog.address.isNotEmpty())
                    NavIcon(InkIcon.X, "清空地址", idle) {
                        catalog.address = ""
                        hint = ""
                        catalog.warning = ""
                    }
            },
        )
        if (hint.isNotEmpty())
            Text(
                hint,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary,
            )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            TextButton(
                {
                    catalog.address = SOURCE_EXAMPLE
                    catalog.warning = ""
                    hint = ""
                },
                Modifier.weight(1f),
                enabled = idle,
            ) {
                Text("填入示例")
            }
            InkButton(
                {
                    val url = catalog.address
                    submit { downloadSources(url, it) }
                },
                Modifier.weight(1.5f),
                idle && catalog.address.isNotBlank(),
            ) {
                Icon(InkIcon.Globe, null, Modifier.size(17.dp))
                Text("网络导入", Modifier.padding(start = 8.dp))
            }
        }
        FormRule()
        section("二维码导入")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            LineButton(
                {
                    catalog.warning = ""
                    hint = ""
                    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
                        catalog.warning = "未检测到相机，请从图片识别二维码"
                    else
                        scan.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                                .setPrompt("将书源二维码放入取景框")
                        )
                },
                Modifier.weight(1f),
                idle,
            ) {
                Text("相机扫码")
            }
            LineButton({ photo.launch(arrayOf("image/*")) }, Modifier.weight(1f), idle) {
                Icon(InkIcon.Image, null, Modifier.size(17.dp))
                Text("从图片识别", Modifier.padding(start = 8.dp))
            }
        }
        FormRule()
        section("文件与文本")
        Secondary("支持 UTF-8 JSON，文件和网络导入上限均为 50 MB。")
        LineButton({ file.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), idle) {
            Icon(InkIcon.FolderOpen, null, Modifier.size(17.dp))
            Text("选择文件", Modifier.padding(start = 8.dp))
        }
        PaperField(
            catalog.pasted,
            {
                catalog.pasted = it.take(SOURCE_LIMIT + 1)
                catalog.warning = ""
            },
            Modifier.fillMaxWidth(),
            enabled = idle,
            minLines = 2,
            maxLines = 5,
            label = { Text("粘贴阅读书源 JSON") },
            placeholder = { Text("单个对象或数组") },
        )
        LineButton(
            {
                val input = catalog.pasted
                submit { readSourceBatch(input, it) }
            },
            Modifier.fillMaxWidth(),
            idle && catalog.pasted.isNotBlank(),
        ) {
            Text("导入文本")
        }
        Text(
            "仅导入兼容的静态规则，不执行脚本。重复地址保留本机设置。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
