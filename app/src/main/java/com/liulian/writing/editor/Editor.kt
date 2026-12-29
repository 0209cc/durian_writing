package com.liulian.writing

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal enum class EditorPanel {
    More,
    Paper,
    Workspace,
    Slips,
    Memo,
    Quick,
    Blueprint,
    Clues,
    NewClue,
    Preview,
    Shortcuts,
    EditShortcut,
    Chapters,
    Notes,
    Find,
    Layout,
    Assistant,
    Review,
    Finalize,
    Atmosphere,
    Proofread,
    SmartInput,
    Typesetting,
}

@Composable
internal fun Editor(
    book: Book,
    fontSize: Int,
    onBook: (Book) -> Unit,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
    onFont: (Int) -> Unit,
    onExport: () -> Unit,
    writingLog: WritingLog,
    daily: Map<String, Long>,
    sharedInput: WritingInputStore? = null,
    chapters: () -> Unit,
) =
    key(book.id) {
        val session = remember { EditorSession(book, onBook) }
        val chapter = book.chapters[book.current]
        val focus = LocalFocusManager.current
        val context = LocalContext.current
        val shortcutStore = remember(context) { ShortcutStore(context) }
        val deskStore = remember(context) { DeskStore(context) }
        val pins = remember(context) { SlipPins(context) }
        val inputStore = sharedInput ?: remember(context) { WritingInputStore(context) }
        val savedInput = inputStore.value
        var desk by remember { mutableStateOf(deskStore.read()) }
        var shortcuts by remember { mutableStateOf(shortcutStore.read()) }
        var editingShortcut by rememberSaveable { mutableStateOf<String?>(null) }
        var panel by rememberSaveable { mutableStateOf<EditorPanel?>(null) }
        val notebook = LocalNotebook.current
        var pendingThread by rememberSaveable(book.id) { mutableStateOf(notebook?.pendingThreadId) }
        // 临时排版只属于本次面板和当前章节，不随配置变化或关闭面板保留。
        var previewInput by remember(panel, chapter.id) { mutableStateOf<WritingInput?>(null) }
        val input = previewInput ?: savedInput
        val close = { panel = null }
        val back: () -> Unit = {
            focus.clearFocus()
            if (panel != null) close() else onBack()
        }
        BackHandler(onBack = back)
        SideEffect {
            session.book = book
            session.publish = onBook
        }

        val darkPaper = MaterialTheme.colorScheme.surface.luminance() < .45f
        val names = remember(book.cards, darkPaper) { CharacterNames(book.cards, darkPaper) }
        val faces = rememberFaces(names.portraits)
        key(chapter.id) {
            val buffer = rememberChapterBuffer(book.id, chapter)
            SideEffect { buffer.sync(chapter.body, chapter.marks) }
            val requester = remember { FocusRequester() }
            var titleFocused by remember { mutableStateOf(false) }
            var slipFocused by remember { mutableStateOf(false) }
            var expanded by rememberSaveable { mutableStateOf<Slip?>(null) }
            fun showSlip(item: Slip?) {
                if (slipFocused || titleFocused) focus.clearFocus()
                slipFocused = false
                expanded = item
            }
            BackHandler(panel == null && expanded != null) { showSlip(null) }
            if (panel == EditorPanel.Memo) {
                MemoPage(chapter.id, chapter.memoTitle, chapter.memo, chapter.title,
                    { title -> session.update(chapter.id) { it.copy(memoTitle = title) } },
                    { text, inks -> session.update(chapter.id) { it.copy(memo = text, memoInks = inks) } }, close,
                    inkIndex = chapter.memoInk,
                    inks = chapter.memoInks,
                    setInk = { ink -> session.update(chapter.id) { it.updateMemo(ink = ink) } },
                )
            } else {
            val searching = panel == EditorPanel.Find
            var highlight by remember(searching) { mutableStateOf<TextRange?>(null) }
            val threads = remember(book.story.threads, chapter.id, chapter.body) {
                book.story.threads.filter { it.locatedIn(chapter) }
            }
            LaunchedEffect(pendingThread, chapter.id) {
                val id = pendingThread ?: return@LaunchedEffect
                val note = threads.find { it.id == id } ?: return@LaunchedEffect
                // 只滚到摘录起点，不弹出键盘，也不让接下来的输入替换整段原文。
                buffer.edit(buffer.value.copy(selection = TextRange(note.start), composition = null))
                highlight = TextRange(note.start, note.end)
                pendingThread = null
                notebook?.pendingThreadId = null
            }
            var selectionStart by rememberSaveable { mutableIntStateOf(0) }
            var selectionEnd by rememberSaveable { mutableIntStateOf(0) }
            val open: (EditorPanel) -> Unit = { target ->
                // 打开工具前先记住选区以免输入框失去焦点后选区消失
                if (panel == null) {
                    selectionStart = buffer.value.selection.start
                    selectionEnd = buffer.value.selection.end
                }
                focus.clearFocus()
                if (target == EditorPanel.Slips || target == EditorPanel.Find) showSlip(null)
                if (target == EditorPanel.Chapters) {
                    close()
                    chapters()
                } else panel = target
            }
            val editShortcut: (String?) -> Unit = { token ->
                editingShortcut = token
                open(EditorPanel.EditShortcut)
            }
            // 切换章节后忽略旧输入框迟到的消息
            fun commit(change: () -> Unit) {
                val current = session.chapter
                if (current.finalized || current.id != chapter.id || current.body != buffer.value.text || current.marks != buffer.marks) return
                val selection = buffer.value.selection
                change()
                if (current.body != buffer.value.text || current.marks != buffer.marks) {
                    session.update(chapter.id, selection) { it.copy(body = buffer.value.text, marks = buffer.marks) }
                }
            }
            val revise: (TextFieldValue) -> Unit = { next ->
                if (chapter.finalized && next.text == buffer.value.text) buffer.edit(next)
                else commit { buffer.edit(next) }
            }
            val history: (Boolean) -> Unit = { forward ->
                if (!session.history(buffer, chapter.id, forward)) {
                    Toast.makeText(context, "章节内容或定稿状态已变化，未改动正文", Toast.LENGTH_SHORT).show()
                }
            }
            fun formatChapter() {
                val before = buffer.value
                val after = before.formattedChapter(input)
                val message =
                    when {
                        before.text.isBlank() -> "写下正文后即可排版"
                        before.text == after.text -> "本章已按此格式排版"
                        else -> {
                            commit { buffer.edit(after, nextMarks = buffer.marks.afterFormat(before.text, after.text)) }
                            "排版完成，可撤销"
                        }
                    }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
            val colors = MaterialTheme.colorScheme
            val mark = highlight
            val bodyText = buffer.value.text
            val rendered = remember(bodyText, names, faces, input.indent) {
                names.render(bodyText, faces.keys, bodyText.manuscriptText(input.indent))
            }
            val marked = remember(rendered, input.linePercent, input.paragraphPercent, buffer.marks, darkPaper) {
                rendered.copy(display = rendered.display.withParagraphSpacing(input)).styled(buffer.marks, darkPaper)
            }
            val fieldLayout = remember { mutableStateOf<TextLayoutResult?>(null) }
            val bodyScroll = rememberScrollState()
            val transformation =
                remember(mark, colors, marked, bodyText, input) {
                    VisualTransformation { source ->
                        val display =
                            if (source.text == bodyText) marked.display
                            else source.text.manuscriptText(input.indent).withParagraphSpacing(input)
                        if (mark == null || mark.max > source.length) display
                        else {
                            val map = display.offsetMapping
                            val text =
                                AnnotatedString.Builder(display.text)
                                    .apply {
                                        val from = map.originalToTransformed(mark.min)
                                        val to = map.originalToTransformed(mark.max)
                                        addStyle(
                                            SpanStyle(background = colors.primary, color = colors.onPrimary),
                                            from,
                                            to,
                                        )
                                        if (display === marked.display)
                                            for (face in marked.faces) {
                                                if (face.offset >= to) break
                                                if (face.offset >= from)
                                                    addStyle(
                                                        SpanStyle(
                                                            color = androidx.compose.ui.graphics.Color.Transparent
                                                        ),
                                                        face.offset,
                                                        face.offset + 1,
                                                    )
                                            }
                                    }
                                    .toAnnotatedString()
                            TransformedText(text, map)
                        }
                    }
                }
            val size = fontSize.coerceIn(14, 26)
            val count = remember(buffer.value.text) { buffer.value.text.editorCount() }
            val selected = buffer.value.selection
            val words =
                if (selected.collapsed) "$count 字"
                else {
                    val n =
                        remember(buffer.value.text, selected) {
                            buffer.value.text.substring(selected.min, selected.max).editorCount()
                        }
                    "选中 $n 字"
                }

            val copy: () -> Unit = {
                val value = buffer.value
                val range = value.selection
                val piece =
                    if (range.collapsed) value.text.manuscriptText(input.indent).text.text
                    else value.text.substring(range.min, range.max)
                context.copyPlainText(piece, if (range.collapsed) "已复制本章正文" else "已复制选段")
            }
            fun enabled(key: DeskKey): Boolean {
                if (searching && key != DeskKey.Find) return false
                if (chapter.finalized && (key.inserts != null || key == DeskKey.Erase || key == DeskKey.Format))
                    return false
                return when (key) {
                    DeskKey.Undo -> buffer.canUndo && (!chapter.finalized || buffer.nextBatch(false) != null)
                    DeskKey.Redo -> buffer.canRedo && (!chapter.finalized || buffer.nextBatch(true) != null)
                    DeskKey.Previous -> book.current > 0
                    DeskKey.Next -> book.current < book.chapters.lastIndex
                    DeskKey.Copy,
                    DeskKey.SelectAll -> buffer.value.text.isNotEmpty()
                    DeskKey.Erase -> !selected.collapsed || selected.start > 0
                    else -> true
                }
            }
            fun insert(token: String) {
                commit { buffer.insertShortcut(token, input) }
                requester.requestFocus()
            }
            fun runKey(key: DeskKey) {
                if (!enabled(key)) return
                val target = key.panel
                val token = key.inserts
                when {
                    searching -> back()
                    target != null -> open(target)
                    token != null -> insert(token)
                    key == DeskKey.Copy -> copy()
                    key == DeskKey.Format -> formatChapter()
                    key == DeskKey.Export -> {
                        focus.clearFocus()
                        onExport()
                    }
                    key == DeskKey.Undo || key == DeskKey.Redo -> history(key == DeskKey.Redo)
                    key == DeskKey.Next || key == DeskKey.Previous -> {
                        val index = session.book.current + if (key == DeskKey.Next) 1 else -1
                        focus.clearFocus()
                        session.book.chapters.getOrNull(index)?.let { session.select(it.id) }
                    }
                    else -> {
                        requester.requestFocus()
                        revise(buffer.value.deskEdit(key, input))
                    }
                }
            }
            fun selectionAction(action: String) {
                val value = buffer.value
                val range = value.selection
                if (range.collapsed || session.chapter.id != chapter.id || session.chapter.body != value.text) return
                fun replace(piece: String) = revise(TextFieldValue(value.text.replaceRange(range.min, range.max, piece), TextRange(range.min + piece.length)))
                when (action) {
                    "selectAll" -> revise(value.copy(selection = TextRange(0, value.text.length), composition = null))
                    "copy", "cut" -> {
                        val message = if (action == "cut") "已剪切选段" else "已复制选段"
                        context.copyPlainText(value.text.substring(range.min, range.max), message) {
                            if (it == message) {
                                if (action == "cut") replace("")
                                else revise(value.copy(selection = TextRange(range.max)))
                            }
                            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                        }
                    }
                    "paste" -> {
                        val clip = runCatching { context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                        if (!clip.isNullOrEmpty()) replace(clip)
                        else Toast.makeText(context, "剪贴板没有可粘贴的文字", Toast.LENGTH_SHORT).show()
                    }
                    "clue" -> if (value.text.substring(range.min, range.max).isBlank()) {
                        Toast.makeText(context, "请先选中一段正文", Toast.LENGTH_SHORT).show()
                    } else open(EditorPanel.NewClue)
                    "clear" -> commit { buffer.style(null) }
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                val pageWidth = maxWidth
                val pageHeight = maxHeight
                val compact = maxHeight < 412.dp || (maxHeight < 510.dp && LocalDensity.current.fontScale > 1.3f)
                val gutter = if (maxWidth < 360.dp) 18.dp else if (maxWidth < 600.dp) 26.dp else 36.dp
                Column(Modifier.widthIn(max = (size * 34 + 64).dp).fillMaxSize()) {
                    val hasStrip = pageHeight >= 240.dp && !searching
                    val shown = expanded?.takeIf { it in pins.visible && (hasStrip || slipFocused) && !searching }
                    val scope = rememberCoroutineScope()
                    val limit = with(LocalDensity.current) { (pageHeight - 336.dp).coerceIn(96.dp, 420.dp).toPx() }
                    val normal = with(LocalDensity.current) { minOf(limit, 158.dp.toPx()) }
                    val motion = remember(normal, limit) { SlipMotion(scope, normal, limit, shown != null) }
                    DisposableEffect(motion) { onDispose { motion.reset() } }
                    if (shown == null) SideEffect { motion.reset() }
                    fun collapse() = motion.settle(0f) { showSlip(null) }
                    if (pageHeight >= 205.dp && (shown == null || pageHeight >= 320.dp)) {
                        EditorTopBar(desk.top, compact, ::enabled, ::runKey, back) { open(EditorPanel.More) }
                    }
                    if (hasStrip) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = gutter - 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                pins.visible.forEach { item ->
                                    key(item) {
                                        SlipTab(item, shown == item, motion) { showSlip(if (it) item else null) }
                                    }
                                }
                                val due = remember(book.story, book.current, book.chapters.size) { book.dueCount() }
                                if (due > 0) TextButton(onClick = { open(EditorPanel.Clues) }) { Text("伏笔 $due") }
                            }
                            Box(Modifier.widthIn(max = pageWidth * .4f)) {
                                EditorPace(words, writingLog, daily, chapter.finalized)
                            }
                        }
                    }
                    if (shown != null)
                        key(shown) {
                            Box(Modifier.padding(horizontal = gutter - 6.dp)) {
                                SlipPanel(
                                    shown,
                                    chapter,
                                    session,
                                    motion,
                                    { slipFocused = it },
                                    expandEditor = { open(if (shown == Slip.Plan) EditorPanel.Blueprint else EditorPanel.Memo) },
                                    hide = ::collapse,
                                    unpin = {
                                        showSlip(null)
                                        pins.set(shown, false)
                                    },
                                )
                            }
                        }
                    // 标题和正文共用一个滚动容器，键盘改变窗口高度时也不重建输入框。
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(bodyScroll)) {
                        val topGap = minOf(input.topDp.dp, pageHeight * .16f)
                        var headerHeight by remember { mutableIntStateOf(-1) }
                        val showTitle = titleFocused || (!slipFocused &&
                            ((!compact && (shown == null || pageHeight >= 462.dp)) ||
                                (pageHeight >= 332.dp && !searching && shown == null)))
                        Box(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }.padding(bottom = topGap)) {
                            if (showTitle) ChapterTitleField(
                                chapter,
                                session,
                                Modifier.fillMaxWidth().padding(horizontal = gutter),
                                focusChanged = { titleFocused = it },
                            )
                        }
                        val style =
                            MaterialTheme.typography.bodyLarge.copy(
                                color = colors.onSurface,
                                fontFamily = LocalWritingFont.current,
                                fontSize = size.sp,
                                lineHeight = input.lineHeight(size),
                                lineHeightStyle = manuscriptLineStyle,
                            )
                        var bodyFocused by remember { mutableStateOf(false) }
                        var origin by remember { mutableStateOf(Offset.Zero) }
                        val below = (bodyScroll.viewportSize * (input.belowPercent / 100f)).roundToInt()
                        val tail = with(LocalDensity.current) { below.toDp() }
                        FollowCaret(
                            bodyScroll,
                            fieldLayout.value,
                            marked.display,
                            selected,
                            below,
                            headerHeight,
                            bodyFocused || mark != null || input.belowPercent != savedInput.belowPercent,
                        )
                        val em = with(LocalDensity.current) { style.fontSize.toPx() }
                        val caret =
                            remember(fieldLayout.value, marked, selected, em, colors.primary) {
                                manuscriptCaret(fieldLayout.value, marked.display, selected, em, colors.primary)
                            }
                        val systemClipboard = LocalClipboard.current
                        val paste = remember(systemClipboard) { (systemClipboard as? AndroidClipboard)?.let(::ManuscriptClipboard) }
                        CompositionLocalProvider(LocalClipboard provides (paste ?: systemClipboard)) {
                            BasicTextField(
                                value = buffer.value,
                                readOnly = chapter.finalized,
                                visualTransformation = transformation,
                                onValueChange = { next ->
                                    if (!searching) highlight = null
                                    if (searching && next.selection != buffer.value.selection) close()
                                    if (chapter.finalized) revise(next)
                                    else commit { buffer.type(next, input, paste?.consumePaste() == true) }
                                },
                                modifier =
                                    Modifier.align(Alignment.CenterHorizontally)
                                        .fillMaxWidth(input.widthPercent / 100f)
                                        .focusRequester(requester)
                                        .onFocusChanged {
                                            bodyFocused = it.isFocused
                                            if (it.isFocused && !searching) highlight = null
                                        }
                                        .filterTextContextMenuComponents { buffer.value.selection.collapsed }
                                        .onGloballyPositioned { origin = it.positionInRoot() }
                                        .heightIn(min = with(LocalDensity.current) {
                                            (bodyScroll.viewportSize - headerHeight).coerceAtLeast(0).toDp()
                                        })
                                        .padding(bottom = tail)
                                        .inlinePortraits(marked, faces, bodyScroll, fieldLayout, headerHeight)
                                        .threadWaves(threads, marked.display, bodyScroll, fieldLayout, headerHeight, colors.tertiary)
                                        .semantics { contentDescription = "章节正文" },
                                onTextLayout = { fieldLayout.value = it },
                                textStyle = style,
                                cursorBrush = caret,
                                decorationBox = { field ->
                                    Box(Modifier.fillMaxSize(), propagateMinConstraints = true) {
                                        if (buffer.value.text.isEmpty()) {
                                            Text(
                                                input.prefix + "写下这一章的第一句…",
                                                style = style,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        field()
                                    }
                                },
                            )
                        }
                        if (bodyFocused && !selected.collapsed && panel == null) {
                            BackHandler { revise(buffer.value.copy(selection = TextRange(selected.end))) }
                            val layout = fieldLayout.value
                            val anchor = if (layout == null || layout.layoutInput.text.text != marked.display.text.text) null else {
                                val offsets = marked.display.offsetMapping
                                val a = layout.getCursorRect(offsets.originalToTransformed(selected.min))
                                val b = layout.getCursorRect(offsets.originalToTransformed(selected.max))
                                Rect(minOf(a.left, b.left), a.top, maxOf(a.right, b.right), b.bottom).translate(origin)
                            }
                            SelectionMenu(buffer.value, anchor, buffer.marks.activeMark(selected), ::selectionAction,
                                { style -> commit { buffer.style(style) } }, readOnly = chapter.finalized)
                        }
                    }
                    if (searching) {
                        EditorFind(
                            buffer.value.copy(selection = TextRange(selectionStart, selectionEnd), composition = null),
                            book,
                            replace = { batch -> session.replace(buffer, chapter.id, batch) },
                            locate = { range ->
                                highlight = range
                                // 选中当前结果会让正文滚到对应位置又不会抢走键盘焦点
                                if (range != null) revise(buffer.value.copy(selection = range, composition = null))
                            },
                            revise = { next, marks -> commit { buffer.edit(next, nextMarks = marks) } },
                            close = back,
                        )
                    } else if (slipFocused || (titleFocused && !chapter.finalized)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${if (slipFocused) shown?.label.orEmpty() else "章节标题"} · 自动保存",
                                Modifier.weight(1f),
                                color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            TextButton(onClick = { focus.clearFocus() }) { Text("完成") }
                        }
                    } else if (pageHeight >= 110.dp) {
                        if (chapter.finalized) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                TextButton(onClick = { open(EditorPanel.Finalize) }) { Text("重新修改") }
                                EditorIcon(InkIcon.Sparkles, "AI 写作") { open(EditorPanel.Assistant) }
                            }
                        } else
                            EditorInputBar(
                                shortcuts,
                                pageHeight < 355.dp || (shown != null && pageHeight < 462.dp),
                                insert = ::insert,
                                edit = editShortcut,
                                manage = { open(EditorPanel.Shortcuts) },
                                layout = desk,
                                enabled = ::enabled,
                                run = ::runKey,
                            )
                    }
                }
            }
            // 发送草稿时再由聊天页补上作品笔记和章节内容
            val ask: (String) -> Unit = { prompt ->
                close()
                onAsk(prompt)
            }
            fun toolValue() = buffer.value.copy(selection = TextRange(selectionStart, selectionEnd), composition = null)
            when (panel) {
                EditorPanel.NewClue -> {
                    val entry = remember {
                        chapter.threadFromSelection(toolValue().selection)
                    }
                    if (entry == null) LaunchedEffect(Unit) { close() }
                    else ThreadEditor(book, StoryView(book), entry, false, close) { note ->
                        val current = session.book
                        close()
                        if (note.locatedIn(current.chapter) && current.chapter.body.startsWith(note.source, note.start)) {
                            onBook(current.copy(story = current.story.copy(threads = current.story.threads + note)))
                            Toast.makeText(context, "已加入本章伏笔", Toast.LENGTH_SHORT).show()
                        } else Toast.makeText(context, "正文已变化，请重新选择", Toast.LENGTH_SHORT).show()
                    }
                }
                EditorPanel.Workspace ->
                    DeskConfig(desk, close) {
                        desk = it
                        deskStore.write(it)
                        close()
                    }
                EditorPanel.More ->
                    EditorMore(
                        book,
                        count,
                        desk,
                        open,
                        {
                            close()
                            onExport()
                        },
                        close,
                    )
                EditorPanel.Paper -> BackgroundPicker(close)
                EditorPanel.Atmosphere -> AtmosphereSettings(close)
                EditorPanel.Proofread -> ProofreadPanel(book, toolValue(), revise, close)
                EditorPanel.SmartInput ->
                    WritingInputPanel(
                        input,
                        {
                            inputStore.write(it)
                        },
                        close,
                    )
                EditorPanel.Typesetting ->
                    EditorTypesetting(
                        savedInput,
                        preview = { previewInput = it },
                        change = {
                            inputStore.write(it)
                        },
                        close = close,
                    )
                EditorPanel.Preview -> EditorPreview(book, close)
                EditorPanel.Shortcuts -> EditorShortcuts(shortcuts, editShortcut, close)
                EditorPanel.EditShortcut ->
                    ShortcutEditor(
                        shortcuts,
                        editingShortcut,
                        {
                            shortcuts = it
                            shortcutStore.write(it)
                        },
                        close,
                    )
                EditorPanel.Slips -> SlipSettings(chapter, session, pins, close)
                EditorPanel.Quick ->
                    EditorDialog("本章大纲", close) {
                        PaperField(
                            chapter.plan,
                            { text -> session.update(chapter.id) { it.copy(plan = text) } },
                            Modifier.fillMaxWidth(),
                            placeholder = { Text("本章目标、冲突转折、章末悬念…") },
                            minLines = 4,
                            maxLines = 10,
                        )
                        Text("自动保存至本章蓝图", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { open(EditorPanel.Blueprint) }) { Text("完整蓝图") }
                            InkButton(onClick = close) { Text("完成") }
                        }
                    }
                EditorPanel.Review -> {
                    val value = toolValue()
                    Review(
                        book,
                        null,
                        value.text.substring(value.selection.min, value.selection.max),
                        { updated ->
                            val edited = updated.chapter
                            if (!chapter.finalized || edited.body == chapter.body) onBook(updated)
                        },
                        close,
                    )
                }
                EditorPanel.Finalize ->
                    EditorDialog(if (chapter.finalized) "重新打开修改" else "本章定稿", close) {
                        Text(
                            when {
                                chapter.finalized -> "定稿已收入版本历史，重新打开后可以继续修改。"
                                chapter.body.isBlank() -> "写下正文后才能定稿。"
                                else -> "保存《${chapter.title}》为一个历史版本并锁定正文。仍可查找、阅读和导出。"
                            }
                        )
                        if (chapter.finalized || chapter.revision.versions.any { it.label == "定稿" }) {
                            val later = book.chapters.drop(book.current + 1)
                            val people = book.story.cast.count { it.chapterId == chapter.id }
                            val clues =
                                book.story.threads.count { it.chapterId == chapter.id || it.resolvedId == chapter.id }
                            Text(
                                "需复核：本章 $people 条人物记录、$clues 条线索；后续 ${later.count { it.plan.isNotBlank() }} 份蓝图、${later.count { it.finalized }} 章定稿。修改不会自动改写这些内容。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        InkButton(
                            enabled = chapter.finalized || chapter.body.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                session.update(chapter.id) {
                                    if (it.finalized) it.copy(finalized = false)
                                    else it.snapshot("定稿").copy(finalized = true)
                                }
                                close()
                            },
                        ) {
                            Text(if (chapter.finalized) "确认重新修改" else "确认定稿")
                        }
                    }
                EditorPanel.Layout ->
                    EditorLayout(
                        size,
                        onFont,
                        buffer.value.text,
                        input,
                        chapter.finalized,
                        {
                            val after = toolValue().formattedChapter(input)
                            commit { buffer.edit(after, nextMarks = buffer.marks.afterFormat(buffer.value.text, after.text)) }
                            close()
                        },
                        open,
                        close,
                    )
                EditorPanel.Assistant -> EditorAssistant(toolValue(), chapter.annotationPrompt(), ask, close)
                EditorPanel.Notes -> EditorNotes(book, chapter, session, ask, close)
                else -> Unit
            }
            }
        }
        if (panel == EditorPanel.Blueprint)
            BookDetail("章节蓝图", book, close) {
                Outline(book, 2, onBook) {
                    close()
                    onAsk(it)
                }
            }
        if (panel == EditorPanel.Clues) BookDetail("伏笔管理", book, close) {
            Threads(book, StoryView(book), onBook) { note ->
                close()
                note.chapterId?.let(session::select)
                pendingThread = note.id
            }
        }
    }

// 无论有没有头像都让正文和头像层共用滚动位置
// 只在编辑和查找时跟随光标以免手动滚动时跳回原处
@Composable
private fun FollowCaret(
    scroll: ScrollState,
    layout: TextLayoutResult?,
    display: TransformedText,
    selection: TextRange,
    below: Int,
    headerHeight: Int,
    active: Boolean,
) {
    var restoring by remember(scroll) { mutableStateOf(selection.end > 0) }
    if ((!active && !restoring) || layout == null || layout.layoutInput.text.text != display.text.text) return
    val height = scroll.viewportSize
    val offset = display.offsetMapping.originalToTransformed(selection.end)
    LaunchedEffect(scroll, layout, offset, height, below, headerHeight, active) {
        if (height <= 0 || headerHeight < 0 || offset !in 0..layout.layoutInput.text.length) return@LaunchedEffect
        // 等待底部留白参与测量；只定位一次，不请求焦点，也不干预之后的手动翻阅。
        if (restoring) withFrameNanos { }
        val rect = layout.getCursorRect(offset)
        val top = headerHeight + rect.top.toInt()
        val bottom = headerHeight + kotlin.math.ceil(rect.bottom).toInt()
        val space = below.coerceAtMost((height - (bottom - top)).coerceAtLeast(0))
        val target =
            when {
                top < scroll.value -> top
                bottom + space > scroll.value + height -> minOf(top, bottom + space - height)
                else -> scroll.value
            }
        if (target != scroll.value) scroll.scrollTo(target.coerceIn(0, scroll.maxValue))
        restoring = false
    }
}

// 只把闪烁光标裁到汉字的高度
// 光标位置和滚动以及选区和输入法定位仍交给原来的控件处理
private fun manuscriptCaret(
    layout: TextLayoutResult?,
    display: TransformedText,
    selection: TextRange,
    em: Float,
    ink: Color,
): Brush {
    if (layout == null || !selection.collapsed || layout.layoutInput.text.text != display.text.text)
        return SolidColor(ink)
    val offset = display.offsetMapping.originalToTransformed(selection.start)
    if (offset !in 0..layout.layoutInput.text.length) return SolidColor(ink)
    val rect = layout.getCursorRect(offset)
    if (rect.height <= em) return SolidColor(ink)
    val baseline = layout.getLineBaseline(layout.getLineForOffset(offset))
    val top = (baseline - .86f * em).coerceIn(rect.top, maxOf(rect.top, rect.bottom - em))
    return Brush.verticalGradient(
        0f to Color.Transparent,
        .01f to ink,
        .99f to ink,
        1f to Color.Transparent,
        startY = top,
        endY = top + em,
    )
}

@Composable
internal fun EditorIcon(icon: ImageVector, label: String, enabled: Boolean = true, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.size(48.dp), enabled = enabled) {
        Icon(icon, label, Modifier.size(22.dp))
    }
}
