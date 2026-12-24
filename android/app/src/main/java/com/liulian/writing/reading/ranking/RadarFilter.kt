package com.liulian.writing

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
internal fun RadarFilters(shelf: RankShelf) {
    val f = shelf.filter
    Row(Modifier.fillMaxWidth()) {
        RadarMenu(RadarFilter.states, f.state) { shelf.filter = f.copy(state = it) }
        RadarMenu(RadarFilter.lengths, f.length) { shelf.filter = f.copy(length = it) }
        RadarMenu(RadarFilter.readers, f.audience) { shelf.filter = f.copy(audience = it) }
        RadarMenu(RadarFilter.orders, f.order) { shelf.filter = f.copy(order = it) }
    }
}

@Composable
internal fun RadarLinks(session: StudySession, book: RankedBook, enabled: Boolean) {
    val uri = LocalUriHandler.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(
            {
                try {
                    uri.openUri("https://fanqienovel.com${book.entry.path}")
                } catch (_: Exception) {
                    session.error = "无法打开番茄原页，请检查系统浏览器"
                }
            },
            enabled = enabled,
        ) {
            Text("番茄原页")
        }
        val hit = book.directHit()
        val copy = session.reader.books.find { it.hit.url == hit.url && it.hit.fromRank }
        TextButton({ session.findText(book) }, enabled = enabled && book.author.isNotBlank()) { Text("书源找正文") }
        LineButton({ session.reader.open(hit) }, enabled = enabled && session.reader.ready) {
            Text(
                when {
                    copy?.complete == true -> "离线阅读"
                    (copy?.cached ?: 0) > 0 -> "继续下载"
                    else -> "番茄下载"
                }
            )
        }
    }
}
