package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.random.Random

private fun Book.hasIdea(kind: InspirationKind, idea: Inspiration) =
    when (kind) {
        InspirationKind.Name -> cards.any { it.kind == CardKind.Character && it.title == idea.title }
        else -> story.knowledge.any { it.title == idea.title && it.content == idea.detail && it.chapterId == null }
    }

// 只保存作者明确选中的角色而不覆盖已经写好的人物
internal fun Library.collectIdea(owner: String, kind: InspirationKind, idea: Inspiration): Library {
    val target = book
    if (target.id != owner || target.trash || target.hasIdea(kind, idea)) return this
    if (kind == InspirationKind.Name) {
        val gender = idea.gender
        return upsert(
            WritingCard(
                CardKind.Character,
                idea.title,
                idea.detail.substringAfter(" · "),
                profile = CharacterProfile(gender, ink = nextCharacterInk(target.cards)),
            )
        )
    }
    val note = Knowledge(idea.title, idea.detail)
    return select(target.copy(story = target.story.copy(knowledge = listOf(note) + target.story.knowledge)))
}

@Composable
internal fun Workshop(vm: Notebook, open: (Page) -> Unit) {
    val c = MaterialTheme.colorScheme
    val book = vm.book
    var choosing by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf(InspirationKind.Name) }
    var style by rememberSaveable { mutableIntStateOf(0) }
    var seed by rememberSaveable { mutableIntStateOf(Random.nextInt()) }
    var customNameSheet by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    if (naming) StudioGenerator(vm, open, { naming = false })
    val names = kind == InspirationKind.Name
    val preset = NameStyle.entries.getOrNull(style) ?: NameStyle.AncientMan
    var customActive by rememberSaveable(kind, style) { mutableStateOf(false) }
    var gender by rememberSaveable(kind, style) { mutableStateOf(preset.gender) }
    var length by rememberSaveable(kind, style) { mutableIntStateOf(preset.defaultLength) }
    var surname by rememberSaveable(kind, style) { mutableStateOf("") }
    var first by rememberSaveable(kind, style) { mutableStateOf("") }
    var last by rememberSaveable(kind, style) { mutableStateOf("") }
    val batch = remember(kind, style, seed, customActive, gender, length, surname, first, last) {
        when {
            !customActive -> inspire(kind, style, Random(seed))
            names -> customNames(gender, length, surname, Random(seed), preset)
            else -> inspire(kind, style, Random(seed)).map { it.customized(kind, first, last) }
        }
    }
    val styles = remember(kind) { kind.styles }
    val scroll = rememberScrollState()
    val context = LocalContext.current
    if (customNameSheet && !names) {
        val plot = kind == InspirationKind.Hook
        PaperSheet("自定义 · ${styles[style]}", { customNameSheet = false }) {
            var a by rememberSaveable { mutableStateOf(first) }
            var b by rememberSaveable { mutableStateOf(last) }
            PaperField(a, { a = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (plot) "主角" else "名称前缀") })
            PaperField(b, { b = it.take(24) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (plot) "场景" else "名称后缀") })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                LineButton({ a = ""; b = "" }, Modifier.weight(1f)) { Text("重置条件") }
                InkButton({
                    first = a.trim()
                    last = b.trim()
                    customActive = first.isNotEmpty() || last.isNotEmpty()
                    seed = Random.nextInt()
                    customNameSheet = false
                }, Modifier.weight(1f)) { Text("生成灵感") }
            }
        }
    } else if (customNameSheet)
        PaperSheet("自定义名字 · ${preset.label}", { customNameSheet = false }) {
            var customGender by rememberSaveable { mutableStateOf(gender) }
            var customLength by rememberSaveable { mutableIntStateOf(length) }
            var customSurname by rememberSaveable { mutableStateOf(surname) }
            val valid = preset.accepts(customSurname, customLength)
            Text("性别", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                listOf("不限", "男", "女").forEach { value ->
                    InkChoice(customGender == value, { customGender = value }, { Text(value) }, Modifier.weight(1f))
                }
            }
            Text("姓名字数", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                (2..4).forEach { value ->
                    InkChoice(
                        customLength == value,
                        { customLength = value },
                        { Text("${value} 字") },
                        Modifier.weight(1f),
                    )
                }
            }
            FormRule()
            PaperField(
                customSurname,
                { customSurname = it.take(16) },
                Modifier.fillMaxWidth(),
                singleLine = true,
                isError = !valid,
                label = { Text("姓氏") },
                placeholder = { Text("留空随机，支持复姓") },
            )
            if (!valid) Text(if (preset == NameStyle.Compound) "复姓需两字，姓名至少三字。" else "姓氏限 1–2 字，须短于姓名。", color = c.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                LineButton(
                    {
                        customSurname = ""
                        customGender = preset.gender
                        customLength = preset.defaultLength
                    },
                    Modifier.weight(1f),
                ) {
                    Text("重置条件")
                }
                InkButton(
                    {
                        gender = customGender
                        length = customLength
                        surname = customSurname.trim()
                        seed = Random.nextInt()
                        customActive = true
                        customNameSheet = false
                    },
                    Modifier.weight(1f),
                    enabled = valid,
                ) {
                    Text("生成名字")
                }
            }
        }
    if (choosing && !vm.busy)
        ChatBookSheet(vm.library, { choosing = false }) { id ->
            choosing = false
            val library = vm.library
            val next = library.selectChatBook(id, vm.busy)
            if (next !== library) vm.save(next, now = true)
        }
    Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box {
                InkMargin()
                Column(
                    Modifier.padding(horizontal = PaperSpace.section, vertical = PaperSpace.group),
                    verticalArrangement = PaperSpace.fields,
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("创意工坊", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).clickable(
                                !vm.busy,
                                role = Role.Button,
                                onClickLabel = "切换作品",
                            ) {
                                choosing = true
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Text(
                                book.title,
                                Modifier.weight(1f, false).padding(start = 12.dp, end = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Icon(if (vm.busy) InkIcon.Lock else InkIcon.ChevronDown, "切换作品", Modifier.size(16.dp))
                        }
                    }
                    PaperPanel(Modifier.fillMaxWidth(), 18) {
                        ToolGrid(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), columns = 3) {
                            tile(InkIcon.Workflow, "工作流建书") { open(Page.Workflow) }
                            tile(InkIcon.Pencil, "书名生成器") { naming = true }
                            tile(InkIcon.BookOpen, "AI 拆书") { open(Page.Study) }
                            tile(InkIcon.Palette, "封面工坊") { open(Page.Cover) }
                            tile(InkIcon.Map, "地图绘制") { open(Page.Atlas) }
                            tile(InkIcon.NotebookText, "故事记忆") { open(Page.Memory) }
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = PaperSpace.section).padding(bottom = PaperSpace.section),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("灵感拾取", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    InkRule(Modifier.weight(1f).padding(start = 16.dp))
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val width = 24.dp + 58.dp * LocalDensity.current.fontScale
                    val columns = (maxWidth / width).toInt().coerceIn(1, 3)
                    Column(Modifier.selectableGroup()) {
                        InspirationKind.entries.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                                row.forEach { item ->
                                    val fill = if (item == kind) c.tertiary.copy(.11f) else androidx.compose.ui.graphics.Color.Transparent
                                    InkChoice(item == kind, {
                                        if (kind != item) {
                                            kind = item
                                            style = 0
                                        }
                                    }, { Text(item.label) }, Modifier.weight(1f).background(fill, NoteShape))
                                }
                            }
                        }
                    }
                }
                FormRule(Modifier.padding(vertical = 4.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val wideLabels = styles.any { it.length > 2 }
                    val required = (if (wideLabels) 64.dp else 48.dp) * styles.size * scale
                    val split = maxWidth < required
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).selectableGroup()) {
                            styles.indices.chunked(if (split) 2 else styles.size).forEach { group ->
                                Row(Modifier.fillMaxWidth()) {
                                    group.forEach { index ->
                                        Box(
                                            Modifier.weight(1f)
                                                .selectable(style == index, role = Role.Tab) {
                                                    style = index
                                                    customActive = false
                                                }
                                                .heightIn(min = 48.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                styles[index],
                                                style = MaterialTheme.typography.labelLarge,
                                                color =
                                                    if (style == index) c.tertiary
                                                    else c.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (split && group.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(bottom = PaperSpace.inline),
                    horizontalArrangement = PaperSpace.actions,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        { customNameSheet = true },
                        Modifier.weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Icon(InkIcon.SlidersHorizontal, null, Modifier.size(16.dp))
                        val label = when {
                            !customActive -> "自定义"
                            names -> "${surname.ifEmpty { "随机姓" }} · $gender · $length 字"
                            else -> listOf(first, last).filter { it.isNotBlank() }.joinToString(" · ")
                        }
                        Text(label, Modifier.padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    RefreshIdeas { seed = Random.nextInt() }
                }
                for (idea in batch) {
                    val saved = book.hasIdea(kind, idea)
                    FormRule()
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = PaperSpace.group),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(idea.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (idea.detail.isNotBlank())
                                Text(
                                    idea.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant,
                                )
                        }
                        IconButton({
                            context.copyPlainText(
                                if (names) idea.title else "${idea.title}\n${idea.detail}",
                                if (names) "已复制名字" else "已复制名称与说明",
                                vm::notify,
                            )
                        }) {
                            Icon(InkIcon.Copy, "复制${idea.title}", Modifier.size(18.dp), c.onSurfaceVariant)
                        }
                        val target = if (names) "角色卡" else "知识库"
                        TextButton(
                            onClick = {
                                val current = vm.library
                                val next = current.collectIdea(book.id, kind, idea)
                                if (next !== current) vm.save(next, now = true)
                            },
                            enabled = !saved,
                            contentPadding = PaddingValues(horizontal = 2.dp),
                        ) {
                            Icon(
                                if (saved) InkIcon.Check else InkIcon.Plus,
                                if (saved) "已收录${idea.title}" else "将${idea.title}加入$target",
                                Modifier.size(16.dp),
                                if (saved) c.onSurfaceVariant else c.tertiary,
                            )
                            Text(
                                if (saved) "已收录" else target,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (saved) c.onSurfaceVariant else c.tertiary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RefreshIdeas(refresh: () -> Unit) {
    TextButton(refresh, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Icon(InkIcon.RefreshCw, null, Modifier.size(16.dp))
        Text("换一批", Modifier.padding(start = 6.dp))
    }
}
