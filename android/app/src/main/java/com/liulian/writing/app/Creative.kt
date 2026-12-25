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
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val repository = "0209cc/durian_writing"
private const val projectUrl = "https://github.com/$repository"
private val updates by lazy { OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).followRedirects(false).build() }

// 不同安装包可能显示相同的版本名所以只比较发布标签里的构建号
internal fun releaseStatus(tag: String, current: Int): String {
    val build =
        Regex("(?:build-|v[0-9.]+-build[.-])([0-9]+)").matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()
            ?: return "最新发布：${tag.take(48)}，请在发布页核对版本。"
    return if (build > current) "发现新版本：构建 $build" else "已是最新版本"
}

private suspend fun checkRelease() =
    withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://api.github.com/repos/$repository/releases/latest").build()
        try {
            updates.newCall(request).execute().use { response ->
                when (response.code) {
                    404 -> "未找到公开版本。私有仓库请登录 GitHub 后查看。"
                    200 ->
                        releaseStatus(
                            JSONObject(response.body?.string().orEmpty()).getString("tag_name"),
                            BuildConfig.VERSION_CODE,
                        )
                    else -> "暂时无法获取版本，请稍后再试。"
                }
            }
        } catch (_: IOException) {
            "无法连接 GitHub，请检查网络。"
        } catch (_: org.json.JSONException) {
            "无法识别发布信息，请查看发布页。"
        }
    }

@Composable
fun About() {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf("") }
    var showStar by rememberSaveable { mutableStateOf(true) }
    var license by rememberSaveable { mutableStateOf(false) }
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
        Text("书稿保存在本机。使用 AI 时，相关内容会发送给所选模型。", style = MaterialTheme.typography.bodyMedium)
        TextButton({ license = true }) { Text("开源许可 · GPL-3.0-only") }
        if (showStar)
            PaperPanel(Modifier.fillMaxWidth(), 12) {
                Row(
                    Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(InkIcon.Sparkles, null, Modifier.size(18.dp), c.tertiary)
                    Text(
                        "喜欢榴莲写作？",
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    TextButton({ open() }) { Text("去点 Star") }
                    IconButton({ showStar = false }) { Icon(InkIcon.X, "关闭推荐", Modifier.size(16.dp)) }
                }
            }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("应用更新", style = MaterialTheme.typography.titleMedium)
                Text("来自 GitHub Releases", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            LineButton(
                {
                    checking = true
                    scope.launch {
                        try {
                            result = checkRelease()
                        } finally {
                            checking = false
                        }
                    }
                },
                enabled = !checking,
            ) {
                Icon(InkIcon.RefreshCw, null, Modifier.size(16.dp))
                Text(if (checking) "检查中…" else "检查更新", Modifier.padding(start = 6.dp))
            }
        }
        if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodySmall, color = c.tertiary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = PaperSpace.actions) {
            TextButton({ open() }) { Text("GitHub 项目") }
            TextButton({ open("/releases") }) { Text("查看发布页") }
        }
    }
}
