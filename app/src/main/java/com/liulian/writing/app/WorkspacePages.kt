package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun Confirm(title: String, body: String, dismiss: () -> Unit, confirm: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InkAlert(
        onDismissRequest = dismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(body) },
        confirmButton = {
            Button(
                onClick = confirm,
                shape = NoteShape,
                colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
            ) {
                Text("确认删除")
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消", color = colors.onSurfaceVariant) } },
    )
}

@Composable
internal fun SectionHeader(label: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    PaperHeader(
        Modifier.padding(vertical = 8.dp),
        leading = { Orb(InkIcon.ArrowLeft, "返回", back) },
        actions = actions,
    ) {
        Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Books(vm: Notebook, open: (Page) -> Unit, pick: () -> Unit, export: () -> Unit) {
    var folder by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf(false) }
    var form by remember { mutableStateOf<Book?>(null) }
    var deleting by remember { mutableStateOf<Book?>(null) }
    var menu by remember { mutableStateOf<Book?>(null) }
    var options by remember { mutableStateOf(false) }
    var newFolder by rememberSaveable { mutableStateOf(false) }
    var removeFolder by rememberSaveable { mutableStateOf(false) }
    val books =
        vm.library.books.filter {
            it.onShelf &&
                (folder.isEmpty() || it.folder == folder) &&
                (it.title.contains(query, true) || it.folder.contains(query, true))
        }
    val grouped = folder.isEmpty() && query.isBlank()
    val folders = if (grouped) vm.library.folderNames else emptyList()
    val exit: () -> Unit = {
        if (search) {
            search = false
            query = ""
        } else folder = ""
    }
    BackHandler(folder.isNotBlank() || search, onBack = exit)
    Box(Modifier.fillMaxSize()) {
        InkMargin()
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            HomeHeader(
                folder.ifBlank { "书架" },
                if (folder.isNotEmpty() || search) exit else null,
                leading = {
                    if (folder.isEmpty() && !search) NavIcon(InkIcon.Trash, "回收站") { open(Page.RecycleBin) }
                },
            ) {
                if (!search) NavIcon(InkIcon.Search, "搜索书架") { search = true }
                NavIcon(InkIcon.Ellipsis, "书架选项") { options = true }
            }
            if (search) FormRule(Modifier.padding(bottom = PaperSpace.inline))
            if (search) InkSearch(query, { query = it }, "搜索书名或分组", Modifier.fillMaxWidth().padding(bottom = 12.dp))
            if (vm.busy) TextButton(onClick = { open(Page.Chat) }) { Text("DSH 正在生成，查看对话") }
            if (books.isEmpty() && folders.isEmpty())
                Text(
                    when {
                        query.isNotBlank() -> "没有找到作品"
                        folder.isEmpty() -> "书架为空，可新建作品或从回收站恢复"
                        else -> "文件夹是空的，点 + 新建作品"
                    },
                    Modifier.align(Alignment.CenterHorizontally).padding(32.dp),
                )
            LazyVerticalGrid(
                GridCells.Fixed(3),
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(PaperSpace.section),
                horizontalArrangement = Arrangement.spacedBy(PaperSpace.section),
                contentPadding = PaddingValues(vertical = PaperSpace.section),
            ) {
                items(folders, key = { "folder:$it" }) { name ->
                    Column(Modifier.clickable { folder = name }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.75f).mistPane(), contentAlignment = Alignment.Center) {
                            Icon(
                                InkIcon.FolderOpen,
                                null,
                                Modifier.size(42.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            name,
                            Modifier.fillMaxWidth().padding(top = 8.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                items(books.filter { !grouped || it.folder.isBlank() }, key = { "book:${it.id}" }) { book ->
                    BookCover(
                        book,
                        !vm.busy,
                        {
                            vm.edit(book)
                            open(Page.Catalog)
                        },
                        { menu = book },
                    )
                }
            }
            if (!search)
                CreateFab(
                    "新建作品",
                    Modifier.align(Alignment.CenterHorizontally)
                        .padding(bottom = PaperSpace.inline)
                        .widthIn(min = 120.dp),
                ) {
                    if (vm.busy) vm.notify("请先停止生成")
                    else form = Book(title = "", folder = folder, cover = vm.library.books.size % 4)
                }
        }
    }
    if (newFolder)
        PaperSheet("新建文件夹", { newFolder = false }) {
            var name by rememberSaveable { mutableStateOf("") }
            val exists = name.trim() in vm.library.folderNames
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PaperField(
                    name,
                    { name = it.take(60) },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("文件夹名称") },
                    isError = exists,
                )
                if (exists) Text("此文件夹已存在", color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                    TextButton(onClick = { newFolder = false }) { Text("取消") }
                    InkButton(
                        enabled = !exists && name.isNotBlank(),
                        onClick = {
                            vm.save(vm.library.copy(folders = vm.library.folders + name.trim()))
                            newFolder = false
                        },
                    ) {
                        Text("创建")
                    }
                }
            }
        }
    if (removeFolder)
        Confirm("删除文件夹「$folder」？", "文件夹中的作品将移回书架，不会删除书稿。", { removeFolder = false }) {
            vm.save(vm.library.removeFolder(folder), true)
            folder = ""
            removeFolder = false
            search = false
            query = ""
        }
    if (options)
        PaperSheet("书架选项", { options = false }) {
            ToolGrid {
                if (folder.isEmpty())
                    tile(InkIcon.FolderPlus, "新建文件夹") {
                        options = false
                        newFolder = true
                    }
                tile(InkIcon.FileInput, "导入作品", "TXT、Markdown、EPUB 或作品 JSON") {
                    options = false
                    folder = ""
                    search = false
                    query = ""
                    pick()
                }
                if (folder.isNotEmpty())
                    tile(InkIcon.FolderMinus, "删除文件夹", "作品保留在书架") {
                        options = false
                        removeFolder = true
                    }
            }
        }
    menu?.let { b ->
        PaperSheet(b.title, { menu = null }) {
            if (b.blurb.isNotBlank()) BookIntroduction(b.blurb, Modifier.padding(horizontal = 14.dp))
            BookProgress(b)
            ToolGrid(columns = 3) {
                tile(InkIcon.SquarePen, "继续写作", b.chapter.title) {
                    menu = null
                    vm.edit(b)
                    open(Page.Editor)
                }
                tile(InkIcon.Sparkles, "与 DSH 对话") {
                    menu = null
                    vm.edit(b)
                    open(Page.Chat)
                }
                tile(InkIcon.PenLine, "修改书籍信息") {
                    menu = null
                    form = b
                }
                tile(InkIcon.Download, "导出书籍") {
                    menu = null
                    vm.edit(b)
                    export()
                }
                tile(InkIcon.Trash, "移入回收站") {
                    menu = null
                    deleting = b
                }
            }
        }
    }
    form?.let { target ->
        BookSheet(target, vm.library.folderNames, vm.busy, { form = null }) { edited ->
            vm.edit(edited)
            form = null
            search = false
            query = ""
            folder = edited.folder
            if (target.title.isEmpty()) open(Page.Catalog)
        }
    }
    deleting?.let { b ->
        Confirm("移入回收站？", "《${b.title}》可从回收站恢复。", { deleting = null }) {
            if (vm.busy) vm.notify("请先停止生成")
            else
                vm.library.books
                    .firstOrNull { it.id == b.id }
                    ?.let {
                        vm.save(vm.library.moveToTrash(it), true)
                    }
            deleting = null
        }
    }
}

@Composable
fun Settings(vm: Notebook, back: () -> Unit, open: (Page) -> Unit) {
    var theme by rememberSaveable(vm.library.theme) { mutableIntStateOf(vm.library.theme) }
    var style by rememberSaveable(vm.library.style) { mutableStateOf(vm.library.style) }
    var panel by rememberSaveable { mutableStateOf("") }
    val close = { panel = "" }
    val ws = vm.workspace
    val book = vm.book
    val options = ws.options(book.id)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        InkMargin()
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
            SectionHeader("模型与偏好", back) {
                InkButton({
                    vm.save(vm.library.copy(theme = theme, style = style), true)
                    back()
                }, compact = true) { Text("保存") }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                @Composable fun group(label: String, content: @Composable ColumnScope.() -> Unit) {
                    Text(label, Modifier.padding(start = 6.dp, top = 6.dp), color = colors.tertiary, style = MaterialTheme.typography.titleSmall)
                    PaperPanel(Modifier.fillMaxWidth(), radius = 16) {
                        Column(Modifier.padding(vertical = 5.dp), content = content)
                    }
                }
                group("智能体") {
                    ActionLine(InkIcon.FolderOpen, "工作区设置", "${options.access.label} · ${book.title.take(25)}") { panel = "desk" }
                    ActionLine(InkIcon.Globe, "联网搜索", if (ws.search) "已开启 · 搜索前确认" else "未开启") { panel = "search" }
                    ActionLine(InkIcon.LayoutGrid, "内置插件", "用词复现、人物出场索引") { panel = "plugins" }
                    ActionLine(InkIcon.Sparkles, "Skill 与 MCP", "写作技能和外部工具") { open(Page.Extensions) }
                }
                group("数据与存储") {
                    ActionLine(InkIcon.Archive, "数据备份", "本地文件 · WebDAV · 恢复书库") { panel = "backup" }
                }
                group("外观与声音") {
                    ThemePicker(theme) { theme = it }
                    FormRule(Modifier.padding(horizontal = 16.dp))
                    ActionLine(InkIcon.TextAlignStart, "字体导入", LocalAtmosphere.current?.face?.label.orEmpty()) { panel = "font" }
                    AmbientSoundEntry()
                    PreferenceToggle(InkIcon.Zap, "触控反馈", "点按和调节时轻振，遵循系统设置", ws.haptics, ws::feedback)
                }
                group("模型服务") {
                    ActionLine(InkIcon.Workflow, "模型管理", if (vm.models.providers.isEmpty()) "配置写作模型" else "${vm.models.current.name} · ${vm.models.option.title}") { open(Page.Models) }
                    ActionLine(InkIcon.Palette, "生图 API", "封面工坊的独立模型与密钥") { open(Page.Artwork) }
                    ActionLine(InkIcon.Zap, "本机引擎", vm.harness.status) { open(Page.Engine) }
                }
                PaperField(style, { style = it.take(2000) }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                    label = { Text("常用写作要求") }, placeholder = { Text("例如：第三人称限知视角，少用形容词。") })
                Secondary("主题和常用写作要求点击右上角保存。其余选项在各自面板中生效。")
            }
        }
    }
    when (panel) {
        "backup" -> BackupSheet(vm, close)
        "font" -> FontSettings(close)
        "desk" -> WorkspaceOptions(vm, close)
        "search" -> SearchOptions(ws, close)
        "plugins" -> PluginOptions(ws, close)
    }
}
