package com.liulian.writing

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

@Composable
fun About() {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    var result by rememberSaveable { mutableStateOf("") }
    var showStar by rememberSaveable { mutableStateOf(true) }
    var license by rememberSaveable { mutableStateOf(false) }
    var changes by rememberSaveable { mutableStateOf(false) }
    if (changes) {
        InkAlert(
            onDismissRequest = { changes = false },
            title = { Text("榴莲写作 ${BuildConfig.VERSION_NAME}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("更新内容", style = MaterialTheme.typography.titleMedium, color = c.tertiary)
                    Text("• 新建大纲卡、情节卡和角色卡改用小幅水墨笔触。\n• 智能体可调整目录、书名、封面和简介。\n• 本机引擎改用国内镜像，日志下方可查看运行环境。")
                    Text("修复内容", style = MaterialTheme.typography.titleMedium, color = c.tertiary)
                    Text("• 重新打开作品时默认进入章节页。\n• 修复部分设备安装 DSH 时的域名解析错误（EBUSY）。\n• 恢复码字设置、模型和写作技能的说明。")
                }
            },
            confirmButton = { TextButton({ changes = false }) { Text("关闭") } },
        )
    }
    if (license) {
        val terms = remember { context.assets.open("GPL-3.0.txt").bufferedReader().use { it.readText() } }
        InkAlert(
            onDismissRequest = { license = false },
            title = { Text("GPL-3.0-only") },
            text = { Secondary("榴莲写作自有代码采用 GNU GPL 第三版，不提供担保。第三方组件与素材保留各自许可。\n\n$terms") },
            confirmButton = { TextButton({ license = false }) { Text("关闭") } },
        )
    }
    fun open(path: String = "") {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(projectUrl + path)))
        } catch (_: ActivityNotFoundException) {
            result = "未安装浏览器，请访问 $projectUrl"
        }
    }
    Column(Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(PaperSpace.group)) {
        Text("关于与更新", style = MaterialTheme.typography.headlineSmall)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PaperSpace.group),
        ) {
            Image(
                painterResource(R.drawable.quill),
                null,
                Modifier.size(56.dp).background(Color(0xFFF5EFDF), MaterialTheme.shapes.medium),
            )
            Column {
                Text("榴莲写作", style = MaterialTheme.typography.titleLarge)
                Text(
                    "版本 ${BuildConfig.VERSION_NAME}  ·  构建 ${BuildConfig.VERSION_CODE}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                )
            }
        }
        Text("书稿保存在本机，使用 AI 时会将相关内容发给所选模型。", style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            TextButton({ changes = true }) { Text("更新与修复") }
            TextButton({ license = true }) { Text("开源许可 · GPL-3.0-only") }
        }
        if (showStar)
            PaperPanel(Modifier.fillMaxWidth(), 12) {
                Row(
                    Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(InkIcon.Sparkles, null, Modifier.size(18.dp), c.tertiary)
                    TextButton({ open() }) { Text("去点 Star") }
                    Spacer(Modifier.weight(1f))
                    IconButton({ showStar = false }) { Icon(InkIcon.X, "关闭推荐", Modifier.size(16.dp)) }
                }
            }
        HorizontalDivider()
        AppUpdateSection()
        if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodySmall, color = c.tertiary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            TextButton({ open() }) { Text("GitHub 项目") }
            TextButton({ open("/releases") }) { Text("查看发布页") }
        }
    }
}
