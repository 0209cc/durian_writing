package com.liulian.writing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

private val designSaver = Saver<CoverDesign, String>(save = { it.encode() }, restore = { CoverDesign.decode(it) })

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoverStudio(vm: Notebook, back: () -> Unit, settings: () -> Unit) {
    val owner = rememberSaveable { vm.book.id }
    if (vm.book.id != owner || vm.book.trash) {
        LaunchedEffect(Unit) {
            vm.notify("当前作品已更改，请重新打开封面制作器")
            back()
        }
        return
    }
    val context = LocalContext.current.applicationContext
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val book = vm.book
    val store = remember(owner) { PosterHistory(context, owner) }
    val song = remember { context.resources.getFont(R.font.noto_serif_sc) }
    var design by
        rememberSaveable(stateSaver = designSaver) {
            mutableStateOf(CoverDesign.initial(book.title, vm.library.author))
        }
    var source by rememberSaveable { mutableStateOf("") }
    var background by remember { mutableStateOf<Bitmap?>(null) }
    var layout by rememberSaveable { mutableStateOf(false) }
    var byline by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var sheet by remember { mutableStateOf("") }
    var records by remember { mutableStateOf(emptyList<PosterEntry>()) }
    var awaitingExport by rememberSaveable { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(source.isNotEmpty()) }
    val ready = busy == null && !restoring
    val toolsScroll = rememberScrollState()
    fun tab(text: Boolean) {
        focus.clearFocus()
        layout = text
        scope.launch { toolsScroll.scrollTo(0) }
    }
    LaunchedEffect(store) {
        if (restoring) {
            try {
                background = withContext(Dispatchers.IO) { store.load(source) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                source = ""
                awaitingExport = false
                failure = "未能恢复底图，请从历史中重新选择。"
            } finally {
                restoring = false
            }
        }
        try {
            model = imageModelLabel(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            model = "模型设置读取失败"
        }
    }
    fun start(label: String, error: String, action: suspend () -> Unit) {
        if (busy != null) return
        focus.clearFocus()
        sheet = ""
        failure = ""
        progress = label
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    action()
                } catch (_: TimeoutCancellationException) {
                    failure = "$label 超时，请重试。"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: OutOfMemoryError) {
                    failure = "图片过大，请选择较小的图片。"
                } catch (_: Exception) {
                    failure = error
                } finally {
                    busy = null
                }
            }
        busy = job
        job.start()
    }
    suspend fun <T> request(call: suspend () -> T): T? =
        try {
            call().also { currentCoroutineContext().ensureActive() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message?.take(220)?.takeIf { it.isNotBlank() } ?: "请求失败，请检查模型设置。"
            null
        }

    suspend fun usePicture(picture: Pair<String, Bitmap>) {
        currentCoroutineContext().ensureActive()
        source = picture.first
        background = picture.second
        tab(true)
        withContext(Dispatchers.IO) { store.save(design, picture.first, picture.second, song) }
        vm.notify("底图已存入本书历史")
    }
    val choose =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null)
                start("读取图片", "请使用 24 MB 以内的图片，并检查可用空间。") {
                    usePicture(withContext(Dispatchers.IO) { store.ingest(uri) })
                }
        }
    val export =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            if (uri != null && awaitingExport)
                start("导出封面", "导出失败，请检查文件权限和剩余空间。") {
                    val snapshot = design
                    val art = background ?: withContext(Dispatchers.IO) { store.load(source) }
                    withContext(Dispatchers.IO) {
                        val bitmap = renderPoster(snapshot, art, song)
                        try {
                            ensureActive()
                            requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    vm.notify("已导出 PNG 封面")
                }
            awaitingExport = false
        }
    var remix by rememberSaveable { mutableStateOf(false) }
    if (remix) {
        CoverRemix(design, background, settings, { remix = false }) { file, edited ->
            val picture =
                withContext(Dispatchers.IO) {
                    val image = file?.inputStream()?.use { store.ingest(it) } ?: (source to background)
                    store.save(edited, image.first, image.second, song)
                    image
                }
            source = picture.first
            background = picture.second
            design = edited
            byline = false
            tab(false)
            vm.notify("改图已存入本书历史")
        }
        return
    }
    val cancel: () -> Unit = {
        busy?.cancel()
        failure = ""
    }
    val exit: () -> Unit = { if (busy != null) cancel() else back() }
    BackHandler(busy != null) { cancel() }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        PaperHeader(
            Modifier.padding(vertical = 8.dp),
            leading = { MistIcon(InkIcon.ArrowLeft, "返回", click = exit) },
            actions = {
                MistIcon(InkIcon.History, "本书封面历史", ready) {
                    start("读取历史", "未能读取历史，请检查存储空间。") {
                        records = withContext(Dispatchers.IO) { store.entries() }
                        sheet = "history"
                    }
                }
                MistIcon(InkIcon.Settings, "生图 API 设置", ready, settings)
            },
        ) {
            Text("封面制作器", style = MaterialTheme.typography.titleLarge)
        }
        if (failure.isNotBlank()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    failure,
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton({ failure = "" }) { Icon(InkIcon.X, "关闭错误提示") }
            }
        }
        if (!ready) {
            InkProgress(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (restoring) "正在恢复底图" else "正在$progress", Modifier.weight(1f))
                if (busy != null) TextButton(cancel) { Text("取消") }
            }
        }
        val preview: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                if (!restoring)
                    PosterPreview(
                        design,
                        background,
                        song,
                        Modifier.padding(8.dp),
                        byline.takeIf { layout && ready },
                        { byline = it },
                        { design = it },
                    )
            }
        }
        val tools: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        InkChoice(!layout, { tab(false) }, { Text("画面") }, enabled = ready)
                        InkChoice(layout, { tab(true) }, { Text("排版") }, enabled = ready)
                        TextButton(
                            {
                                focus.clearFocus()
                                failure = ""
                                remix = true
                            },
                            enabled = ready,
                        ) {
                            Icon(InkIcon.WandSparkles, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("改图")
                        }
                    }
                    TextButton({ sheet = "ratio" }, enabled = ready) { Text(if (design.tall) "9:16" else "3:4") }
                    IconButton({ sheet = "preview" }, enabled = ready) { Icon(InkIcon.Eye, "放大预览") }
                }
                if (ready)
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(toolsScroll).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (layout) LetteringTools(design, byline, { byline = it }, { design = it })
                        else
                            ArtworkTools(
                                design,
                                { design = it },
                                model,
                                settings,
                                polish = {
                                    val requestText = design.polishPrompt(book.title)
                                    start("润色描述", "润色失败，请检查写作模型。") {
                                        val result = request { generateWritingText(vm, requestText) } ?: return@start
                                        if (result.isBlank()) failure = "写作模型未返回描述，请重试。"
                                        else {
                                            design = design.copy(prompt = result.trim().coverLimit(200))
                                            toolsScroll.scrollTo(0)
                                        }
                                    }
                                },
                                generate = {
                                    val requestText = design.imagePrompt()
                                    start("生成底图", "图片无法读取或保存，请检查返回格式与设备空间。") {
                                        val bytes = request { generateCoverImage(context, requestText) } ?: return@start
                                        usePicture(withContext(Dispatchers.IO) { store.ingest(bytes.inputStream()) })
                                    }
                                },
                                pick = {
                                    try {
                                        choose.launch("image/*")
                                    } catch (_: Exception) {
                                        failure = "无法打开系统图片选择器。"
                                    }
                                },
                                builtIn = {
                                    source = ""
                                    background = null
                                },
                                custom = source.isNotEmpty(),
                                ready = ready,
                            )
                    }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val availableHeight = maxHeight
            when {
                maxWidth >= 600.dp ->
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        preview(Modifier.weight(.44f).fillMaxHeight())
                        tools(Modifier.weight(.56f).fillMaxHeight())
                    }
                else ->
                    Column(Modifier.fillMaxSize()) {
                        if (availableHeight >= 320.dp)
                            preview(Modifier.fillMaxWidth().height((availableHeight * .45f).coerceAtMost(410.dp)))
                        tools(Modifier.fillMaxWidth().weight(1f))
                    }
            }
        }
        if (!WindowInsets.isImeVisible) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineButton({ sheet = "save" }, Modifier.weight(1f), ready) { Text("保存 / 导出") }
                InkButton({ sheet = "apply" }, Modifier.weight(1f), ready, compact = true) { Text("应用封面") }
            }
        }
    }
    val close = { sheet = "" }
    when (sheet) {
        "ratio" ->
            PaperSheet("画幅", close) {
                ActionLine(InkIcon.Book, "书架 3:4", "1080 × 1440，适合本应用书架") {
                    design = design.copy(tall = false)
                    close()
                }
                ActionLine(InkIcon.Image, "长封面 9:16", "1080 × 1920，适合导出长图") {
                    design = design.copy(tall = true)
                    close()
                }
            }
        "preview" ->
            Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        PosterPreview(design, background, song, Modifier.padding(4.dp))
                    }
                    InkButton(close, Modifier.padding(top = 12.dp)) { Text("返回编辑") }
                }
            }
        "save" ->
            PaperSheet("保存封面", close) {
                ActionLine(InkIcon.History, "保存到历史", "在本机保留底图和可编辑排版，每本书最近 16 份") {
                    start("保存封面", "保存失败，请检查剩余空间。") {
                        withContext(Dispatchers.IO) { store.save(design, source, background, song) }
                        vm.notify("已保存到本书封面历史")
                    }
                }
                ActionLine(InkIcon.Download, "导出 PNG", "$posterWidth × ${design.height}，选择保存位置") {
                    close()
                    awaitingExport = true
                    try {
                        export.launch("${book.title.coverLimit(60).replace('/', '_')}-封面.png")
                    } catch (_: Exception) {
                        awaitingExport = false
                        failure = "无法打开系统保存窗口。"
                    }
                }
            }
        "apply" ->
            InkAlert(
                onDismissRequest = close,
                title = { Text("应用封面？") },
                text = {
                    Text("将替换《${book.title}》的书架封面，不会修改书名或作者。" + if (design.tall) "书架将居中裁切长图，建议先改为 3:4。" else "")
                },
                dismissButton = { TextButton(close) { Text("取消") } },
                confirmButton = {
                    TextButton({
                        val previous = book.coverImage
                        start("应用封面", "封面合成失败，请重试。") {
                            val jpeg = withContext(Dispatchers.Default) { shelfPoster(design, background, song) }
                            val next = vm.library.withStudioCover(owner, jpeg)
                            if (next == null || vm.book.coverImage != previous || !vm.ready)
                                failure = "作品或封面已更改，未覆盖，请重新确认。"
                            else {
                                vm.save(next, now = true)
                                vm.notify("已应用到《${vm.book.title}》")
                            }
                        }
                    }) {
                        Text("应用到本书")
                    }
                },
            )
        "history" ->
            StudioHistorySheet(
                records,
                close,
                restore = { entry ->
                    start("恢复封面", "历史底图无法读取，请选择其他记录。") {
                        val bitmap = withContext(Dispatchers.IO) { store.load(entry.source) }
                        source = entry.source
                        background = bitmap
                        design = entry.design
                        byline = false
                        tab(true)
                    }
                },
                remove = { entry ->
                    start("删除记录", "删除失败，请重试。") {
                        records =
                            withContext(Dispatchers.IO) {
                                store.delete(entry, source)
                                store.entries()
                            }
                        sheet = "history"
                    }
                },
            )
    }
}

@Composable
private fun StudioHistorySheet(
    entries: List<PosterEntry>,
    close: () -> Unit,
    restore: (PosterEntry) -> Unit,
    remove: (PosterEntry) -> Unit,
) {
    var deleting by remember { mutableStateOf<PosterEntry?>(null) }
    val formatter = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    PaperSheet("本书封面历史", close) {
        Text(
            if (entries.isEmpty()) "还没有封面。选图、生成底图或保存排版后会显示在这里。" else "仅在本机保留最近 16 份。点选记录可恢复底图和文字排版。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (entry in entries) key(entry.file) {
            val thumb by
                produceState<Bitmap?>(null, entry.file) {
                    value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(entry.thumbnail.path) }
                }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clickable(onClickLabel = "恢复此封面") { restore(entry) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.size(64.dp, 88.dp), contentAlignment = Alignment.Center) {
                        thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
                            ?: Icon(InkIcon.ImageOff, null)
                    }
                    Column {
                        Text(
                            entry.design.prompt.ifBlank { entry.design.title.text.ifBlank { "未命名封面" } },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            formatter.format(Date(entry.timestamp)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton({ deleting = entry }) { Icon(InkIcon.Trash, "删除封面记录") }
            }
        }
    }
    deleting?.let { item ->
        InkAlert(
            onDismissRequest = { deleting = null },
            title = { Text("删除这份历史封面？") },
            text = { Text("删除后无法恢复，不会影响已应用的书架封面。") },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    deleting = null
                    remove(item)
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}
