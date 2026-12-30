package com.liulian.writing

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun deliveryIcon(name: String, path: String) = lazy {
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

private val parcel by deliveryIcon("parcel", "M12 2L22 7.5V17L12 22.5L2 17V7.5Z M2 7.5L12 13L22 7.5 M12 13V22.5 M7 4.75L17 10.25V14")
private val openFile by deliveryIcon("open-file", "M13 3H21V11 M21 3L11 13 M10 6H4V20H18V14")

@Composable
internal fun DeliveredFiles(
    files: List<ChatFile>, preview: (ChatFile) -> Unit, download: (ChatFile) -> Unit, modifier: Modifier = Modifier,
) {
    if (files.isEmpty()) return
    val c = MaterialTheme.colorScheme
    var selected by remember(files) { mutableStateOf<ChatFile?>(null) }
    Surface(
        modifier.padding(top = 8.dp).widthIn(max = 560.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge, color = c.surface,
        border = BorderStroke(1.dp, c.outlineVariant.copy(alpha = .45f)),
    ) {
        Column(Modifier.padding(top = 16.dp, bottom = 8.dp)) {
            Row(Modifier.padding(start = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(parcel, null, Modifier.size(21.dp), c.onSurfaceVariant)
                Text(
                    "交付了 ${files.size} 个文件", Modifier.padding(start = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            files.forEach { file ->
                Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "预览附件") { preview(file) }
                            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DeliveryThumbnail(file)
                        Column(Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            DeliveryDetails(file)
                        }
                    }
                    IconButton({ selected = file }, Modifier.size(48.dp)) {
                        Icon(InkIcon.Ellipsis, "更多操作 ${file.name}", Modifier.size(20.dp), c.onSurfaceVariant)
                    }
                }
            }
        }
    }
    selected?.let { file ->
        DeliverySheet(file, close = { selected = null }, preview = { preview(file) }, download = { download(file) })
    }
}

@Composable
private fun DeliveryThumbnail(file: ChatFile) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val tile = Modifier.size(42.dp).clip(shape).border(1.dp, c.outlineVariant.copy(alpha = .3f), shape)
    if (file.kind == "image" && file.canSave) {
        AttachmentImage(file, tile)
        return
    }
    val icon = when (file.kind) {
        "video" -> InkIcon.Clapperboard
        "image" -> InkIcon.ImageOff
        "pdf" -> InkIcon.BookOpen
        "binary" -> InkIcon.FileArchive
        else -> InkIcon.FileText
    }
    Icon(icon, null, tile.background(c.surfaceBright).padding(10.dp), c.onSurfaceVariant)
}

@Composable
private fun DeliveryDetails(file: ChatFile) {
    val details = remember(file) { file.cardDetails() }
    val excerpt = remember(file) { file.text.take(160).trim().substringBefore('\n').trimEnd() }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(details, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (excerpt.isNotEmpty()) Text(
            excerpt, Modifier.weight(1f), color = color, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DeliverySheet(file: ChatFile, close: () -> Unit, preview: () -> Unit, download: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf<Uri?>(null) }

    fun useFile(action: DeliveryAction) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    FileProvider.getUriForFile(context, "${context.packageName}.deliveries", context.deliveryCopy(file), file.name)
                }
                if (action == DeliveryAction.Copy) {
                    context.copyPlainText(uri.toString(), "已复制临时内容 URI")
                    copied = uri
                } else {
                    context.startActivity(deliveryIntent(file, uri, action))
                    close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                error = "没有可打开此文件的应用，请尝试另存为。"
            } catch (e: AttachmentException) {
                error = e.message
            } catch (_: Exception) {
                error = "无法处理此文件，请检查存储空间或尝试另存为。"
            } finally {
                busy = false
            }
        }
    }

    InkSheet(close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text(file.name, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            DeliveryDetails(file)
            val source = when {
                !file.canSave -> "备份不含原件"
                file.kind == "inline" -> null
                else -> "打开或分享会传出原件副本，可能含隐私信息"
            }
            if (source != null) Text(source, Modifier.padding(top = 6.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            copied?.let { Text(it.toString(), color = c.onSurfaceVariant, fontFamily = CodeFont, style = MaterialTheme.typography.bodySmall) }
            if (busy) InkProgress(Modifier.fillMaxWidth().padding(top = 8.dp))
            error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
            Surface(
                Modifier.padding(top = 16.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large,
                color = c.surfaceBright, border = BorderStroke(1.dp, c.outlineVariant.copy(alpha = .5f)),
            ) {
                Column {
                    if (file.canSave) {
                        DeliveryOption(openFile, "打开", !busy) { useFile(DeliveryAction.Open) }
                        DeliveryOption(InkIcon.LayoutGrid, "用其他应用打开", !busy) { useFile(DeliveryAction.Choose) }
                        DeliveryOption(InkIcon.Upload, "分享", !busy) { useFile(DeliveryAction.Share) }
                        DeliveryOption(InkIcon.Download, "另存为", !busy) { close(); download() }
                        DeliveryOption(InkIcon.Copy, "复制临时内容 URI", !busy) { useFile(DeliveryAction.Copy) }
                    } else {
                        DeliveryOption(InkIcon.Eye, "查看附件", true) { close(); preview() }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeliveryOption(icon: ImageVector, label: String, enabled: Boolean, click: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = click)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(icon, null, Modifier.size(21.dp), c.onSurfaceVariant)
        Text(label, color = if (enabled) c.onSurface else c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

class DeliveryFileProvider : FileProvider()

// 不根据文件名猜测工作区位置；同名交付也不得覆盖先前已经授权给其他应用的副本。
internal fun Context.deliveryCopy(file: ChatFile): File {
    val root = File(cacheDir, "delivered")
    check(!Files.isSymbolicLink(root.toPath()) && (root.mkdirs() || root.isDirectory))
    val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    root.listFiles()?.forEach { if (it.lastModified() < expiry) it.delete() }
    // 显示名由 FileProvider 提供，不把外部文件名直接拼进缓存路径。
    val ext = file.name.substringAfterLast('.', "").takeIf { it.length in 1..12 && it.all(Char::isLetterOrDigit) }
    val copy = File.createTempFile("output-", ".${ext ?: "bin"}", root)
    try {
        val source = if (file.kind == "inline") file.text.byteInputStream() else original(file).inputStream()
        source.use { input -> copy.outputStream().use { input.copyAttachment(it) } }
        return copy
    } catch (e: Exception) {
        copy.delete()
        throw e
    }
}

internal enum class DeliveryAction { Open, Choose, Share, Copy }

internal fun deliveryIntent(file: ChatFile, uri: Uri, action: DeliveryAction): Intent {
    val mime = when (val ext = file.name.substringAfterLast('.', "").lowercase()) {
        "md" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
    val intent = if (action == DeliveryAction.Share) {
        Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
    } else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    intent.clipData = ClipData.newRawUri(file.name, uri)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return when (action) {
        DeliveryAction.Open -> intent
        DeliveryAction.Choose -> Intent.createChooser(intent, "用其他应用打开")
        DeliveryAction.Share -> Intent.createChooser(intent, "分享")
        DeliveryAction.Copy -> error("复制 URI 不需要启动应用")
    }
}
