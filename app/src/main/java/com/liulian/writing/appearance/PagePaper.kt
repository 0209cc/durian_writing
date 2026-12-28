package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.*

internal enum class PaperKind(val label: String, val day: Color, val night: Color) {
    Xuan("水墨宣纸", Color(0xFFF7F4E9), Color(0xFF181D20)),
    Parchment("羊皮纸", Color(0xFFFBF3DD), Color(0xFF211D19)),
    Bamboo("青竹", Color(0xFFE0EDDE), Color(0xFF142822)),
    Lake("湖蓝", Color(0xFFDDECF4), Color(0xFF152536)),
    Blossom("杏花", Color(0xFFF7E5E0), Color(0xFF2D2026)),
    Plain("素笺", Color(0xFFFFFEFB), Color(0xFF101112)),
    Custom("自定义图片", Color(0xFFFFFEFC), Color(0xFF0E1114)),
}

// 纸张设置只留在本机而不写入书库和备份或发送给模型
internal class PaperStore(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("page-paper", Context.MODE_PRIVATE)
    private val local = AtomicFile(File(context.filesDir, "page-paper.jpg"))
    var kind by mutableStateOf(PaperKind.entries.find { it.name == prefs.getString("kind", null) } ?: PaperKind.Xuan)
        private set

    var strength by mutableIntStateOf(prefs.getInt("strength", 65).coerceIn(0, 100))
        private set

    var picture by mutableStateOf<ImageBitmap?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf("")
        private set

    init {
        if (prefs.getBoolean("photo", false)) {
            loading = true
            scope.launch {
                try {
                    picture =
                        withContext(Dispatchers.IO) {
                            local.openRead().use { requireNotNull(BitmapFactory.decodeStream(it)).asImageBitmap() }
                        }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    if (kind == PaperKind.Custom) select(PaperKind.Xuan)
                    error = "背景图片不可用，请重新选择。"
                } finally {
                    loading = false
                }
            }
        }
    }

    fun select(next: PaperKind) {
        if (next == PaperKind.Custom && picture == null) return
        kind = next
        error = ""
        prefs.edit { putString("kind", next.name) }
    }

    fun adjust(percent: Int) {
        strength = percent.coerceIn(0, 100)
        prefs.edit { putInt("strength", strength) }
    }

    fun importPicture(uri: Uri) {
        if (loading) return
        loading = true
        error = ""
        scope.launch {
            try {
                picture =
                    withContext(Dispatchers.IO) {
                        require(uri.scheme == "content")
                        val image =
                            requireNotNull(context.contentResolver.openInputStream(uri)).use {
                                PosterHistory.decodeArtwork(context, it, maxSide = 1600)
                            }
                        local.writeAtomically { check(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
                        image.asImageBitmap()
                    }
                prefs.edit { putBoolean("photo", true) }
                select(PaperKind.Custom)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = "无法保存图片。请选择 24 MB 以内的有效图片，并检查可用空间。"
            } finally {
                loading = false
            }
        }
    }

    fun forgetPicture() {
        if (loading) return
        if (kind == PaperKind.Custom) select(PaperKind.Xuan)
        local.delete()
        picture = null
        prefs.edit { remove("photo") }
    }
}

internal val LocalPaper = staticCompositionLocalOf<PaperStore?> { null }

@Composable
internal fun PagePaper(kind: PaperKind = LocalPaper.current?.kind ?: PaperKind.Xuan) {
    val night = LocalMist.current.night
    val paper = LocalPaper.current
    val base = if (night) kind.night else kind.day
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(if (kind == PaperKind.Xuan) Color.Transparent else base)) {
        when (kind) {
            PaperKind.Plain -> Unit
            PaperKind.Parchment ->
                Image(
                    painterResource(R.drawable.parchment),
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,
                    alpha = if (night) .105f else .80f,
                )
            PaperKind.Custom ->
                paper?.picture?.let { bitmap ->
                    // 即使用纯黑或纯白照片作背景也要让文字看得清
                    val alpha = (if (night) .19f else .22f) * paper.strength / 100f
                    Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = alpha)
                }
            else -> {
                Image(
                    painterResource(R.drawable.xuan),
                    null,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alpha = if (night) .035f else .076f,
                )
                if (kind == PaperKind.Xuan)
                    Image(
                        painterResource(R.drawable.mist),
                        null,
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 330.dp),
                        contentScale = ContentScale.FillWidth,
                        colorFilter = ColorFilter.tint(c.primary),
                        alpha = if (night) .105f else .155f,
                    )
            }
        }
    }
}

@Composable
internal fun BackgroundPicker(close: () -> Unit) {
    val paper = LocalPaper.current ?: return
    val pick = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) paper.importPicture(uri) }
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    PaperSheet("页面背景", close) {
        Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.fillMaxWidth()
                    .heightIn(min = 94.dp)
                    .clip(shape)
                    .background(c.surface)
                    .border(1.dp, c.outlineVariant, shape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.matchParentSize()) { PagePaper() }
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("山月来信", style = MaterialTheme.typography.titleLarge)
                    Text("舟过长桥，岸边的灯一盏盏亮了。", fontFamily = LocalWritingFont.current)
                }
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PaperKind.entries
                    .filter { it != PaperKind.Custom }
                    .chunked(3)
                    .forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { choice ->
                                val selected = choice == paper.kind
                                Box(
                                    Modifier.weight(1f)
                                        .clip(shape)
                                        .background(c.surface)
                                        .border(
                                            if (selected) 2.dp else 1.dp,
                                            if (selected) c.tertiary else c.outlineVariant,
                                            shape,
                                        )
                                        .selectable(selected, !paper.loading, Role.RadioButton) { paper.select(choice) }
                                        .heightIn(min = 76.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(Modifier.matchParentSize()) { PagePaper(choice) }
                                    Text(
                                        choice.label,
                                        Modifier.padding(horizontal = 6.dp, vertical = 20.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    if (selected)
                                        Icon(
                                            InkIcon.Check,
                                            null,
                                            Modifier.align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(16.dp)
                                                .background(c.tertiary, CircleShape)
                                                .padding(2.dp),
                                            c.onTertiary,
                                        )
                                }
                            }
                        }
                    }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineButton(
                    { if (paper.picture == null) pick.launch(arrayOf("image/*")) else paper.select(PaperKind.Custom) },
                    Modifier.weight(1f),
                    enabled = !paper.loading,
                ) {
                    Icon(
                        if (paper.kind == PaperKind.Custom) InkIcon.Check else InkIcon.ImagePlus,
                        null,
                        Modifier.size(20.dp),
                    )
                    Text("自定义图片", Modifier.padding(start = 6.dp))
                }
                if (paper.picture != null) {
                    TextButton({ pick.launch(arrayOf("image/*")) }, enabled = !paper.loading) { Text("更换") }
                    EditorIcon(InkIcon.Trash, "移除背景副本", !paper.loading, paper::forgetPicture)
                }
            }
            if (paper.loading) InkProgress(Modifier.fillMaxWidth())
            if (paper.error.isNotEmpty()) Text(paper.error, color = c.error)
            if (paper.kind == PaperKind.Custom) {
                Text("图片浓度  ${paper.strength}%", style = MaterialTheme.typography.labelLarge)
                Slider(
                    paper.strength.toFloat(),
                    { paper.adjust(it.roundToInt()) },
                    Modifier.semantics { contentDescription = "图片浓度" },
                    valueRange = 0f..100f,
                )
            }
            Text(
                "仅用于编辑器和书籍预览，随明暗模式调整。图片仅保存在本机，不改动原图。",
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
            )
            InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}
