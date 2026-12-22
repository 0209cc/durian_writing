package com.liulian.writing

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.*

// Retain paid work and draft notes across rotation, never put manuscripts in saved instance state.
internal class StudySession : ViewModel() {
    var shelf by mutableStateOf(false)
    var source by mutableStateOf(StudySource.Gutenberg)
    var query by mutableStateOf("")
    var results by mutableStateOf(emptyList<StudyHit>())
    var target by mutableStateOf<Book?>(null)
    var from by mutableStateOf("1")
    var to by mutableStateOf("1")
    var plan by mutableStateOf<StudyPlan?>(null)
    var confirm by mutableStateOf<Pair<StudyPlan, Route>?>(null)
    val notes = mutableStateListOf<StudyPart>()
    var done by mutableIntStateOf(0)
    var status by mutableStateOf("")
    var task by mutableStateOf<Job?>(null)
    var report by mutableStateOf<Book?>(null)
    var exporting: Book? = null
    var sourceCredit = ""
    var error by mutableStateOf("")
    fun select(book: Book?, downloaded: Boolean = false) {
        sourceCredit = if (downloaded) book?.notes.orEmpty() else ""
        target = book; from = "1"; to = "1"; error = ""; status = ""
        resetNotes()
    }
    fun resetNotes() {
        plan = null; report = null; done = 0; notes.clear(); status = ""; error = ""
    }
    fun work(label: String, block: suspend () -> Unit) {
        if (task != null) return
        status = label; error = ""
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (_: CancellationException) { error = "已取消，已完成的批次仍可保存" }
            catch (e: StudyError) { error = e.message.orEmpty() }
            catch (_: Exception) { error = "操作失败，请检查网络、文件格式和读写权限后重试" }
            finally { status = ""; task = null }
        }
        task = job; job.start()
    }
    fun search() {
        results = emptyList()
        work("正在检索${source.label}") {
            results = searchStudyBooks(source, query)
            if (results.isEmpty()) error = "未找到作品，试试繁体书名、英文作者名或其他书源"
        }
    }
    fun start(next: StudyPlan, route: Route) {
        resetNotes(); plan = next
        work("准备分章研读") {
            analyzeStudy(next, route, { n, label -> done = n; status = label }, { notes.add(it) })
        }
    }
    fun reportBook(): Book {
        report?.let { return it }
        val p = checkNotNull(plan)
        return StudyReport(p.title, p.scope, p.calls, notes.toList()).toBook(checkNotNull(target)).also { report = it }
    }
}

@Composable
internal fun StudyPage(vm: Notebook, back: () -> Unit) {
    val s = viewModel<StudySession>()
    val resolver = LocalContext.current.applicationContext.contentResolver
    val focus = LocalFocusManager.current
    val busy = s.task != null
    val book = s.target
    val plan = s.plan
    val saved = remember(book) { book?.savedStudy() }
    var discard by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        when {
            busy -> s.task?.cancel()
            plan != null && s.notes.isNotEmpty() && vm.library.books.none { it.id == s.report?.id } -> discard = true
            plan != null -> s.resetNotes()
            book != null -> s.select(null)
            else -> back()
        }
    }
    BackHandler(onBack = leave)
    val local = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) s.work("正在读取本地书") { s.select(resolver.studyLocalBook(uri)) }
    }
    val writer = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val export = s.exporting; s.exporting = null
        if (uri != null && export != null) s.work("正在保存 TXT") {
            withContext(Dispatchers.IO) {
                checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
                    if (export.notes.isNotBlank()) out.appendLine(export.notes).appendLine()
                    out.write(export.txt())
                }
            }
            vm.notify("已保存 TXT")
        }
    }
    fun export(target: Book) {
        s.exporting = target.copy(notes = if (target.id == s.target?.id) s.sourceCredit else "")
        writer.launch(target.title.replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), "_").take(60) + ".txt")
    }
    fun store(target: Book) {
        if (vm.library.books.none { it.id == target.id }) {
            vm.save(vm.library.copy(books = vm.library.books + target), now = true)
            vm.notify("已加入书架，未更改当前作品")
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        HomeHeader(if (plan != null || saved != null) "拆书笔记" else "AI 拆书", leave)
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.status, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2)
                TextButton({ s.task?.cancel() }) { Text("取消") }
            }
            if (plan == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { s.done.toFloat() / plan.calls }, modifier = Modifier.fillMaxWidth())
        }
        if (s.error.isNotBlank()) Text(s.error, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
        key(book?.id, plan != null, s.shelf) {
            val list = rememberLazyListState()
            val scope = rememberCoroutineScope()
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (book == null) {
                    item {
                        StudyTabs(listOf("在线找书", "我的书架"), if (s.shelf) 1 else 0, !busy) { s.shelf = it == 1; s.error = "" }
                        InkRule()
                    }
                    if (!s.shelf) {
                        item {
                            StudyTabs(StudySource.entries.map { it.label }, s.source.ordinal, !busy) {
                                s.source = StudySource.entries[it]; s.results = emptyList(); s.error = ""
                            }
                            StudyHint(s.source.hint)
                            val search = { focus.clearFocus(); s.search() }
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(s.query, { s.query = it.take(80); s.results = emptyList() }, Modifier.weight(1f), enabled = !busy,
                                    label = { Text(if (s.source == StudySource.Wiki) "篇名" else "书名或作者") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (!busy) search() }))
                                Button(search, enabled = !busy && s.query.isNotBlank()) { Text("搜索") }
                            }
                        }
                        item { StudyHint("仅下载在所在地有权使用的作品。下载后先核对目录，不会自动发送给模型。") }
                        items(s.results, key = { it.number }) { hit ->
                            StudyRow(hit.title, hit.detail, "下载", !busy) {
                                s.work("正在核对书源与许可") { s.select(downloadStudyBook(hit) { s.status = it }, downloaded = true) }
                            }
                        }
                    } else {
                        items(vm.library.books.filterNot { it.trash }, key = { it.id }) { b ->
                            StudyRow(b.title, "${b.chapters.size} 章", if (remember(b) { b.savedStudy() != null }) "回看" else "选用", !busy) { s.select(b) }
                        }
                    }
                    item {
                        OutlinedButton({ local.launch(arrayOf("text/*", "application/epub+zip", "application/octet-stream")) }, Modifier.fillMaxWidth(), enabled = !busy) {
                            Text("打开本地书")
                        }
                        StudyHint("支持 UTF-8 TXT、Markdown、无加密 EPUB，正文最多 400 万字符。")
                    }
                } else if (saved != null && plan == null) {
                    item {
                        StudyCover(book, saved.title, saved.scope)
                        StudyCards(saved, vm::notify)
                        OutlinedButton({ export(book) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("保存 TXT") }
                        InkRule()
                    }
                    items(saved.notes.asReversed()) { note ->
                        StudyTitle(note.label)
                        SelectionContainer { Text(note.body, Modifier.padding(vertical = 10.dp)) }
                        HorizontalDivider()
                    }
                } else if (plan == null) {
                    item {
                        StudyCover(book, book.title, "${book.chapters.size} 章 · ${book.chapters.sumOf { it.body.length.toLong() }} 个正文字符")
                        if (vm.library.books.none { it.id == book.id } && book.notes.isNotBlank()) StudyHint(book.notes)
                        StudyActions(vm.library.books.any { it.id == book.id }, !busy && !vm.busy, { store(book) }, { export(book) })
                        InkRule()
                    }
                    item {
                        StudyTitle("研读范围")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StudyIndex("起章", s.from, !busy, Modifier.weight(1f)) { s.from = it }
                            StudyIndex("末章", s.to, !busy, Modifier.weight(1f)) { s.to = it }
                            TextButton({ s.from = "1"; s.to = book.chapters.size.toString() }, enabled = !busy) { Text("全书") }
                        }
                        StudyHint("按下方目录序号填写，起止相同只拆一章。全书覆盖当前版本全部正文；文库只含下载的单页。")
                        Button({
                            focus.clearFocus()
                            val route = vm.route
                            val limit = route.contextLimit
                            val first = s.from.toIntOrNull() ?: 0; val last = s.to.toIntOrNull() ?: 0
                            s.work("正在计算批次") {
                                if (route.model.isBlank() || route.endpoint.isBlank()) throw StudyError("请先在模型管理中配置文本模型")
                                try { route.url() } catch (_: IllegalArgumentException) { throw StudyError("请先在模型管理中检查 HTTPS 接口地址") }
                                val p = withContext(Dispatchers.Default) { planStudy(book, first, last, limit) }
                                s.confirm = p to route
                            }
                        }, Modifier.fillMaxWidth(), enabled = !busy) { Text("核对拆书用量") }
                    }
                    item { StudyTitle("目录 · 点按选一章") }
                    itemsIndexed(book.chapters, key = { _, ch -> ch.id }) { i, ch ->
                        StudyRow("${i + 1}  ${ch.title}", "${ch.body.length} 字符", "单章", !busy) {
                            s.from = (i + 1).toString(); s.to = s.from
                            scope.launch { list.scrollToItem(1) }
                        }
                    }
                } else {
                    item {
                        StudyCover(book, plan.title, "${plan.scope} · ${if (s.done == plan.calls) "已完成" else if (busy) "已处理" else "未完成"} ${s.done}/${plan.calls} 批")
                        if (!busy && s.done == plan.calls) {
                            val report = remember(plan, s.done) { StudyReport(plan.title, plan.scope, plan.calls, s.notes.toList()) }
                            StudyCards(report, vm::notify)
                        }
                        if (!busy && s.notes.isNotEmpty()) StudyActions(vm.library.books.any { it.id == s.report?.id }, !vm.busy,
                            { store(s.reportBook()) }, { export(s.reportBook()) })
                        InkRule()
                    }
                    items(s.notes.size) { index ->
                        val note = s.notes[s.notes.lastIndex - index]
                        StudyTitle(note.label)
                        SelectionContainer { Text(note.body, Modifier.padding(vertical = 10.dp)) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    s.confirm?.let { (p, route) ->
        AlertDialog(onDismissRequest = { s.confirm = null }, title = { Text("确认发送与费用") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("《${p.title}》\n${p.scope}，跳过 ${p.empty} 个空章\n${p.inputSize} 个正文字符 · ${p.parts.size} 批正文 + ${p.calls - p.parts.size} 批汇总\n\n将书名、章名、所选正文、分批笔记和两份技能发送至 ${route.url().host} 的 ${route.model}，最多 ${p.calls} 次请求，每次请求输出上限 2400 token。\n\n实际按服务商输入、输出及推理计费，取消前的请求也可能收费。请确认有权发送，并保持页面打开。")
            }
        }, confirmButton = { TextButton({ s.confirm = null; s.start(p, route) }) { Text("同意并开始") } }, dismissButton = { TextButton({ s.confirm = null }) { Text("取消") } })
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("关闭本次笔记？") }, text = { Text("未加入书架的笔记将从页面清除，已导出的 TXT 不受影响。") },
        confirmButton = { TextButton({ discard = false; s.resetNotes() }) { Text("关闭笔记") } }, dismissButton = { TextButton({ discard = false }) { Text("继续查看") } })
}

@Composable private fun StudyTitle(title: String) = Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontFamily = Song)
@Composable private fun StudyHint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable private fun StudyTabs(labels: List<String>, selected: Int, enabled: Boolean, choose: (Int) -> Unit) {
    Row(Modifier.selectableGroup()) {
        labels.forEachIndexed { i, label ->
            Column(Modifier.weight(1f)) {
                InkChoice(i == selected, { choose(i) }, { Text(label) }, Modifier.fillMaxWidth(), enabled)
                if (i == selected) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

@Composable private fun StudyIndex(label: String, value: String, enabled: Boolean, modifier: Modifier, update: (String) -> Unit) {
    OutlinedTextField(value, { update(it.filter(Char::isDigit).take(5)) }, modifier, enabled = enabled, singleLine = true,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable private fun StudyRow(title: String, detail: String, action: String, enabled: Boolean, click: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); StudyHint(detail) }
        TextButton(click, enabled = enabled, modifier = Modifier.semantics { contentDescription = "$action$title" }) { Text(action) }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable private fun StudyActions(saved: Boolean, enabled: Boolean, store: () -> Unit, export: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(store, Modifier.weight(1f), enabled = enabled && !saved) { Text(if (saved) "已在书架" else "加入书架") }
        TextButton(export, Modifier.weight(1f), enabled = enabled) { Text("保存 TXT") }
    }
}
