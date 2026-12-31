package com.liulian.writing

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class MarketTab(val label: String) { Browse("市场"), Community("社区"), Local("已安装") }
private enum class MarketAction(val label: String) { Install("安装"), Update("更新"), Enable("启用"), Disable("停用"), Remove("卸载") }

@Composable
internal fun MarketPage(vm: Notebook, back: () -> Unit) {
    val h = vm.harness
    val plugins = h.plugins
    val local = plugins.installed.toList()
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("plugin-market", Context.MODE_PRIVATE) }
    var tab by rememberSaveable { mutableStateOf(MarketTab.Browse) }
    var community by rememberSaveable {
        mutableStateOf(if (prefs.getBoolean("find", false)) MarketSource.Find else MarketSource.Pro)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable(tab, community) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<MarketEntry?>(null) }
    val results = remember { mutableStateMapOf<MarketSource, MarketResult>() }
    val source = if (tab == MarketTab.Community) community else MarketSource.Market
    val useCommunity = tab == MarketTab.Community || (tab == MarketTab.Local && local.isNotEmpty())
    LaunchedEffect(refresh) {
        results[MarketSource.Market] = loadMarket(context.cacheDir, MarketSource.Market, refresh > 0)
    }
    if (useCommunity) LaunchedEffect(community, refresh) {
        if (community !in results) results[community] = loadMarket(context.cacheDir, community, refresh > 0)
    }
    val market = results[MarketSource.Market]
    val extra = results[community]
    val loading = market == null || (useCommunity && extra == null)
    val reason = when {
        plugins.busy -> "正在应用插件更改…"
        vm.busy -> "正在生成，结束后可更改插件"
        h.progress.isNotEmpty() -> h.progress
        !h.available -> "请先安装写作引擎，再管理插件"
        else -> ""
    }
    val installed = remember(local) { local.associateBy { it.name } }
    val pinned = remember(market) { market?.entries.orEmpty().associateBy { it.plugin.name } }
    val entries = remember(market, extra, tab, local) {
        val official = market?.entries.orEmpty()
        val communityEntries = extra?.entries.orEmpty()
        when (tab) {
            MarketTab.Browse -> official
            MarketTab.Community -> communityEntries.map { pinned[it.plugin.name] ?: it }
            MarketTab.Local -> {
                val available = (communityEntries + official).filter { it.plugin.name in installed }.associateBy { it.plugin.name }
                local.map { available[it.name] ?: MarketEntry(it) }
            }
        }
    }
    val categories = remember(entries) { entries.map { it.category }.filter { it.isNotEmpty() }.distinct() }
    val filter = category.takeIf { it in categories }.orEmpty()
    val visible by produceState(entries, entries, filter, query) {
        val term = query.trim()
        value = if (filter.isEmpty() && term.isEmpty()) entries else withContext(Dispatchers.Default) {
            entries.filter { (filter.isBlank() || it.category == filter) && it.matches(term) }
        }
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(tab, community, query, filter) { scroll.scrollToItem(0) }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("插件商店", back) {
            NavIcon(InkIcon.RefreshCw, "刷新插件目录", !loading) {
                results.clear()
                refresh++
            }
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            MarketTab.entries.forEach { item ->
                InkChoice(tab == item, { tab = item }, {
                    Text(if (item == MarketTab.Local) "已安装 · ${local.size}" else item.label)
                }, Modifier.weight(1f))
            }
        }
        InkSearch(query, { query = it }, "搜索名称、包名或关键词")
        if (loading || plugins.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (reason.isNotBlank()) Secondary(reason, Modifier.padding(vertical = 6.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll, contentPadding = PaddingValues(bottom = 28.dp)) {
            item {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (tab == MarketTab.Community) {
                        MarketMenu(community.label, listOf(MarketSource.Pro.label, MarketSource.Find.label)) {
                            community = if (it == MarketSource.Find.label) MarketSource.Find else MarketSource.Pro
                            prefs.edit().putBoolean("find", community == MarketSource.Find).apply()
                        }
                    }
                    if (categories.isNotEmpty()) MarketMenu(filter.ifEmpty { "全部分类" }, listOf("全部分类") + categories) {
                        category = if (it == "全部分类") "" else it
                    }
                    Secondary("${visible.size} 项", Modifier.align(Alignment.CenterVertically))
                }
                val notice = listOfNotNull(market?.notice, extra?.notice?.takeIf { useCommunity })
                    .filter { it.isNotBlank() }.distinct().joinToString("\n")
                if (notice.isNotBlank()) {
                    Text(notice, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { results.clear(); refresh++ }) { Text("重试") }
                }
                if (tab != MarketTab.Local) {
                    Secondary("仅支持 DSH Host / Agent 插件，不加载 Flutter 或网页界面。", Modifier.padding(bottom = 10.dp))
                }
                InkRule()
            }
            if (visible.isEmpty() && (!loading || tab == MarketTab.Local)) item {
                Secondary(
                    when {
                        tab == MarketTab.Local && local.isEmpty() -> "尚未安装插件，可从市场或社区选择。"
                        results[source]?.entries?.isEmpty() == true && tab != MarketTab.Local -> "暂无可用目录"
                        else -> "没有匹配的插件，试试其他关键词或分类。"
                    },
                    Modifier.padding(vertical = 20.dp),
                )
            }
            items(visible, key = { it.plugin.name }) { entry ->
                MarketRow(entry, installed[entry.plugin.name]) { selected = entry }
                FormRule()
            }
        }
    }
    if (plugins.error.isNotBlank()) {
        InkAlert(
            onDismissRequest = { plugins.clearError() },
            title = { Text("插件操作失败") },
            text = { Text(plugins.error) },
            confirmButton = { TextButton(onClick = { plugins.clearError() }) { Text("知道了") } },
        )
    } else selected?.let { choice ->
        val entry = pinned[choice.plugin.name] ?: choice
        val plugin = entry.plugin
        val existing = installed[plugin.name]
        val waiting = market == null && entry.source != null && entry.source != MarketSource.Market
        MarketDetails(entry, existing, if (waiting) "正在核对市场版本…" else reason, { selected = null }) { action ->
            if (!h.available || h.progress.isNotEmpty() || plugins.busy || vm.busy) return@MarketDetails
            selected = null
            when (action) {
                MarketAction.Install, MarketAction.Update -> plugins.install(plugin.copy(enabled = existing?.enabled ?: true))
                MarketAction.Disable, MarketAction.Enable -> plugins.enable(plugin.name, action == MarketAction.Enable)
                MarketAction.Remove -> plugins.remove(plugin.name)
            }
        }
    }
}

@Composable
private fun MarketMenu(label: String, choices: List<String>, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(label, Modifier.widthIn(max = 112.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(InkIcon.ChevronDown, null, Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(text = { Text(choice) }, onClick = { choose(choice); open = false })
            }
        }
    }
}

@Composable
private fun MarketRow(entry: MarketEntry, local: WritingPlugin?, open: () -> Unit) {
    val plugin = entry.plugin
    val state = when {
        local == null -> ""
        local.version in entry.withdrawn -> "已撤回"
        entry.updates(local) -> "可更新"
        local.enabled -> "已启用"
        else -> "已停用"
    }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "查看插件详情", onClick = open)
            .padding(vertical = 14.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(plugin.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Secondary(listOfNotNull(entry.category.takeIf { it.isNotBlank() }, "v${local?.version ?: plugin.version}").joinToString(" · "), lines = 1)
            Secondary(plugin.summary.ifBlank { plugin.name }, lines = 2)
        }
        if (state.isNotEmpty()) Text(state, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelLarge)
        Icon(InkIcon.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun MarketDetails(
    entry: MarketEntry,
    local: WritingPlugin?,
    reason: String,
    close: () -> Unit,
    apply: (MarketAction) -> Unit,
) {
    val plugin = entry.plugin
    var pending by remember(entry, local) { mutableStateOf<MarketAction?>(null) }
    val action = pending
    val withdrawn = local?.version in entry.withdrawn
    val ready = reason.isEmpty()
    val dismiss = { if (action != null) pending = null else close() }
    InkAlert(
        onDismissRequest = dismiss,
        title = { Text(action?.let { "确认${it.label}" } ?: "插件详情") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(plugin.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(plugin.name)
                if (local != null) Text("当前版本 ${local.version} · ${if (local.enabled) "已启用" else "已停用"}")
                if (local == null || entry.updates(local)) Text("${entry.source?.label} · ${plugin.version}")
                if (withdrawn) Text("当前版本已被市场撤回，请停用并更新或卸载。", color = MaterialTheme.colorScheme.error)
                if (action == null) {
                    if (entry.author.isNotBlank()) Text("作者 · ${entry.author}")
                    if (plugin.summary.isNotBlank()) Text(plugin.summary)
                    if (local != null) {
                        FormRule()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LineButton({ pending = if (local.enabled) MarketAction.Disable else MarketAction.Enable }, enabled = ready && (local.enabled || !withdrawn)) {
                                Text(if (local.enabled) "停用" else "启用")
                            }
                            TextButton(onClick = { pending = MarketAction.Remove }, enabled = ready) { Text("卸载") }
                        }
                    }
                } else {
                    FormRule()
                    if (action == MarketAction.Install || action == MarketAction.Update || action == MarketAction.Enable) {
                        Text("第三方插件可接触书稿并访问网络。请确认你信任此插件及其来源。", color = MaterialTheme.colorScheme.error)
                        if (action != MarketAction.Enable) {
                            Text("安装时禁用脚本。仅加载 Host / Agent 功能，不支持 DSH Go 专属 Flutter 或 Web 界面。")
                            if (entry.risk.isNotBlank()) Text("市场静态风险：${entry.risk}，不代表安全保证。")
                            Secondary(if (plugin.integrity.isNotEmpty()) "市场校验值 · ${plugin.integrity}" else "社区目录未提供独立校验值。")
                        }
                    }
                    Text("更改后将自动重启写作引擎。")
                }
                if (!ready) Secondary(reason, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(if (action == null) "关闭" else "取消") } },
        confirmButton = {
            when {
                action != null -> InkButton({ apply(action) }, enabled = ready) { Text("确认${action.label}") }
                local == null -> InkButton({ pending = MarketAction.Install }, enabled = ready) { Text("安装") }
                entry.updates(local) -> InkButton({ pending = MarketAction.Update }, enabled = ready) { Text("更新") }
            }
        },
    )
}
