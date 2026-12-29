package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val previewIO = Dispatchers.IO.limitedParallelism(2)

@Composable
private fun rememberAttachmentBitmap(file: ChatFile, expanded: Boolean): Result<ImageBitmap>? {
    val context = LocalContext.current
    // 切换同名附件、移除前一项或回收消息行时，不能短暂显示上一个文件的像素。
    var result by remember(file, expanded) { mutableStateOf<Result<ImageBitmap>?>(null) }
    LaunchedEffect(file, expanded) {
        result = withContext(previewIO) {
            runCatching { context.attachmentBitmap(file, expanded).asImageBitmap() }
        }
    }
    return result
}

private fun Throwable.previewError() = when (this) {
    is AttachmentException -> message ?: "无法预览图片"
    is OutOfMemoryError -> "图片过大，无法预览"
    else -> "无法预览图片"
}

@Composable
internal fun AttachmentImage(file: ChatFile, modifier: Modifier) {
    val result = rememberAttachmentBitmap(file, expanded = false)
    val c = MaterialTheme.colorScheme
    Box(
        modifier.clip(MaterialTheme.shapes.medium).background(c.onSurface.copy(alpha = .06f)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = result?.getOrNull()
        val error = result?.exceptionOrNull()?.previewError()
        when {
            bitmap != null -> Image(bitmap, "图片缩略图 ${file.name}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            error != null -> Icon(InkIcon.ImageOff, error, tint = c.error)
            else -> Icon(InkIcon.Image, "正在加载图片", tint = c.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ChatImagePreview(file: ChatFile, close: () -> Unit, download: () -> Unit, reuse: (() -> Unit)?) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        LaunchedEffect(view) {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        val result = rememberAttachmentBitmap(file, expanded = true)
        val bitmap = result?.getOrNull()
        val error = result?.exceptionOrNull()?.previewError()
        var controls by remember(file) { mutableStateOf(true) }
        var menu by remember(file, reuse != null) { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .96f)).safeDrawingPadding(), contentAlignment = Alignment.Center) {
            when {
                bitmap != null -> ZoomableImage(bitmap, file.name, if (reuse == null) null else { { menu = true } }) { controls = !controls }
                error != null -> Text(error, Modifier.padding(24.dp), color = Color.White, textAlign = TextAlign.Center)
                else -> Icon(InkIcon.Image, "正在加载图片", tint = Color.White)
            }
            if (menu && reuse != null) {
                InkSheet({ menu = false }) {
                    TextButton(reuse, Modifier.fillMaxWidth()) { Text("加入本轮") }
                }
            }
            if (controls) {
                val button = Modifier.size(48.dp).background(Color.White.copy(alpha = .14f), CircleShape)
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = .6f))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(close, button) { Icon(InkIcon.X, "关闭图片预览", Modifier.size(24.dp), Color.White) }
                    Text(
                        file.name, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (file.canSave) {
                        IconButton(download, button) { Icon(InkIcon.Download, "下载图片 ${file.name}", Modifier.size(24.dp), Color.White) }
                    } else Spacer(Modifier.size(48.dp))
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(bitmap: ImageBitmap, name: String, openMenu: (() -> Unit)?, toggleControls: () -> Unit) {
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(bitmap, viewport) { mutableFloatStateOf(1f) }
    var offset by remember(bitmap, viewport) { mutableStateOf(Offset.Zero) }
    val center = Offset(viewport.width / 2f, viewport.height / 2f)
    fun transform(at: Offset, pan: Offset, factor: Float) {
        val next = (zoom * factor).coerceIn(1f, 5f)
        // 图层绕中心缩放；以手指为锚点，平移范围只计入等比适配后的实际图像，不计黑边。
        val anchor = at - center
        val moved = anchor + pan + (offset - anchor) * (next / zoom)
        val fit = minOf(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val maxX = ((bitmap.width * fit * next - viewport.width) / 2f).coerceAtLeast(0f)
        val maxY = ((bitmap.height * fit * next - viewport.height) / 2f).coerceAtLeast(0f)
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
        zoom = next
    }
    fun toggleZoom(at: Offset) = transform(at, Offset.Zero, if (zoom > 1f) 1f / zoom else 2f)
    Image(
        bitmap, "图片预览 $name",
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }
            .semantics {
                stateDescription = "缩放 ${(zoom * 100).toInt()}%"
                onClick(if (zoom > 1f) "还原图片" else "放大图片") { toggleZoom(center); true }
                if (openMenu != null) onLongClick("更多操作") { openMenu(); true }
            }
            .pointerInput(bitmap, viewport) {
                detectTransformGestures { at, pan, scale, _ -> transform(at, pan, scale) }
            }
            .pointerInput(bitmap, viewport, openMenu != null) {
                detectTapGestures(
                    onDoubleTap = ::toggleZoom,
                    onLongPress = openMenu?.let { show -> { _ -> show() } },
                    onTap = { toggleControls() },
                )
            }
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = offset.x
                translationY = offset.y
            },
        contentScale = ContentScale.Fit,
    )
}

@Composable
internal fun ChatAttachment(file: ChatFile, draft: Boolean, preview: () -> Unit, action: () -> Unit) {
    val image = file.kind == "image"
    val open = Modifier.clickable(role = Role.Button, onClickLabel = "预览附件", onClick = preview)
    Box(if (draft) Modifier else Modifier.padding(vertical = 5.dp)) {
        // 把角标留在滚动区域内；只移动图标，不缩小它的独立触控区。
        val inset = if (draft) Modifier.padding(top = 12.dp, end = 12.dp) else Modifier
        if (image) {
            AttachmentImage(file, inset.size(if (draft) 76.dp else 128.dp).clip(MaterialTheme.shapes.medium).then(open))
        } else {
            val card = if (draft) inset.widthIn(max = 200.dp) else inset.widthIn(max = 340.dp).fillMaxWidth()
            Row(
                card.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .065f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FileLabel(file, Modifier.weight(1f, fill = !draft).then(open).padding(end = if (draft) 36.dp else 8.dp))
                if (!draft && file.canSave) IconButton(action, Modifier.size(48.dp)) {
                    Icon(InkIcon.Download, "保存 ${file.name}", Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (draft) IconButton(action, Modifier.align(Alignment.TopEnd).size(48.dp)) {
            Icon(
                InkIcon.X, "移除附件 ${file.name}",
                Modifier.offset(8.dp, (-8).dp).size(24.dp).background(Color.DarkGray, CircleShape).padding(3.dp),
                Color.White,
            )
        } else if (image && file.canSave) IconButton(action, Modifier.align(Alignment.BottomEnd).size(48.dp)) {
            Icon(
                InkIcon.Download, "保存 ${file.name}",
                Modifier.size(32.dp).background(Color.Black.copy(alpha = .6f), CircleShape).padding(6.dp),
                Color.White,
            )
        }
    }
}

@Composable
private fun FileLabel(file: ChatFile, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val night = LocalMist.current.night
    val green = if (night) Color(0xFF9FD4BF) else Color(0xFF326153)
    val (icon, tint) = when {
        file.kind == "video" -> InkIcon.Clapperboard to if (night) Color(0xFFA8D1EE) else Color(0xFF304F68)
        file.kind == "pdf" -> InkIcon.BookOpen to c.tertiary
        file.name.endsWith(".apk", ignoreCase = true) -> InkIcon.LayoutGrid to green
        file.kind == "binary" -> InkIcon.FileArchive to if (night) Color(0xFFEAC891) else Color(0xFF875421)
        else -> InkIcon.FileText to green
    }
    Row(
        modifier.heightIn(min = 76.dp).padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(38.dp).background(tint.copy(alpha = .12f), MaterialTheme.shapes.medium).padding(8.dp), tint)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(file.name, color = c.onSurface, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                remember(file) { file.cardDetails() },
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun ChatFile.cardDetails(): String {
    val extension = name.substringAfterLast('.', "")
    val type = when {
        extension.length in 1..8 && extension.all { it.isLetterOrDigit() } -> extension.uppercase()
        kind == "video" -> "视频"
        kind == "pdf" -> "PDF"
        kind == "binary" -> "文件"
        else -> "文档"
    }
    val size = if (kind == "inline") text.toByteArray().size.toLong() else bytes
    if (size < 1024) return "$type · $size B"
    val (unit, divisor) = if (size >= 1024 * 1024) "MB" to 1024.0 * 1024 else "KB" to 1024.0
    val number = String.format(java.util.Locale.ROOT, "%.1f", size / divisor).removeSuffix(".0")
    return "$type · $number $unit"
}
