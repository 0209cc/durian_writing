package com.liulian.writing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth

internal fun LocalDate.changeBirthday(year: Int, month: Int, day: Int, today: LocalDate): LocalDate {
    val ym = YearMonth.of(year.coerceIn(1900, today.year), month)
    return ym.atDay(day.coerceIn(1, ym.lengthOfMonth())).coerceAtMost(today)
}

@Composable
internal fun BirthdayPicker(birthday: String, close: () -> Unit, accept: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var draft by rememberSaveable(birthday) {
        mutableStateOf((runCatching { LocalDate.parse(birthday) }.getOrNull()
            ?.takeIf { it.year >= 1900 && it <= today } ?: today.minusYears(20)).toString())
    }
    val d = LocalDate.parse(draft)
    fun set(year: Int = d.year, month: Int = d.monthValue, day: Int = d.dayOfMonth) {
        draft = d.changeBirthday(year, month, day, today).toString()
    }
    InkAlert(
        onDismissRequest = close,
        title = { Text("选择生日") },
        scrollBody = false,
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (this@BoxWithConstraints.maxHeight >= 180.dp) Text(
                        "${d.year} 年 ${d.monthValue} 月 ${d.dayOfMonth} 日",
                        Modifier.padding(bottom = 12.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        DatePart(1900..today.year, d.year, "年", 1.3f) { set(year = it) }
                        DatePart(1..(if (d.year == today.year) today.monthValue else 12), d.monthValue, "月") { set(month = it) }
                        DatePart(1..(if (YearMonth.from(d) == YearMonth.from(today)) today.dayOfMonth else d.lengthOfMonth()), d.dayOfMonth, "日") { set(day = it) }
                    }
                }
            }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = { InkButton({ accept(d) }, compact = true) { Text("确定") } },
    )
}

@Composable
private fun RowScope.DatePart(range: IntRange, value: Int, unit: String, width: Float = 1f, select: (Int) -> Unit) {
    val list = rememberLazyListState((value - range.first - 2).coerceAtLeast(0))
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(range, value) {
        val index = value - range.first
        if (list.layoutInfo.visibleItemsInfo.none { it.index == index && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) {
            list.scrollToItem(index)
        }
    }
    LazyColumn(Modifier.weight(width).selectableGroup(), state = list) {
        items(range.last - range.first + 1) { offset ->
            val item = offset + range.first
            val chosen = item == value
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (chosen) Modifier.background(colors.primaryContainer, NoteShape) else Modifier)
                    .selectable(chosen, role = Role.RadioButton) { select(item) },
                contentAlignment = Alignment.Center,
            ) {
                Text("$item$unit", style = if (chosen) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                    color = if (chosen) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}
