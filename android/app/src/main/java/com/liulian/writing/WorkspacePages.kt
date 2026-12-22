package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

@Composable
internal fun Confirm(title: String, body: String, dismiss: () -> Unit, confirm: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InkAlert(onDismissRequest = dismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) }, text = { Text(body) },
        confirmButton = { Button(onClick = confirm, shape = NoteShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)) { Text("确认删除") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消", color = colors.onSurfaceVariant) } })
}

@Composable
internal fun SectionHeader(label: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    PaperHeader(Modifier.padding(vertical = 8.dp), leading = { Orb(InkIcon.ArrowLeft, "返回", back) }, actions = actions) {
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
    val books = vm.library.books.filter { !it.trash && (folder.isEmpty() || it.folder == folder) &&
        (it.title.contains(query, true) || it.folder.contains(query, true)) }
    val grouped = folder.isEmpty() && query.isBlank()
    val folders = if (grouped) vm.library.folderNames else emptyList()
    val exit: () -> Unit = {
        if (search) { search = false; query = "" } else folder = ""
    }
    BackHandler(folder.isNotBlank() || search, onBack = exit)
    Box(Modifier.fillMaxSize()) {
    InkMargin()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        HomeHeader(folder.ifBlank { "书架" }, if (folder.isNotEmpty() || search) exit else null, leading = {
            if (folder.isEmpty() && !search) NavIcon(InkIcon.Trash, "回收站") { open(Page.RecycleBin) }
        }) {
            if (!search) NavIcon(InkIcon.Search, "搜索书架") { search = true }
            NavIcon(InkIcon.Ellipsis, "书架选项") { options = true }
        }
        if (search) PaperField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 12.dp), singleLine = true,
            placeholder = { Text("搜索书名或分组") }, leadingIcon = { Icon(InkIcon.Search, null) })
        if (vm.busy) TextButton(onClick = { open(Page.Chat) }) { Text("DSH 正在生成，查看对话") }
        if (books.isEmpty() && folders.isEmpty()) Text(when {
            query.isNotBlank() -> "没有找到作品"
            else -> "文件夹是空的，点 + 新建作品"
        }, Modifier.align(Alignment.CenterHorizontally).padding(32.dp))
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp), contentPadding = PaddingValues(vertical = 14.dp)) {
            items(folders, key = { "folder:$it" }) { name ->
                Column(Modifier.clickable { folder = name }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(.75f).mistPane(), contentAlignment = Alignment.Center) {
                        Icon(InkIcon.FolderOpen, null, Modifier.size(42.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    Text(name, Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            items(books.filter { !grouped || it.folder.isBlank() }, key = { "book:${it.id}" }) { book ->
                BookCover(book, !vm.busy, { vm.edit(book); open(Page.Catalog) }, { menu = book })
            }
        }
        if (!search) Row(Modifier.align(Alignment.End).clickable(role = androidx.compose.ui.semantics.Role.Button) {
            if (vm.busy) vm.notify("请先停止生成") else form = Book(title = "", folder = folder, cover = vm.library.books.size % 4)
        }.heightIn(min = 48.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(InkIcon.Plus, "新建作品", Modifier.size(19.dp), MaterialTheme.colorScheme.tertiary)
            Text("新建作品", Modifier.padding(start = 4.dp), style = ButtonLabel)
        }
    }
    }
    if (newFolder) PaperSheet("新建文件夹", { newFolder = false }) {
        var name by rememberSaveable { mutableStateOf("") }
        val exists = name.trim() in vm.library.folderNames
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PaperField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("文件夹名称") }, isError = exists)
            if (exists) Text("此文件夹已存在", color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { newFolder = false }) { Text("取消") }
                InkButton(enabled = !exists && name.isNotBlank(), onClick = {
                    vm.save(vm.library.copy(folders = vm.library.folders + name.trim())); newFolder = false
                }) { Text("创建") }
            }
        }
    }
    if (removeFolder) Confirm("删除文件夹「$folder」？", "文件夹中的作品将移回书架，不会删除书稿。", { removeFolder = false }) {
        vm.save(vm.library.removeFolder(folder), true); folder = ""; removeFolder = false; search = false; query = ""
    }
    if (options) PaperSheet("书架选项", { options = false }) {
        ToolGrid {
            if (folder.isEmpty()) tile(InkIcon.FolderPlus, "新建文件夹") { options = false; newFolder = true }
            tile(InkIcon.FileInput, "导入作品", "TXT、Markdown、EPUB 或作品 JSON") { options = false; folder = ""; search = false; query = ""; pick() }
            if (folder.isNotEmpty()) tile(InkIcon.FolderMinus, "删除文件夹", "作品保留在书架") { options = false; removeFolder = true }
        }
    }
    menu?.let { b ->
        PaperSheet(b.title, { menu = null }) {
                if (b.blurb.isNotBlank()) Text(b.blurb, Modifier.padding(horizontal=14.dp), maxLines=3, overflow=TextOverflow.Ellipsis)
                BookProgress(b)
                ToolGrid(columns = 3) {
                    tile(InkIcon.SquarePen, "继续写作", b.chapter.title) { menu = null; vm.edit(b); open(Page.Editor) }
                    tile(InkIcon.Sparkles, "与 DSH 对话") { menu = null; vm.edit(b); open(Page.Chat) }
                    tile(InkIcon.PenLine, "修改书籍信息") { menu = null; form = b }
                    tile(InkIcon.Download, "导出书籍") { menu = null; vm.edit(b); export() }
                    tile(InkIcon.Trash, "移入回收站") { menu = null; deleting = b }
                }
        }
    }
    form?.let { target ->
        BookSheet(target, vm.library.folderNames, vm.busy, { form = null }) { edited ->
            vm.edit(edited); form = null; search = false; query = ""; folder = edited.folder
            if (target.title.isEmpty()) open(Page.Catalog)
        }
    }
    deleting?.let { b -> Confirm("移入回收站？", "《${b.title}》可从回收站恢复。", { deleting = null }) {
        if (vm.busy) vm.notify("请先停止生成") else vm.library.books.firstOrNull { it.id == b.id }?.let {
            vm.save(vm.library.moveToTrash(it), true)
        }
        deleting = null
    } }
}

@Composable
fun Settings(vm: Notebook, back: () -> Unit, open: (Page) -> Unit) {
    var theme by rememberSaveable { mutableIntStateOf(vm.library.theme) }
    var style by rememberSaveable { mutableStateOf(vm.library.style) }
    val context = LocalContext.current
    var licenses by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("模型与偏好", back) {
            InkButton(onClick = { vm.save(vm.library.copy(theme = theme, style = style), true); back() }) { Text("保存") }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    ActionLine(InkIcon.Workflow, "模型管理", if (vm.models.providers.isEmpty()) "" else "${vm.models.current.name} · ${vm.models.option.title}") { open(Page.Models) }
                    ActionLine(InkIcon.Palette, "生图 API", "封面工坊的独立模型与密钥") { open(Page.Artwork) }
                    ActionLine(InkIcon.Zap, "本机引擎", vm.harness.status) { open(Page.Engine) }
                    ActionLine(InkIcon.Sparkles, "Skill 与 MCP", "写作技能和外部工具") { open(Page.Extensions) }
                }
            }
            PaperField(style, { style = it.take(2000) }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6, label = { Text("常用写作要求") }, placeholder = { Text("例如：第三人称限知视角，少用形容词。") })
            Text("外观", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("跟随系统", "纸白", "墨夜").forEachIndexed { i, name -> InkChoice(theme == i, { theme = i }, { Text(name) }) }
            }
            ActionLine(InkIcon.Info, "开源许可", "DSH Agent Loop、Noto Serif SC、Lucide") { licenses = true }
        }
    }
    if (licenses) InkAlert(onDismissRequest = { licenses = false }, title = { Text("开源许可") }, text = {
        val notices = remember { listOf("NotoSerifSC-OFL-1.1.txt", "agent-notices.txt", "lucide-license.txt", "native-notices.txt").flatMap { file -> context.assets.open(file).bufferedReader().use { it.readText() }.chunked(2000) } }
        LazyColumn { items(notices) { Text(it, style = MaterialTheme.typography.bodySmall) } }
    }, confirmButton = { TextButton(onClick = { licenses = false }) { Text("关闭") } })
}
