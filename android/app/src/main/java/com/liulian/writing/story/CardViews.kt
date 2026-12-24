package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val CardKind.icon
    get() =
        when (this) {
            CardKind.Prompt -> InkIcon.MessageCircle
            CardKind.Outline -> InkIcon.Map
            CardKind.Plot -> InkIcon.Clapperboard
            CardKind.Character -> InkIcon.ContactRound
            CardKind.Clue -> InkIcon.Bookmark
        }

private val CardKind.example
    get() =
        when (this) {
            CardKind.Prompt -> "写下常用指令，例如：保留原意，用动作和对话代替心理说明。"
            CardKind.Outline -> "故事起点、主要矛盾、关键转折和结局"
            CardKind.Plot -> "场景、出场人物、事件起因与结果"
            CardKind.Character -> "身份、动机、秘密、说话习惯与人物关系"
            CardKind.Clue -> "埋下的线索、读者可能的误解和回收时机"
        }

@Composable
internal fun CardShelf(
    vm: Notebook,
    kind: CardKind,
    chapters: () -> Unit,
    browse: () -> Unit,
    create: () -> Unit,
    bind: (WritingCard) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val all = vm.cards
    val cards = remember(all, kind) { all.filter { it.kind == kind } }
    val attached = vm.book.chat.cardIds
    val label = "${kind.label}卡"
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "选择写作章节", onClick = chapters),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(InkIcon.BookOpen, null, Modifier.size(18.dp), c.onSurfaceVariant)
                Text(
                    vm.book.chapter.title,
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(InkIcon.ChevronDown, "选择写作章节", Modifier.size(16.dp), c.onSurfaceVariant)
            }
            TextButton(onClick = browse) {
                Icon(kind.icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("$label ${cards.size}", fontWeight = FontWeight.SemiBold)
                Icon(InkIcon.ChevronRight, null, Modifier.size(16.dp))
            }
        }
        LazyRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                CreateButton("新建$label", create, tonal = true)
            }
            if (cards.isEmpty())
                item {
                    Text("建卡后可在智能体中调用", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                }
            items(cards, key = { it.id }) { card ->
                val used = card.id in attached
                Row(
                    Modifier.heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "绑定到智能体") { bind(card) }
                        .background(if (used) c.primaryContainer else c.surface, CircleShape)
                        .border(1.dp, if (used) c.primary else c.outlineVariant, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (card.kind == CardKind.Character)
                        CharacterBadge(card.title, card.profile.copy(ink = card.resolvedInk), Modifier.size(28.dp))
                    if (used || card.kind != CardKind.Character)
                        Icon(
                            if (used) InkIcon.CircleCheck else InkIcon.Link,
                            if (used) "已绑定" else null,
                            Modifier.size(16.dp),
                            c.primary,
                        )
                    Text(
                        card.title,
                        Modifier.widthIn(max = 152.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (used) c.onPrimaryContainer else c.onSurface,
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
    }
}

/** 单选立即关联而多选只暂存各分类里新选的卡片 */
@Composable
internal fun CardMenu(vm: Notebook, initialKind: CardKind, close: () -> Unit, bound: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val book = vm.book
    val cards = vm.cards
    val attached = book.chat.cardIds
    var kind by rememberSaveable(initialKind) { mutableStateOf(initialKind) }
    var query by rememberSaveable { mutableStateOf("") }
    var multiple by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(listOf<String>()) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = remember(pending, cards, attached) { cards.resolve(pending.filterNot { it in attached }) }
    val term = query.trim()
    val matches =
        remember(cards, kind, term) {
            cards.filter {
                it.kind == kind && (term.isEmpty() || it.title.contains(term, true) || it.body.contains(term, true))
            }
        }
    val list = rememberLazyListState()
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        Surface(Modifier.widthIn(max = 680.dp).fillMaxSize(), color = c.background) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                PaperHeader(
                    Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    leading = {
                        IconButton(onClick = close) { Icon(InkIcon.X, "关闭卡片库") }
                        TextButton(
                            onClick = {
                                multiple = !multiple
                                pending = emptyList()
                            }
                        ) {
                            Text(if (multiple) "取消" else "多选")
                        }
                    },
                    actions = {
                        if (multiple) {
                            InkButton(
                                onClick = {
                                    selected.forEach { vm.bindCard(it) }
                                    bound()
                                },
                                enabled = selected.isNotEmpty(),
                            ) {
                                Text("绑定")
                            }
                        } else {
                            CreateButton(
                                "新建",
                                {
                                    focus.clearFocus()
                                    editing = ""
                                },
                                Modifier.semantics { contentDescription = "新建${kind.label}卡" },
                            )
                        }
                    },
                ) {
                    Text(
                        if (multiple) "已选 ${selected.size}" else "卡片库",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LazyRow(
                    Modifier.fillMaxWidth().selectableGroup(),
                    state = rememberLazyListState(kind.ordinal),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(CardKind.entries, key = { it.name }) { category ->
                        val active = category == kind
                        Box(
                            Modifier.heightIn(min = 48.dp)
                                .widthIn(min = 48.dp)
                                .selectable(active, role = Role.Tab) {
                                    if (!active) {
                                        focus.clearFocus()
                                        kind = category
                                        query = ""
                                        list.requestScrollToItem(0)
                                    }
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                category.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (active) c.tertiary else c.onSurfaceVariant,
                            )
                        }
                    }
                }
                HorizontalDivider()
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    state = list,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        PaperField(
                            query,
                            { query = it },
                            Modifier.fillMaxWidth(),
                            singleLine = true,
                            leadingIcon = { Icon(InkIcon.Search, null) },
                            placeholder = { Text("搜索${kind.label}卡标题或内容", maxLines = 1) },
                            trailingIcon =
                                if (query.isEmpty()) null
                                else {
                                    { IconButton(onClick = { query = "" }) { Icon(InkIcon.X, "清空搜索") } }
                                },
                        )
                    }
                    item {
                        val scope = if (kind == CardKind.Prompt) "所有作品共用" else "《${book.title}》"
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${matches.size} 张  $scope",
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (multiple) "可跨分类选择" else "点卡片绑定到智能体",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.primary,
                            )
                        }
                    }
                    if (matches.isEmpty())
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    if (term.isBlank()) kind.icon else InkIcon.TextSearch,
                                    null,
                                    Modifier.size(32.dp),
                                    c.primary,
                                )
                                Text(
                                    if (term.isBlank()) "还没有${kind.label}卡" else "没有匹配的${kind.label}卡",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (term.isBlank()) {
                                    Text(
                                        kind.example,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = c.onSurfaceVariant,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                    CreateButton(
                                        "新建${kind.label}卡",
                                        {
                                            focus.clearFocus()
                                            editing = ""
                                        },
                                        tonal = true,
                                    )
                                } else TextButton(onClick = { query = "" }) { Text("清空搜索") }
                            }
                        }
                    items(matches, key = { it.id }) { card ->
                        CardRow(
                            card,
                            term,
                            card.id in attached,
                            multiple,
                            card.id in pending,
                            edit = {
                                focus.clearFocus()
                                editing = card.id
                            },
                            pick = {
                                if (multiple) pending = if (card.id in pending) pending - card.id else pending + card.id
                                else {
                                    vm.bindCard(card)
                                    bound()
                                }
                            },
                        )
                    }
                }
            }
        }
        editing?.let { id ->
            val existing = cards.firstOrNull { it.id == id }
            val delete: (() -> Unit)? =
                if (existing == null) null
                else
                    ({
                        vm.deleteCard(existing)
                        pending = pending - id
                        editing = null
                    })
            CardEditor(
                kind,
                existing?.title.orEmpty(),
                existing?.body.orEmpty(),
                close = { editing = null },
                delete = delete,
                cards = book.cards,
                existing = existing,
            ) { title, body, profile ->
                val card =
                    existing?.copy(title = title, body = body, profile = profile)
                        ?: WritingCard(kind, title, body, profile = profile)
                vm.saveCard(card)
                editing = null
                if (existing == null || !title.contains(term, true) && !body.contains(term, true)) {
                    query = ""
                    list.requestScrollToItem(0)
                }
            }
        }
    }
}

@Composable
private fun CardRow(
    card: WritingCard,
    term: String,
    attached: Boolean,
    multiple: Boolean,
    picked: Boolean,
    edit: () -> Unit,
    pick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val active = attached || picked
    val excerpt =
        remember(card.body, term) {
            val start = if (term.isEmpty()) 0 else (card.body.indexOf(term, ignoreCase = true) - 14).coerceAtLeast(0)
            (if (start > 0) "…" else "") +
                card.body.substring(start, minOf(start + 180, card.body.length)).trim().replace('\n', ' ')
        }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (active) c.primaryContainer else c.surface,
        border = BorderStroke(1.dp, if (active) c.primary else c.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .clickable(
                        enabled = !multiple || !attached,
                        role = Role.Button,
                        onClickLabel =
                            when {
                                attached -> "查看绑定"
                                picked -> "取消选择"
                                multiple -> "选择"
                                else -> "绑定到智能体"
                            },
                        onClick = pick,
                    )
                    .padding(start = 14.dp, top = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val icon =
                    when {
                        active -> InkIcon.CircleCheck
                        multiple -> InkIcon.Circle
                        else -> card.kind.icon
                    }
                val character = card.kind == CardKind.Character
                if (character && !multiple)
                    CharacterBadge(card.title, card.profile.copy(ink = card.resolvedInk), Modifier.size(44.dp))
                else Icon(icon, if (picked) "已选择" else null, Modifier.size(20.dp), c.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        card.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (character) {
                        val mode =
                            if (card.profile.mark == NameMark.Color) characterInks[card.resolvedInk]
                            else card.profile.mark.label
                        Text(
                            "${card.profile.gender} · $mode",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.onSurfaceVariant,
                        )
                    }
                    if (excerpt.isNotEmpty())
                        Text(
                            excerpt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    if (attached)
                        Text("已绑定", style = MaterialTheme.typography.labelMedium, color = c.onPrimaryContainer)
                }
            }
            IconButton(onClick = edit) {
                Icon(InkIcon.Pencil, "编辑${card.title}", Modifier.size(20.dp), c.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun CardEditor(
    kind: CardKind,
    initialTitle: String,
    initialBody: String,
    close: () -> Unit,
    delete: (() -> Unit)? = null,
    cards: List<WritingCard>,
    existing: WritingCard? = null,
    save: (String, String, CharacterProfile) -> Unit,
) {
    val character = kind == CardKind.Character
    val original =
        remember(existing, kind) {
            if (!character) CharacterProfile()
            else existing?.profile?.copy(ink = existing.resolvedInk) ?: CharacterProfile(ink = nextCharacterInk(cards))
        }
    var profile by remember(original) { mutableStateOf(original) }
    var importing by remember { mutableStateOf(false) }
    var studio by remember { mutableStateOf(false) }
    // 草稿可能为空或超长所以等到保存时才创建正式卡片
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var body by rememberSaveable { mutableStateOf(initialBody) }
    var remove by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val titleTooLong = title.length > 48
    val bodyTooLong = body.length > 12000
    val valid = title.isNotBlank() && (character || body.isNotBlank()) && !titleTooLong && !bodyTooLong && !importing
    val label = "${kind.label}卡"
    val c = MaterialTheme.colorScheme
    if (!discard)
        PaperSheet(
            if (delete != null) "编辑$label" else "新建$label",
            {
                if (studio) studio = false
                else if (title != initialTitle || body != initialBody || profile != original) discard = true
                else close()
            },
        ) {
            if (studio) {
                PortraitStudio(title, profile, body, { studio = false }) { image ->
                    profile = profile.copy(avatar = image, mark = NameMark.Avatar)
                    studio = false
                }
                return@PaperSheet
            }
            PaperField(
                title,
                { title = it },
                Modifier.fillMaxWidth(),
                label = { Text(if (character) "角色名" else "标题") },
                singleLine = true,
                isError = titleTooLong,
                suffix = { Text("${title.length}/48", style = MaterialTheme.typography.bodySmall) },
            )
            if (titleTooLong) Text("标题最多 48 个字符", Modifier.padding(start = 8.dp), color = c.error)
            if (character)
                CharacterForm(title, profile, importing, { importing = it }, { studio = true }) { profile = it }
            PaperField(
                body,
                { body = it },
                Modifier.fillMaxWidth(),
                label = { Text(if (character) "角色描述（选填）" else "内容") },
                placeholder = { Text(kind.example) },
                minLines = if (character) 3 else 5,
                maxLines = 12,
                isError = bodyTooLong,
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                val scope = if (kind == CardKind.Prompt) "所有作品共用" else "仅当前作品可用"
                Text(
                    if (bodyTooLong) "内容最多 12000 个字符" else scope,
                    Modifier.weight(1f),
                    color = if (bodyTooLong) c.error else c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "${body.length}/12000",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (bodyTooLong) c.error else c.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (delete != null)
                    TextButton(onClick = { remove = true }) {
                        Icon(InkIcon.Trash, null, Modifier.size(18.dp), c.error)
                        Text("删除", color = c.error)
                    }
                Spacer(Modifier.weight(1f))
                InkButton(onClick = { save(title.trim(), body, profile) }, enabled = valid) { Text("保存") }
            }
        }
    if (remove && delete != null) Confirm("删除这张$label？", "「$initialTitle」删除后无法恢复。", { remove = false }, delete)
    if (discard)
        InkAlert(
            onDismissRequest = { discard = false },
            title = { Text("放弃未保存的修改？") },
            confirmButton = { TextButton(onClick = close) { Text("放弃修改", color = c.error) } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("继续编辑") } },
        )
}
