package com.liulian.writing

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

/** 阅读时不切换正在写的章节也不移动光标 */
@Composable
internal fun EditorPreview(book: Book, close: () -> Unit) {
    val context = LocalContext.current
    var previewIndex by rememberSaveable(book.id) { mutableIntStateOf(book.current) }
    var previewOffset by rememberSaveable(book.id) { mutableIntStateOf(0) }
    val exit by rememberUpdatedState(close)
    val navigation = remember(book.id) {
        object : PageNavigation {
            override val anchor get() = previewOffset
            override fun exitPage() = exit()
            override fun turn(volume: ReadingVolume, index: Int, last: Boolean) {
                if (index !in volume.titles.indices) return
                previewOffset = if (last) Int.MAX_VALUE else 0
                previewIndex = index
            }
            override fun markPage(volume: ReadingVolume, offset: Int) { previewOffset = offset }
        }
    }
    val volume = remember(book, previewIndex) { ReadingVolume(book, previewIndex.coerceIn(book.chapters.indices)) }
    val chapter = book.chapters[volume.position]
    val page = remember(chapter) { if (chapter.body.isBlank()) chapter.copy(body = "（暂无正文）") else chapter }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ReadingStatusBar()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (LocalPaper.current?.kind == PaperKind.Xuan || LocalPaper.current == null) ThemePaper() else PagePaper()
            PagedChapter(navigation, volume, page, enabled = true) {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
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
