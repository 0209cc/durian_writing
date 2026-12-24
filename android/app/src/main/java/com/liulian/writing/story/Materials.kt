package com.liulian.writing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private data class MaterialEntry(
    val title: String,
    val note: Knowledge? = null,
    val picture: Illustration? = null,
    val memoId: String? = null,
    val chapterMemo: Boolean = false,
    val caption: String = "",
)

private val materialTypes = listOf("全部类型", "文字", "图片", "灵感便签")

internal data class MaterialMemo(val id: String, val title: String, val text: String, val ink: Int, val chapter: String?)

internal fun Book.findMemo(id: String, linked: Boolean): MaterialMemo? =
    if (linked) chapters.firstOrNull { it.id == id }?.let { MaterialMemo(id, it.memoTitle, it.memo, it.memoInk, it.title) }
    else memos.firstOrNull { it.id == id }?.let { MaterialMemo(id, it.title, it.text, it.ink, null) }

@Composable
internal fun Materials(
    vm: Notebook,
    open: (Page) -> Unit,
    pick: () -> Unit,
    back: (() -> Unit)?,
    memo: MaterialMemo?,
    selectMemo: (String?, Boolean) -> Unit,
) {
    val book = vm.book
    val c = MaterialTheme.colorScheme
    var query by rememberSaveable(book.id) { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var byName by rememberSaveable { mutableStateOf(false) }
    var panel by remember(book.id) { mutableStateOf("") }
    var selected by remember(book.id) { mutableStateOf<MaterialEntry?>(null) }
    fun showMemo(id: String, chapter: Boolean) {
        panel = ""
        selectMemo(id, chapter)
    }
    if (memo != null) {
        val linked = memo.chapter != null
        fun update(title: String? = null, text: String? = null, ink: Int? = null) {
            if (vm.book.id == book.id) vm.edit(vm.book.updateMemo(memo.id, linked, title, text, ink))
        }
        val closeMemo = { selectMemo(null, false) }
        MemoPage(
            memo.id, memo.title, memo.text, memo.chapter,
            { update(title = it) }, { update(text = it) }, closeMemo,
            inkIndex = memo.ink,
            setInk = { update(ink = it) },
            remove = {
                if (linked) update("", "", DEFAULT_MEMO_INK)
                else if (vm.book.id == book.id) vm.edit(vm.book.copy(memos = vm.book.memos.filterNot { it.id == memo.id }))
                closeMemo()
            },
        )
        return
    }
    val close = { panel = "" }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var importing by remember { mutableStateOf(false) }
    val photo =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    importing = true
                    try {
                        val image =
                            withContext(Dispatchers.IO) {
                                val name = context.contentResolver.documentName(uri) ?: "图片素材"
                                Illustration(name, loadCover(context, uri))
                            }
                        val target = vm.library.books.firstOrNull { it.id == book.id } ?: return@launch
                        if (image.image.isBlank()) vm.notify("无法读取图片")
                        else {
                            vm.save(
                                vm.library.copy(
                                    books =
                                        vm.library.books.map {
                                            if (it.id == target.id) it.copy(images = listOf(image) + it.images) else it
                                        }
                                ),
                                true,
                            )
                            filter = 0
                            query = ""
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        vm.notify("无法读取图片，请换一张较小的图片")
                    } finally {
                        importing = false
                    }
                }
        }
    val entries =
        remember(book.story.knowledge, book.current, book.chapters, book.images, book.memos, query, filter, byName) {
            val q = query.trim()
            val values = buildList {
                if (filter == 0 || filter == 3) {
                    book.chapters.forEach { ch ->
                        if ((ch.memo.isNotBlank() || ch.memoTitle.isNotBlank()) &&
                            listOf(ch.title, ch.memoTitle, ch.memo).any { it.contains(q, true) }) {
                            add(MaterialEntry(ch.memoTitle.ifBlank { ch.title }, memoId = ch.id, chapterMemo = true,
                                caption = "${ch.title} · ${ch.memo.editorCount()} 字"))
                        }
                    }
                    book.memos.forEach { note ->
                        if (note.title.contains(q, true) || note.text.contains(q, true)) {
                            add(MaterialEntry(note.title.ifBlank { note.text.lineSequence().first().take(36).ifBlank { "未命名便签" } },
                                memoId = note.id, caption = "独立便签 · ${note.text.editorCount()} 字"))
                        }
                    }
                }
                if (filter == 0 || filter == 2)
                    book.images
                        .filter { it.name.contains(q, true) }
                        .forEach { add(MaterialEntry(it.name, picture = it)) }
                if (filter == 0 || filter == 1)
                    book
                        .visibleKnowledge()
                        .filter { it.title.contains(q, true) || it.content.contains(q, true) }
                        .forEach { add(MaterialEntry(it.title, note = it)) }
            }
            if (byName) values.sortedBy { it.title.lowercase() } else values
        }
    Box(Modifier.fillMaxSize()) {
        InkMargin()
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize().align(Alignment.TopCenter).padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) IconButton(onClick = back) { Icon(InkIcon.ArrowLeft, "返回") }
                Text("素材库", style = MaterialTheme.typography.headlineMedium)
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = !vm.busy && !importing) { panel = "books" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(book.title, Modifier.weight(1f, false).padding(horizontal = 6.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                    Icon(InkIcon.ChevronDown, "切换作品", Modifier.size(18.dp))
                }
            }
            if (importing) InkProgress(Modifier.fillMaxWidth())
            LazyColumn(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp),
            ) {
                item {
                    PaperPanel(Modifier.fillMaxWidth(), 16) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showMemo(book.chapter.id, true) }.padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(InkIcon.Lightbulb, null, tint = c.tertiary)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("灵感便签", style = MaterialTheme.typography.titleMedium)
                                Text("${book.chapter.title} · 与悬浮便签同步", style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(InkIcon.SquarePen, null, Modifier.size(20.dp), tint = c.primary)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    InkSearch(query, { query = it }, "搜索素材", Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { panel = "filter" }) {
                            Text(materialTypes[filter])
                            Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp))
                        }
                        Text("${entries.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = c.onSurfaceVariant)
                        TextButton(onClick = { byName = !byName }) {
                            Text(if (byName) "名称" else "默认")
                            Icon(InkIcon.ArrowDownWideNarrow, "切换排序", Modifier.size(18.dp))
                        }
                    }
                    FormRule()
                }
                if (entries.isEmpty())
                    item {
                        Text(
                            if (query.isNotBlank() || filter != 0) "没有匹配的素材" else "还没有素材，点下方「添加素材」开始收集。",
                            Modifier.padding(horizontal = 20.dp, vertical = 32.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                    }
                items(entries) { entry ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                if (entry.memoId != null) showMemo(entry.memoId, entry.chapterMemo)
                                else {
                                    selected = entry
                                    panel = "detail"
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (entry.picture != null)
                            CoverImage(
                                entry.picture.image,
                                Modifier.size(44.dp).clip(MaterialTheme.shapes.small),
                            )
                        else
                            Icon(
                                if (entry.memoId != null) InkIcon.Lightbulb else InkIcon.FileText,
                                null,
                                Modifier.size(44.dp)
                                    .background(c.surfaceContainer, MaterialTheme.shapes.small)
                                    .padding(9.dp),
                                c.primary,
                            )
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                entry.note?.let { "文字 · ${it.content.editorCount()} 字" } ?: entry.caption.ifEmpty { "图片 · 本地预览" },
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = c.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Icon(InkIcon.ChevronRight, null, tint = c.outline)
                    }
                }
            }
        }
        CreateFab("添加素材", Modifier.align(Alignment.BottomCenter).padding(20.dp)) { panel = "add" }
    }
    when (panel) {
        "filter" ->
            PaperSheet("素材类型", close) {
                materialTypes.forEachIndexed { i, v ->
                    ActionLine(if (filter == i) InkIcon.CircleCheck else InkIcon.Circle, v) {
                        filter = i
                        close()
                    }
                }
            }
        "books" ->
            ChatBookSheet(vm.library, close) { id ->
                val next = vm.library.selectChatBook(id, vm.busy || importing)
                if (next !== vm.library) vm.save(next, now = true)
                close()
            }
        "setting" ->
            BookDetail("作品设定", book, close) {
                Outline(book, 0, vm::edit) {
                    close()
                    vm.ask(it)
                    open(Page.Chat)
                }
            }
        "knowledge" -> BookDetail("知识库", book, close) { KnowledgeList(book, StoryView(book), vm::edit) }
        "add" ->
            PaperSheet("添加到《${book.title}》", close) {
                ToolGrid(columns = 3) {
                    tile(InkIcon.Lightbulb, "独立便签", "新建独立便签，不发送给模型") {
                        val note = LooseMemo()
                        vm.edit(book.copy(memos = listOf(note) + book.memos))
                        filter = 0
                        query = ""
                        showMemo(note.id, false)
                    }
                    tile(InkIcon.SquarePen, "新建文字素材", "从本章开始供写作助手检索") {
                        selected = null
                        panel = "detail"
                    }
                    tile(InkIcon.FolderOpen, "知识库") { panel = "knowledge" }
                    tile(InkIcon.NotebookText, "作品设定") { panel = "setting" }
                    tile(InkIcon.Image, "导入图片", "只保存压缩预览，不发送给模型") {
                        if (!importing) {
                            close()
                            photo.launch(arrayOf("image/*"))
                        }
                    }
                    tile(InkIcon.FileInput, "导入参考小说", "预览后选择「只加入知识库」") {
                        close()
                        pick()
                    }
                }
            }
        "detail" ->
            PaperSheet(if (selected == null) "新建文字素材" else "素材详情", close) {
                val item = selected
                if (item?.picture != null) {
                    Text(item.title)
                    CoverImage(item.picture.image, Modifier.height(280.dp).fillMaxWidth())
                    InkButton(
                        {
                            vm.edit(book.copy(coverImage = item.picture.image))
                            close()
                            vm.notify("已设为本书封面")
                        },
                        Modifier.fillMaxWidth(),
                    ) {
                        Text("设为本书封面")
                    }
                } else {
                    val note = remember { item?.note ?: Knowledge("", "", book.chapter.id) }
                    var title by remember { mutableStateOf(note.title) }
                    var text by remember { mutableStateOf(note.content) }
                    PaperField(
                        title,
                        { title = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("素材标题") },
                        singleLine = true,
                    )
                    PaperField(
                        text,
                        { text = it },
                        Modifier.fillMaxWidth(),
                        label = { Text("素材内容") },
                        minLines = 5,
                        maxLines = 10,
                    )
                    InkButton(
                        {
                            val entry = note.copy(title = title.trim(), content = text)
                            vm.edit(
                                book.copy(
                                    story = book.story.copy(knowledge = listOf(entry) + (book.story.knowledge - note))
                                )
                            )
                            close()
                            filter = 0
                            query = ""
                        },
                        Modifier.fillMaxWidth(),
                        enabled = title.isNotBlank() && text.isNotBlank(),
                    ) {
                        Text("保存素材")
                    }
                }
                if (item != null) TextButton(onClick = { panel = "delete" }) { Text("删除素材", color = c.error) }
            }
        "delete" ->
            selected?.let { item ->
                Confirm("删除这份素材？", "不会删除正文或原始文件。", close) {
                    vm.edit(
                        book.copy(
                            images = book.images.filterNot { it == item.picture },
                            story = book.story.copy(knowledge = book.story.knowledge.filterNot { it == item.note }),
                        )
                    )
                    close()
                }
            }
    }
}
