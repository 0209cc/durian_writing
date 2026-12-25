package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal fun ContentResolver.writeBackup(uri: Uri, library: Library) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val snapshot = LibraryBackup.encode(library)
    checkNotNull(openOutputStream(uri, "wt")).use { it.write(snapshot) }
}

internal fun ContentResolver.readBackup(uri: Uri): BackupPreview {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    return checkNotNull(openInputStream(uri)).use(LibraryBackup::decode)
}

private const val DAV_NAME = "durian-writing.llbk"

// 输入目录，或指定某一份 .llbk 文件。固定写入备份扩展名，避免误覆盖其他文档。
internal fun backupDestination(address: String): HttpUrl? {
    val raw = address.trim()
    if (!raw.startsWith("https://", ignoreCase = true) || raw.length > 2048 ||
        raw.any { it.isISOControl() || it == '\\' } || '@' in raw.substring(8).substringBefore('/')) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null) return null
    return if (url.pathSegments.last().endsWith(".llbk", ignoreCase = true)) url
    else url.newBuilder().addPathSegment(DAV_NAME).build()
}

private val backupClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
}

/** 仅在一次操作期间持有认证头，不保存到配置、书库或日志。 */
internal class BackupDav(address: String, user: String, password: String, private val calls: Call.Factory = backupClient) {
    val file = backupDestination(address) ?: throw BackupError("请填写 HTTPS 目录地址，不含账号、参数或片段。")
    private val auth = when {
        user.isBlank() || ':' in user || password.isEmpty() || user.any { it.isISOControl() } || password.any { it.isISOControl() } ->
            throw BackupError("请检查 WebDAV 账号和应用密码。")
        else -> Credentials.basic(user.trim(), password, Charsets.UTF_8)
    }

    suspend fun upload(library: Library) {
        val bytes = LibraryBackup.encode(library)
        val body = bytes.toRequestBody("application/octet-stream".toMediaType())
        exchange(request().put(body).build()) { response ->
            if (response.code !in setOf(200, 201, 204)) throw BackupError("服务器未确认写入，请检查目标文件。")
        }
    }

    suspend fun download(): BackupPreview = exchange(request().get().build()) { response ->
        if (response.code != 200) throw BackupError("未收到完整备份，请检查 WebDAV 文件。")
        LibraryBackup.decode(checkNotNull(response.body).byteStream())
    }

    private fun request() = Request.Builder().url(file)
        .header("Authorization", auth).header("Cache-Control", "no-store, no-cache")

    private suspend fun <T> exchange(request: Request, read: (Response) -> T): T = suspendCancellableCoroutine { result ->
        val call = calls.newCall(request)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                result.resumeWith(Result.failure(BackupError("WebDAV 连接失败，请检查网络、证书和地址。")))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use {
                        if (!it.isSuccessful) throw BackupError(when (it.code) {
                            in 300..399 -> "为保护凭据，不跟随重定向。请填写最终 HTTPS 地址。"
                            401, 403 -> "认证失败或权限不足，请检查账号、应用密码和读写权限。"
                            404, 409 -> "目录或备份文件不存在，请先在服务器创建目录。"
                            413, 507 -> "服务器空间不足或文件超出上传限制。"
                            else -> "WebDAV 请求失败（${it.code}）。"
                        })
                        read(it)
                    }
                    result.resumeWith(Result.success(value))
                } catch (e: Exception) {
                    result.resumeWith(Result.failure(e))
                }
            }
        })
    }
}
