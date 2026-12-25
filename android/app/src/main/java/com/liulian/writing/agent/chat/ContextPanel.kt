package com.liulian.writing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
        toLong() >= 1_000_000 -> String.format(Locale.ROOT, "%.2fM", toDouble() / 1_000_000)
        toLong() >= 1000 -> String.format(Locale.ROOT, "%.1fK", toDouble() / 1000)
        else -> toString()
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
                Secondary("预计下次请求 · 压缩与分批前")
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
                if (chat.isStudioChat) Secondary("独立工坊对话，只使用本对话提供的素材，不自动附加作品正文。")
                else {
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(!vm.busy, role = Role.Switch) {
                            if (!vm.busy && book.sameChat(vm.book))
                                vm.edit(vm.book.withChat(vm.book.chat.copy(compact = !chat.compact)))
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("压缩对话历史", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Switch(chat.compact, null, enabled = !vm.busy)
                    }
                    Secondary("开启后只压缩对话历史，原始记录不变。续写会附带全书有效记忆（含后文记忆，不含未关联的后文原稿）。超长记忆或文章会分批阅读、汇总，可能增加调用及费用。")
                }
            }
        }
        SectionCaption("本对话 · 模型报告")
        PaperPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (usage.reports == 0)
                    Secondary(if (usage.calls > 0) "此接口没有返回用量。上方仅为估算，不是账单。" else "暂无用量记录。支持用量回传的模型会在回复后显示数据。")
                else {
                    val cells =
                        listOf(
                            "累计输入" to usage.input.shortTokens(),
                            "累计输出" to if (usage.outputReports > 0) usage.output.shortTokens() else "—",
                            "缓存命中率" to usage.cacheRateText(),
                            "上次输入" to if (usage.last > 0) usage.last.shortTokens() else "—",
                        )
                    cells.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth()) {
                            pair.forEach { (title, value) ->
                                Column(Modifier.weight(1f)) {
                                    Text(value, style = MaterialTheme.typography.titleLarge)
                                    Secondary(title)
                                }
                            }
                        }
                    }
                    Secondary(
                        when {
                            usage.input == 0L -> "输入为 0，无法计算缓存命中率。"
                            usage.cacheInput == 0L -> "暂无可用的缓存数据，未回传不代表零命中。"
                            else -> "缓存命中 ${usage.cached} / ${usage.cacheInput} tokens，仅统计已回传缓存数据的输入。"
                        }
                    )
                    Secondary("${usage.reports} / ${usage.calls} 次成功请求返回用量，含分批与工具轮次。")
                }
            }
        }
    }
}
