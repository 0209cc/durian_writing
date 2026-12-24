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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.random.Random

private val InspirationKind.icon: ImageVector
    get() =
        when (this) {
            InspirationKind.Name -> InkIcon.UsersRound
            InspirationKind.Art -> InkIcon.Zap
            InspirationKind.Sect -> InkIcon.Mountain
            InspirationKind.Place -> InkIcon.Map
            InspirationKind.Relic -> InkIcon.Diamond
            InspirationKind.Hook -> InkIcon.Lightbulb
        }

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
private fun RowScope.StudioLink(title: String, icon: ImageVector, action: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    Surface(
        onClick = action,
        modifier = Modifier.weight(1f),
        shape = shape,
        color = c.surface.copy(alpha = .72f),
        border = BorderStroke(.5.dp, c.outlineVariant.copy(.60f)),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(vertical = PaperSpace.inline),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Icon(icon, null, Modifier.size(21.dp), c.tertiary)
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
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
    var customActive by rememberSaveable { mutableStateOf(false) }
    var gender by rememberSaveable { mutableStateOf("不限") }
    var length by rememberSaveable { mutableIntStateOf(3) }
    var surname by rememberSaveable { mutableStateOf("") }
    val batch =
        remember(kind, style, seed, customActive, gender, length, surname) {
            if (customActive) customNames(gender, length, surname, Random(seed)) else inspire(kind, style, Random(seed))
        }
    val styles = remember(kind) { kind.styles }
    val scroll = rememberScrollState()
    val context = LocalContext.current
    if (customNameSheet)
        PaperSheet("自定义名字", { customNameSheet = false }) {
            var customGender by rememberSaveable { mutableStateOf(gender) }
            var customLength by rememberSaveable { mutableIntStateOf(length) }
            var customSurname by rememberSaveable { mutableStateOf(surname) }
            val valid = validSurname(customSurname, customLength)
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
            if (!valid) Text("姓氏限 1–2 字，须短于姓名。", color = c.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
                LineButton(
                    {
                        customSurname = ""
                        customGender = "不限"
                        customLength = 3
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PaperSpace.group)) {
                        StudioLink("工作流建书", InkIcon.Workflow) { open(Page.Workflow) }
                        StudioLink("封面工坊", InkIcon.Palette) { open(Page.Cover) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PaperSpace.group)) {
                        StudioLink("地图绘制", InkIcon.Map) { open(Page.Atlas) }
                        StudioLink("AI 拆书", InkIcon.BookOpen) { open(Page.Study) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PaperSpace.group)) {
                        StudioLink("书名生成器", InkIcon.Pencil) { naming = true }
                        StudioLink("故事记忆", InkIcon.NotebookText) { open(Page.Memory) }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = PaperSpace.section).padding(bottom = PaperSpace.section),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                InkRule(Modifier.padding(vertical = PaperSpace.inline))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val tabWidth = 38.dp + 60.dp * LocalDensity.current.fontScale
                    val columns = if (maxWidth < tabWidth * 2) 1 else if (maxWidth < tabWidth * 3) 2 else 3
                    Column(Modifier.selectableGroup().padding(bottom = PaperSpace.inline)) {
                        InspirationKind.entries.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth()) {
                                row.forEach { item ->
                                    InkChoice(
                                        item == kind,
                                        {
                                            if (kind != item) {
                                                kind = item
                                                style = 0
                                                if (item != InspirationKind.Name) customActive = false
                                            }
                                        },
                                        { Text(item.label) },
                                        Modifier.weight(1f),
                                        leadingIcon = { Icon(item.icon, null, Modifier.size(16.dp)) },
                                    )
                                }
                            }
                        }
                    }
                }
                FormRule()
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
                                                .selectable(!customActive && style == index, role = Role.Tab) {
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
                                                    if (!customActive && style == index) c.tertiary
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
                    if (kind == InspirationKind.Name) {
                        TextButton(
                            { customNameSheet = true },
                            Modifier.weight(1f, fill = false),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) {
                            Icon(InkIcon.SlidersHorizontal, null, Modifier.size(16.dp))
                            val label =
                                if (customActive) "${surname.ifEmpty { "随机姓" }} · $gender · $length 字" else "自定义"
                            Text(label, Modifier.padding(start = 6.dp))
                        }
                    }
                    RefreshIdeas { seed = Random.nextInt() }
                }
                val names = kind == InspirationKind.Name
                for (idea in batch) {
                    val saved = book.hasIdea(kind, idea)
                    FormRule()
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = PaperSpace.group),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(idea.title, style = MaterialTheme.typography.titleMedium)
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
