package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorMore(book: Book, count: Int, desk: DeskLayout, open: (EditorPanel) -> Unit, export: () -> Unit, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val chapter = book.chapter
    InkSheet(close) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * .84f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 18.dp)) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(chapter.title.ifBlank { "未命名章节" }, fontFamily = Song, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${book.title} · $count 字", style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LineButton({ open(EditorPanel.Layout) }, Modifier.weight(1f)) { Text("字号与排版", style = MaterialTheme.typography.labelLarge) }
                    InkButton({ open(EditorPanel.Workspace) }, Modifier.weight(1f), tonal = true, compact = true) {
                        Icon(InkIcon.SlidersHorizontal, null, Modifier.size(18.dp))
                        Text("工作区配置", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            HorizontalDivider()
            val pinned = if (chapter.finalized) desk.top else desk.top + desk.keyboard
            ToolGrid(columns = 3) {
                tile(InkIcon.Keyboard, "智能输入") { open(EditorPanel.SmartInput) }
                tile(InkIcon.Feather, "字体与氛围") { open(EditorPanel.Atmosphere) }
                if (!chapter.finalized) tile(InkIcon.ListChecks, "AI 纠错") { open(EditorPanel.Proofread) }
                tile(InkIcon.Palette, "页面背景") { open(EditorPanel.Paper) }
                tile(InkIcon.NotebookText, "章纲与便签") { open(EditorPanel.Slips) }
                if (DeskKey.Preview !in pinned) tile(InkIcon.Eye, "书籍预览") { open(EditorPanel.Preview) }
                if (DeskKey.Export !in pinned) tile(InkIcon.Upload, "导出本书", action = export)
                if (DeskKey.Notes !in pinned) tile(InkIcon.FolderOpen, "本书资料") { open(EditorPanel.Notes) }
                if (DeskKey.Review !in pinned) tile(InkIcon.History, "版本与批注") { open(EditorPanel.Review) }
                if (!chapter.finalized) tile(InkIcon.Lock, "本章定稿") { open(EditorPanel.Finalize) }
                if (DeskKey.Chapters !in pinned) tile(InkIcon.List, "章节目录") { open(EditorPanel.Chapters) }
                if (DeskKey.Find !in pinned) tile(InkIcon.Search, "查找替换") { open(EditorPanel.Find) }
                if (!chapter.finalized && DeskKey.Assistant !in pinned) tile(InkIcon.Sparkles, "AI 写作") { open(EditorPanel.Assistant) }
            }
        }
        }
    }
}

// Bound each text layout, including imported novels with an entire book in one chapter.
private data class PreviewBlock(val chapter: Int, val start: Int, val end: Int)

private fun previewBlocks(book: Book) = buildList {
    book.chapters.forEachIndexed { index, chapter ->
        val text = chapter.body
        var start = 0
        do {
            var end = minOf(start + 1200, text.length)
            if (end < text.length) {
                val paragraph = (end - 1 downTo start + 600).firstOrNull { text[it] == '\n' }
                if (paragraph != null) end = paragraph + 1
                else if (text[end - 1].isHighSurrogate()) end--
            }
            add(PreviewBlock(index, start, end))
            start = end
        } while (start < text.length)
    }
}

/** Read without moving the active chapter or its editing caret. */
@Composable
internal fun EditorPreview(book: Book, size: Int, close: () -> Unit) {
    val blocks = remember(book.chapters) { previewBlocks(book) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = blocks.indexOfFirst { it.chapter == book.current }.coerceAtLeast(0))
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            PagePaper()
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                PaperHeader(Modifier.padding(8.dp), leading = {
                    Text("只读预览", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }, actions = { EditorIcon(InkIcon.X, "关闭预览", click = close) }) {
                    Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider()
                LazyColumn(Modifier.widthIn(max = 700.dp).fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp)) {
                    items(blocks.size) { index ->
                        val block = blocks[index]
                        val item = book.chapters[block.chapter]
                        val endOfChapter = block.end == item.body.length
                        val text = remember(item.body, block) {
                            item.body.substring(block.start, block.end).removeSuffix("\n")
                                .indentedText(block.start == 0 || item.body[block.start - 1] == '\n').text.text
                        }
                        Column(Modifier.fillMaxWidth().padding(bottom = if (endOfChapter) 36.dp else 0.dp)) {
                            if (block.start == 0) Text(item.title.spacedHeading(), Modifier.fillMaxWidth().padding(bottom = 16.dp), fontFamily = Song, textAlign = TextAlign.Left,
                                fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 34.sp)
                            Text(if (item.body.isEmpty()) "（暂无正文）" else text, fontFamily = LocalWritingFont.current,
                                fontSize = size.sp, lineHeight = (size * 2.05f).sp)
                        }
                    }
                }
            }
        }
    }
}

internal class ShortcutStore(context: Context) {
    private val preferences = context.getSharedPreferences("editor-input", Context.MODE_PRIVATE)
    fun read(): List<String> {
        val saved = preferences.getString("keys", null) ?: return emptyList()
        val array = JSONArray(saved)
        return List(array.length()) { array.getString(it) }.filterNot { it in editorPunctuation }
    }
    fun write(keys: List<String>) = preferences.edit().putString("keys", JSONArray(keys).toString()).apply()
}
