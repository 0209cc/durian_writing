package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val previewIO = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun AttachmentImage(file: ChatFile, modifier: Modifier, expanded: Boolean = false) {
    val context = LocalContext.current
    // 切换同名附件、移除前一项或回收消息行时，不能短暂显示上一个文件的像素。
    var result by remember(file, expanded) { mutableStateOf<Result<ImageBitmap>?>(null) }
    LaunchedEffect(file, expanded) {
        result = withContext(previewIO) {
            runCatching { context.attachmentBitmap(file, expanded).asImageBitmap() }
        }
    }
    val c = MaterialTheme.colorScheme
    Box(
        modifier.clip(MaterialTheme.shapes.medium).background(c.onSurface.copy(alpha = .06f)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = result?.getOrNull()
        val error = when (val failure = result?.exceptionOrNull()) {
            null -> null
            is AttachmentException -> failure.message
            is OutOfMemoryError -> "图片过大，无法预览"
            else -> "无法预览图片"
        }
        when {
            bitmap != null -> Image(
                bitmap,
                if (expanded) "图片预览 ${file.name}" else "图片缩略图 ${file.name}",
                Modifier.fillMaxSize(),
                contentScale = if (expanded) ContentScale.Fit else ContentScale.Crop,
            )
            error != null && expanded -> Text(error, color = c.error)
            error != null -> Icon(InkIcon.ImageOff, error, tint = c.error)
            else -> Icon(InkIcon.Image, "正在加载图片", tint = c.onSurfaceVariant)
        }
    }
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
