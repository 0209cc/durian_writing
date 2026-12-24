package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.*

internal suspend fun characterPortrait(context: Context, open: () -> InputStream): String =
    withContext(Dispatchers.IO) {
        val image = open().use { PosterHistory.decodeArtwork(context, it, maxSide = 768) }
        val size = minOf(image.width, image.height)
        val x = (image.width - size) / 2
        val y = (image.height - size) / 2
        val square = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        try {
            Canvas(square)
                .drawBitmap(
                    image,
                    Rect(x, y, x + size, y + size),
                    Rect(0, 0, 192, 192),
                    Paint(Paint.FILTER_BITMAP_FLAG),
                )
            val bytes = ByteArrayOutputStream()
            for (quality in listOf(90, 75, 55)) {
                bytes.reset()
                check(square.compress(Bitmap.CompressFormat.JPEG, quality, bytes))
                if (bytes.size() <= 49152) return@withContext Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
            }
            throw CreationError("头像过大，请换一张图片")
        } finally {
            square.recycle()
            image.recycle()
        }
    }

internal suspend fun drawCharacter(
    context: Context,
    description: String,
    generate: suspend (String) -> ByteArray = { generateCoverImage(context, it) },
): String {
    require(description.isNotBlank() && description.length <= 2000)
    val bytes = generate("为小说角色绘制单人头像。方形构图，脸部居中，头肩近景，轮廓清楚，背景简洁，不加文字、边框或水印。\n${description.trim()}")
    return characterPortrait(context) { bytes.inputStream() }
}

@Composable
internal fun CharacterBadge(name: String, profile: CharacterProfile, modifier: Modifier) {
    val image = remember(profile.avatar) { if (profile.avatar.isBlank()) null else decodeFace(profile.avatar) }
    val tint = characterColor(profile.ink, MaterialTheme.colorScheme.surface.luminance() < .45f)
    Box(
        modifier.clip(CircleShape).background(tint.copy(.10f)).border(1.dp, tint.copy(.35f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, "$name 的头像", Modifier.fillMaxSize())
        else if (name.isBlank()) Icon(InkIcon.ContactRound, null, Modifier.fillMaxSize(.48f), tint)
        else
            Text(
                name.trim().let { it.substring(0, it.offsetByCodePoints(0, 1)) },
                color = tint,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
    }
}

@Composable
internal fun PortraitStudio(
    name: String,
    profile: CharacterProfile,
    body: String,
    close: () -> Unit,
    apply: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var description by remember {
        mutableStateOf(
            listOf(name.trim(), profile.gender.takeUnless { it == "未设定" }.orEmpty(), body.trim())
                .filter(String::isNotBlank)
                .joinToString("，")
                .take(2000)
        )
    }
    var picture by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(context) { model = imageModelLabel(context) }
    fun draw() {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            try {
                picture = drawCharacter(context, description)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CreationError) {
                error = e.message.orEmpty()
            } catch (_: Exception) {
                error = "图片无法读取，请检查模型返回的图片。"
            } finally {
                busy = false
            }
        }
    }
    androidx.activity.compose.BackHandler(onBack = close)
    Column(
        Modifier.fillMaxWidth().background(c.surfaceContainerLow, NoteShape).padding(12.dp),
        verticalArrangement = PaperSpace.fields,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("生成角色头像", style = MaterialTheme.typography.titleMedium)
        if (picture.isNotEmpty())
            CharacterBadge(
                name,
                profile.copy(avatar = picture),
                Modifier.align(Alignment.CenterHorizontally).size(96.dp),
            )
        FormRule()
        PaperField(
            description,
            {
                if (!busy) {
                    description = it.take(2000)
                    picture = ""
                }
            },
            Modifier.fillMaxWidth(),
            label = { Text("画面描述") },
            placeholder = { Text("外貌、衣着、表情和画风") },
            minLines = 3,
            maxLines = 6,
        )
        Text(
            when {
                model == null -> "正在读取模型…"
                model.isNullOrBlank() -> "请先在「我的 → 设置 → 生图 API」配置图片模型。"
                else -> "仅发送描述与构图，按张计费以服务商为准。"
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (busy) {
            InkProgress(Modifier.fillMaxWidth())
            Text("正在绘制，取消后服务商仍可能计费。")
        }
        if (error.isNotEmpty()) Text(error, color = c.error)
        if (picture.isNotEmpty()) TextButton(onClick = ::draw, enabled = !busy) { Text("重新生成") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            TextButton(onClick = close) { Text("取消") }
            if (picture.isEmpty())
                InkButton(
                    onClick = ::draw,
                    enabled = description.isNotBlank() && !busy && !model.isNullOrBlank(),
                    compact = true,
                ) {
                    Text("生成一张")
                }
            else InkButton(onClick = { apply(picture) }, enabled = !busy, compact = true) { Text("应用头像") }
        }
    }
}
