package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
private fun MaterialPage(back: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            PagePaper()
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp), content = content)
            }
        }
    }
}

/** 目录和阅读共用一个窗口。只保存当前章的编号，修改后直接从书中取新内容。 */
@Composable
internal fun MaterialReader(
    book: Book,
    font: Int,
    save: (Book) -> Unit,
    close: () -> Unit,
    imageId: String? = null,
    noteId: String? = null,
    reference: ReferenceVolume? = null,
    initialSearch: String = "",
    onCover: () -> Unit = {},
) {
    val contents = rememberLazyListState()
    var search by remember { mutableStateOf(if (reference?.title?.contains(initialSearch, true) == true) "" else initialSearch) }
    var chapterId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var enlarged by remember { mutableStateOf(false) }
    val picture = book.images.firstOrNull { it.id == imageId }
    val chapters = reference?.chapters.orEmpty()
    val index = chapters.indexOfFirst { it.id == chapterId }
    val note = if (reference != null) chapters.getOrNull(index) else book.story.knowledge.firstOrNull { it.id == noteId }
    val back = {
        if (enlarged) enlarged = false
        else if (chapterId != null) chapterId = null
        else close()
    }
    val title = picture?.displayTitle ?: if (reference != null) note?.chapterLabel else note?.title
    val text = picture?.description ?: note?.content.orEmpty()
    MaterialPage(back) {
        if (reference != null && note == null) {
            ReferenceContents(reference, contents, search, { search = it }, close) { chapterId = it }
            return@MaterialPage
        }
        if (title == null) {
            LaunchedEffect(Unit) { close() }
            return@MaterialPage
        }
        if (picture != null && enlarged) {
            PaperHeader(leading = { NavIcon(InkIcon.ArrowLeft, "返回图片详情", click = back) }) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CoverImage(picture.image, Modifier.fillMaxSize(), title, ContentScale.Fit)
            return@MaterialPage
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            NavIcon(InkIcon.ArrowLeft, if (reference != null) "返回目录" else "返回素材库", click = back)
            Text(reference?.title ?: if (picture != null) "图片详情" else "文字素材", Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            NavIcon(InkIcon.SquarePen, if (reference == null) "编辑素材" else "编辑章节") { editing = true }
            NavIcon(InkIcon.Trash, if (reference == null) "删除素材" else "删除章节") { deleting = true }
        }
        FormRule()
        key(note?.id, picture?.id) {
            val paragraphs = remember(text) { materialParagraphs(text) }
            val count = remember(text) { text.editorCount() }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (picture != null) item {
                    CoverImage(
                        picture.image,
                        Modifier.fillMaxWidth().heightIn(max = 400.dp).aspectRatio(1f).clip(NoteShape)
                            .clickable(onClickLabel = "查看大图", role = Role.Button) { enlarged = true },
                        title, ContentScale.Fit,
                    )
                }
                item {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold, fontFamily = LocalWritingFont.current)
                    if (picture == null) {
                        val position = if (reference == null) "" else "${index + 1} / ${chapters.size} 章 · "
                        Text("$position$count 字", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(paragraphs.size, key = { it }) { i ->
                    SelectionContainer {
                        Text(paragraphs[i], fontFamily = LocalWritingFont.current, fontSize = font.sp,
                            lineHeight = (font * 1.75f).sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (picture != null) item {
                    if (text.isBlank()) TextButton({ editing = true }) { Text("添加图片介绍") }
                    Text("原文件：${picture.name}", Modifier.padding(vertical = 12.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val covered = book.coverImage == picture.image
                    LineButton({
                        save(book.copy(coverImage = picture.image))
                        close()
                        onCover()
                    }, Modifier.fillMaxWidth(), enabled = !covered) { Text(if (covered) "已是本书封面" else "设为本书封面") }
                }
            }
        }
        if (reference != null) {
            FormRule()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ chapterId = chapters[index - 1].id }, Modifier.weight(1f), enabled = index > 0) { Text("上一章") }
                TextButton({ chapterId = null }, Modifier.weight(1f)) { Text("目录") }
                TextButton({ chapterId = chapters[index + 1].id }, Modifier.weight(1f), enabled = index < chapters.lastIndex) { Text("下一章") }
            }
        }
        if (editing) {
            MaterialEditor(title, text, font, picture != null, reference != null, note?.chapterId, book,
                cancel = { editing = false }) { label, body, from ->
                if (picture != null) {
                    save(book.copy(images = book.images.map {
                        if (it.id == picture.id) it.copy(title = label, description = body) else it
                    }))
                } else if (note != null) {
                    val full = when {
                        label == title -> note.title
                        reference != null -> "《${reference.title}》 · $label"
                        else -> label
                    }
                    save(book.updateMaterial(note.copy(title = full, content = body, chapterId = from)))
                }
                editing = false
            }
        }
        if (deleting) {
            Confirm(if (reference == null) "删除这份素材？" else "删除这一章？", "保留正文和原文件。", { deleting = false }) {
                save(book.copy(
                    images = book.images.filterNot { it.id == imageId },
                    story = book.story.copy(knowledge = book.story.knowledge.filterNot { it.id == note?.id }),
                ))
                deleting = false
                if (chapters.size > 1) chapterId = null else close()
            }
        }
    }
}

@Composable
private fun ReferenceContents(
    volume: ReferenceVolume,
    state: LazyListState,
    search: String,
    change: (String) -> Unit,
    close: () -> Unit,
    open: (String) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val rows = remember(volume.chapters, search) { volume.chapters.filter { it.matchesMaterial(search.trim()) } }
    val count = remember(volume.chapters) { volume.chapters.sumOf { it.content.editorCount().toLong() } }
    PaperHeader(leading = { NavIcon(InkIcon.ArrowLeft, "返回列表", click = close) }) {
        Text("参考小说", style = MaterialTheme.typography.titleMedium)
    }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(volume.title, Modifier.padding(top = 12.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineMedium, fontFamily = LocalWritingFont.current)
            Text("${volume.chapters.size} 章 · $count 字", Modifier.padding(top = 8.dp, bottom = 16.dp),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            InkSearch(search, change, "搜索章节或正文", Modifier.fillMaxWidth())
            Text(if (search.isBlank()) "章节目录" else "找到 ${rows.size} 章", Modifier.padding(vertical = 16.dp),
                style = MaterialTheme.typography.titleMedium, color = c.tertiary)
            FormRule()
            if (rows.isEmpty()) TextButton({ change("") }) { Text("查看全部章节") }
        }
        items(rows, key = { it.id }) { chapter ->
            val start = (chapter.content.indexOf(search.trim(), ignoreCase = true) - 10).coerceAtLeast(0)
            val sample = chapter.content.substring(start, minOf(start + 96, chapter.content.length)).trim().replace('\n', ' ')
            Row(Modifier.fillMaxWidth().clickable { open(chapter.id) }.padding(vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(chapter.chapterLabel, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(sample, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(InkIcon.ChevronRight, null, Modifier.size(20.dp), c.onSurfaceVariant)
            }
            FormRule()
        }
    }
}

@Composable
private fun MaterialEditor(
    title: String,
    text: String,
    font: Int,
    image: Boolean,
    reference: Boolean,
    chapterId: String?,
    book: Book,
    cancel: () -> Unit,
    commit: (String, String, String?) -> Unit,
) {
    var label by remember { mutableStateOf(title) }
    var body by remember { mutableStateOf(text) }
    var from by remember { mutableStateOf(chapterId) }
    var discard by remember { mutableStateOf(false) }
    val back = { if (label != title || body != text || from != chapterId) discard = true else cancel() }
    val c = MaterialTheme.colorScheme
    val heading = when { image -> "图片标题"; reference -> "章节标题"; else -> "素材标题" }
    val content = when { image -> "图片介绍"; reference -> "章节正文"; else -> "素材内容" }
    MaterialPage(back) {
        PaperHeader(leading = { NavIcon(InkIcon.X, "取消编辑", click = back) }, actions = {
            TextButton({ commit(label.trim(), body, from) }, enabled = label.isNotBlank() && (image || body.isNotBlank())) {
                Text("保存")
            }
        }) { Text(if (reference) "编辑章节" else "编辑素材", style = MaterialTheme.typography.titleMedium) }
        FormRule()
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicTextField(label, { label = it }, Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = heading },
                textStyle = MaterialTheme.typography.headlineSmall.copy(color = c.onSurface), cursorBrush = SolidColor(c.tertiary),
                singleLine = true) { input ->
                Box { if (label.isEmpty()) Text(heading, style = MaterialTheme.typography.headlineSmall, color = c.onSurfaceVariant); input() }
            }
            if (reference) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val number = book.chapters.indexOfFirst { it.id == from } + 1
                    Text(if (from == null) "全书可见" else "从第 $number 章起可见", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    TextButton({ from = if (from == null) chapterId ?: book.chapter.id else null }) {
                        Text(if (from == null) "限定章节" else "设为全书")
                    }
                }
            }
            FormRule()
            BasicTextField(body, { body = it }, Modifier.fillMaxWidth().semantics { contentDescription = content },
                minLines = 8, maxLines = 20, textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = LocalWritingFont.current,
                    fontSize = font.sp, lineHeight = (font * 1.75f).sp, color = c.onSurface), cursorBrush = SolidColor(c.tertiary)) { input ->
                Box { if (body.isEmpty()) Text(content, color = c.onSurfaceVariant); input() }
            }
        }
        if (discard) InkAlert(onDismissRequest = { discard = false }, title = { Text("放弃未保存的修改？") },
            confirmButton = { TextButton(cancel) { Text("放弃修改", color = c.error) } },
            dismissButton = { TextButton({ discard = false }) { Text("继续编辑") } })
    }
}
