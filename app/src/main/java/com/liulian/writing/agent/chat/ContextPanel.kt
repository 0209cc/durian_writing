package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.*

internal fun Number.shortTokens(): String =
    when {
        toLong() >= 999_950 -> String.format(Locale.ROOT, "%.2f", toDouble() / 1_000_000).trimEnd('0').trimEnd('.') + "M"
        toLong() >= 1000 -> String.format(Locale.ROOT, "%.1f", toDouble() / 1000).removeSuffix(".0") + "K"
        else -> toString()
    }

internal fun TurnUsage.speedText(): String {
    val speed = tokensPerSecond ?: return "—"
    return when {
        speed < 0.1 -> "<0.1"
        speed >= 1000 -> speed.shortTokens()
        else -> String.format(Locale.ROOT, "%.1f", speed)
    }
}

internal fun TurnUsage.cacheRateText(): String {
    if (cacheInput <= 0 || cached !in 0..cacheInput) return "—"
    if (cached == 0L) return "0%"
    if (cached == cacheInput) return "100%"
    val percent = cached * 100.0 / cacheInput
    if (percent < 0.1) return "<0.1%"
    if (percent > 99.9) return ">99.9%"
    return String.format(Locale.ROOT, "%.1f", percent).removeSuffix(".0") + "%"
}

@Composable
internal fun estimatedContext(vm: Notebook): WindowStats {
    val app = LocalContext.current.applicationContext
    val book = vm.book
    if (book.chat.isStudioChat)
        return WindowStats(
            0,
            tokensOf(book.chat.draft) + book.chat.messages.takeLast(12).sumOf { tokensOf(it.text) },
            tokensOf(taskDefinition.toString()),
        )
    val style = vm.library.style
    val cards = vm.boundCards
    val schemas by
        produceState(2350, vm.busy) {
            value =
                withContext(Dispatchers.IO) {
                    val config = runCatching { readExtensions(app) }.getOrDefault(Extensions())
                    2350 +
                        agentDefinitions.sumOf { tokensOf(it.toString()) } +
                        shelfDefinitions.sumOf { tokensOf(it.toString()) } +
                        config.connectors.filter { it.enabled }.sumOf { tokensOf(it.tools) } +
                        (protectedSkills + config.editableSkills.filter { it.enabled }).sumOf {
                            tokensOf(it.description + it.name)
                        }
                }
        }
    val stats by
        produceState(WindowStats(0, 0, 0), book, cards, style, schemas) {
            delay(110)
            value =
                withContext(Dispatchers.Default) { book.windowEstimate(style, book.chat.requestText(cards), schemas) }
        }
    return stats
}

@Composable
internal fun ContextGauge(vm: Notebook, show: () -> Unit) {
    val stats = estimatedContext(vm)
    val fraction = (stats.total.toFloat() / vm.route.contextLimit).coerceIn(0f, 1f)
    val c = MaterialTheme.colorScheme
    val ink = if (fraction > .8f) c.error else c.primary
    Box(
        Modifier.size(48.dp).clickable(role = Role.Button, onClick = show).semantics { contentDescription = "上下文用量" },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(
            progress = { fraction },
            Modifier.size(36.dp),
            color = ink,
            strokeWidth = 2.dp,
            trackColor = c.outline.copy(alpha = .38f),
        )
        Text(
            if (stats.total == 0) "…" else "${(fraction * 100).toInt()}%",
            fontSize = 10.sp,
            color = ink,
            maxLines = 1,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun ContextPanel(vm: Notebook) {
    val stats = estimatedContext(vm)
    val book = vm.book
    val chat = book.chat
    val usage = chat.usage
    val limit = vm.route.contextLimit
    val fraction = stats.total.toFloat() / limit
    val c = MaterialTheme.colorScheme
    val ink = if (fraction > .8f) c.error else c.primary
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PaperPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Secondary("预计用量")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (stats.total == 0) "…" else "${(fraction * 100).toInt()}%",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineMedium,
                        color = ink,
                    )
                    Text(
                        "${stats.total.shortTokens()} / ${limit.shortTokens()} tokens",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                InkProgress(Modifier.fillMaxWidth(), progress = { fraction }, color = ink)
                Secondary(
                    "系统与书稿 ${stats.system.shortTokens()}  ·  工具 ${stats.tools.shortTokens()}  ·  消息 ${stats.messages.shortTokens()}" +
                        if (stats.images > 0) "  ·  视觉 ${stats.images.shortTokens()}" else ""
                )
                if (stats.total > inputBudget(limit))
                    Text("已接近窗口，发送时会自动精简。", color = ink, style = MaterialTheme.typography.bodySmall)
                if (!chat.isStudioChat) {
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(chat.compact, enabled = !vm.busy, role = Role.Switch) {
                            if (!vm.busy && book.sameChat(vm.book))
                                vm.edit(vm.book.withChat(vm.book.chat.copy(compact = it)))
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("压缩对话历史", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Switch(chat.compact, null, enabled = !vm.busy)
                    }
                }
            }
        }
        if (usage.reports == 0) return@Column
        SectionCaption("本对话用量")
        PaperPanel(Modifier.fillMaxWidth()) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 16.dp)) {
                val type = MaterialTheme.typography
                val number = if (maxWidth < 320.dp) type.titleSmall else type.titleMedium
                // 平分整行；系统大字号下以最宽一项为准，整行可滑动，避免截掉单位。
                Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth).width(IntrinsicSize.Max)) {
                    listOf(
                        "累计输入" to usage.input.shortTokens(),
                        "累计输出" to if (usage.outputReports > 0) usage.output.shortTokens() else "—",
                        "缓存命中率" to usage.cacheRateText(),
                        "tokens/s" to usage.speedText(),
                    ).forEach { (title, value) ->
                        Column(
                            Modifier.weight(1f).semantics(mergeDescendants = true) {}.padding(horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(value, style = number.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                            Secondary(title, lines = 1)
                        }
                    }
                }
            }
        }
    }
}
