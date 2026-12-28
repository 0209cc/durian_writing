package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*

private data class Suggestion(val card: WritingCard, val hint: String, val icon: ImageVector)

private val shortcuts =
    mapOf(
        "preset-6" to ("接着上文写" to InkIcon.Feather),
        "preset-7" to ("打磨人物与对白" to InkIcon.WandSparkles),
        "preset-8" to ("梳理故事走向" to InkIcon.Workflow),
        "preset-9" to ("试试新的转折" to InkIcon.Lightbulb),
    )

@Composable
internal fun ChatPage(
    vm: Notebook,
    back: (() -> Unit)?,
    open: (Page) -> Unit,
    show: (String) -> Unit,
    drawer: (Sidebar) -> Unit,
    download: (ChatFile) -> Unit,
) {
    // 恢复的作品可能和别的书共用章节或对话编号
    // 所以换书时要同时清掉旧预览和写入确认框并重建编辑器
    val book = vm.book
    key(book.id, book.chat.id, book.chapter.id) {
        ChatContent(vm, book, back, open, show, drawer, download)
    }
}

@Composable
private fun ChatContent(
    vm: Notebook,
    book: Book,
    back: (() -> Unit)?,
    open: (Page) -> Unit,
    show: (String) -> Unit,
    drawer: (Sidebar) -> Unit,
    download: (ChatFile) -> Unit,
) {
    val chat = book.chat
    fun current() = book.sameChat(vm.book) && book.chapter.id == vm.book.chapter.id
    fun writeAnswer(text: String, mode: String) {
        if (!current() || vm.busy || !vm.ready || mode == "追加正文" && vm.book.chapter.finalized) return
        vm.applyGenerated(vm.book.applyAnswer(text, mode))
        open(Page.Editor)
    }
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var listing by remember { mutableStateOf(false) }
    var childId by rememberSaveable { mutableStateOf<String?>(null) }
    val child = chat.agents.firstOrNull { it.id == childId }
    if (child != null) {
        ChildChat(vm, child) { childId = null }
        return
    }
    if (listing)
        AgentList(
            chat.agents,
            !vm.busy && !chat.isStudioChat,
            { listing = false },
            {
                listing = false
                show("reviewers")
            },
            {
                listing = false
                childId = it
            },
        )
    val parentBusy = vm.busy && vm.talkingTo == null
    val field = remember { FocusRequester() }
    var applying by remember { mutableStateOf<String?>(null) }
    var appending by remember { mutableStateOf<String?>(null) }
    appending?.let { body ->
        InkAlert(
            onDismissRequest = { appending = null },
            title = { Text("追加到《${book.chapter.title}》？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("将 ${body.editorCount()} 字写到本章末尾，不含章名和说明。")
                    if (book.autoMemory) Secondary("写入后将发送本章提取故事记忆，可能计费。可在创意工坊关闭。")
                    Text(body, fontFamily = LocalWritingFont.current, lineHeight = 28.sp)
                }
            },
            dismissButton = { TextButton({ appending = null }) { Text("取消") } },
            confirmButton = {
                InkButton(
                    {
                        appending = null
                        writeAnswer(body, "追加正文")
                    },
                    enabled = !vm.busy && !book.chapter.finalized,
                ) {
                    Text("确认追加")
                }
            },
        )
    }
    var preview by remember(chat.id) { mutableStateOf<ChatFile?>(null) }
    preview?.let { file ->
        PaperSheet(file.name, { preview = null }) {
            Secondary(file.summary)
            if (file.text.isNotEmpty())
                SelectionContainer {
                    Text(
                        file.text,
                        Modifier.fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp),
                        lineHeight = 26.sp,
                    )
                }
            if (!file.canSave) Secondary("此备份没有原件，无法另存。需要原件时请重新选择文件。")
            else if (file.kind != "inline") Secondary("另存为会复制原件，包括其中可能含有的隐私信息。")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineButton(
                    {
                        if (current() && !vm.busy) vm.attach(file)
                        preview = null
                    },
                    Modifier.weight(1f),
                    !vm.busy,
                ) {
                    Text("加入本轮")
                }
                if (file.canSave)
                    InkButton(
                        {
                            preview = null
                            download(file)
                        },
                        Modifier.weight(1f),
                    ) {
                        Text("另存为")
                    }
            }
        }
    }
    val model =
        vm.models.option.title.ifBlank { "选择模型" } +
            if (vm.models.depth == Depth.DEFAULT) "" else " · ${vm.models.depth.title}"
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxSize().padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) NavIcon(InkIcon.ArrowLeft, "返回", click = back)
            NavIcon(InkIcon.Menu, "本书对话") { drawer(Sidebar.Conversations) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { ChatBookPicker(vm) }
            AgentButton(chat.agents) {
                focus.clearFocus()
                listing = true
            }
            ContextGauge(vm) {
                focus.clearFocus()
                show("context")
            }
            NavIcon(InkIcon.SquarePlus, "新建对话", !vm.busy && chat.canStartNew) {
                if (current()) vm.newChat()
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 360.dp * LocalDensity.current.fontScale
            val iconOnly = maxWidth < 280.dp * LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (chat.isStudioChat)
                    Text(
                        if (chat.studio == "titles") "书名工坊" else "地图工坊",
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                else
                    Row(
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Button) { drawer(Sidebar.Chapters) }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(InkIcon.Panel, "选择写作章节", Modifier.size(17.dp), c.primary)
                        Text(
                            book.chapter.title,
                            Modifier.weight(1f, false).padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = c.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!compact) Icon(InkIcon.ChevronDown, null, Modifier.size(15.dp), c.onSurfaceVariant)
                    }
                Row(
                    Modifier.weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            focus.clearFocus()
                            show("models")
                        }
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        model,
                        Modifier.weight(1f, false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge,
                        color = c.primary,
                    )
                    Icon(InkIcon.ChevronDown, "选择模型", Modifier.size(15.dp), c.primary)
                }
                val prompts = {
                    focus.clearFocus()
                    show("prompts")
                }
                if (!chat.isStudioChat)
                    if (iconOnly) {
                        IconButton(prompts) { Icon(InkIcon.MessageCircle, "提示词", Modifier.size(20.dp)) }
                    } else
                        TextButton(prompts, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            if (!compact) Icon(InkIcon.MessageCircle, null, Modifier.size(17.dp))
                            Text("提示词", Modifier.padding(start = 4.dp), maxLines = 1)
                        }
                IconButton({ open(Page.Editor) }) {
                    Icon(InkIcon.SquarePen, "进入写作区", Modifier.size(20.dp))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (chat.messages.isEmpty()) {
                Welcome(open, show, vm.route.key.isBlank(), vm.library.prompts, vm.workspace.options(book.id).access) { if (current()) vm.bindCard(it) }
            } else {
                val list = rememberLazyListState()
                var follow by remember { mutableStateOf(true) }
                LaunchedEffect(list) {
                    snapshotFlow { list.isScrollInProgress to list.canScrollForward }
                        .collect { (moving, more) -> if (moving) follow = !more }
                }
                LaunchedEffect(
                    chat.messages.size,
                    if (parentBusy) vm.partial.length else 0,
                    vm.steps.size,
                    vm.details.size,
                    parentBusy,
                ) {
                    if (follow) {
                        list.scrollToItem(chat.messages.size + if (parentBusy) 1 else 0)
                        follow = true
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = list,
                    contentPadding = PaddingValues(vertical = 18.dp, horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(chat.messages) { i, m ->
                        MessageBlock(
                            if (chat.isStudioChat && !m.user) m.copy(files = emptyList()) else m,
                            false,
                            { preview = it },
                            download,
                            { applying = it },
                            {
                                if (current())
                                    chat.messages
                                        .take(i)
                                        .lastOrNull { it.user }
                                        ?.let {
                                            vm.retry(it)
                                            field.requestFocus()
                                        }
                            },
                            allowApply = !chat.isStudioChat,
                            request = chat.messages.getOrNull(i - 1)?.takeIf { it.user },
                            append = if (book.chapter.finalized || vm.busy) null else { body -> appending = body },
                            resume = if (i == chat.messages.lastIndex && m.incomplete && !vm.busy && !m.user && !m.localOnly)
                                { { if (current()) vm.continueReply() } } else null,
                        )
                        if (chat.isStudioChat) StudioMessageResult(vm, book, m, open)
                    }
                    if (parentBusy)
                        item {
                            MessageBlock(
                                Message(false, vm.partial, vm.steps, details = vm.details),
                                true,
                                {},
                                {},
                                {},
                                {},
                                allowApply = !chat.isStudioChat,
                                request = chat.messages.lastOrNull()?.takeIf { it.user },
                            )
                        }
                    item { Spacer(Modifier.height(1.dp)) }
                }
            }
        }
        if (parentBusy && vm.resuming) Secondary("正在从断点继续…")
        if (!chat.isStudioChat && chat.chapterIds.isNotEmpty())
            LinkedChapterBar(vm) {
                focus.clearFocus()
                show("chapterContext")
            }
        if (vm.talkingTo != null) TextButton({ childId = vm.talkingTo }) { Text("子代理正在回复 · 查看对话") }
        TaskStrip(chat.tasks, parentBusy)
        Composer(vm, field, { show("tools") }, { open(Page.Models) })
    }
    var pendingSave by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    report?.let { text ->
        ReportChecklist(book.chapter, text, { report = null }) { instruction ->
            report = null
            if (current()) {
                vm.ask(instruction)
                field.requestFocus()
            }
        }
    }
    var comparing by remember { mutableStateOf<String?>(null) }
    comparing?.let { answer ->
        Review(
            book,
            answer,
            "",
            {
                comparing = null
                if (current()) {
                    vm.applyGenerated(it)
                    open(Page.Editor)
                }
            },
            { comparing = null },
        )
    }
    applying?.let { text ->
        EditorDialog("写入《${book.title}》", { applying = null }) {
            Text(
                text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = c.onSurfaceVariant,
                fontFamily = LocalWritingFont.current,
            )
            HorizontalDivider()
            if (book.chapter.finalized) Text("本章已定稿，重新打开修改后才能改动正文。", style = MaterialTheme.typography.bodySmall)
            Text("当前章节：${book.chapter.title}", style = MaterialTheme.typography.bodySmall)
            if (book.autoMemory)
                Text(
                    "正文写入后将发送该章提取故事记忆，可能计费。可在创意工坊关闭。",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                )
            ToolGrid(columns = 3) {
                if (!book.chapter.finalized) {
                    tile(InkIcon.ListChecks, "勾选审稿意见", "按所选建议修订《${book.chapter.title}》") {
                        applying = null
                        report = text
                    }
                    tile(InkIcon.Columns2, "逐段对照", "与《${book.chapter.title}》全文比较，逐段选用") {
                        applying = null
                        comparing = text
                    }
                }
                listOf(
                        "新建章节" to InkIcon.FilePlus2,
                        "加入资料" to InkIcon.FolderOpen,
                        "保存摘要" to InkIcon.TextAlignStart,
                        "保存设定" to InkIcon.Settings,
                        "保存架构" to InkIcon.Workflow,
                        "保存情节" to InkIcon.NotebookText,
                        "保存蓝图" to InkIcon.Map,
                    )
                    .forEach { (mode, icon) ->
                        tile(
                            icon,
                            mode,
                            when (mode) {
                                "保存摘要" -> "替换本章原摘要"
                                "保存架构" -> "替换全书大纲"
                                "保存情节" -> "替换全书情节"
                                "保存蓝图" -> "写入当前章：${book.chapter.title}"
                                else -> ""
                            },
                        ) {
                            if (mode.startsWith("保存")) pendingSave = mode
                            else {
                                applying = null
                                writeAnswer(text, mode)
                            }
                        }
                    }
            }
        }
        pendingSave?.let { mode ->
            InkAlert(
                onDismissRequest = { pendingSave = null },
                title = { Text("$mode？") },
                text = { Text("本次回复将写入《${book.title}》的${mode.drop(2)}。如有同项内容，可能会被替换。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingSave = null
                            applying = null
                            writeAnswer(text, mode)
                        }
                    ) {
                        Text("确认写入")
                    }
                },
                dismissButton = { TextButton(onClick = { pendingSave = null }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun Welcome(
    open: (Page) -> Unit,
    show: (String) -> Unit,
    missing: Boolean,
    cards: List<WritingCard>,
    access: DraftAccess,
    select: (WritingCard) -> Unit,
) {
    val prompts =
        remember(cards) {
            val suggested = shortcuts.keys.mapNotNull { id -> cards.find { it.id == id } }
            (cards.filterNot { it.id.startsWith("preset-") } + suggested).take(4).map { card ->
                val item = shortcuts[card.id]?.takeIf { defaultPrompts().contains(card) }
                Suggestion(card, item?.first ?: "绑定提示词", item?.second ?: InkIcon.MessageCircle)
            }
        }
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val narrow = maxWidth < 274.dp || LocalDensity.current.fontScale > 1.25f
        Column(
            Modifier.widthIn(max = 480.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "见字如面",
                fontWeight = FontWeight.Medium,
                fontSize = 32.sp,
                lineHeight = 44.sp,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = { show("context") }) {
                Icon(InkIcon.ShieldCheck, null, Modifier.size(15.dp))
                Text("  DSH · ${access.label}  ", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                Icon(InkIcon.ChevronRight, null, Modifier.size(15.dp))
            }
            Spacer(Modifier.height(10.dp))
            prompts.chunked(if (narrow) 1 else 2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp).height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { p ->
                        Row(
                            Modifier.weight(1f)
                                .fillMaxHeight()
                                .heightIn(min = 62.dp)
                                .clip(NoteShape)
                                .background(LocalMist.current.card.copy(alpha = .055f))
                                .border(.75.dp, c.outline.copy(.42f), NoteShape)
                                .clickable(role = Role.Button) { select(p.card) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(p.icon, null, Modifier.size(19.dp), c.primary)
                            Column {
                                Text(
                                    p.card.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(p.hint, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (missing)
                TextButton(onClick = { open(Page.Models) }) {
                    Text("设置模型与 API Key", style = MaterialTheme.typography.labelMedium)
                    Icon(InkIcon.ChevronRight, null, Modifier.size(16.dp))
                }
        }
    }
}

@Composable
private fun MessageBlock(
    message: Message,
    pending: Boolean,
    preview: (ChatFile) -> Unit,
    download: (ChatFile) -> Unit,
    apply: (String) -> Unit,
    retry: () -> Unit,
    allowApply: Boolean,
    request: Message?,
    append: ((String) -> Unit)? = null,
    resume: (() -> Unit)? = null,
) {
    val canWrite = !message.user && allowApply && !message.localOnly
    val sections =
        remember(message.text, request, canWrite, pending) {
            if (canWrite) manuscriptSections(message.text, request, streaming = pending) else listOf(ReplySection(message.text))
        }
    val reply = remember(sections) { sections.joinToString("\n\n") { it.plain } }
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (message.user) Alignment.End else Alignment.Start) {
        val groups = remember(message.details) { message.details.withIndex().groupBy { it.value.position } }
        for (i in 0..message.steps.size) {
            groups[i]?.forEach { (index, d) ->
                key(index) { AgentDisclosure(d.label, d.details, d.change) }
            }
            if (i < message.steps.size) ToolStep(message.steps[i])
        }
        if (pending && message.text.isBlank()) InkProgress(Modifier.width(80.dp).padding(top = 10.dp))
        if (message.user && message.contextIds.isNotEmpty()) {
            Text(
                "本轮参考 ${message.contextIds.size} 章",
                Modifier.padding(bottom = 4.dp),
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        message.cardLabels.forEach { label ->
            CardTag(label)
        }
        if (message.user && message.text.isNotBlank()) {
            SelectionContainer {
                Text(
                    message.text,
                    Modifier.widthIn(max = 500.dp)
                        .background(LocalMist.current.bubble, MaterialTheme.shapes.large)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    color = c.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        } else if (!message.user) {
            sections.forEach { section ->
                if (section.manuscript) ManuscriptReply(section, if (pending || message.incomplete) null else append)
                else if (section.text.isNotBlank()) SelectionContainer { RichReply(section.text, message.incomplete) }
            }
        }
        message.files.forEach { file ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(vertical = 5.dp)
                    .mistPane()
                    .clickable { preview(file) }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(InkIcon.FileText, null, Modifier.size(23.dp), c.primary)
                Column(Modifier.weight(1f)) {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Secondary((if (message.user) "附件" else "生成文件") + " · ${file.summary} · 点按查看")
                }
                if (file.canSave)
                    IconButton({ download(file) }) { Icon(InkIcon.Download, "保存 ${file.name}", tint = c.primary) }
            }
        }
        if (!message.user && !pending && message.incomplete && message.interruption.isNotBlank())
            Text(message.interruption, color = c.error, style = MaterialTheme.typography.bodySmall)
        if (!message.user && !pending)
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { context.copyPlainText(reply, "已复制回复") }, enabled = reply.isNotEmpty()) {
                    Icon(InkIcon.Copy, "复制回复", Modifier.size(19.dp))
                }
                if (reply.isNotBlank() && reply.length <= 120000 && '\u0000' !in reply) {
                    IconButton({ download(ChatFile("写作回复.md", reply)) }) {
                        Icon(InkIcon.Download, "另存回复为 Markdown", Modifier.size(19.dp))
                    }
                }
                IconButton(onClick = retry) { Icon(InkIcon.RefreshCw, "重新编辑问题", Modifier.size(20.dp)) }
                if (message.localOnly) Secondary("本机操作")
                else if (canWrite && !message.incomplete && reply.isNotBlank())
                    TextButton(onClick = { apply(reply) }) {
                        Icon(InkIcon.FilePlus2, null, Modifier.size(19.dp))
                        Text(" 写入作品")
                    }
                else if (resume != null) Button(
                    onClick = resume,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = c.onError),
                ) { Text("继续") }
                else if (message.incomplete) Text("未完成", color = c.error, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                if (sections.none { it.manuscript })
                    Text("${reply.length} 字", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
    }
}
