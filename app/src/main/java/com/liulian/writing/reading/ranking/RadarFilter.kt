package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 书名旁始终显示官方排名而不是重新排序后的位置 */
internal data class RadarFilter(val state: Int = 0, val length: Int = 0, val order: Int = 0, val audience: Int = 0) {
    fun apply(books: List<RankedBook>, keyword: String): List<RankedBook> {
        val terms = keyword.trim().split(Regex("\\s+"))
        val results = books.filter { book ->
            val fields = listOf(book.title, book.author, book.tags, book.abstract)
            val words = book.words.readingCount()
            val readers = book.entry.readers.readingCount()
            terms.all { key -> fields.any { it.contains(key, ignoreCase = true) } } &&
                (state == 0 || states[state] in book.tags) &&
                (audience == 0 || (readers ?: -1) >= minimum[audience]) &&
                (length == 0 || (words != null && words in bounds[length - 1] until bounds[length]))
        }
        return when (order) {
            1 -> results.sortedByDescending { it.entry.readers.readingCount() }
            2 -> results.sortedByDescending { it.words.readingCount() }
            3 -> results.sortedByDescending { it.updated }
            else -> results.sortedBy { it.entry.rank }
        }
    }

    companion object {
        val states = listOf("状态", "连载", "完结")
        val lengths = listOf("字数", "30万以下", "30–100万", "100万以上")
        val orders = listOf("榜序", "在读优先", "字数优先", "最近更新")
        val readers = listOf("在读", "1万以上", "10万以上", "50万以上", "100万以上")
        private val bounds = listOf(0L, 300_000L, 1_000_000L, Long.MAX_VALUE)
        private val minimum = listOf(0L, 10_000L, 100_000L, 500_000L, 1_000_000L)
    }
}

@Composable
private fun RowScope.RadarMenu(labels: List<String>, selected: Int, update: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.weight(if (selected == 0) 1f else 1.4f)) {
        TextButton({ expanded = true }, Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
            Text(
                labels[selected],
                Modifier.weight(1f, false),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary,
            )
            Icon(InkIcon.ChevronDown, null, Modifier.size(14.dp))
        }
        DropdownMenu(expanded, { expanded = false }) {
            labels.forEachIndexed { i, label ->
                DropdownMenuItem(
                    { Text(if (i == 0 && label != "榜序") "不限$label" else label) },
                    {
                        expanded = false
                        update(i)
                    },
                )
            }
        }
    }
}

@Composable
internal fun RadarToolbar(shelf: RankShelf, enabled: Boolean) {
    var show by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            InkSearch(shelf.query, { shelf.query = it.take(80) }, "搜书名、作者、标签或简介", Modifier.weight(1f))
            NavIcon(InkIcon.SlidersHorizontal, "筛选与更新", enabled) { show = true }
        }
        if (shelf.books.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${shelf.books.size} 部上榜", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.weight(1f).widthIn(min = 10.dp))
            Secondary(shelf.index?.cutoff.orEmpty().removePrefix("统计时间").ifBlank { shelf.viewing?.day.orEmpty() })
        }
    }
    if (show) PaperSheet("筛选与更新", { show = false }) {
        var f by remember { mutableStateOf(shelf.filter) }
        Row { RadarMenu(RadarFilter.states, f.state) { f = f.copy(state = it) }
            RadarMenu(RadarFilter.lengths, f.length) { f = f.copy(length = it) } }
        Row { RadarMenu(RadarFilter.readers, f.audience) { f = f.copy(audience = it) }
            RadarMenu(RadarFilter.orders, f.order) { f = f.copy(order = it) } }
        FormRule()
        var auto by remember { mutableStateOf(radarEnabled(context)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("每日 12:00 更新", style = MaterialTheme.typography.titleMedium)
                Secondary(shelf.viewing?.let { "已保存 · ${it.day}" } ?: "刷新后自动保存至本机")
            }
            Switch(auto, { auto = it; setRadarEnabled(context, it) })
        }
        Row(horizontalArrangement = PaperSpace.actions) {
            LineButton({ f = RadarFilter() }, Modifier.weight(1f)) { Text("恢复默认") }
            InkButton({ shelf.filter = f; show = false }, Modifier.weight(1f)) { Text("应用筛选") }
        }
    }
}

private fun String.compactCount(suffix: String): String {
    val count = readingCount() ?: return this
    if (count < 10000) return "$count$suffix"
    val scaled = java.math.BigDecimal.valueOf(count, 4).setScale(1, java.math.RoundingMode.HALF_UP)
    return "${scaled.stripTrailingZeros().toPlainString()}万$suffix"
}

@Composable
internal fun RankSummary(book: RankedBook, change: String?, expanded: Boolean, toggle: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val t = MaterialTheme.typography
    val tags = remember(book.tags) { book.tags.split('·', '、', '|').map(String::trim).filter(String::isNotEmpty).distinct() }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (expanded) "收起资料" else "展开简介与评分", onClick = toggle),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box {
                RemoteStudyCover(book.title, book.coverUrl, Modifier.size(72.dp, 100.dp), ranking = true)
                Text(book.entry.rank.toString().padStart(2, '0'),
                    Modifier.background(if (book.entry.rank <= 3) c.tertiary else c.primary, MaterialTheme.shapes.extraSmall)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    style = t.labelLarge, color = if (book.entry.rank <= 3) c.onTertiary else c.onPrimary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(book.title, style = t.titleLarge, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) Text(book.author, style = t.bodyMedium, color = c.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (book.entry.readers.isNotBlank()) Text(book.entry.readers.compactCount("在读"), style = t.labelLarge, color = c.tertiary)
                    if (book.words.isNotBlank()) Text(book.words.compactCount("字"), style = t.bodyMedium, color = c.onSurfaceVariant)
                }
            }
        }
        if (tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val shown = if (expanded) tags else tags.take(4)
            for (tag in shown) {
                val status = tag.startsWith("连载") || tag.startsWith("完结")
                val color = if (status) c.tertiary else c.onSurfaceVariant
                Text(tag, Modifier.background(color.copy(.09f), MaterialTheme.shapes.extraSmall).padding(horizontal = 8.dp, vertical = 4.dp),
                    color = color, style = t.labelMedium)
            }
            if (shown.size < tags.size) Text("+${tags.size - shown.size}", Modifier.padding(vertical = 4.dp), style = t.labelMedium, color = c.onSurfaceVariant)
        }
        change?.let { Text(it, style = t.labelLarge, color = c.tertiary) }
        if (book.abstract.isNotBlank()) Text(book.abstract, maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis, style = t.bodyMedium, color = c.onSurfaceVariant)
        if (expanded) Secondary(listOf(book.entry.readers, book.words, if (book.chapterCount > 0) "${book.chapterCount}章" else "", book.updated)
            .filter(String::isNotBlank).joinToString(" · "))
    }
}

@Composable
internal fun RadarLinks(session: StudySession, book: RankedBook, enabled: Boolean) {
    val uri = LocalUriHandler.current
    val context = LocalContext.current.applicationContext
    val hit = book.directHit()
    val available = enabled && session.reader.ready
    var page by rememberSaveable(book.entry.path) { mutableStateOf(0) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        NavIcon(InkIcon.Ellipsis, "更多作品操作", enabled) { page = 1 }
        LineButton({ session.reader.open(hit, resume = true) }, Modifier.weight(1f), available) { Text("读正文") }
        InkButton({ page = 2 }, Modifier.weight(1f), available, compact = true) { Text("拆正文") }
    }
    if (page == 1) PaperSheet(book.title, { page = 0 }) {
        ActionLine(InkIcon.Download, "番茄下载", "查看目录、选章或离线阅读") { page = 0; session.reader.open(hit) }
        ActionLine(InkIcon.Book, "分析资料", "只分析简介与公开章名，不读取正文") {
            page = 0
            val shelf = session.ranking
            val material = book.material(shelf.category, shelf.index?.cutoff.orEmpty())
            if (book.coverUrl.isBlank()) session.select(material, true)
            else session.work("读取封面") { session.select(material.copy(coverImage = context.radarImage(book.coverUrl)), true) }
        }
        if (book.author.isNotBlank()) ActionLine(InkIcon.Search, "书源找正文", "核对同名作品与作者") { page = 0; session.findText(book) }
        ActionLine(InkIcon.BookOpen, "番茄原页", "在浏览器中打开") {
            page = 0
            try { uri.openUri(hit.url) } catch (_: Exception) { session.error = "无法打开番茄原页，请检查系统浏览器" }
        }
    }
    if (page == 2) PaperSheet("拆解正文", { page = 0 }) {
        var start by rememberSaveable { mutableStateOf("1") }
        var end by rememberSaveable { mutableStateOf("1") }
        Text(book.title, style = MaterialTheme.typography.titleLarge)
        if (book.chapterCount > 0) Secondary("共 ${book.chapterCount} 章 · 按目录顺序选取")
        Row(horizontalArrangement = PaperSpace.actions) {
            StudyIndex("起章", start, enabled, Modifier.weight(1f)) { start = it }
            StudyIndex("末章", end, enabled, Modifier.weight(1f)) { end = it }
        }
        Row(horizontalArrangement = PaperSpace.actions) {
            for (n in listOf(1, 3, 10).filter { book.chapterCount == 0 || it <= book.chapterCount }) {
                LineButton({ start = "1"; end = n.toString() }, Modifier.weight(1f)) { Text(if (n == 1) "首章" else "前 $n 章") }
            }
        }
        Secondary("只载入你有权使用的公开章节，优先使用本地缓存。核对用量并确认后才发送给模型。")
        val a = start.toIntOrNull() ?: 0
        val b = end.toIntOrNull() ?: 0
        val valid = a > 0 && b >= a && b - a < 1500
        if (!valid) Text("起章须大于 0，末章不能小于起章，每次最多 1500 章", color = MaterialTheme.colorScheme.error)
        InkButton({ page = 0; session.reader.prepareRank(hit, start, end) }, Modifier.fillMaxWidth(), available && valid) { Text("载入正文并核对用量") }
    }
}
