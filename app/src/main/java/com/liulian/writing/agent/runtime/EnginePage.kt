package com.liulian.writing

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EnginePage(vm: Notebook, back: () -> Unit, open: (Page) -> Unit) {
    val h = vm.harness
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val idle = !vm.busy && h.progress.isEmpty()
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        SectionHeader("本机引擎", back) {}
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    InkIcon.Zap,
                    null,
                    Modifier.size(56.dp).background(c.primaryContainer, CircleShape).padding(14.dp),
                    c.primary,
                )
                Column(Modifier.weight(1f)) {
                    Text("DeepSeek Harness", style = MaterialTheme.typography.titleLarge)
                    Text(h.status, color = c.primary)
                }
            }
            if (h.progress.isNotBlank()) InkProgress(Modifier.fillMaxWidth(), null)
            if (h.problem.isNotBlank()) Text(h.problem, color = c.error)
            if (h.available) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("v${h.version}")
                    Text("Node v$nodeVersion")
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkButton(h::start, Modifier.weight(1f), idle && !h.active) { Text("启动") }
                    LineButton(h::stop, Modifier.weight(1f), idle && h.active) { Text("停止") }
                    LineButton(h::start, Modifier.weight(1f), idle && h.active) { Text("重启") }
                }
                EngineToggle("打开应用时启用", h.autoStart, idle, h::setStartup)
            } else if (h.supported) InkButton(h::install, Modifier.fillMaxWidth(), idle) { Text("离线安装 DSH") }
            ActionLine(InkIcon.LayoutGrid, "插件商店") { open(Page.Market) }
            ActionLine(InkIcon.Sparkles, "Skill 与 MCP") { open(Page.Extensions) }
            EngineLogPanel(h.console.entries, { text ->
                if (text.length > 200_000) vm.notify("日志较长，请使用分享导出全文")
                else context.copyPlainText(text, "已复制引擎日志", vm::notify)
            }) { text ->
                scope.launch {
                    try {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        if (text.length <= 100_000) send.putExtra(Intent.EXTRA_TEXT, text)
                        else {
                            val uri = withContext(Dispatchers.IO) {
                                val dir = context.cacheDir.resolve("delivered")
                                check(dir.mkdirs() || dir.isDirectory)
                                val file = java.io.File.createTempFile("engine-", ".txt", dir)
                                file.writeText(text)
                                FileProvider.getUriForFile(context, "${context.packageName}.deliveries", file)
                            }
                            send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "分享日志"))
                    } catch (_: Exception) { vm.notify("当前无法分享") }
                }
            }
            SectionCaption("运行环境")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("tawcroot · Linux", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Secondary(when {
                            h.available -> "已安装"
                            !h.supported -> "设备不支持"
                            h.progress.isNotEmpty() -> "安装中"
                            else -> "未安装"
                        })
                    }
                    Secondary(if (h.available) "Ubuntu $ubuntuVersion" else "Ubuntu $ubuntuVersion · Node $nodeVersion")
                    Secondary("Android ${Build.VERSION.RELEASE} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                }
            }
        }
    }
}

private val ink = Color(0xFF171614)
internal val LogTone.color: Color get() = when (this) {
    LogTone.Command -> Color(0xFF95D8FF)
    LogTone.Output -> Color(0xFFF5F3EF)
    LogTone.Info -> Color(0xFFBDBDDC)
    LogTone.Success -> Color(0xFF8DE3B3)
    LogTone.Warning -> Color(0xFFFFCF7E)
    LogTone.Error -> Color(0xFFFF9691)
}

@Composable
private fun EngineLogPanel(lines: List<EngineLine>, copy: (String) -> Unit, share: (String) -> Unit) {
    fun export() = lines.joinToString("\n") { it.text }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val readingHistory by remember { derivedStateOf { scroll.canScrollBackward } }
    // 倒序布局使第 0 行始终在底部；翻阅旧记录时用稳定的行号固定阅读位置。
    if (!readingHistory && !scroll.isScrollInProgress && lines.isNotEmpty()) {
        LaunchedEffect(lines.last().id) { scroll.scrollToItem(0) }
    }
    Surface(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        color = ink, contentColor = LogTone.Output.color, shape = RoundedCornerShape(21.dp),
    ) {
        Column(Modifier.padding(top = 4.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("日志", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (readingHistory) IconButton({ scope.launch { scroll.scrollToItem(0) } }) {
                    Icon(InkIcon.ArrowDown, "回到最新日志", Modifier.size(20.dp))
                }
                IconButton({ copy(export()) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Copy, "复制日志", Modifier.size(19.dp)) }
                IconButton({ share(export()) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Upload, "分享日志", Modifier.size(19.dp)) }
            }
            val area = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 108.dp, max = 320.dp)
            if (lines.isEmpty()) Text("暂无日志", area)
            else LazyColumn(area, state = scroll, reverseLayout = true, verticalArrangement = Arrangement.Top) {
                items(lines.size, key = { lines[lines.lastIndex - it].id }) { index ->
                    val line = lines[lines.lastIndex - index]
                    Text(line.text, color = line.tone.color, fontSize = 13.sp, lineHeight = 19.sp,
                        fontFamily = FontFamily.Monospace, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp))
                }
            }
        }
    }
}

@Composable
private fun EngineToggle(title: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled) { change(!value) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(value, change, enabled = enabled)
    }
}
