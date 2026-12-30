package com.liulian.writing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val dateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日 E", Locale.CHINA)
private val LocalDate.short
    get() = "${monthValue}月${dayOfMonth}日"

private fun Long.words() = "%,d".format(Locale.CHINA, this)

private fun Long.duration(): String =
    when {
        this == 0L -> "0秒"
        this < 1000 -> "不足1秒"
        this < 60_000 -> "${this / 1000}秒"
        this < 3_600_000 -> "${this / 60000}分${this / 1000 % 60}秒"
        else -> "${this / 3600000}时${this / 60000 % 60}分"
    }

internal class WritingReport(daily: Map<String, Long>, val log: WritingLog, val today: LocalDate) {
    val words =
        daily
            .mapNotNull { (key, value) ->
                runCatching { LocalDate.parse(key) }.getOrNull()?.takeIf { it <= today }?.let { it to value }
            }
            .toMap()
    val recordedSince = words.keys.minOrNull()

    fun missed(day: LocalDate): Boolean =
        recordedSince != null && day >= recordedSince && day < today && (words[day] ?: 0L) <= 0L

    val productive = words.filterValues { it > 0L }.keys.sorted()
    val recorded = log.days.filterKeys { it <= today }

    fun streak(day: LocalDate): Int {
        var count = 0
        while ((words[day.minusDays(count.toLong())] ?: 0L) > 0L) count++
        return count
    }

    val longest: Int = run {
        var length = 0
        var last: LocalDate? = null
        productive.maxOfOrNull { day ->
            length = if (last?.plusDays(1) == day) length + 1 else 1
            last = day
            length
        } ?: 0
    }

    fun period(day: LocalDate, month: Boolean): List<LocalDate> {
        val first = if (month) day.withDayOfMonth(1) else day.minusDays(day.dayOfWeek.value - 1L)
        return List(if (month) day.lengthOfMonth() else 7) { first.plusDays(it.toLong()) }
    }
}

@Composable
internal fun WritingStats(vm: Notebook, back: () -> Unit) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { today = LocalDate.now() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            today = LocalDate.now()
        }
    }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val date = picked?.let { LocalDate.ofEpochDay(it).coerceAtMost(today) } ?: today
    val choose: (LocalDate) -> Unit = { picked = it.takeIf { d -> d < today }?.toEpochDay() }
    val library = vm.library
    val log = vm.writingLog
    var goal by remember(log, today) { mutableStateOf(log.goal(today)) }
    // 离开编辑器时最后那段写作时间可能要等统计页显示后才算完
    val report = remember(library.daily, log.days.toMap(), today, goal) { WritingReport(library.daily, log, today) }
    var sheet by rememberSaveable { mutableStateOf("") }
    var monthly by rememberSaveable { mutableStateOf(false) }
    var time by rememberSaveable { mutableStateOf(false) }
    val days = report.period(date, monthly)
    val day = report.recorded[date]
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    var options by remember(context) { mutableStateOf(WritingOptions.load(context)) }
    Box(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
        InkMargin()
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            HomeHeader(
                "码字数据",
                back,
                actions = {
                    TextButton(onClick = { sheet = "week" }) { Text("周报") }
                    MistIcon(InkIcon.SlidersHorizontal, "自定义码字数据") { sheet = "options" }
                },
            )
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .mistPane(MaterialTheme.shapes.large)
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EditorIcon(InkIcon.ChevronLeft, "前一天") { choose(date.minusDays(1)) }
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).clickable(
                                role = Role.Button,
                                onClickLabel = "打开码字日历",
                            ) {
                                sheet = "calendar"
                            },
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                date.format(dateFormat),
                                Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Icon(InkIcon.ChevronDown, null, Modifier.size(18.dp))
                        }
                        EditorIcon(InkIcon.ChevronRight, "后一天", date < today) { choose(date.plusDays(1)) }
                    }
                    HorizontalDivider()
                    val words = report.words[date] ?: 0L
                    val target = if (date == today) goal else log.goal(date)
                    val timed = day?.takeIf { it.timed }
                    val visible = options.order.filterNot { it in options.hidden }
                    if (visible.isEmpty()) TextButton(onClick = { sheet = "options" }) { Text("选择概览项目") }
                    else
                        StatsGrid(
                            visible.map { metric ->
                                StatsEntry(
                                    metric.label,
                                    metric.symbol(),
                                    when (metric) {
                                        WritingMetric.Words -> words.words()
                                        WritingMetric.Duration -> timed?.activeMs?.duration()
                                        WritingMetric.Speed -> timed?.speed?.words()
                                        WritingMetric.IdleCount -> timed?.breaks?.toString()
                                        WritingMetric.IdleTime -> timed?.idleMs?.duration()
                                        WritingMetric.Device ->
                                            day?.devices?.takeIf { it.isNotEmpty() }?.let { "${it.size}台" }
                                        WritingMetric.Plan -> target?.let { "${(words.coerceAtLeast(0) * 100 / it)}%" }
                                        WritingMetric.Streak -> "${report.streak(date)}天"
                                        WritingMetric.Books ->
                                            day?.books?.takeIf { it.isNotEmpty() }?.let { "${it.size}本" }
                                    },
                                )
                            }
                        )
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { sheet = "info" }) { Text("统计说明") }
                        if (date != today) TextButton(onClick = { choose(today) }) { Text("今天", color = c.tertiary) }
                        Spacer(Modifier.weight(1f))
                        if (date == today)
                            TextButton(onClick = { sheet = "plan" }) {
                                Text(goal?.let { "每日计划 ${it} 字" } ?: "设置每日计划")
                            }
                        else target?.let { Note("当日计划 $it 字") }
                    }
                    if (options.byBook)
                        day?.books
                            ?.entries
                            ?.sortedByDescending { it.value }
                            ?.forEach { (id, n) ->
                                val title = library.books.find { it.id == id }?.title ?: "已删除作品"
                                DataLine("《$title》", "${n.words()} 字")
                            }
                    if (options.byDevice)
                        day?.devices?.forEach { (device, n) ->
                            DataLine("本机 · $device", "${n.words()} 字")
                        }
                    if (day == null || day.hours.values.sum() != words) {
                        Note(if (date in report.words) "明细不完整" else "当天无记录", Modifier.padding(8.dp))
                    }
                }
                StatsSection("码字日历", statsCalendar) {
                    WritingCalendar(report, date, options, choose)
                }
                StatsSection("码字趋势", statsTrend, { Choices(listOf("周", "月"), monthly) { monthly = it } }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Note("${days.first().short} 至 ${days.last().short}", Modifier.weight(1f))
                        Choices(listOf("字数", "时长"), time) { time = it }
                    }
                    val values = days.map { d ->
                        if (d > today) null
                        else if (time) report.recorded[d]?.takeIf { it.timed }?.activeMs else report.words[d]
                    }
                    val total = values.filterNotNull().sum()
                    val summary = if (time) "已记录时长 ${total.duration()}" else "净增 ${total.words()} 字"
                    val labels = days.map {
                        if (monthly) "${it.dayOfMonth}" else "一二三四五六日"[it.dayOfWeek.value - 1].toString()
                    }
                    Bars(values, labels, days.indexOf(date), summary, time) { sheet = "trend" }
                }
                StatsSection("24 小时分布", InkIcon.History) {
                    val peak = day?.hours?.maxByOrNull { it.value }?.takeIf { it.value > 0 }
                    val hint = if (peak != null) "${peak.key} 时净增最多，${peak.value.words()} 字" else "每小时净增字数"
                    Bars(List(24) { day?.hours?.get(it) }, List(24) { "$it" }, peak?.key, hint, false) {
                        sheet = "hour"
                    }
                }
                StatsSection("累计总览", InkIcon.LayoutGrid) {
                    val timed = report.recorded.values.filter { it.activeMs + it.idleMs > 0 }.takeIf { it.isNotEmpty() }
                    StatsGrid(
                        listOf(
                            StatsEntry("累计净增", InkIcon.Feather, report.words.values.sum().words()),
                            StatsEntry("码字天数", statsCalendar, "${report.productive.size}天"),
                            StatsEntry("最长连续", InkIcon.Zap, "${report.longest}天"),
                            StatsEntry("码字时长", WritingMetric.Duration.symbol(), timed?.sumOf { it.activeMs }?.duration()),
                            StatsEntry("摸鱼时长", WritingMetric.IdleTime.symbol(), timed?.sumOf { it.idleMs }?.duration()),
                            StatsEntry("单日最高", InkIcon.Mountain, report.words.values.maxOrNull()?.words()),
                            StatsEntry("单日最长时长", InkIcon.History, timed?.maxOfOrNull { it.activeMs }?.duration()),
                            StatsEntry("累计摸鱼次数", WritingMetric.IdleCount.symbol(), timed?.sumOf { it.breaks }?.toString()),
                            StatsEntry(
                                "码字书籍",
                                InkIcon.BookOpen,
                                report.recorded.values
                                    .flatMap { it.books.keys }
                                    .toSet()
                                    .takeIf { it.isNotEmpty() }
                                    ?.let { "${it.size}本" },
                            ),
                        )
                    )
                }
                WeeklyReport(report, date)
            }
        }
    }
    val close = { sheet = "" }
    when (sheet) {
        "calendar" ->
            PaperSheet("码字日历", close) {
                WritingCalendar(report, date, options) {
                    choose(it)
                    close()
                }
            }
        "options" ->
            WritingOptionsSheet(
                options,
                {
                    options = it
                    it.save(context)
                },
                close,
            )
        "week" ->
            PaperSheet("码字周报", close) {
                WeeklyReport(report, date, showTitle = false)
                report
                    .period(date, false)
                    .filter { it <= today }
                    .forEach { d ->
                        DataLine(d.short, "${(report.words[d] ?: 0L).words()} 字")
                    }
            }
        "plan" ->
            PlanSheet(goal, close) {
                goal = it
                log.plan(today, it ?: 0)
                log.flush(context)
                close()
            }
        "info" ->
            PaperSheet("统计说明", close) {
                Text("净增字数大于零才算码字日。")
                Text("首次修改开始计时，离开编辑器停止。停笔超 60 秒算摸鱼。")
                Text("速度 = 净增字数 ÷ 有效码字时长")
                Text("未记录的项目显示为 —。")
            }
        "trend" ->
            PaperSheet(if (monthly) "月度明细" else "每周明细", close) {
                days
                    .filter { it <= today }
                    .forEach { d ->
                        val duration = report.recorded[d]?.takeIf { it.timed }?.activeMs?.duration() ?: "—"
                        DataLine(d.short, "${(report.words[d] ?: 0L).words()} 字    $duration")
                    }
            }
        "hour" ->
            PaperSheet("${date.short}每小时净增", close) {
                repeat(24) { h ->
                    DataLine("$h:00 – ${h + 1}:00", day?.hours?.get(h)?.let { "${it.words()} 字" } ?: "—")
                }
            }
    }
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DataLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    }
}

@Composable
private fun StatsSection(
    title: String,
    icon: ImageVector,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().mistPane(MaterialTheme.shapes.large).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(8.dp))
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            action()
        }
        content()
    }
}

private data class StatsEntry(val label: String, val icon: ImageVector, val value: String?)

@Composable
private fun StatsGrid(entries: List<StatsEntry>) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 图标、间隙和两侧留白占固定宽度，最长的六字标签跟随系统字号。
        val cellWidth = 24.dp + 76.dp * LocalDensity.current.fontScale
        val columns = (maxWidth / cellWidth).toInt().coerceIn(1, 3)
        Column {
            entries.chunked(columns).forEachIndexed { row, line ->
                if (row > 0) HorizontalDivider(color = LocalMist.current.line)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    line.forEachIndexed { index, (label, icon, value) ->
                        Column(
                            Modifier.weight(1f)
                                .semantics(mergeDescendants = true) {}
                                .padding(vertical = 12.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(icon, null, Modifier.size(16.dp), tint = c.onSurfaceVariant)
                                Note(label)
                            }
                            Text(
                                value ?: "—",
                                textAlign = TextAlign.Center,
                                color = if (row == 0 && index == 0) c.tertiary else c.onSurface,
                                style =
                                    if ((value?.length ?: 0) > 6) MaterialTheme.typography.labelLarge
                                    else MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun Choices(labels: List<String>, second: Boolean, change: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.selectableGroup()) {
        labels.forEachIndexed { i, label ->
            val current = (i == 1) == second
            Box(
                Modifier.clip(MaterialTheme.shapes.small)
                    .selectable(current, role = Role.Tab) { change(i == 1) }
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    color = if (current) c.tertiary else c.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun Bars(
    values: List<Long?>,
    labels: List<String>,
    selected: Int?,
    summary: String,
    time: Boolean,
    details: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val known = values.filterNotNull()
    if (known.isEmpty()) {
        Note(if (time) "暂无计时记录" else "暂无字数记录", Modifier.padding(vertical = 16.dp))
        return
    }
    val max = (known.maxOrNull() ?: 0L).coerceAtLeast(0L).toFloat()
    val min = (known.minOrNull() ?: 0L).coerceAtMost(0L).toFloat()
    val span = (max - min).coerceAtLeast(1f)
    val step =
        when (values.size) {
            7 -> 1
            24 -> 4
            else -> 5
        }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "查看全部明细", onClick = details)) {
        Canvas(
            Modifier.fillMaxWidth().height(112.dp).padding(vertical = 8.dp).semantics {
                contentDescription = if (min < 0) "净增柱状图，横线以下为净减少" else "柱状图"
            }
        ) {
            val slot = size.width / values.size
            val zero = if (max == min) size.height else max / span * size.height
            drawLine(c.outline, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
            values.forEachIndexed { i, n ->
                if (n == null) return@forEachIndexed
                val x = (i + .5f) * slot
                val w = (slot * .62f).coerceAtMost(24.dp.toPx())
                val tint = if (i == selected) c.tertiary else c.primary
                val height = (kotlin.math.abs(n.toFloat()) / span * size.height).coerceAtLeast(2.dp.toPx())
                if (n == 0L) drawCircle(tint, 2.dp.toPx(), Offset(x, zero))
                else drawRect(tint, Offset(x - w / 2, if (n > 0) zero - height else zero), Size(w, height))
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            labels.forEachIndexed { i, label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (i % step == 0) Note(label, Modifier.wrapContentWidth(unbounded = true))
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text("明细", style = MaterialTheme.typography.labelLarge, color = c.tertiary)
            Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = c.tertiary)
        }
    }
}

@Composable
private fun WeeklyReport(report: WritingReport, date: LocalDate, showTitle: Boolean = true) {
    val days = report.period(date, false).filter { it <= report.today }
    val total = days.sumOf { report.words[it] ?: 0 }
    val best = days.maxByOrNull { report.words[it] ?: 0 }?.takeIf { (report.words[it] ?: 0) > 0 }
    val timed = days.mapNotNull { report.recorded[it] }.filter { it.activeMs + it.idleMs > 0 }
    StatsSection(if (showTitle) "码字周报" else "本周概览", InkIcon.FileText) {
        Note("${days.first().short} 至 ${days.last().short}")
        Text(
            "码字 ${days.count { (report.words[it] ?: 0) > 0 }} 天，净增 ${total.words()} 字。",
            style = MaterialTheme.typography.titleMedium,
        )
        if (best != null) DataLine("最高产日 · ${best.short}", "${report.words.getValue(best).words()} 字")
        val planned = days.filter { report.log.goal(it) != null }
        if (planned.isNotEmpty())
            DataLine(
                "完成计划",
                "${planned.count { (report.words[it] ?: 0) >= report.log.goal(it)!! }} / ${planned.size} 天",
            )
        if (timed.isNotEmpty()) {
            DataLine("码字时长", timed.sumOf { it.activeMs }.duration())
            DataLine("摸鱼 ${timed.sumOf { it.breaks }} 次", timed.sumOf { it.idleMs }.duration())
        }
    }
}

@Composable
private fun WritingCalendar(
    report: WritingReport,
    date: LocalDate,
    options: WritingOptions,
    choose: (LocalDate) -> Unit,
) {
    var offset by rememberSaveable(date.toEpochDay()) { mutableIntStateOf(0) }
    val month = YearMonth.from(date).plusMonths(offset.toLong())
    val start = month.atDay(1).dayOfWeek.value - 1
    val c = MaterialTheme.colorScheme
    val recordedSince = report.recordedSince
    fun missing(day: LocalDate) = report.missed(day)
    val dayGap = 4.dp
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(dayGap)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EditorIcon(InkIcon.ChevronLeft, "上个月") { offset-- }
            Text(
                "${month.year}年${month.monthValue}月",
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
            )
            EditorIcon(InkIcon.ChevronRight, "下个月", month < YearMonth.from(report.today)) { offset++ }
        }
        Row(Modifier.fillMaxWidth()) {
            "一二三四五六日"
                .forEach {
                    Text(
                        it.toString(),
                        Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
        }
        repeat((start + month.lengthOfMonth() + 6) / 7) { row ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { col ->
                    val n = row * 7 + col + 1 - start
                    if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                    else {
                        val day = month.atDay(n)
                        val words = report.words[day]
                        val chosen = date == day
                        val enabled = day <= report.today
                        val missed = options.markMissing && missing(day)
                        Column(
                            Modifier.weight(1f)
                                .clip(MaterialTheme.shapes.small)
                                .selectable(chosen, enabled = enabled, role = Role.Button) {
                                    offset = 0
                                    choose(day)
                                }
                                .semantics { contentDescription = day.short + (words?.let { "，净增 $it 字" } ?: "") }
                                // 只内缩色块，保留完整的七等分点击区域及星期对齐。
                                .padding(horizontal = dayGap / 2)
                                .background(
                                    when {
                                        chosen -> c.tertiary
                                        missed -> c.tertiaryContainer
                                        else -> Color.Transparent
                                    },
                                    MaterialTheme.shapes.small,
                                )
                                .heightIn(min = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val ink =
                                when {
                                    chosen -> c.onTertiary
                                    !enabled -> c.onSurface.copy(.38f)
                                    else -> c.onSurface
                                }
                            Text(n.toString(), color = ink, style = MaterialTheme.typography.labelLarge)
                            val number =
                                when {
                                    words != null -> words.toString()
                                    missing(day) || day == report.today -> "0"
                                    else -> "—"
                                }
                            Text(
                                number,
                                color = ink,
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val count = (1..month.lengthOfMonth()).count { missing(month.atDay(it)) }
            val label =
                if (options.countMissing && recordedSince != null && month.atEndOfMonth() >= recordedSince)
                    "本月未码字 $count 天"
                else "每日净增字数"
            Note(label, Modifier.weight(1f))
            TextButton(
                onClick = {
                    offset = 0
                    choose(report.today)
                }
            ) {
                Text("回到今天")
            }
        }
    }
}

@Composable
private fun PlanSheet(goal: Int?, close: () -> Unit, save: (Int?) -> Unit) {
    var value by rememberSaveable { mutableStateOf(goal?.toString().orEmpty()) }
    val number = value.toIntOrNull()?.takeIf { it > 0 }
    PaperSheet("每日计划", close) {
        PaperField(
            value,
            { if (it.length <= 7 && it.all { ch -> ch in '0'..'9' }) value = it },
            Modifier.fillMaxWidth(),
            label = { Text("每天净增字数") },
            suffix = { Text("字") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = value.isNotEmpty() && number == null,
        )
        Note("今天起生效")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (goal != null) TextButton(onClick = { save(null) }) { Text("取消计划") }
            Spacer(Modifier.weight(1f))
            InkButton(enabled = number != null, onClick = { save(number) }) { Text("保存计划") }
        }
    }
}
