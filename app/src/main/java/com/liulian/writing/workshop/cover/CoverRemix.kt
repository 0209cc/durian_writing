package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class CoverChanges(val title: String, val author: String, val scene: String, val replaceArt: Boolean) {
    val changed
        get() = replaceArt || title.isNotBlank() || author.isNotBlank() || scene.isNotBlank()

    fun prompt(tall: Boolean): String = buildString {
        appendLine("编辑第一张小说封面，输出一张${if (tall) "9:16" else "3:4"}竖版完整成图，四周留安全边距，不裁字。")
        appendLine("锁定第一张的字设：逐一保持书名与署名的字体笔法、粗细、纹理、配色、渐变、描边、阴影、装饰、横竖排、间距、大小比例和位置。字数不同时仅微调字距和字号。")
        if (replaceArt) appendLine("以第二张图片替换插画底图，不引入第二张的文字和排版。")
        if (scene.isNotBlank()) appendLine("只对底图进行以下修改：${scene.trim()}。")
        else if (!replaceArt) appendLine("保留第一张的底图、构图和色调不变。")
        fun lettering(label: String, text: String) {
            if (text.isBlank()) appendLine("原${label}不变。")
            else appendLine("将${label}替换为${JSONObject.quote(text.trim())}，只写引号内文字，逐字核对，不留原${label}残影。")
        }
        lettering("书名", title)
        lettering("作者名", author)
        append("保留其余元素，不添加解释、样机或额外文字。")
    }

    fun layered(design: CoverDesign) =
        design.copy(
            title = if (title.isBlank()) design.title else design.title.copy(text = title.trim(), visible = true),
            author = if (author.isBlank()) design.author else design.author.copy(text = author.trim(), visible = true),
        )

    // 改图后的文字已在图片里所以保留图层样式但不再叠印文字
    fun flatten(design: CoverDesign) =
        design.copy(
            title = design.title.copy(text = title.trim().ifBlank { design.title.text }, visible = false),
            author = design.author.copy(text = author.trim().ifBlank { design.author.text }, visible = false),
            prompt = "改图 · ${title.trim().ifBlank { scene.trim().ifBlank { "参考封面" } }}".coverLimit(200),
        )
}

/** 用临时文件应对屏幕旋转或切换设置以免把图片和密钥以及来源地址写入页面状态 */
internal class RemixCache(private val context: Context, session: String) {
    private val dir = File(context.cacheDir, "remix-${UUID.fromString(session)}")

    fun file(slot: Int) = File(dir, "${slot.also { require(it in 0..2) }}.jpg")

    suspend fun pick(uri: Uri, slot: Int) {
        require(uri.scheme == "content")
        requireNotNull(context.contentResolver.openInputStream(uri)).use { save(it, slot) }
    }

    suspend fun save(stream: java.io.InputStream, slot: Int) {
        val bitmap = PosterHistory.decodeArtwork(context, stream)
        try {
            dir.mkdirs()
            val tmp = File.createTempFile("pending", ".tmp", dir)
            try {
                tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it)) }
                currentCoroutineContext().ensureActive()
                check(tmp.renameTo(file(slot)))
            } finally {
                tmp.delete()
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun clear() {
        for (i in 0..2) file(i).delete()
        dir.delete()
    }
}

@Composable
private fun RemixImage(file: File, revision: Int, label: String, modifier: Modifier, crop: Boolean = false) {
    val image by
        produceState<Bitmap?>(null, file, revision) {
            value = null
            value =
                withContext(Dispatchers.IO) {
                    BitmapFactory.decodeFile(
                        file.path,
                        BitmapFactory.Options().apply { inSampleSize = if (crop) 1 else 2 },
                    )
                }
        }
    Box(modifier, contentAlignment = Alignment.Center) {
        image?.let {
            Image(
                it.asImageBitmap(),
                label,
                Modifier.fillMaxSize(),
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
            )
        } ?: Text("图片不可用", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun CoverRemix(
    design: CoverDesign,
    currentArt: Bitmap?,
    settings: () -> Unit,
    close: () -> Unit,
    adopt: suspend (File?, CoverDesign) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val session = rememberSaveable { UUID.randomUUID().toString() }
    val cache = remember(session) { RemixCache(context, session) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var title by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var scene by rememberSaveable { mutableStateOf("") }
    var ref by rememberSaveable { mutableIntStateOf(0) }
    var art by rememberSaveable { mutableIntStateOf(0) }
    var result by rememberSaveable { mutableIntStateOf(0) }
    var showOriginal by rememberSaveable { mutableStateOf(false) }
    var route by remember { mutableStateOf<ArtRoute?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var task by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var local by rememberSaveable { mutableStateOf(false) }
    val song = remember { context.resources.getFont(R.font.noto_serif_sc) }
    val changes = CoverChanges(title, author, if (local) "" else scene, art > 0)
    val replacement by
        produceState<Bitmap?>(null, local, art) {
            value = null
            if (local && art > 0)
                value =
                    withContext(Dispatchers.IO) {
                        BitmapFactory.decodeFile(cache.file(1).path, BitmapFactory.Options().apply { inSampleSize = 2 })
                    }
        }
    val ready = task == null
    val scroll = rememberScrollState()
    LaunchedEffect(cache) {
        withContext(Dispatchers.IO) { (0..2).map { cache.file(it).isFile } }
            .let { exists ->
                if (ref > 0 && !exists[0]) {
                    ref = 0
                    error = "参考封面已过期，请重新选择。"
                }
                if (art > 0 && !exists[1]) {
                    art = 0
                    error = "新底图已过期，请重新选择。"
                }
                if (result > 0 && !exists[2]) {
                    result = 0
                    error = "结果已过期，请重新改图。"
                }
            }
        try {
            route = readArtRoute(context)
        } catch (e: CreationError) {
            error = e.message.orEmpty()
        }
    }
    fun start(label: String, fallback: String, action: suspend () -> Unit) {
        if (task != null) return
        focus.clearFocus()
        status = label
        error = ""
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    action()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CreationError) {
                    error = e.message.orEmpty()
                } catch (_: OutOfMemoryError) {
                    error = "图片过大，请换用较小图片。"
                } catch (_: Exception) {
                    error = fallback
                } finally {
                    task = null
                }
            }
        task = job
        job.start()
    }
    fun pick(uri: Uri?, slot: Int) {
        if (uri == null) return
        start("读取图片", "无法读取，请使用 24 MiB 以内的图片。") {
            withContext(Dispatchers.IO) { cache.pick(uri, slot) }
            if (slot == 0) ref++ else art++
        }
    }
    val reference = rememberLauncherForActivityResult(GetContent()) { pick(it, 0) }
    val background = rememberLauncherForActivityResult(GetContent()) { pick(it, 1) }
    fun choose(first: Boolean) {
        try {
            (if (first) reference else background).launch("image/*")
        } catch (_: Exception) {
            error = "无法打开系统图片选择器。"
        }
    }
    fun back() {
        when {
            task != null -> task?.cancel()
            result > 0 -> {
                result = 0
                showOriginal = false
                error = ""
            }
            else -> {
                cache.clear()
                close()
            }
        }
    }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PaperHeader(
            Modifier.padding(vertical = 8.dp),
            leading = { MistIcon(InkIcon.ArrowLeft, "返回", click = ::back) },
            actions = { MistIcon(InkIcon.Settings, "生图 API 设置", ready && result == 0, settings) },
        ) {
            Text(if (result == 0) "封面改图" else "核对改图", style = MaterialTheme.typography.titleLarge)
        }
        if (error.isNotEmpty())
            Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 6.dp))
        if (!ready) {
            InkProgress(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("正在$status…", Modifier.weight(1f))
                TextButton({ task?.cancel() }) { Text("取消") }
            }
        }
        if (result > 0) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            ) {
                InkChoice(showOriginal, { showOriginal = true }, { Text("原封面") })
                InkChoice(!showOriginal, { showOriginal = false }, { Text("改图结果") })
            }
            Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                if (showOriginal) RemixImage(cache.file(0), ref, "原封面", Modifier.fillMaxSize())
                else
                    RemixImage(
                        cache.file(2),
                        result,
                        "改图预览",
                        Modifier.aspectRatio(posterWidth.toFloat() / design.height),
                        crop = true,
                    )
            }
            Text("请核对书名、署名、字形和裁切。采用后存入历史，文字已合并到图片中，不会直接替换书架封面。", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineButton(::back, Modifier.weight(1f), ready) { Text("返回修改") }
                InkButton(
                    {
                        start("保存改图", "保存失败，请检查存储空间。") {
                            adopt(cache.file(2), changes.flatten(design))
                            cache.clear()
                            close()
                        }
                    },
                    Modifier.weight(1f),
                    ready && !showOriginal,
                ) {
                    Text("采用改图")
                }
            }
            return@Column
        }
        if (ready)
            Column(
                Modifier.weight(1f).verticalScroll(scroll).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkChoice(!local, { local = false }, { Text("参考封面") })
                    InkChoice(local, { local = true }, { Text("沿用当前排版") })
                }
                if (local) {
                    Box(Modifier.fillMaxWidth().height(208.dp), contentAlignment = Alignment.Center) {
                        if (art == 0 || replacement != null)
                            PosterPreview(
                                changes.layered(design),
                                if (art > 0) replacement else currentArt,
                                song,
                                Modifier.padding(4.dp),
                            )
                        else Text("新底图不可用，请重新选择")
                    }
                    Text(
                        "直接沿用工坊文字层的字形、位置和效果，不上传图片。若原图中已印有文字，请改用「参考封面」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ref > 0) RemixImage(cache.file(0), ref, "参考封面预览", Modifier.width(100.dp).height(140.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("沿用原字设", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "选择有权使用的封面。模型会尽量保留原字形、描边、阴影和排版，效果可能有差异。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            LineButton({ choose(true) }, Modifier.fillMaxWidth()) {
                                Icon(InkIcon.ImagePlus, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (ref == 0) "选择参考封面" else "更换参考封面")
                            }
                        }
                    }
                Text("只填需要改的内容，留空保留原样。", style = MaterialTheme.typography.bodyMedium)
                PaperField(
                    title,
                    { title = it.coverLimit(120) },
                    Modifier.fillMaxWidth(),
                    label = { Text("新书名") },
                    singleLine = true,
                )
                PaperField(
                    author,
                    { author = it.coverLimit(30) },
                    Modifier.fillMaxWidth(),
                    label = { Text("新作者名") },
                    singleLine = true,
                )
                if (!local)
                    PaperField(
                        scene,
                        { scene = it.coverLimit(300) },
                        Modifier.fillMaxWidth(),
                        label = { Text("底图修改要求") },
                        placeholder = { Text("例如：把山谷换成月下江面，保留远处灯火。") },
                        minLines = 2,
                        maxLines = 4,
                    )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (art > 0) RemixImage(cache.file(1), art, "新底图预览", Modifier.size(56.dp))
                    LineButton({ choose(false) }, Modifier.weight(1f)) { Text(if (art == 0) "选择新底图（可选）" else "更换底图") }
                    if (art > 0)
                        IconButton({
                            art = 0
                            cache.file(1).delete()
                        }) {
                            Icon(InkIcon.X, "移除新底图")
                        }
                }
                if (!local)
                    Text(
                        "需要支持 Images Edits 的模型。${if (art > 0) "替换底图需支持多图输入。" else ""}选图仅在本机预览，确认上传后才会请求模型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
            }
        if (ready && local)
            InkButton(
                {
                    start("保存改图", "保存失败，请检查底图和存储空间。") {
                        adopt(if (art > 0) cache.file(1) else null, changes.layered(design))
                        cache.clear()
                        close()
                    }
                },
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                changes.changed && (art == 0 || replacement != null),
            ) {
                Text("保存排版到工坊")
            }
        else if (ready)
            InkButton(
                {
                    if (route == null) settings()
                    else {
                        focus.clearFocus()
                        confirm = true
                    }
                },
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                route == null || ref > 0 && changes.changed,
            ) {
                Text(if (route == null) "配置改图模型" else "生成改图预览")
            }
    }
    val api = route
    if (confirm && api != null)
        InkAlert(
            onDismissRequest = { confirm = false },
            title = { Text("上传并改图？") },
            text = {
                Text("将参考封面${if (art > 0) "、新底图" else ""}及填写的修改内容发送给 ${api.url(true).host} 的 ${api.model}。服务商可能收费。")
            },
            dismissButton = { TextButton({ confirm = false }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    confirm = false
                    start("生成改图", "改图未完成，请检查图片、模型和存储空间。") {
                        withContext(Dispatchers.IO) {
                            val bytes =
                                requestArt(
                                    api,
                                    changes.prompt(design.tall),
                                    reference = cache.file(0).readBytes(),
                                    background = if (changes.replaceArt) cache.file(1).readBytes() else null,
                                )
                            cache.save(bytes.inputStream(), 2)
                        }
                        showOriginal = false
                        result++
                    }
                }) {
                    Text("确认上传")
                }
            },
        )
}
