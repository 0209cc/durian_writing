package com.liulian.writing

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun EnginePage(vm: Notebook, back: () -> Unit, extensions: () -> Unit) {
    val h = vm.harness
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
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
                    Text(h.installSize)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkButton(h::start, Modifier.weight(1f), idle && !h.active) { Text("启动") }
                    LineButton(h::stop, Modifier.weight(1f), idle && h.active) { Text("停止") }
                    LineButton(h::start, Modifier.weight(1f), idle && h.active) { Text("重启") }
                }
                EngineToggle("打开应用时启用", h.autoStart, idle, h::setStartup)
            } else if (h.supported) InkButton(h::install, Modifier.fillMaxWidth(), idle) { Text("联网安装 DSH") }
            ActionLine(InkIcon.Sparkles, "Skill 与 MCP", action = extensions)
            EngineLogPanel(h.logs, { text -> context.copyPlainText(text, "已复制引擎日志", vm::notify) }) { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, "分享日志")) }
                    .onFailure { vm.notify("当前无法分享") }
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
                    Secondary("默认安装源 · ${remember { java.net.URI(npmRegistry).host }}")
                    Secondary("Android ${Build.VERSION.RELEASE} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                }
            }
        }
    }
}

@Composable
private fun EngineLogPanel(lines: List<String>, copy: (String) -> Unit, share: (String) -> Unit) {
    val text = remember(lines) { lines.joinToString("\n") }
    val scroll = rememberScrollState()
    val ink = Color(0xFF171614)
    // 仅在读者停留在末尾时跟随新输出；查看历史行时不要抢走滚动位置。
    LaunchedEffect(scroll) {
        var previous = 0
        snapshotFlow { scroll.maxValue }.collect { end ->
            if (end != Int.MAX_VALUE) {
                if (scroll.value >= previous && !scroll.isScrollInProgress) scroll.scrollTo(end)
                previous = end
            }
        }
    }
    Surface(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        color = ink, contentColor = Color(0xFFF5F3EF), shape = RoundedCornerShape(21.dp),
    ) {
        Column(Modifier.padding(top = 4.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("日志", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                IconButton({ copy(text) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Copy, "复制日志", Modifier.size(19.dp)) }
                IconButton({ share(text) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Upload, "分享日志", Modifier.size(19.dp)) }
            }
            Text(
                text.ifEmpty { "暂无日志" },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 108.dp, max = 320.dp)
                    .drawWithContent {
                        drawContent()
                        val edge = 20.dp.toPx()
                        if (scroll.canScrollBackward) drawRect(Brush.verticalGradient(listOf(ink, Color.Transparent), endY = edge))
                        if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, ink), startY = size.height - edge))
                    }.verticalScroll(scroll),
                fontSize = 15.sp, lineHeight = 22.sp, fontFamily = FontFamily.Monospace,
            )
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
