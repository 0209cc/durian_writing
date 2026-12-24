package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
internal fun EditorMore(
    book: Book,
    count: Int,
    desk: DeskLayout,
    open: (EditorPanel) -> Unit,
    export: () -> Unit,
    close: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val chapter = book.chapter
    InkSheet(close) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = maxHeight * .84f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 18.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        chapter.title.ifBlank { "未命名章节" },
                        fontFamily = LocalWritingFont.current,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${book.title} · $count 字",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant,
                    )
                    Row(
                        Modifier.padding(top = PaperSpace.inline).fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = PaperSpace.actions,
                    ) {
                        // 边线和底色也要限制在指定范围里而不能只限制点击区域
                        val button = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                        LineButton({ open(EditorPanel.Layout) }, button) {
                            Icon(InkIcon.Feather, null, Modifier.size(18.dp))
                            Text("码字设置", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                        }
                        InkButton({ open(EditorPanel.Workspace) }, button, tonal = true, compact = true) {
                            Icon(InkIcon.SlidersHorizontal, null, Modifier.size(18.dp))
                            Text("工作区配置", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                HorizontalDivider()
                val pinned = if (chapter.finalized) desk.top else desk.top + desk.keyboard
                ToolGrid(columns = 3) {
                    if (!chapter.finalized) tile(InkIcon.ListChecks, "AI 纠错") { open(EditorPanel.Proofread) }
                    tile(InkIcon.NotebookText, "章纲与便签") { open(EditorPanel.Slips) }
                    if (DeskKey.Preview !in pinned) tile(InkIcon.Eye, "书籍预览") { open(EditorPanel.Preview) }
                    if (DeskKey.Export !in pinned) tile(InkIcon.Upload, "导出本书", action = export)
                    if (DeskKey.Notes !in pinned) tile(InkIcon.FolderOpen, "本书资料") { open(EditorPanel.Notes) }
                    if (DeskKey.Review !in pinned) tile(InkIcon.History, "版本与批注") { open(EditorPanel.Review) }
                    if (!chapter.finalized) tile(InkIcon.Lock, "本章定稿") { open(EditorPanel.Finalize) }
                    if (DeskKey.Chapters !in pinned) tile(InkIcon.List, "章节目录") { open(EditorPanel.Chapters) }
                    if (DeskKey.Find !in pinned) tile(InkIcon.Search, "查找替换") { open(EditorPanel.Find) }
                    if (!chapter.finalized && DeskKey.Assistant !in pinned)
                        tile(InkIcon.Sparkles, "AI 写作") { open(EditorPanel.Assistant) }
                }
            }
        }
    }
}

// 分块排版以免遇到全书只有一章的导入稿时占用过多内存
private data class PreviewBlock(val chapter: Int, val start: Int, val end: Int)

private fun previewBlocks(book: Book) = buildList {
    book.chapters.forEachIndexed { index, chapter ->
        val text = chapter.body
        var start = 0
        do {
            var end = minOf(start + 1200, text.length)
            if (end < text.length) {
                val paragraph = (end - 1 downTo start + 600).firstOrNull { text[it] == '\n' }
                if (paragraph != null) end = paragraph + 1 else if (text[end - 1].isHighSurrogate()) end--
            }
            add(PreviewBlock(index, start, end))
            start = end
        } while (start < text.length)
    }
}

/** 阅读时不切换正在写的章节也不移动光标 */
@Composable
internal fun EditorPreview(book: Book, size: Int, input: WritingInput, close: () -> Unit) {
    val blocks = remember(book.chapters) { previewBlocks(book) }
    val list =
        rememberLazyListState(
            initialFirstVisibleItemIndex = blocks.indexOfFirst { it.chapter == book.current }.coerceAtLeast(0)
        )
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            PagePaper()
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                PaperHeader(
                    Modifier.padding(8.dp),
                    leading = {
                        Text(
                            "只读预览",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    actions = { EditorIcon(InkIcon.X, "关闭预览", click = close) },
                ) {
                    Text(
                        book.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider()
                LazyColumn(
                    Modifier.widthIn(max = 700.dp).fillMaxSize(),
                    state = list,
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
                ) {
                    items(blocks.size) { index ->
                        val block = blocks[index]
                        val item = book.chapters[block.chapter]
                        val endOfChapter = block.end == item.body.length
                        val text =
                            remember(item.body, block, input) {
                                if (item.body.isEmpty()) androidx.compose.ui.text.AnnotatedString("（暂无正文）")
                                else
                                    item.body
                                        .substring(block.start, block.end)
                                        .removeSuffix("\n")
                                        .manuscriptText(
                                            input.indent,
                                            block.start == 0 || item.body[block.start - 1] == '\n',
                                        )
                                        .withParagraphSpacing(input)
                                        .text
                            }
                        Column(Modifier.fillMaxWidth().padding(bottom = if (endOfChapter) 36.dp else 0.dp)) {
                            if (block.start == 0)
                                Text(
                                    item.title.spacedHeading(),
                                    Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                    fontFamily = LocalWritingFont.current,
                                    textAlign = TextAlign.Left,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 24.sp,
                                    lineHeight = 34.sp,
                                )
                            Text(
                                text,
                                fontFamily = LocalWritingFont.current,
                                fontSize = size.sp,
                                lineHeight = input.lineHeight(size),
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeightStyle = manuscriptLineStyle),
                            )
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
