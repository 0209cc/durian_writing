package com.liulian.writing

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

class MainActivity : ComponentActivity() {
    // 笔记本要使用当前应用的存储位置以免沿用缓存里的旧位置
    private val vm by viewModels<Notebook> { androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scheduleRadar(applicationContext)
        setContent {
            val night =
                when (vm.library.theme) {
                    1 -> false
                    2 -> true
                    else -> isSystemInDarkTheme()
                }
            LaunchedEffect(night) {
                val style = if (night) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x55172820)
                enableEdgeToEdge(style, style)
            }
            WritingAtmosphere {
                PaperInk(night) { PaperInteractions { Workspace(vm) } }
            }
        }
    }
}

@Composable fun Orb(icon: ImageVector, label: String, click: () -> Unit) = MistIcon(icon, label, click = click)

@Composable
fun ActionLine(icon: ImageVector, label: String, info: String = "", action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = action)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(32.dp).padding(5.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            if (info.isNotEmpty())
                Text(
                    info,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

enum class Page(val tab: Boolean = false) {
    Books(true),
    Chat(true),
    Workshop(true),
    Profile(true),
    Materials(true),
    Catalog,
    Editor,
    Settings,
    Models,
    Engine,
    Artwork,
    Cover,
    Workflow,
    Extensions,
    Stats,
    RecycleBin,
    EditProfile,
    Atlas,
    Study,
    Memory,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Workspace(vm: Notebook) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.notices.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.save(now = true) }
    if (!vm.ready) {
        if (vm.loadError)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("书库读取失败，原文件未被覆盖")
                TextButton(onClick = vm::reload) { Text("重新读取") }
            }
        else CircularProgressIndicator()
        return
    }
    HarnessDialog(vm)
    vm.harness.approval?.let { ConfirmMcp(it) }
    val focus = LocalFocusManager.current
    val tabs = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf<List<Page>>(listOf(Page.Books)) }
    val page = stack.last()
    var memoId by rememberSaveable(vm.book.id) { mutableStateOf<String?>(null) }
    var chapterMemo by rememberSaveable(vm.book.id) { mutableStateOf(false) }
    val memo = if (page == Page.Materials) memoId?.let { vm.book.findMemo(it, chapterMemo) } else null
    var sheet by rememberSaveable { mutableStateOf("") }
    val open: (Page) -> Unit = { destination ->
        focus.clearFocus()
        sheet = ""
        val previous = stack.indexOf(destination)
        stack =
            when {
                // 从聊天入口打开主对话而从写作工具进入时要保留返回位置
                destination.tab && destination != Page.Chat && destination != Page.Materials -> listOf(destination)
                previous >= 0 -> stack.take(previous + 1)
                else -> stack + destination
            }
    }
    val back: () -> Unit = {
        focus.clearFocus()
        sheet = ""
        stack = if (stack.size > 1) stack.dropLast(1) else listOf(Page.Books)
    }
    val ask: (String) -> Unit = { prompt ->
        vm.ask(prompt)
        open(Page.Chat)
    }
    val pickFile = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    var attachingTo by rememberSaveable { mutableStateOf("") }
    var attachmentBook by rememberSaveable { mutableStateOf("") }
    val attachment =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null) vm.pickAttachment(uri, attachmentBook, attachingTo)
        }
    val download = rememberLauncherForActivityResult(CreateDocument("application/octet-stream"), vm::saveAttachment)
    val txt = rememberLauncherForActivityResult(CreateDocument("text/plain"), vm::exportFile)
    val chapters = rememberLauncherForActivityResult(CreateDocument("application/zip"), vm::exportFile)
    val markdown = rememberLauncherForActivityResult(CreateDocument("text/markdown"), vm::exportFile)
    val json = rememberLauncherForActivityResult(CreateDocument("application/json"), vm::exportFile)
    val export = { sheet = "export" }
    val pick = {
        sheet = ""
        pickFile.launch(arrayOf("text/*", "application/epub+zip", "application/json", "application/octet-stream"))
    }
    BackHandler(page != Page.Books, onBack = back)
    // 先铺满背景再给正文留出安全边距并限制行宽
    val arrivalPage = stack.getOrNull(stack.lastIndex - 1)
    SideEffect { vm.chatOrigin = arrivalPage }
    val content: @Composable () -> Unit = {
        if (page == Page.Editor) {
            if (vm.paper.kind != PaperKind.Xuan) CompositionLocalProvider(LocalPaper provides vm.paper) { PagePaper() }
            AtmosphereLayer()
        }
        // 只让新页面播放入场动画以免离开的编辑器继续接收输入
        val arrived =
            remember(page) { Animatable(if (android.animation.ValueAnimator.areAnimatorsEnabled()) 0f else 1f) }
        LaunchedEffect(arrived) {
            if (arrived.value < 1f) arrived.animateTo(1f, tween(170, easing = LinearOutSlowInEasing))
        }
        WritingDrawer(vm, page, open) { drawer ->
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).widthIn(max = 900.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.fillMaxSize().graphicsLayer {
                            val remaining = 1f - arrived.value
                            alpha = 1f - .36f * remaining
                            translationY = 6.dp.toPx() * remaining
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (vm.saveError)
                            TextButton(onClick = { vm.save(now = true) }) {
                                Text("保存失败 · 请检查存储空间，点此重试", color = MaterialTheme.colorScheme.error)
                            }
                        when (page) {
                            Page.Chat ->
                                ChatPage(vm, if (stack.size > 1) back else null, open, { sheet = it }, drawer) { file ->
                                    vm.fileToSave = file
                                    download.launch(file.name)
                                }
                            Page.Editor ->
                                CompositionLocalProvider(LocalPaper provides vm.paper) {
                                    Editor(
                                        vm.book,
                                        vm.library.font,
                                        vm::edit,
                                        back,
                                        ask,
                                        { vm.save(vm.library.copy(font = it)) },
                                        export,
                                        vm.writingLog,
                                        vm.library.daily,
                                    ) {
                                        drawer(Sidebar.Chapters)
                                    }
                                }
                            Page.Atlas -> key(vm.book.id) { AtlasPage(vm, back, open) }
                            Page.Memory -> key(vm.book.id) { StoryMemoryPage(vm, back) }
                            Page.Study -> StudyPage(vm, back)
                            Page.Models -> ModelPage(vm, back)
                            Page.Artwork -> ArtSettings(vm, back)
                            Page.Cover ->
                                tabs.SaveableStateProvider("CoverStudio:${vm.book.id}") {
                                    CoverStudio(vm, back) { open(Page.Artwork) }
                                }
                            Page.Workflow ->
                                tabs.SaveableStateProvider(page.name) {
                                    BookFlow(vm, back, { open(Page.Catalog) }, { open(Page.Models) })
                                }
                            Page.Engine -> EnginePage(vm, back) { open(Page.Extensions) }
                            Page.Extensions -> ExtensionPage(vm, back)
                            Page.Stats -> WritingStats(vm, back)
                            Page.EditProfile -> EditProfile(vm, back)
                            Page.RecycleBin -> RecycleBin(vm, back)
                            Page.Settings -> tabs.SaveableStateProvider(page.name) { Settings(vm, back, open) }
                            else ->
                                tabs.SaveableStateProvider(
                                    if (page == Page.Catalog) "Catalog:${vm.book.id}" else page.name
                                ) {
                                    when (page) {
                                        Page.Books -> Books(vm, open, pick, export)
                                        Page.Workshop -> Workshop(vm, open)
                                        Page.Materials ->
                                            Materials(vm, open, pick, if (stack.size > 1) back else null, memo) { id, linked ->
                                                chapterMemo = linked
                                                memoId = id
                                            }
                                        Page.Catalog ->
                                            key(vm.book.id) {
                                                Catalog(vm, back, open, ask, export) { drawer(Sidebar.Chapters) }
                                            }
                                        Page.Profile -> Profile(vm, open, { sheet = "prompts" }) { sheet = "about" }
                                    }
                                }
                        }
                    }
                    if (vm.importing) InkProgress(Modifier.fillMaxWidth())
                    // 键盘弹出或草稿占了多行时回执也不能挡住发送按钮
                    SnackbarHost(
                        snackbar,
                        Modifier.align(if (page == Page.Chat) Alignment.TopCenter else Alignment.BottomCenter)
                            .padding(bottom = if (page == Page.Cover && !WindowInsets.isImeVisible) 66.dp else 0.dp),
                    )
                }
                if (page.tab && stack.size == 1 && memo == null && !WindowInsets.isImeVisible)
                    BottomMenu(page) { tab ->
                        focus.clearFocus()
                        stack = listOf(tab)
                    }
            }
        }
    }
    content()
    vm.incoming?.let { ImportPreview(vm, it, vm.backup) }
    if (sheet == "chapterContext") ChapterContextPicker(vm) { sheet = "" }
    else if (sheet == "reviewers") SubagentPanel(vm) { sheet = "" }
    else if (sheet == "prompts") CardMenu(vm, CardKind.Prompt, { sheet = "" }) { open(Page.Chat) }
    else if (sheet.isNotEmpty())
        InkSheet({ sheet = "" }) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 18.dp)
            ) {
                when (sheet) {
                    "about" -> About()
                    "export" -> {
                        Text("导出《${vm.book.title}》", Modifier.padding(14.dp), fontWeight = FontWeight.Bold)
                        Text(
                            "交稿可选文本或 Markdown，完整备份请选择 JSON。",
                            Modifier.padding(horizontal = 14.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        ToolGrid {
                            tile(InkIcon.FileText, "纯文本 TXT", "章节标题与正文") {
                                sheet = ""
                                vm.exporting = vm.book to ExportFormat.TXT
                                txt.launch("${vm.book.title}.txt")
                            }
                            tile(InkIcon.NotebookText, "Markdown", "按章节合并为一份文稿") {
                                sheet = ""
                                vm.exporting = vm.book to ExportFormat.MARKDOWN
                                markdown.launch("${vm.book.title}.md")
                            }
                            tile(InkIcon.FileArchive, "分章 Markdown", "每章一个文件，打包为 ZIP") {
                                sheet = ""
                                vm.exporting = vm.book to ExportFormat.CHAPTERS
                                chapters.launch("${vm.book.title}.zip")
                            }
                            tile(InkIcon.Archive, "完整作品 JSON", "含历史版本、回收记录、对话、附件文本与提取片段，不含密钥和二进制原件") {
                                sheet = ""
                                vm.exporting = vm.book to ExportFormat.JSON
                                json.launch("${vm.book.title}.json")
                            }
                        }
                    }
                    "models" -> ModelPicker(vm, { open(Page.Models) }) { sheet = "" }
                    "context" -> {
                        PaperHeader(actions = { EditorIcon(InkIcon.X, "关闭上下文") { sheet = "" } }) {
                            Text("本轮上下文", style = MaterialTheme.typography.titleMedium)
                        }
                        ContextPanel(vm)
                    }
                    "tools" ->
                        if (vm.book.chat.isStudioChat)
                            ToolGrid {
                                tile(InkIcon.SquarePlus, "新建普通对话", "可使用作品、附件与卡片", !vm.busy) {
                                    vm.newChat()
                                    sheet = ""
                                }
                                tile(InkIcon.Info, "本轮上下文") { sheet = "context" }
                            }
                        else
                            ToolGrid {
                                tile(InkIcon.FileText, "添加附件", "任意格式 · 每个最多 32 MB") {
                                    sheet = ""
                                    attachmentBook = vm.book.id
                                    attachingTo = vm.book.chat.id
                                    attachment.launch(arrayOf("*/*"))
                                }
                                tile(InkIcon.Workflow, "子代理审稿", "分工审读本章并汇总", !vm.busy) { sheet = "reviewers" }
                                tile(InkIcon.FolderOpen, "素材库") { open(Page.Materials) }
                                tile(InkIcon.BookOpen, "关联章节", "为本对话多选参考章节", !vm.busy) { sheet = "chapterContext" }
                                tile(InkIcon.FileInput, "导入作品", action = pick)
                                tile(InkIcon.NotebookText, "提示词") { sheet = "prompts" }
                                tile(InkIcon.Info, "本轮上下文") { sheet = "context" }
                                tile(InkIcon.Sparkles, "Skill 与 MCP") { open(Page.Extensions) }
                                tile(InkIcon.Download, "导出当前作品") { sheet = "export" }
                            }
                }
            }
        }
}
