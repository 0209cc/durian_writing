package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
internal fun BookFlow(vm: Notebook, back: () -> Unit, openBook: () -> Unit, settings: () -> Unit) {
    val session = viewModel<BookFlowSession>()
    val focus = LocalFocusManager.current
    var history by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<BookFlowDraft?>(null) }
    var adjust by remember { mutableStateOf<FlowPart?>(null) }
    val leave = {
        session.pause()
        back()
    }
    BackHandler(onBack = leave)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.pause() }
    DisposableEffect(session) { onDispose { session.pause() } }
    val d = session.drafts.firstOrNull()
    LaunchedEffect(d?.id, vm.library, session.running) {
        if (d != null && !session.running) {
            val updated = d.reconcile(vm.library)
            if (updated != d) session.change(updated)
        }
    }
    val c = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 700.dp).fillMaxSize().padding(horizontal = 14.dp)) {
        PaperHeader(
            Modifier.padding(vertical = 8.dp),
            leading = { MistIcon(InkIcon.ArrowLeft, "返回", click = leave) },
            actions = {
                MistIcon(InkIcon.History, "工作流草稿", d != null && !session.running) {
                    focus.clearFocus()
                    history = true
                }
                MistIcon(InkIcon.Settings, "文本模型设置", !session.running, settings)
            },
        ) {
            Text("创作工作流", style = MaterialTheme.typography.titleLarge)
        }
        if (d == null) {
            if (session.readError) {
                FlowHint("无法读取草稿，为避免覆盖，已停止保存。", true)
                LineButton(session::load) { Text("重新读取") }
            } else InkProgress(Modifier.fillMaxWidth())
            return@Column
        }
        val stage = d.stage
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            FlowStage.entries.forEach { step ->
                Box(
                    Modifier.weight(1f)
                        .height(4.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(if (step.ordinal <= stage.ordinal) c.primary else c.outlineVariant)
                )
            }
        }
        if (session.saveError) TextButton(session::retrySave) { Text("草稿保存失败，点此重试", color = c.error) }
        if (session.error.isNotBlank()) FlowHint(session.error, true)
        if (session.running) {
            LaunchedEffect(Unit) { focus.clearFocus() }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FlowHeading(d.name)
                InkProgress(Modifier.fillMaxWidth())
                Text(session.status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = c.primary)
                LineButton(session::pause, Modifier.fillMaxWidth()) { Text("暂停生成") }
                FlowHint("离开页面会暂停任务。已完成的步骤会保留，正在生成的部分需要重新请求。")
            }
            return@Column
        }
        key(d.id, stage, d.target, d.proposal?.part) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${stage.ordinal + 1} / ${FlowStage.entries.size}   ${stage.label}",
                        Modifier.weight(1f).semantics { heading() },
                        color = c.primary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(settings, Modifier.widthIn(max = 196.dp)) {
                        Text(
                            vm.models.option.title.ifBlank { "选择文本模型" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(InkIcon.ChevronDown, null, Modifier.size(16.dp))
                    }
                }
                if (d.paused.isNotBlank() && session.error.isBlank()) FlowHint(d.paused)
                val candidate = d.proposal
                if (candidate != null) {
                    FlowCandidate(d, candidate, session)
                } else
                    when (stage) {
                        FlowStage.Idea -> {
                            FlowHeading("故事从哪里开始？")
                            FlowField(d[FlowPart.Idea], "故事灵感", "谁想要什么，又有什么挡住了他？", 5) {
                                session.change(d.edit(FlowPart.Idea, it))
                            }
                            TextButton({
                                if (d[FlowPart.Idea].isBlank()) session.one(vm, FlowPart.Idea)
                                else adjust = FlowPart.Idea
                            }) {
                                Icon(InkIcon.Sparkles, null, Modifier.size(18.dp))
                                Text(if (d[FlowPart.Idea].isBlank()) "  帮我想一个故事" else "  展开这个想法")
                            }
                            FlowHeading("写作方式")
                            FlowChoice(d.continuous, "逐章确认", "连续写作") { session.change(d.copy(continuous = it)) }
                            FlowHint(if (d.continuous) "建书后可连续生成并自动写入空章。开始前会再次确认。" else "先看细纲和正文，满意后再写入书库。")
                            FlowHint("草稿保存在本机。使用生成或调整时，相关素材会发送给当前文本模型，可能产生费用。")
                        }
                        FlowStage.Options -> FlowOptions(d, session) { session.one(vm, FlowPart.Style) }
                        FlowStage.Outline,
                        FlowStage.Setting -> {
                            val outline = stage == FlowStage.Outline
                            val parts = if (outline) outlineParts else settingParts
                            FlowHeading(if (outline) "确定故事走向" else "补齐故事里的细节")
                            FlowHint(
                                if (outline) "总纲必填。可手写或用模型补全，开篇先规划 ${d.opening} 章。"
                                else "设定可以留空，建书后也能在作品里补充。每行一项，人物和场景用「名称｜描述」。"
                            )
                            val count = parts.count { d[it].isBlank() }
                            if (count > 0)
                                LineButton({ session.fill(vm, parts) }, Modifier.fillMaxWidth()) {
                                    Text(if (d.paused.isBlank()) "生成空白项（$count）" else "继续补全（$count）")
                                }
                            parts.forEach { part ->
                                FlowEditor(d, part, session, vm) { adjust = part }
                            }
                        }
                        FlowStage.Build -> {
                            FlowHeading("确认新书")
                            FlowField(d[FlowPart.Title], "书名", "给新书取名") { session.change(d.edit(FlowPart.Title, it)) }
                            TextButton({
                                if (d[FlowPart.Title].isBlank()) session.one(vm, FlowPart.Title)
                                else adjust = FlowPart.Title
                            }) {
                                Text("拟个书名")
                            }
                            FlowHint("${d.length} 章 · 每章约 ${d.words} 字 · ${if (d.continuous) "连续写作" else "逐章确认"}")
                            if (vm.library.books.any { it.title == d.name }) FlowHint("书库里有同名作品。将另建一本，不改动原书。")
                            FlowHint("创建后可在作品中修改总纲、章节蓝图、人物、知识与伏笔。生成正文需要另行启动。")
                            (outlineParts + settingParts + FlowPart.Rules)
                                .filter { d[it].isNotBlank() }
                                .forEach { part ->
                                    HorizontalDivider(color = c.outlineVariant)
                                    FlowHeading(part.label)
                                    SelectionContainer {
                                        Text(
                                            d[part],
                                            Modifier.padding(horizontal = 6.dp),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                        }
                        FlowStage.Write -> FlowWriting(vm, d, session, openBook) { adjust = it }
                    }
                if (stage != FlowStage.Write && candidate == null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (stage != FlowStage.Idea)
                            LineButton({
                                session.change(d.copy(stage = FlowStage.entries[stage.ordinal - 1], paused = ""))
                            }) {
                                Text("上一步")
                            }
                        val next = FlowStage.entries[stage.ordinal + 1]
                        val allow =
                            when (stage) {
                                FlowStage.Idea -> d[FlowPart.Idea].isNotBlank()
                                FlowStage.Options -> d.valid
                                FlowStage.Outline -> d[FlowPart.Arc].isNotBlank()
                                FlowStage.Build -> d.canBuild
                                else -> true
                            }
                        InkButton(
                            {
                                focus.clearFocus()
                                if (stage == FlowStage.Build) session.create(vm)
                                else session.change(d.copy(stage = next, paused = ""))
                            },
                            Modifier.weight(1f),
                            enabled = allow,
                        ) {
                            Text(if (stage == FlowStage.Build) "创建新书" else "下一步 · ${next.label}")
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    if (history)
        PaperSheet("工作流草稿", { history = false }) {
            CreateButton(
                "新建工作流",
                {
                    if (session.draft.copy(id = "") != BookFlowDraft(id = ""))
                        session.choose(BookFlowDraft(), vm.library)
                    history = false
                },
                Modifier.fillMaxWidth(),
            )
            session.drafts.forEach { row ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f)
                            .clickable {
                                session.choose(row, vm.library)
                                history = false
                            }
                            .padding(10.dp)
                    ) {
                        Text(row.bookIn(vm.library)?.title ?: row.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${row.stage.label}${if (row.id == d?.id) " · 当前" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.primary,
                        )
                    }
                    TextButton({ remove = row }) { Text("删除", color = c.error) }
                }
            }
        }
    remove?.let { row ->
        FlowConfirm("删除工作流草稿？", "将删除「${row.name}」的未写入内容。书库中的作品不受影响。", "删除草稿", { remove = null }) {
            session.remove(row.id, vm.library)
            remove = null
            history = false
        }
    }
    adjust?.let { part ->
        if (d != null)
            PaperSheet("调整${part.label}", { adjust = null }) {
                FlowHint("生成后可以对照原稿，采纳前不会替换。")
                FlowField(d.instruction, "调整意见", "例如：让人物的选择更难，保留原结局", 3) { session.change(d.copy(instruction = it)) }
                InkButton(
                    {
                        session.one(vm, part, d.instruction.ifBlank { "换一种表达和构思，给出另一版" })
                        adjust = null
                    },
                    Modifier.fillMaxWidth(),
                ) {
                    Text("生成候选")
                }
            }
    }
}

@Composable
private fun FlowOptions(d: BookFlowDraft, s: BookFlowSession, generateStyle: () -> Unit) {
    FlowHeading("篇幅与视角")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 252.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        val numbers: @Composable (Modifier) -> Unit = { field ->
            PaperField(
                d.length,
                { s.change(d.copy(length = it)) },
                field,
                label = { Text("章数") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = d.size == null,
            )
            PaperField(
                d.words,
                { s.change(d.copy(words = it)) },
                field,
                label = { Text("每章字数") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = d.budget == null,
            )
        }
        if (stacked) Column(verticalArrangement = PaperSpace.fields) { numbers(Modifier.fillMaxWidth()) }
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.fields) { numbers(Modifier.weight(1f)) }
    }
    FlowHint(
        if (d.valid) "预计约 ${(d.size ?: 0) * (d.budget ?: 0)} 字。实际字数取决于模型输出。" else "章数为 1 至 300，每章 300 至 10000 字。",
        !d.valid,
    )
    FlowChoice(d.voice == "第三人称", "第一人称", "第三人称") { s.change(d.copy(voice = if (it) "第三人称" else "第一人称")) }
    FlowHeading("创作方向 · 选填")
    FlowField(d.genre, "题材", "例如：近未来悬疑") { s.change(d.copy(genre = it)) }
    PublishingMenu(d.platform) { s.change(d.selectPlatform(it)) }
    FlowField(d.style, "文风", "选择平台获取推荐，也可直接填写", 3) { s.change(d.edit(FlowPart.Style, it)) }
    val platform = PublishingPlatform.match(d.platform)
    var useModel by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (platform != null && !d.automaticStyle) {
            TextButton({ s.change(d.copy(style = platform.suggestion, automaticStyle = true)) }) { Text("恢复平台推荐") }
        } else if (platform != null) {
            Text(
                "随平台更新",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton({ useModel = true }) {
            Icon(InkIcon.Sparkles, null, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("生成文风")
        }
    }
    if (useModel)
        FlowConfirm(
            "生成文风候选？",
            "将发送平台、题材和故事素材给当前文本模型，可能产生费用。采纳前不会替换现有文风。",
            "生成候选",
            { useModel = false },
        ) {
            useModel = false
            generateStyle()
        }
    FlowField(d.lead, "主角", "姓名、身份与动机") { s.change(d.copy(lead = it)) }
    FlowField(d.audience, "目标读者", "希望写给谁看？") { s.change(d.copy(audience = it)) }
    FlowField(d[FlowPart.Rules], "写作要求", "叙事节奏、措辞偏好、禁用情节等", 3) { s.change(d.edit(FlowPart.Rules, it)) }
    FlowProof(d, s)
}

@Composable
private fun FlowWriting(
    vm: Notebook,
    d: BookFlowDraft,
    s: BookFlowSession,
    openBook: () -> Unit,
    adjust: (FlowPart) -> Unit,
) {
    var batch by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val book = d.bookIn(vm.library)
    FlowHeading(book?.title ?: d.name)
    if (book != null) {
        val owned = d.owned(book)
        val remaining = d.pending(book)
        val count = owned.count { it.body.isNotEmpty() }
        FlowHint("已有正文 $count 章 · 可写 ${remaining.size} 章。跳过已有正文、定稿、删除及手动新增的章节。")
        LineButton(
            {
                d.bookIn(vm.library)?.let { current ->
                    vm.save(vm.library.select(current), now = true)
                    openBook()
                }
            },
            Modifier.fillMaxWidth(),
        ) {
            Text("打开作品目录")
        }
        val chapter = remaining.firstOrNull()
        if (chapter?.id != d.target && d.hasWork) {
            FlowHint("原章节已变动，草稿不能写入其他章节。请先复制需要保留的文字，或到目录恢复原章。", true)
            LineButton({ discard = true }) { Text("放弃本章草稿") }
            if (discard)
                FlowConfirm("放弃本章草稿？", "未写入的细纲、正文与校读意见将被丢弃。", "放弃", { discard = false }) {
                    s.change(d.forChapter(null).reconcile(vm.library))
                    discard = false
                }
        } else if (chapter == null) {
            FlowHeading("没有待写的空章")
            FlowHint("可以到作品目录继续编辑，或从右上角的草稿列表新建工作流。")
            return
        } else if (chapter.id == d.target) {
            FlowHeading(chapter.title)
            if (chapter.plan.isNotBlank()) FlowHint(chapter.plan)
            FlowChoice(d.continuous, "逐章确认", "连续写作") { s.change(d.copy(continuous = it)) }
            FlowProof(d, s)
            FlowHint("细纲、正文和校读会引用全书有效记忆，含后文记忆。超长记忆会分批阅读，可能多次计费。")
            val hasBody = d[FlowPart.Body].isNotBlank()
            if (!hasBody || d.proof && d[FlowPart.Check].isBlank()) {
                InkButton({ s.write(vm, false) }, Modifier.fillMaxWidth()) {
                    Text(
                        when {
                            hasBody -> "校读本章"
                            d[FlowPart.Beats].isNotBlank() -> "继续生成正文"
                            else -> "生成本章草稿"
                        }
                    )
                }
            }
            if (d.continuous) {
                LineButton({ batch = true }, Modifier.fillMaxWidth()) { Text("连续写入 ${remaining.size} 章") }
                if (batch)
                    FlowConfirm(
                        "开始连续写作？",
                        "将按顺序补齐细纲和正文，自动写入 ${remaining.size} 个空章，包括当前草稿。${if (d.proof) "发现校读问题会暂停。" else "不进行校读。"}${if (book.autoMemory) "写入后提取故事记忆。" else ""}每章通常请求模型 ${(if (d.proof) 3 else 2) + (if (book.autoMemory) 1 else 0)} 次，超长正文或全书记忆会增加分批调用和费用。",
                        "开始写作",
                        { batch = false },
                    ) {
                        batch = false
                        s.write(vm, true)
                    }
            }
            for (part in chapterParts) {
                if (part == FlowPart.Check) {
                    if (d[part].isNotBlank()) {
                        FlowHeading("校读意见")
                        SelectionContainer { Text(d[part], Modifier.padding(horizontal = 6.dp)) }
                        if (d[part] != "通过") TextButton({ s.one(vm, FlowPart.Body, d[part]) }) { Text("按意见生成修改稿") }
                    }
                } else FlowEditor(d, part, s, vm) { adjust(part) }
            }
            if (hasBody && book.autoMemory) FlowHint("写入后将调用一次模型提取本章记忆，可能计费。可在创意工坊的故事记忆中关闭。")
            if (hasBody)
                InkButton({ s.publish(vm) }, Modifier.fillMaxWidth()) {
                    Text("确认写入本章 · ${d[FlowPart.Body].editorCount()} 字")
                }
            return
        }
    } else FlowHint("原书不在书库中，请先检查回收站。不会改写其他作品。", true)
    chapterParts
        .filter { d[it].isNotEmpty() }
        .forEach { part ->
            FlowHeading(part.label)
            SelectionContainer { Text(d[part]) }
        }
    if (book == null && d.lastBody.isNotBlank()) {
        FlowHeading("上次写入的正文")
        SelectionContainer { Text(d.lastBody) }
    }
}

@Composable
private fun FlowEditor(d: BookFlowDraft, part: FlowPart, s: BookFlowSession, vm: Notebook, adjust: () -> Unit) {
    val blank = d[part].isBlank()
    val hint =
        when (part) {
            FlowPart.Plans -> "每行一章：章名｜事件与转折"
            FlowPart.Cast -> "每行一人：姓名｜人物档案"
            FlowPart.World -> "每行一项：场景名｜场景设定"
            FlowPart.Threads -> "每行一条伏笔或支线"
            else -> "输入${part.label}，也可以让模型生成"
        }
    FlowField(d[part], part.label, hint, if (part == FlowPart.Body) 8 else 3) { s.change(d.edit(part, it)) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = PaperSpace.actions) {
        TextButton({ if (blank) s.one(vm, part) else adjust() }) {
            Icon(InkIcon.Sparkles, null, Modifier.size(16.dp))
            Text(if (blank) "  生成${part.label}" else "  调整${part.label}")
        }
    }
}

@Composable
private fun FlowCandidate(d: BookFlowDraft, candidate: FlowProposal, session: BookFlowSession) {
    FlowHeading("${candidate.part.label} · 新候选")
    if (d[candidate.part].isNotBlank()) {
        FlowHint("原稿")
        SelectionContainer { Text(d[candidate.part], Modifier.padding(horizontal = 6.dp)) }
    }
    FlowField(candidate.text, "修改稿", "可直接编辑候选内容", 6) { session.change(d.copy(proposal = candidate.copy(text = it))) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LineButton({ session.change(d.copy(proposal = null, instruction = "")) }, Modifier.weight(1f)) { Text("保留原稿") }
        InkButton({ session.change(d.applyProposal()) }, Modifier.weight(1f), enabled = candidate.text.isNotBlank()) {
            Text("采纳修改")
        }
    }
}

@Composable
private fun FlowField(value: String, title: String, hint: String, lines: Int = 1, change: (String) -> Unit) {
    PaperField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(title) },
        placeholder = { Text(hint) },
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else 15,
    )
}

@Composable
private fun FlowHeading(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun FlowHint(text: String, error: Boolean = false) {
    Text(
        text,
        Modifier.padding(horizontal = 6.dp).semantics { if (error) liveRegion = LiveRegionMode.Polite },
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun FlowChoice(second: Boolean, firstLabel: String, secondLabel: String, change: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).selectableGroup()) {
        listOf(firstLabel, secondLabel).forEachIndexed { i, title ->
            val selected = (i == 1) == second
            Box(
                Modifier.weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .selectable(selected, role = Role.RadioButton) { change(i == 1) }
                    .heightIn(min = 48.dp)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(title, color = if (selected) c.tertiary else c.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun FlowProof(d: BookFlowDraft, s: BookFlowSession) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(d.proof, role = Role.Switch) { s.change(d.copy(proof = it)) }
            .heightIn(min = 52.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("生成后校读（每章多一次请求）", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(d.proof, null)
    }
}

@Composable
private fun FlowConfirm(title: String, message: String, confirm: String, cancel: () -> Unit, accept: () -> Unit) {
    InkAlert(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { Text(message) },
        dismissButton = { TextButton(cancel) { Text("取消") } },
        confirmButton = { TextButton(accept) { Text(confirm) } },
    )
}
