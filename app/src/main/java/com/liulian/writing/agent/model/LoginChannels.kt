package com.liulian.writing

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

// 头像可能托管在第三方 CDN。独立客户端，不附带任何账号、Cookie 或自定义头。
private val pictures by lazy {
    OkHttpClient.Builder().followRedirects(false).callTimeout(10, TimeUnit.SECONDS).dns(object : Dns {
        override fun lookup(hostname: String) = Dns.SYSTEM.lookup(hostname).filterNot { it.isLoopbackAddress || it.isAnyLocalAddress || it.isLinkLocalAddress ||
            it.isSiteLocalAddress || it.isMulticastAddress || (it.address.size == 16 && it.address[0].toInt() and 254 == 252) }
    }).build()
}

private suspend fun avatarImage(address: String): ImageBitmap? = withContext(Dispatchers.IO) {
    val url = address.toHttpUrlOrNull() ?: return@withContext null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return@withContext null
    runCatching {
        pictures.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val source = checkNotNull(response.body).source()
            check(response.isSuccessful && !source.request(2L * 1024 * 1024 + 1))
            val bytes = source.readByteArray()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            check(options.outWidth in 1..8192 && options.outHeight in 1..8192)
            options.inJustDecodeBounds = false
            while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 256) options.inSampleSize *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    }.getOrNull()
}

@Composable
private fun ChannelIcon(title: String, avatar: String, size: Int) {
    val c = MaterialTheme.colorScheme
    val image by key(avatar) { produceState<ImageBitmap?>(null) { if (avatar.isNotEmpty()) value = avatarImage(avatar) } }
    Box(Modifier.size(size.dp).clip(CircleShape).background(c.onSurface.copy(alpha = .065f)), contentAlignment = Alignment.Center) {
        val bitmap = image
        if (bitmap != null) Image(bitmap, "账号头像", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(title.take(1).uppercase(), color = c.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun ChannelRow(title: String, subtitle: String, avatar: String = "", active: Boolean = false,
    login: Boolean = false, click: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (login) "登录$title" else "管理$title", onClick = click)
        .heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ChannelIcon(title, avatar, 36)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Secondary(subtitle, lines = 3)
        }
        if (login) Text("登录", Modifier.background(c.onSurface.copy(alpha = .07f), CircleShape)
            .padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
        else {
            if (active) Box(Modifier.size(9.dp).background(c.tertiary, CircleShape))
            Icon(InkIcon.ChevronRight, null, Modifier.size(20.dp), c.onSurfaceVariant)
        }
    }
}

@Composable
internal fun LoginChannels(vm: Notebook, choose: (Provider) -> Unit) {
    val controller = vm.logins
    fun provider(kind: LoginKind) = vm.models.providers.firstOrNull { it.account?.kind == kind }
    val deep = provider(LoginKind.DeepSeek)
    LaunchedEffect(deep?.account) { controller.refresh(deep) }
    var selected by remember { mutableStateOf<LoginKind?>(null) }
    @Composable fun row(kind: LoginKind) {
        val p = provider(kind)
        val account = p?.account
        val info = controller.details.takeIf { kind == LoginKind.DeepSeek }
        val name = info?.name ?: account?.name.orEmpty()
        val description = when {
            account == null -> kind.hint
            !account.active -> "授权已失效 · 重新登录"
            else -> listOfNotNull(name.ifBlank { "已登录" }, if (p.id == vm.models.selected) "使用中" else null,
                if (kind == LoginKind.DeepSeek) info?.balance?.takeIf { it.isNotBlank() }
                    ?: if (controller.fetching) "查询余额中…" else "余额未获取" else null).joinToString(" · ")
        }
        ChannelRow(kind.title, description, info?.avatar ?: account?.avatar.orEmpty(),
            active = account?.active == true, login = account == null) {
            if (account == null) controller.signIn(kind) else selected = kind
        }
    }
    SectionCaption("官方")
    PaperPanel(Modifier.fillMaxWidth()) { row(LoginKind.DeepSeek) }
    SectionCaption("订阅")
    PaperPanel(Modifier.fillMaxWidth()) {
        Column {
            row(LoginKind.Codex)
            HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
            row(LoginKind.Go)
        }
    }
    selected?.let { kind ->
        val p = provider(kind) ?: return@let
        val account = p.account ?: return@let
        val info = controller.details.takeIf { kind == LoginKind.DeepSeek }
        PaperSheet(kind.title, { selected = null }) {
            ChannelIcon(kind.title, info?.avatar ?: account.avatar, 64)
            Text((info?.name ?: account.name).ifBlank { kind.hint }, style = MaterialTheme.typography.titleMedium)
            if (!account.active) Text("授权已失效，请重新登录", color = MaterialTheme.colorScheme.error)
            else {
                if (kind == LoginKind.DeepSeek) {
                    Text(if (controller.fetching) "正在查询余额…" else info?.balance?.ifBlank { null } ?: "余额未获取")
                    TextButton({ controller.refresh(p) }, enabled = !controller.fetching) {
                        Icon(InkIcon.RefreshCw, null, Modifier.size(16.dp))
                        Text("  刷新资料和余额")
                    }
                }
                if (kind == LoginKind.Go) Secondary("套餐可能限制非编程请求")
                InkButton({ selected = null; choose(p) }, Modifier.fillMaxWidth()) { Text("选择模型 · ${p.models.size} 个") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (!account.active) TextButton({ selected = null; controller.signIn(kind) }) { Text("重新登录") }
                TextButton({ selected = null; controller.signOut(p) }) {
                    Text("退出登录", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    controller.pending?.let { kind ->
        InkAlert(controller::cancel, title = { Text("登录 ${kind.title}") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (controller.browserReady) "请在浏览器中确认授权" else "正在获取授权网页…")
                if (controller.code.isNotEmpty()) Text("核对设备码：${controller.code}", style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }, confirmButton = { TextButton(controller::reopen, enabled = controller.browserReady) { Text("重开网页") } },
            dismissButton = { TextButton(controller::cancel) { Text("取消登录") } })
    }
    if (controller.problem.isNotEmpty()) InkAlert(controller::clearError, title = { Text("登录未完成") },
        text = { Text(controller.problem) }, confirmButton = { TextButton(controller::clearError) { Text("知道了") } })
}
