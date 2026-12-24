package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

private data class Destination(val label: String, val icon: ImageVector, val page: Page)

private val destinations =
    listOf(
        Destination("书架", InkIcon.BookOpen, Page.Books),
        Destination("智能体", InkIcon.Sparkles, Page.Chat),
        Destination("创意工坊", InkIcon.WandSparkles, Page.Workshop),
        Destination("我的", InkIcon.UserRound, Page.Profile),
    )

@Composable
fun BottomMenu(current: Page, open: (Page) -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().selectableGroup().padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            destinations.forEach { item ->
                val selected = current == item.page
                val tint = if (selected) c.tertiary else c.onSurfaceVariant
                Column(
                    Modifier.weight(1f)
                        .selectable(selected, role = Role.Tab) { if (!selected) open(item.page) }
                        .heightIn(min = 56.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(56.dp, 30.dp), contentAlignment = Alignment.Center) {
                        Icon(item.icon, null, Modifier.size(22.dp), c.onSurfaceVariant)
                    }
                    Text(
                        item.label,
                        color = tint,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
fun HomeHeader(
    title: String,
    back: (() -> Unit)? = null,
    leading: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    PaperHeader(
        Modifier.padding(vertical = 8.dp),
        leading = {
            if (back != null) NavIcon(InkIcon.ArrowLeft, "返回", click = back)
            leading()
        },
        actions = actions,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun BookProgress(book: Book) {
    val c = MaterialTheme.colorScheme
    val stats =
        remember(book) {
            listOf(
                "正文字数" to book.chapters.sumOf { it.body.editorCount().toLong() },
                "章节" to book.chapters.size,
                "人物" to book.castCount(),
            )
        }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            stats.forEachIndexed { index, (label, value) ->
                if (index > 0) VerticalDivider(Modifier.height(36.dp), color = c.outlineVariant)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        value.toString(),
                        textAlign = TextAlign.Center,
                        fontFamily = LocalWritingFont.current,
                        fontSize = if (value.toString().length > 6) 17.sp else 22.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (index == 0) c.tertiary else c.onSurface,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 6.dp).width(24.dp), color = c.tertiary.copy(.65f))
                    Text(
                        label,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant,
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 2.dp, bottom = 8.dp), color = c.outlineVariant)
    }
}

@Composable
fun Profile(vm: Notebook, open: (Page) -> Unit, prompts: () -> Unit, about: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val library = vm.library
    var week by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val books = library.books.filter { it.onShelf }
    val count = remember(books) { books.sumOf { b -> b.chapters.sumOf { it.body.editorCount().toLong() } } }
    val today = java.time.LocalDate.now()
    val first = today.minusDays(today.dayOfWeek.value - 1L).plusWeeks(week.toLong())
    val author = library.author.ifEmpty { "本地作者" }
    Box(Modifier.fillMaxSize()) {
        InkMargin()
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                NavIcon(InkIcon.Settings, "设置") { open(Page.Settings) }
            }
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button, onClickLabel = "编辑个人资料") { open(Page.EditProfile) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AuthorSeal(author, library.avatar, Modifier.size(62.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        author,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${books.size} 部作品  ·  共 ${"%,d".format(count)} 字",
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Icon(InkIcon.Pencil, "编辑个人资料", Modifier.size(18.dp), c.onSurfaceVariant)
            }
            PaperPanel(Modifier.fillMaxWidth(), 20) {
                Column(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.Button) { open(Page.Stats) }
                        .padding(horizontal = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { week-- }) { Icon(InkIcon.ChevronLeft, "上一周") }
                        Text(
                            if (week == 0) "本周净增字数" else "${first.year} 年 ${first.monthValue} 月 · 净增字数",
                            Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        IconButton(onClick = { week++ }, enabled = week < 0) { Icon(InkIcon.ChevronRight, "下一周") }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { i ->
                            val day = first.plusDays(i.toLong())
                            val active = day == today
                            Column(
                                Modifier.weight(1f)
                                    .background(
                                        if (active) c.primaryContainer else Color.Transparent,
                                        MaterialTheme.shapes.small,
                                    )
                                    .padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "一二三四五六日"[i].toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.onSurfaceVariant,
                                )
                                Text(
                                    if (active) "今" else day.dayOfMonth.toString(),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (active) c.primary else c.onSurface,
                                )
                                Text(
                                    if (day > today) "—" else (library.daily[day.toString()] ?: 0L).toString(),
                                    fontSize = 11.sp,
                                    color = c.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        horizontalArrangement = PaperSpace.actions,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("详细数据", style = MaterialTheme.typography.labelLarge, color = c.tertiary)
                        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), c.tertiary)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(PaperSpace.group)) {
                listOf(Triple("继续写作", vm.book.title, Page.Editor), Triple("素材库", "文字与图片", Page.Materials)).forEach {
                    (label, value, page) ->
                    PaperPanel(Modifier.weight(1f), 20) {
                        Column(
                            Modifier.fillMaxWidth().clickable { open(page) }.padding(PaperSpace.group),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(PaperSpace.inline),
                        ) {
                            Text(label, style = MaterialTheme.typography.titleMedium, color = c.primary)
                            Text(
                                value,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            PaperPanel(Modifier.fillMaxWidth(), 20) {
                ToolGrid(Modifier.padding(8.dp), columns = 3, plain = true) {
                    tile(InkIcon.Workflow, "模型管理") { open(Page.Models) }
                    tile(InkIcon.Zap, "本机引擎") { open(Page.Engine) }
                    tile(InkIcon.SlidersHorizontal, "模型与偏好设置") { open(Page.Settings) }
                    tile(InkIcon.NotebookText, "提示词", action = prompts)
                    tile(InkIcon.Sparkles, "Skill 与 MCP") { open(Page.Extensions) }
                    tile(InkIcon.Info, "关于与更新", action = about)
                }
            }
        }
    }
}
