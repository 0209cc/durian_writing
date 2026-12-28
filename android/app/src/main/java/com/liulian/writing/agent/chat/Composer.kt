package com.liulian.writing

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CardTag(label: String, remove: (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    val target =
        if (remove == null) Modifier.padding(bottom = 4.dp)
        else Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "移除$label", onClick = remove)
    Box(target, contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.background(c.primary.copy(alpha = .055f), CircleShape)
                .border(1.dp, c.outline, CircleShape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(InkIcon.Bookmark, null, Modifier.size(13.dp), c.tertiary)
            Text(
                label,
                Modifier.widthIn(max = 158.dp),
                color = c.onSurface,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (remove != null) Icon(InkIcon.X, null, Modifier.size(14.dp), c.onSurfaceVariant)
        }
    }
}

internal data class SendReview(
    val snapshot: Book,
    val batches: Int,
    val coverage: MemoryCoverage?,
    val later: Boolean,
) {
    val needsConfirmation get() = batches > 0 || later || (coverage?.missing ?: 0) > 0
}

private fun Route.sendTarget() = "发送给 ${runCatching { url().host }.getOrDefault("模型接口")} · $model"

internal fun Route.attachmentNotice(files: List<ChatFile>): String {
    if (files.isEmpty()) return ""
    if (key.isBlank() || model.isBlank()) return "请先设置接收附件的模型"
    if (!accepts(files)) return "当前模型仅接收文本，请切换图文模型或移除视觉附件"
    val limit = files.framesPerFile()
    val scopes = files.map { file ->
        when {
            file.visual && !file.canSave -> "缺原件，仅文件信息"
            file.kind == "image" -> "缩放图片（动图仅首帧）"
            file.kind == "video" -> "视频最多抽 $limit 帧，不含音频"
            file.kind == "pdf" -> "PDF 前 $limit 页内的缩略图"
            file.kind == "document" -> "文档提取片段"
            file.kind == "excerpt" -> "截断文本"
            file.kind == "binary" -> "仅文件信息"
            else -> "文本"
        }
    }
    return "本轮${sendTarget()}\n文件名 · ${scopes.distinct().joinToString("、")} · 原件留在本机"
}

internal fun Book.sendReview(prompt: String, limit: Int): SendReview {
    val plan = readingPlan(prompt, limit)
    val memory = memoryForTurn(prompt)
    val batches = if (memory != null && memory.cost > turnMemoryBudget(prompt, limit)) {
        val extra = memory.overflow(limit)
        splitArticle(extra.text, extra.chunkSize).size
    } else 0
    return SendReview(
        this,
        batches + if (plan.active) splitArticle(plan.text, plan.chunkSize).size else 0,
        if (memory != null) memoryCoverage() else null,
        laterMemoryIds(prompt).isNotEmpty(),
    )
}

@Composable
internal fun Composer(vm: Notebook, field: FocusRequester, tools: () -> Unit, settings: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val book = vm.book
    val chat = book.chat
    val focus = LocalFocusManager.current
    var dictatingFor by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val speech =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (
                result.resultCode == Activity.RESULT_OK &&
                    !text.isNullOrBlank() &&
                    dictatingFor == listOf(vm.book.id, vm.book.chat.id)
            ) {
                vm.draft(vm.book.chat.draft + text)
                field.requestFocus()
            }
            dictatingFor = null
        }
    fun dictate() {
        dictatingFor = listOf(book.id, chat.id)
        val request =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "说出写作指令，识别后可编辑")
        try {
            speech.launch(request)
            return
        } catch (_: ActivityNotFoundException) {
            vm.notify("当前设备没有语音识别服务，请用键盘输入")
        } catch (_: SecurityException) {
            vm.notify("系统未允许语音输入，请检查语音服务")
        }
        dictatingFor = null
        field.requestFocus()
    }
    val route = vm.route
    // 目标、对话或附件变化后，旧的发送检查不再有效。
    val cards = vm.boundCards
    val scope = rememberCoroutineScope()
    // 提取完成时 book 会变，等待中的协程和确认框不能跟着旧 book 一起被丢弃。
    var pending by remember { mutableStateOf<Job?>(null) }
    var review by remember(book.id, chat.id, cards, route) { mutableStateOf<SendReview?>(null) }
    val checking = pending != null
    if (review != null && review?.snapshot != book) SideEffect { review = null }
    fun stillCurrent() = book == vm.book && cards == vm.boundCards && route == vm.route && !vm.importing && !vm.busy
    fun prepareSend() {
        if (checking) return
        if (!route.accepts(chat.files)) return vm.notify("当前模型仅接收文本，请切换图文模型或移除图片、视频和 PDF。")
        pending = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val prompt = chat.requestText(cards)
                if (prompt == "继续" && chat.files.isEmpty() && chat.cardIds.isEmpty() && chat.messages.lastOrNull()?.incomplete == true) {
                    if (stillCurrent()) vm.continueReply(clearDraft = true)
                    return@launch
                }
                val whole = !chat.isStudioChat && prompt.authorRequest().usesWholeBook()
                // 等通读或自动提取落盘后，再核对后文章节、估算批次。期间不能悄悄改用另一份草稿。
                if (whole) vm.memories.awaitAll(book)
                val ready = if (whole) book.withLatestMemories(vm.library) else book
                val check = withContext(Dispatchers.Default) { ready.sendReview(prompt, route.contextLimit) }
                if (ready != vm.book || cards != vm.boundCards || route != vm.route || vm.importing || vm.busy) {
                    vm.notify("书稿或发送内容已变化，请重新发送")
                    return@launch
                }
                if (check.needsConfirmation) review = check
                else vm.send(check.snapshot.chat.files)
            } catch (e: ContextTooLarge) {
                vm.notify(e.message.orEmpty())
            } finally {
                pending = null
            }
        }
        pending?.start()
    }
    review?.takeIf { it.snapshot == book }?.let { check ->
        val batches = check.batches
        InkAlert(
            onDismissRequest = { review = null },
            title = { Text(if (batches > 0) "确认分批阅读" else "确认发送全书记忆") },
            text = {
                Column(verticalArrangement = PaperSpace.fields) {
                    Text(route.sendTarget(), color = c.onSurface)
                    check.coverage?.let { coverage ->
                        Text("全书记忆覆盖 ${coverage.covered} / ${coverage.written} 章（不计空章）")
                        if (coverage.missing > 0)
                            Text("${coverage.missing} 章尚未提取或正文已修改。本轮只用有效记录；如需补齐，请先到故事记忆通读全书。")
                        if (check.later) Text("包含后文记忆，不附加未关联的后文原稿。")
                    }
                    chat.files.forEach { file ->
                        Column {
                            Text(file.name, style = MaterialTheme.typography.titleSmall, color = c.onSurface)
                            Text(file.summary)
                        }
                    }
                    if (chat.files.any { it.visual && it.canSave }) Text("需支持看图的模型。每轮最多 8 张缩略图或抽样帧，可能遗漏细节并增加费用。")
                    if (batches > 0) Text("首轮阅读 $batches 批，另需汇总和回答。多次调用会增加费用。")
                    if (chat.files.isNotEmpty()) Text("发送文件名及可读内容，工具可能重复发送。原件留在本机，作品备份含提取文本。")
                }
            },
            dismissButton = { TextButton({ review = null }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    review = null
                    if (stillCurrent()) vm.send(chat.files) else vm.notify("对话、模型或附件已变化，请重新确认")
                }) {
                    Text("仅本轮发送")
                }
            },
        )
    }
    val voice = !vm.busy && !chat.hasDraft
    var multiline by remember(chat.id) { mutableStateOf(false) }
    val expanded = multiline && chat.draft.isNotEmpty()
    val m = LocalMist.current
    val shape =
        RoundedCornerShape(if (expanded || chat.cardIds.isNotEmpty() || chat.files.isNotEmpty()) 14.dp else 24.dp)
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.widthIn(max = 620.dp)
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .mistPane(shape, floating = true, fill = m.chrome.copy(alpha = .92f))
            .inkFrame(shape, focused)
    ) {
        Column {
            if (chat.cardIds.isNotEmpty() || chat.files.isNotEmpty()) {
                val scroll = rememberScrollState()
                LaunchedEffect(chat.cardIds, chat.files) { scroll.animateScrollTo(scroll.maxValue) }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(scroll).padding(start = 10.dp, end = 10.dp, top = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    chat.files.forEach { file ->
                        InputChip(
                            selected = true,
                            border = BorderStroke(1.dp, c.outline),
                            onClick = { if (book.sameChat(vm.book)) vm.detach(file) },
                            label = {
                                Text(
                                    file.name,
                                    Modifier.widthIn(max = 158.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = { Icon(InkIcon.FileText, null, Modifier.size(16.dp)) },
                            trailingIcon = {
                                Icon(InkIcon.X, "移除附件 ${file.name}", Modifier.size(16.dp))
                            },
                        )
                    }
                    vm.boundCards.forEach { card ->
                        CardTag("${card.kind.label} · ${card.title}") {
                            if (book.sameChat(vm.book)) vm.unbindCard(card.id)
                        }
                    }
                }
                if (chat.files.isNotEmpty()) {
                    val notice = remember(route, chat.files) { route.attachmentNotice(chat.files) }
                    key(notice) {
                        Text(
                            notice,
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = 80.dp)
                                .verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (route.accepts(chat.files)) c.onSurfaceVariant else c.error,
                        )
                    }
                }
            }
            BoxWithConstraints(Modifier.padding(3.dp)) {
                val compact = maxHeight < 220.dp
                val opened = expanded && !compact
                // 按钮移到底部时仍沿用原来的输入框
                // 单独测量收起时的行宽以免布局在换行和不换行之间反复切换
                val style = ComposerText.copy(color = c.onSurface)
                val density = LocalDensity.current
                val collapsedWidth = with(density) { (maxWidth - 110.dp).roundToPx().coerceAtLeast(1) }
                val measure = androidx.compose.ui.text.rememberTextMeasurer()
                LaunchedEffect(chat.draft, style, collapsedWidth, density) {
                    multiline =
                        chat.draft.contains('\n') ||
                            measure
                                .measure(
                                    chat.draft.take(256),
                                    style,
                                    maxLines = 1,
                                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = collapsedWidth),
                                )
                                .hasVisualOverflow
                }
                BasicTextField(
                    chat.draft,
                    { if (book.sameChat(vm.book)) vm.draft(it) },
                    Modifier.fillMaxWidth()
                        .align(Alignment.CenterStart)
                        .padding(horizontal = if (opened) 12.dp else 55.dp)
                        .padding(bottom = if (opened) 48.dp else 0.dp)
                        .onFocusChanged { focused = it.isFocused }
                        .focusRequester(field)
                        .semantics { contentDescription = "写作指令" },
                    textStyle = style,
                    cursorBrush = SolidColor(c.tertiary),
                    maxLines = if (compact) 2 else 5,
                    decorationBox = { inner ->
                        Box(
                            Modifier.heightIn(min = 48.dp).padding(vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (chat.draft.isEmpty())
                                Text(
                                    when {
                                        vm.importing -> "正在读取文件…"
                                        chat.files.isEmpty() && chat.cardIds.isEmpty() -> "落笔…"
                                        else -> "补充要求（可选）"
                                    },
                                    style = ComposerText,
                                    color = m.hint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            inner()
                        }
                    },
                )
                IconButton(
                    {
                        focus.clearFocus()
                        tools()
                    },
                    Modifier.align(Alignment.BottomStart).size(48.dp),
                ) {
                    Icon(InkIcon.Plus, "更多创作工具", Modifier.size(36.dp).padding(6.dp), c.onSurface)
                }
                if (opened)
                    Text(
                        "${chat.draft.length} 字",
                        Modifier.align(Alignment.BottomStart).padding(start = 60.dp, bottom = 15.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                    )
                IconButton(
                    {
                        focus.clearFocus()
                        when {
                            !book.sameChat(vm.book) -> Unit
                            checking -> pending?.cancel()
                            vm.busy -> vm.stop()
                            voice -> dictate()
                            vm.route.key.isBlank() -> settings()
                            vm.importing -> vm.notify("文件读取中，请稍候")
                            chat.isStudioChat -> vm.send()
                            else -> prepareSend()
                        }
                    },
                    Modifier.align(Alignment.BottomEnd).size(48.dp),
                ) {
                    if (checking) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            Icon(InkIcon.Square, "取消等待记忆与附件核对", Modifier.size(12.dp))
                        }
                        return@IconButton
                    }
                    val icon =
                        when {
                            vm.busy -> InkIcon.Square
                            voice -> InkIcon.Mic
                            else -> InkIcon.ArrowUp
                        }
                    val action =
                        when {
                            vm.busy -> "停止生成"
                            voice -> "语音输入"
                            else -> "发送"
                        }
                    Icon(icon, action, Modifier.size(24.dp), if (voice) c.onSurface else c.tertiary)
                }
            }
        }
    }
}
