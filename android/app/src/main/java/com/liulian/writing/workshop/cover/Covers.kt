package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.*

private const val maxJpeg = 384 * 1024
private const val maxSide = 960
private val imageIO = Dispatchers.IO.limitedParallelism(2)

// 限制读取量并只读原图一遍以确保解码的就是检查过的数据
internal suspend fun loadCover(context: Context, uri: Uri): String =
    withContext(imageIO) {
        require(uri.scheme == "content")
        val file = File.createTempFile("cover-", ".tmp", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { source ->
                file.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        ensureActive()
                        val n = source.read(buf)
                        if (n == -1) break
                        total += n
                        require(total <= 24 * 1024 * 1024) { "图片不能超过 24 MB" }
                        out.write(buf, 0, n)
                    }
                }
            }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            val edge = maxOf(opts.outWidth, opts.outHeight)
            require(minOf(opts.outWidth, opts.outHeight) > 0 && edge <= 32768)
            while (edge / opts.inSampleSize.coerceAtLeast(1) >= maxSide * 2) opts.inSampleSize =
                opts.inSampleSize.coerceAtLeast(1) * 2
            opts.inJustDecodeBounds = false
            val orientation = runCatching {
                ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            }
                .getOrDefault(1)
            val src = requireNotNull(BitmapFactory.decodeFile(file.path, opts))
            val scale = minOf(1f, maxSide.toFloat() / maxOf(src.width, src.height))
            val w = (src.width * scale).roundToInt().coerceAtLeast(1)
            val h = (src.height * scale).roundToInt().coerceAtLeast(1)
            val dst =
                if (orientation in 5..8) Bitmap.createBitmap(h, w, Bitmap.Config.ARGB_8888)
                else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                val matrix =
                    Matrix().apply {
                        setTranslate(-src.width / 2f, -src.height / 2f)
                        postScale(if (orientation in listOf(2, 4, 5, 7)) -scale else scale, scale)
                        postRotate(
                            when (orientation) {
                                3,
                                4 -> 180f
                                5,
                                8 -> -90f
                                6,
                                7 -> 90f
                                else -> 0f
                            }
                        )
                        postTranslate(dst.width / 2f, dst.height / 2f)
                    }
                android.graphics.Canvas(dst).apply {
                    drawColor(android.graphics.Color.WHITE)
                    drawBitmap(src, matrix, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                }
                val bytes = ByteArrayOutputStream()
                for (quality in listOf(88, 75, 58, 40, 25)) {
                    ensureActive()
                    bytes.reset()
                    check(dst.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                    if (bytes.size() <= maxJpeg)
                        return@withContext Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }
                error("图片压缩失败")
            } finally {
                src.recycle()
                dst.recycle()
            }
        } catch (e: OutOfMemoryError) {
            throw IllegalArgumentException("图片过大", e)
        } finally {
            file.delete()
        }
    }

// 备份可能来自别的应用所以压缩前后的图片大小都要检查
@Composable
internal fun CoverImage(
    encoded: String,
    modifier: Modifier,
    description: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) =
    key(encoded) {
        var image by remember { mutableStateOf<ImageBitmap?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            image =
                withContext(imageIO) {
                    runCatching {
                        require(encoded.length in 4..(maxJpeg / 3 * 4))
                        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        require(
                            opts.outMimeType == "image/jpeg" &&
                                opts.outWidth in 1..maxSide &&
                                opts.outHeight in 1..maxSide
                        )
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                        .getOrNull()
                }
            failed = image == null
        }
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            image?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = contentScale) }
            if (failed) Icon(InkIcon.ImageOff, "图片无法显示")
        }
    }

private val bindingNames = listOf("江山晓色", "月下归雁", "竹影疏窗", "寒梅映雪")
private val coverShape = RoundedCornerShape(11.dp)

@Composable
fun BookCover(book: Book, enabled: Boolean, read: () -> Unit, menu: () -> Unit) {
    val count = remember(book.chapters) { book.chapters.sumOf { it.body.editorCount().toLong() } }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clickable(enabled, onClickLabel = "打开目录", role = Role.Button, onClick = read),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 书架分栏再窄也要让主要点击区域居中
        Box(Modifier.padding(horizontal = 3.dp).fillMaxWidth().aspectRatio(.75f)) {
            Box(Modifier.fillMaxSize().shadow(2.dp, coverShape).clip(coverShape)) {
                BindingArt(book.cover, book.coverImage, book.title)
            }
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .offset(x = 12.dp, y = 10.dp)
                    .size(48.dp)
                    .clickable(enabled, role = Role.Button, onClick = menu)
                    .semantics { contentDescription = "${book.title}的更多操作" }
            ) {
                Canvas(
                    Modifier.size(21.dp)
                        .align(Alignment.BottomEnd)
                        .offset(x = (-12).dp, y = (-10).dp)
                        .clip(RoundedCornerShape(bottomEnd = 11.dp))
                ) {
                    val s = size.width
                    drawPath(
                        Path().apply {
                            moveTo(0f, s)
                            lineTo(s, 0f)
                            lineTo(s, s)
                            close()
                        },
                        colors.surface,
                    )
                    for ((x, y) in listOf(.75f to .55f, .55f to .77f, .75f to .77f)) drawCircle(
                        colors.onSurfaceVariant,
                        s * .065f,
                        Offset(x * s, y * s),
                    )
                }
            }
        }
        Text(
            book.title,
            Modifier.padding(top = 8.dp),
            textAlign = TextAlign.Center,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${book.chapters.size} 章 · $count 字",
            Modifier.padding(top = 3.dp),
            fontSize = 12.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun BindingArt(index: Int, image: String, title: String) {
    if (image.isNotEmpty()) {
        CoverImage(image, Modifier.fillMaxSize(), "${title}的封面")
        return
    }
    val dark = index == 1 || index == 3
    val ink = if (dark) Color(0xFFFEF4DC) else Color(0xFF202D34)
    BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 120f, size.height / 160f, Offset.Zero) { landscape(index) }
        }
        val chars =
            remember(title) {
                val text = title.ifBlank { "未命名" }
                val parts = mutableListOf<String>()
                var i = 0
                while (i < text.length && parts.size < 12) {
                    val to = i + Character.charCount(text.codePointAt(i))
                    parts.add(text.substring(i, to))
                    i = to
                }
                if (i < text.length) parts[11] = "︙"
                parts.chunked(6).reversed()
            }
        val unit = with(LocalDensity.current) { (maxWidth * .125f).toSp() }
        if (title.isNotBlank() && title.all { it.code < 128 }) {
            Text(
                title,
                Modifier.align(Alignment.TopEnd).padding(horizontal = maxWidth * .09f, vertical = maxWidth * .075f),
                color = ink,
                fontFamily = LocalWritingFont.current,
                fontWeight = FontWeight.SemiBold,
                fontSize = unit * 1.02f,
                lineHeight = unit * 1.25f,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else
            Row(Modifier.align(Alignment.TopEnd).padding(end = maxWidth * .105f, top = maxWidth * .12f)) {
                chars.forEach { column ->
                    Text(
                        column.joinToString("\n"),
                        fontFamily = LocalWritingFont.current,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = unit,
                        lineHeight = unit * 1.19f,
                        textAlign = TextAlign.Center,
                        color = ink,
                        softWrap = false,
                        maxLines = 6,
                    )
                }
            }
    }
}

private fun DrawScope.landscape(index: Int) {
    val random = Random(42 + index)
    val (sky, mist, hills) =
        when (index) {
            1 -> Triple(0xFF112440, 0xFF627F9A, 0xFF0B1D34)
            2 -> Triple(0xFFFAEFD6, 0xFFDEDCC0, 0xFF34584C)
            3 -> Triple(0xFF38232F, 0xFF8B5960, 0xFF271927)
            else -> Triple(0xFFF4EFDF, 0xFFC4DADA, 0xFF164753)
        }
    val ink = Color(hills)
    drawRect(
        Brush.verticalGradient(listOf(Color(sky), Color(mist)), endY = 153f),
        size = androidx.compose.ui.geometry.Size(120f, 160f),
    )
    if (index != 2)
        drawCircle(
            if (index == 0) Color(0xFFD46043) else Color(0xFFFFEAC2),
            if (index == 1) 17f else 11f,
            Offset(32f, if (index == 0) 61f else 44f),
        )
    for (layer in 0..3) {
        val ridge =
            Path().apply {
                moveTo(0f, 160f)
                var rough = 0f
                for (x in 0..120) {
                    rough = rough * .85f + random.nextFloat() * 2.6f - 1.3f
                    val y =
                        103f + layer * 15 -
                            (if (x < 55) 23f else 11f) * kotlin.math.cos(x * .043f + layer * 1.8f) -
                            5f * kotlin.math.sin(x * .13f + layer)
                    lineTo(x.toFloat(), y + rough)
                }
                lineTo(120f, 160f)
                close()
            }
        drawPath(
            ridge,
            Brush.verticalGradient(
                listOf(
                    ink.copy(alpha = .21f + layer * .22f),
                    ink.copy(alpha = if (layer == 3) 1f else .03f),
                ),
                80f + 16f * layer,
                125f + 16f * layer,
            ),
        )
    }
    if (index <= 1) {
        val bird = if (index == 0) ink else Color(0xFFF9ECD1)
        for (i in 0..4) translate(15f + i * 9f, (if (index == 0) 34f else 70f) + (i % 3) * 4f) {
            rotate(-18f + i * 6, Offset.Zero) {
                drawPath(
                    Path().apply {
                        moveTo(-5f, -2f)
                        quadraticTo(-1f, -2f, 0f, 0f)
                        quadraticTo(2f, -3f, 6f, -3f)
                        quadraticTo(2f, -2f, 0f, 2f)
                        close()
                    },
                    bird,
                )
            }
        }
    } else {
        val bamboo = index == 2
        for (i in 0..2) {
            val x = 10f + i * 18
            val y = 16f + i * 30
            drawPath(
                Path().apply {
                    moveTo(-5f, y + 66f)
                    quadraticTo(x - 13f, y + 20f, x, y)
                    lineTo(x - 2f, y + 12f)
                    quadraticTo(x - 16f, y + 29f, -5f, y + 79f)
                    close()
                },
                ink,
            )
            for (j in 0..5) translate(x - j * 3.4f, y + j * 8f) {
                rotate(if (j % 2 == 0) 20f + j * 7 else 195f + j * 6, Offset.Zero) {
                    if (bamboo) {
                        for (k in -1..1) rotate(32f * k, Offset.Zero) {
                            drawPath(
                                Path().apply {
                                    moveTo(0f, 0f)
                                    quadraticTo(13f, -6f, 26f, 5f)
                                    quadraticTo(9f, 1f, 0f, 0f)
                                },
                                ink.copy(alpha = .76f),
                            )
                        }
                    } else {
                        drawLine(ink, Offset.Zero, Offset(11f, -4f), 1f)
                        translate(11f, -4f) {
                            for (k in 0..4) rotate(72f * k, Offset.Zero) {
                                drawCircle(
                                    if (j % 2 == 0) Color(0xFFEA8D80) else Color(0xFFE95D57),
                                    2.8f,
                                    Offset(0f, 3f),
                                )
                            }
                            drawCircle(Color(0xFFFFD695), 1.3f, Offset.Zero)
                        }
                    }
                }
            }
        }
    }
    repeat(220) {
        drawCircle(
            Color.White.copy(alpha = if (index == 3) .38f else .17f),
            random.nextFloat() * .8f,
            Offset(random.nextFloat() * 120, random.nextFloat() * 160),
        )
    }
    drawLine(Color.Black.copy(.14f), Offset(4f, 0f), Offset(4f, 160f), 1.4f)
    drawLine(Color.White.copy(.24f), Offset(5f, 0f), Offset(5f, 160f), .7f)
}

private fun String.glyphCount() = codePointCount(0, length)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookSheet(target: Book, folders: List<String>, busy: Boolean, dismiss: () -> Unit, save: (Book) -> Unit) =
    key(target.id) {
        val c = MaterialTheme.colorScheme
        val context = LocalContext.current
        val focus = LocalFocusManager.current
        val scope = rememberCoroutineScope()
        var title by remember { mutableStateOf(target.title) }
        var blurb by remember { mutableStateOf(target.blurb) }
        var folder by remember { mutableStateOf(target.folder) }
        var expanded by remember { mutableStateOf(false) }
        var cover by remember { mutableIntStateOf(target.cover) }
        var image by remember { mutableStateOf(target.coverImage) }
        var loading by remember { mutableStateOf(false) }
        var imageError by remember { mutableStateOf(false) }
        val choose =
            rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null)
                    scope.launch {
                        loading = true
                        imageError = false
                        try {
                            image = loadCover(context, uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            imageError = true
                        } finally {
                            loading = false
                        }
                    }
            }
        val creating = target.title.isEmpty()
        val changed =
            title != target.title ||
                blurb != target.blurb ||
                folder != target.folder ||
                cover != target.cover ||
                image != target.coverImage
        val editable = !busy && !loading
        val folderChoices = remember(folders, target.folder) { (listOf("") + folders + target.folder).distinct() }
        InkSheet(dismiss, showGrip = false) {
            PaperHeader(
                Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                leading = {
                    TextButton(onClick = dismiss) { Text("取消", color = c.onSurfaceVariant) }
                },
                actions = {
                    InkButton(
                        enabled = editable && changed && title.isNotBlank(),
                        onClick = {
                            focus.clearFocus()
                            save(
                                target.copy(
                                    title = if (title == target.title) title else title.trim(),
                                    blurb = blurb,
                                    cover = cover,
                                    coverImage = image,
                                    folder = folder,
                                )
                            )
                        },
                    ) {
                        Text("完成")
                    }
                },
            ) {
                Text(
                    if (creating) "新建书籍" else "修改书籍信息",
                    textAlign = TextAlign.Center,
                    fontFamily = LocalWritingFont.current,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            InkRule(Modifier.padding(horizontal = 18.dp))
            Column(
                Modifier.align(Alignment.CenterHorizontally)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.width(110.dp).aspectRatio(.75f).shadow(2.dp, coverShape).clip(coverShape)) {
                    BindingArt(cover, image, title)
                }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (i in -1..3) {
                        val active = if (i < 0) image.isNotEmpty() else image.isEmpty() && cover == i
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(.75f)
                                .clip(coverShape)
                                .background(c.surfaceVariant)
                                .border(
                                    if (active) 2.dp else 1.dp,
                                    if (active) c.primary else c.outlineVariant,
                                    coverShape,
                                )
                                .selectable(active, enabled = editable, role = Role.RadioButton) {
                                    focus.clearFocus()
                                    imageError = false
                                    if (i < 0) {
                                        try {
                                            choose.launch("image/*")
                                        } catch (_: Exception) {
                                            imageError = true
                                        }
                                    } else {
                                        cover = i
                                        image = ""
                                    }
                                }
                                .semantics { contentDescription = bindingNames.getOrNull(i) ?: "自选图片" },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (i >= 0) BindingArt(i, "", bindingNames[i])
                            else if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(InkIcon.ImagePlus, null, tint = c.primary)
                        }
                    }
                }
                if (imageError)
                    Text("图片无法读取，请选择 24 MB 以内的其他图片。", color = c.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(18.dp))
                // 编辑旧数据时不能在打开或保存时擅自截短内容
                PaperField(
                    title,
                    { if (it.glyphCount() <= maxOf(50, title.glyphCount())) title = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("书名") },
                    placeholder = { Text("请输入书名") },
                    suffix = { Text("${title.glyphCount()}/50", style = MaterialTheme.typography.bodySmall) },
                )
                Spacer(Modifier.height(10.dp))
                PaperField(
                    blurb,
                    { if (it.glyphCount() <= maxOf(1000, blurb.glyphCount())) blurb = it },
                    Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 6,
                    label = { Text("简介（选填）") },
                    suffix = { Text("${blurb.glyphCount()}/1000", style = MaterialTheme.typography.bodySmall) },
                )
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = editable) {
                                focus.clearFocus()
                                expanded = true
                            }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(InkIcon.FolderOpen, null, tint = c.onSurfaceVariant)
                        Text("文件夹", Modifier.padding(horizontal = 10.dp))
                        Text(
                            folder.ifBlank { "未分组" },
                            Modifier.weight(1f),
                            color = c.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                        Icon(InkIcon.ChevronDown, null, tint = c.onSurfaceVariant)
                    }
                    DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 300.dp)) {
                        folderChoices.forEach { value ->
                            DropdownMenuItem(
                                text = { Text(value.ifBlank { "未分组" }) },
                                onClick = {
                                    folder = value
                                    expanded = false
                                },
                                trailingIcon = { if (folder == value) Icon(InkIcon.Check, "已选择") },
                            )
                        }
                    }
                }
            }
        }
    }
