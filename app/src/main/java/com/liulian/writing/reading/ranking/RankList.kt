package com.liulian.writing

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

internal class RankShelf {
    var category by mutableStateOf(firstCategory)
    var index by mutableStateOf<RankIndex?>(null)
    val books = mutableStateListOf<RankedBook>()
    private lateinit var app: android.content.Context
    var history by mutableStateOf(emptyList<RadarDay>())
    var viewing by mutableStateOf<RadarDay?>(null)
    var query by mutableStateOf("")
    var panel by mutableStateOf(0)
    var serial by mutableStateOf(false)
    var filter by mutableStateOf(RadarFilter())

    suspend fun attach(context: android.content.Context) {
        app = context.applicationContext
        history = app.readRadar()
        if (index == null) history.firstOrNull()?.let(::show)
    }

    fun show(day: RadarDay) {
        viewing = day
        index = day.index
        category = day.category
        books.clear()
        books.addAll(day.books)
        query = ""
        panel = 0
    }

    fun load(session: StudySession, next: RankCategory = category) {
        session.work("读取番茄排行榜") {
            val fresh = mutableListOf<RankedBook>()
            lateinit var board: RankIndex
            try {
                readRanking(
                    next,
                    { board = it },
                    onBook = {
                        fresh.add(it)
                        session.status = "读取${next.genre}榜单 ${fresh.size}/${board.links.size}"
                    },
                )
                val snapshot = RadarDay(java.time.LocalDate.now().toString(), next, board, fresh)
                app.saveRadar(snapshot)
                show(snapshot)
                history = app.readRadar()
                // 先加载看得见的封面而其余封面在后台准备以免耽误操作
                session.viewModelScope.launch { app.cacheRadarImages(snapshot) }
            } catch (e: StudyError) {
                val old = history.firstOrNull { it.category.path == next.path }
                if (old != null) show(old)
                throw StudyError(e.message.orEmpty() + if (old != null) "，显示上次保存的数据" else "，未更新榜单")
            }
        }
    }
}

internal fun LazyListScope.rankList(session: StudySession, enabled: Boolean) {
    val shelf = session.ranking
    val index = shelf.index
    val current = shelf.category
    item {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = PaperSpace.actions,
            ) {
                val categories = index?.categories.orEmpty()
                if (categories.isEmpty())
                    Text("${current.channel} · ${current.genre}", style = MaterialTheme.typography.titleMedium)
                else {
                    RankMenu(current.channel, categories.distinctBy { it.channel }, { it.channel }, enabled) { channel
                        ->
                        val matches = categories.filter { it.channel == channel.channel }
                        shelf.load(session, matches.find { it.genre == current.genre } ?: channel)
                    }
                    RankMenu(
                        current.genre,
                        categories.filter { it.channel == current.channel },
                        { it.genre },
                        enabled,
                    ) {
                        shelf.load(session, it)
                    }
                }
                NavIcon(InkIcon.RefreshCw, "刷新番茄榜单", enabled) { shelf.load(session) }
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("榜单", "趋势", "题材", "历史").forEachIndexed { i, text ->
                    InkChoice(
                        shelf.panel == i,
                        {
                            shelf.panel = i
                            shelf.query = ""
                        },
                        { Text(text) },
                        Modifier.weight(1f),
                        enabled,
                    )
                }
            }
            if (shelf.panel == 0 && enabled && shelf.books.isEmpty())
                InkButton({ shelf.load(session) }, compact = true) { Text("读取前 30 名") }
        }
    }
    val days = shelf.history
    val today = shelf.viewing
    val prior =
        days.filter { it.category.path == current.path && today != null && it.day < today.day }.maxByOrNull { it.day }
    val changes = today?.changes(prior).orEmpty()
    val heat by lazy { days.heat() }
    val unique by lazy { days.flatMap { it.books }.distinctBy { it.entry.path } }
    when (shelf.panel) {
        3 -> {
            item {
                Column(verticalArrangement = PaperSpace.fields) {
                    StudyCaption("${days.size} 份快照 · ${unique.size} 部作品")
                    InkSearch(shelf.query, { shelf.query = it.take(80) }, "跨榜查找书名或作者")
                    Secondary("选择日期可离线回看。每天更新最近 4 个分类，最多保留 60 份。")
                }
            }
            val query = shelf.query.trim()
            items(days.filter { day -> day.books.any { query in it.title || query in it.author } }) { day ->
                ActionLine(
                    InkIcon.History,
                    "${day.day} · ${day.category.genre}",
                    if (query.isEmpty()) day.category.channel
                    else day.books.filter { query in it.title || query in it.author }.joinToString("、") { it.title },
                ) {
                    if (enabled) {
                        shelf.show(day)
                        shelf.query = query
                    }
                }
            }
            return
        }
        2 -> {
            item {
                Column(Modifier.fillMaxWidth(), verticalArrangement = PaperSpace.fields) {
                    StudyCaption("题材热度")
                    Secondary("取本机各榜最近一次快照，同题材内按作品去重，汇总公开在读数。")
                    heat.entries
                        .sortedByDescending { it.value }
                        .forEach { (genre, count) ->
                            Text(
                                "$genre　${if (count > 0) "$count 在读" else "暂无数据"}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            InkProgress(
                                Modifier.fillMaxWidth(),
                                { count.toFloat() / heat.values.max().coerceAtLeast(1) },
                            )
                        }
                    StudyCaption("书名热词")
                    Text(unique.hotWords().joinToString("　") { "${it.key} · ${it.value}" }.ifEmpty { "暂无重复词组" })
                }
            }
            return
        }
        1 -> {
            if (prior == null) {
                item { Secondary("同一榜单至少需要两天的快照，才能比较名次和在读变化。") }
                return
            }
            item {
                Column(verticalArrangement = PaperSpace.fields) {
                    StudyCaption("${prior.day} → ${today?.day}")
                    val lost = prior.books.filter { it.entry.path !in changes }
                    if (lost.isNotEmpty()) Secondary("离开本次采样范围：" + lost.joinToString("、") { it.title })
                }
            }
        }
        else ->
            item {
                RadarToolbar(shelf, enabled)
            }
    }
    val filtered = if (shelf.panel == 0) shelf.filter.apply(shelf.books, shelf.query) else shelf.books.toList()
    if (shelf.panel == 0 && (shelf.filter != RadarFilter() || shelf.query.isNotEmpty()))
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Secondary("本榜匹配 ${filtered.size} / ${shelf.books.size} 部", Modifier.weight(1f))
                TextButton({
                    shelf.filter = RadarFilter()
                    shelf.query = ""
                }) {
                    Text("重置筛选")
                }
            }
        }
    items(filtered, key = { it.entry.path }) { book ->
        var open by rememberSaveable(book.entry.path) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RankSummary(book, changes[book.entry.path], open) { open = !open }
            RadarLinks(session, book, enabled)
            if (open) {
                val score =
                    book.score(
                        current,
                        heat,
                        shelf.serial,
                        today?.day?.let(java.time.LocalDate::parse) ?: java.time.LocalDate.now(),
                    )
                StudyCaption("选书参考 · ${score.total?.let { "$it 分" } ?: "资料不足"}")
                Row {
                    InkChoice(!shelf.serial, { shelf.serial = false }, { Text("短篇完结") }, Modifier.weight(1f))
                    InkChoice(shelf.serial, { shelf.serial = true }, { Text("长篇连载") }, Modifier.weight(1f))
                }
                score.parts.forEachIndexed { i, (key, value) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "$key · ${score.weights[i]}%",
                            Modifier.width(135.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        InkProgress(Modifier.weight(1f), { (value ?: 0) / 100f })
                        Text((value ?: "—").toString(), Modifier.padding(start = 12.dp))
                    }
                }
                Secondary("按本机样本和简介关键词估算，缺项不计权重。不是平台评分或收益预测。")
            }
            FormRule()
        }
    }
}

@Composable
private fun RowScope.RankMenu(
    text: String,
    entries: List<RankCategory>,
    label: (RankCategory) -> String,
    enabled: Boolean,
    pick: (RankCategory) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        TextButton(
            { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(2.dp),
        ) {
            Text(text, Modifier.weight(1f, false), style = ButtonLabel)
            Icon(InkIcon.ChevronDown, null, Modifier.size(16.dp))
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 380.dp)) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    { Text(label(entry)) },
                    {
                        open = false
                        if (label(entry) != text) pick(entry)
                    },
                )
            }
        }
    }
}
