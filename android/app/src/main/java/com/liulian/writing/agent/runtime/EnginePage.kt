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
    var reinstall by remember { mutableStateOf(false) }
    val status =
        when {
            h.progress.isNotBlank() -> h.progress
            !h.supported && !h.available -> "此架构可安装内嵌版"
            !h.available -> "尚未安装 · 轻量模式"
            !h.active -> "已停止 · 轻量模式"
            vm.busy -> "正在生成 · 本机调用"
            h.problem.isNotEmpty() -> "环境待检查"
            else -> "已就绪 · ${h.mode.title}"
        }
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
                Column {
                    Text("DeepSeek Harness", style = MaterialTheme.typography.titleLarge)
                    Text(status, style = MaterialTheme.typography.bodyMedium, color = c.primary)
                }
            }
            if (h.progress.isNotBlank()) InkProgress(Modifier.fillMaxWidth(), h.installFraction?.let { { it } })
            if (h.problem.isNotBlank()) Text(h.problem, color = c.error, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
                listOf("DSH" to "v${h.version}", "运行时" to (if (h.active) h.mode.title else "QuickJS")).forEach {
                    (label, version) ->
                    Column(Modifier.weight(1f)) {
                        Text(version, style = MaterialTheme.typography.titleMedium)
                        Secondary(label)
                    }
                }
            }
            if (!h.available) InkButton(h::install, Modifier.fillMaxWidth(), idle) { Text("安装环境并自检 · ${h.installSize}") }
            else
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InkButton({ h.verify(true) }, Modifier.weight(1f), idle && !h.active) { Text("启动") }
                    LineButton({ h.enable(false) }, Modifier.weight(1f), idle && h.active) { Text("停止") }
                    LineButton({ h.verify(true) }, Modifier.weight(1f), idle && h.active) { Text("重启") }
                }
            Secondary(
                if (h.supported) "手机 Linux · npm 离线安装官方 DSH CLI，使用写作配置。请预留 1 GB。"
                else "此设备仅支持 QuickJS 轻量模式，不含 Linux 命令行。",
                Modifier.padding(horizontal = 6.dp),
            )
            ActionLine(InkIcon.Sparkles, "Skill 与 MCP", "管理写作技能与外部工具") { extensions() }
            SectionCaption("启动")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column {
                    EngineToggle("打开应用时启用", "下次冷启动生效", h.autoStart, idle && h.available, h::setStartup)
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    EngineToggle("失败时自动切换", "仅在尚未请求模型时切至轻量模式", h.fallback, idle, h::setRecovery)
                }
            }
            EngineLogPanel(h.logs, { text -> context.copyPlainText(text, "已复制引擎日志", vm::notify) }) { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, "分享日志")) }
                    .onFailure { vm.notify("当前无法分享") }
            }
            Secondary("本次运行最近 300 行。书稿、密钥和通信内容已隐藏。", Modifier.padding(horizontal = 6.dp))
            SectionCaption("运行环境")
            PaperPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    if (h.available)
                        ActionLine(InkIcon.Workflow, "离线诊断", "用测试章节检查工具调用，不消耗额度") {
                            if (idle) h.verify(false) else vm.notify("请等待当前操作完成")
                        }
                    if (h.available)
                        ActionLine(InkIcon.RefreshCw, "重新安装", "离线安装材料 · ${h.installSize}") {
                            if (idle) reinstall = true else vm.notify("请等待当前操作完成")
                        }
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Secondary("Android ${Build.VERSION.RELEASE} · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                        Secondary(h.fingerprint)
                    }
                }
            }
        }
    }
    if (reinstall)
        InkAlert(
            onDismissRequest = { reinstall = false },
            title = { Text("重新安装本机引擎？") },
            text = { Text("自检通过后会启用新环境并打开自动启动，作品和密钥不受影响。") },
            confirmButton = {
                TextButton(
                    {
                        reinstall = false
                        h.install()
                    },
                    enabled = idle,
                ) {
                    Text("重新安装")
                }
            },
            dismissButton = { TextButton({ reinstall = false }) { Text("取消") } },
        )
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
                Text("${lines.size} 行", Modifier.weight(1f).padding(start = 10.dp), color = Color(0xFFBBB7B0), fontSize = 13.sp)
                IconButton({ copy(text) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Copy, "复制日志", Modifier.size(19.dp)) }
                IconButton({ share(text) }, enabled = lines.isNotEmpty()) { Icon(InkIcon.Upload, "分享日志", Modifier.size(19.dp)) }
            }
            Text(
                text.ifEmpty { "暂无日志。运行离线诊断或发送消息后查看。" },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 108.dp, max = 320.dp)
                    .drawWithContent {
                        drawContent()
                        val edge = 20.dp.toPx()
                        if (scroll.canScrollBackward) drawRect(Brush.verticalGradient(listOf(ink, Color.Transparent), endY = edge))
                        if (scroll.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Transparent, ink), startY = size.height - edge))
                    }.verticalScroll(scroll),
                fontSize = 13.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun EngineToggle(title: String, hint: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled) { change(!value) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Secondary(hint)
        }
        Switch(value, change, enabled = enabled)
    }
}
