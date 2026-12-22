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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

class MainActivity : ComponentActivity() {
    // Bind the notebook to this Application, not a cached factory's previous storage context.
    private val vm by viewModels<Notebook> { androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(application) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val night = when (vm.library.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
            LaunchedEffect(night) {
                val style = if (night) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x55172820)
                enableEdgeToEdge(style, style)
            }
            PaperInk(night) {
                PaperInteractions { Workspace(vm) }
            }
        }
    }
}

@Composable
fun Orb(icon: ImageVector, label: String, click: () -> Unit) = MistIcon(icon, label, click = click)

@Composable
fun ActionLine(icon: ImageVector, label: String, info: String = "", action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = action)
        .padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(32.dp).padding(5.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            if (info.isNotEmpty()) Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

enum class Page(val tab: Boolean = false) {
    Books(true), Chat(true), Workshop(true), Profile(true), Materials, Catalog, Editor, Settings, Models, Engine, Artwork, Cover, Workflow, Extensions, Stats, RecycleBin, EditProfile, Atlas, Study
}
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Workspace(vm: Notebook) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.notices.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.save(now = true) }
    if (!vm.ready) {
        if (vm.loadError) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("书库读取失败，原文件未被覆盖")
            TextButton(onClick = vm::reload) { Text("重新读取") }
        } else CircularProgressIndicator()
        return
    }
    HarnessDialog(vm)
    vm.harness.approval?.let { ConfirmMcp(it) }
    val focus = LocalFocusManager.current
    val tabs = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf<List<Page>>(listOf(Page.Books)) }
    val page = stack.last()
    var sheet by rememberSaveable { mutableStateOf("") }
    val open: (Page) -> Unit = { destination ->
        focus.clearFocus(); sheet = ""
        val previous = stack.indexOf(destination)
        stack = when {
            // The chat tab opens a root conversation; a writing action keeps its caller.
            destination.tab && destination != Page.Chat -> listOf(destination)
            previous >= 0 -> stack.take(previous + 1)
            else -> stack + destination
        }
    }
    val back: () -> Unit = {
        focus.clearFocus(); sheet = ""
        stack = if (stack.size > 1) stack.dropLast(1) else listOf(Page.Books)
    }
    val ask: (String) -> Unit = { prompt ->
        vm.ask(prompt)
        open(Page.Chat)
    }
    val pickFile = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    var attachingTo by rememberSaveable { mutableStateOf("") }
    var attachmentBook by rememberSaveable { mutableStateOf("") }
    val attachment = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.pickAttachment(uri, attachmentBook, attachingTo) }
    val download = rememberLauncherForActivityResult(CreateDocument("application/octet-stream"), vm::saveAttachment)
    val txt = rememberLauncherForActivityResult(CreateDocument("text/plain"), vm::exportFile)
    val chapters = rememberLauncherForActivityResult(CreateDocument("application/zip"), vm::exportFile)
    val markdown = rememberLauncherForActivityResult(CreateDocument("text/markdown"), vm::exportFile)
    val json = rememberLauncherForActivityResult(CreateDocument("application/json"), vm::exportFile)
    val export = { sheet = "export" }
    val pick = { sheet = ""; pickFile.launch(arrayOf("text/*", "application/epub+zip", "application/json", "application/octet-stream")) }
    BackHandler(page != Page.Books, onBack = back)
    // Paint before safeDrawingPadding and the reading-width limit, not inside the text column.
    val arrivalPage = stack.getOrNull(stack.lastIndex - 1)
    SideEffect { vm.chatOrigin = arrivalPage }
    val content: @Composable () -> Unit = {
    if (page == Page.Editor) {
        if (vm.paper.kind != PaperKind.Xuan) CompositionLocalProvider(LocalPaper provides vm.paper) { PagePaper() }
        AtmosphereLayer()
    }
    // Animate only the arriving page: an outgoing editor must never remain active during navigation.
    val arrived = remember(page) { Animatable(if (android.animation.ValueAnimator.areAnimatorsEnabled()) 0f else 1f) }
    LaunchedEffect(arrived) {
        if (arrived.value < 1f) arrived.animateTo(1f, tween(170, easing = LinearOutSlowInEasing))
    }
    WritingDrawer(vm, page, open) { drawer ->
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).widthIn(max = 900.dp).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.fillMaxSize().graphicsLayer {
                val remaining = 1f - arrived.value
                alpha = 1f - .36f * remaining
                translationY = 6.dp.toPx() * remaining
            }, horizontalAlignment = Alignment.CenterHorizontally) {
                if (vm.saveError) TextButton(onClick = { vm.save(now = true) }) { Text("保存失败 · 请检查存储空间，点此重试", color = MaterialTheme.colorScheme.error) }
                when (page) {
                    Page.Chat -> ChatPage(vm, if (stack.size > 1) back else null, open, { sheet = it }, drawer) { file ->
                        vm.fileToSave = file; download.launch(file.name)
                    }
                    Page.Editor -> CompositionLocalProvider(LocalPaper provides vm.paper) {
                        Editor(vm.book, vm.library.font, vm::edit, back, ask, { vm.save(vm.library.copy(font = it)) }, export, vm.writingLog, vm.library.daily) { drawer(Sidebar.Chapters) }
                    }
                    Page.Atlas -> key(vm.book.id) { AtlasPage(vm, back) }
                    Page.Study -> StudyPage(vm, back)
                    Page.Models -> ModelPage(vm, back)
                    Page.Artwork -> ArtSettings(vm, back)
                    Page.Cover -> tabs.SaveableStateProvider("CoverStudio:${vm.book.id}") {
                        CoverStudio(vm, back) { open(Page.Artwork) }
                    }
                    Page.Workflow -> tabs.SaveableStateProvider(page.name) {
                        BookFlow(vm, back, { open(Page.Catalog) }, { open(Page.Models) })
                    }
                    Page.Engine -> EnginePage(vm, back) { open(Page.Extensions) }
                    Page.Extensions -> ExtensionPage(vm, back)
                    Page.Stats -> WritingStats(vm, back)
                    Page.EditProfile -> EditProfile(vm, back)
                    Page.RecycleBin -> RecycleBin(vm, back)
                    Page.Settings -> tabs.SaveableStateProvider(page.name) { Settings(vm, back, open) }
                    else -> tabs.SaveableStateProvider(if (page == Page.Catalog) "Catalog:${vm.book.id}" else page.name) {
                        when (page) {
                            Page.Books -> Books(vm, open, pick, export)
                            Page.Workshop -> Workshop(vm, open)
                            Page.Materials -> Materials(vm, open, pick, { sheet = "prompts" }, back)
                            Page.Catalog -> key(vm.book.id) { Catalog(vm, back, open, ask, export) { drawer(Sidebar.Chapters) } }
                            Page.Profile -> Profile(vm, open, { sheet = "prompts" }) { sheet = "about" }
                        }
                    }
                }
            }
            if (vm.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            // Keep the studio's fixed apply/export row usable immediately after saving.
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)
                .padding(bottom = if (page == Page.Cover && !WindowInsets.isImeVisible) 66.dp else 0.dp))
        }
        if (page.tab && stack.size == 1 && !WindowInsets.isImeVisible) BottomMenu(page) { tab ->
            focus.clearFocus()
            stack = listOf(tab)
        }
    }
    }
    }
    if (page == Page.Editor) WritingAtmosphere { content() } else content()
    vm.incoming?.let { ImportPreview(vm, it, vm.backup) }
    if (sheet == "chapterContext") ChapterContextPicker(vm) { sheet = "" }
    else if (sheet == "prompts") CardMenu(vm, CardKind.Prompt, { sheet = "" }) { open(Page.Chat) }
    else if (sheet.isNotEmpty()) InkSheet({ sheet = "" }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 18.dp)) {
            when (sheet) {
                "about" -> About()
                "export" -> {
                    Text("导出《${vm.book.title}》", Modifier.padding(14.dp), fontWeight = FontWeight.Bold)
                    Text("交稿可选文本或 Markdown，完整备份请选择 JSON。", Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.bodySmall)
                    ToolGrid {
                        tile(InkIcon.FileText, "纯文本 TXT", "章节标题与正文") {
                            sheet = ""; vm.exporting = vm.book to ExportFormat.TXT; txt.launch("${vm.book.title}.txt")
                        }
                        tile(InkIcon.NotebookText, "Markdown", "按章节合并为一份文稿") {
                            sheet = ""; vm.exporting = vm.book to ExportFormat.MARKDOWN; markdown.launch("${vm.book.title}.md")
                        }
                        tile(InkIcon.FileArchive, "分章 Markdown", "每章一个文件，打包为 ZIP") {
                            sheet = ""; vm.exporting = vm.book to ExportFormat.CHAPTERS; chapters.launch("${vm.book.title}.zip")
                        }
                        tile(InkIcon.Archive, "完整作品 JSON", "含历史版本、回收记录、对话、附件文本与提取片段，不含密钥和二进制原件") {
                            sheet = ""; vm.exporting = vm.book to ExportFormat.JSON; json.launch("${vm.book.title}.json")
                        }
                    }
                }
                "models" -> ModelPicker(vm, { open(Page.Models) }) { sheet = "" }
                "context" -> {
                    PaperHeader(actions = { EditorIcon(InkIcon.X, "关闭上下文") { sheet = "" } }) {
                        Text("本轮上下文", style = MaterialTheme.typography.titleMedium)
                    }
                    ContextPanel(vm)
                    Text(vm.harness.status, Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.primary)
                    if (vm.boundCards.isNotEmpty()) Text("本轮绑定：" + vm.boundCards.joinToString("、") { it.title }, Modifier.padding(horizontal = 14.dp))
                    Text("写作目标：《${vm.book.title}》 · ${vm.book.chapter.title}\n默认发送本章末尾最多 5000 字、前文摘录、知识库匹配片段、资料与大纲节选、人物与伏笔和最近 12 条相关消息。关联章节按目录顺序发送，替代同章自动摘录。DSH 可只读检索本章和前文，不会自动改稿。附件仅本轮可读。智能体可查本轮应用状态，不含密钥、私密便签或其他书稿。网页读取、终端、技能入库和安装请求均须单次确认。", Modifier.padding(14.dp))
                    if (vm.book.chat.chapterIds.isNotEmpty()) LinkedChapterBar(vm) { sheet = "chapterContext" }
                    ToolGrid {
                        tile(InkIcon.BookOpen, "关联章节", "为本对话多选参考章节", !vm.busy) { sheet = "chapterContext" }
                        tile(InkIcon.SquarePen, "编辑本章与资料") { open(Page.Editor) }
                        tile(InkIcon.Zap, "本机引擎") { open(Page.Engine) }
                    }
                }
                "tools" -> ToolGrid {
                    tile(InkIcon.FileText, "添加附件", "任意格式 · 每个最多 32 MB") {
                        sheet = ""; attachmentBook = vm.book.id; attachingTo = vm.book.chat.id
                        attachment.launch(arrayOf("*/*"))
                    }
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
