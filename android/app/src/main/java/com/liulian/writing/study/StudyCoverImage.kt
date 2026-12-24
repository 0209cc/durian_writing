package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

private val covers by lazy {
    object : LruCache<String, String>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: String) = value.length + key.length
    }
}
private val coverSlots = Semaphore(3)
private val imageClient by lazy { readerHttp.newBuilder().callTimeout(9, TimeUnit.SECONDS).build() }
// 番茄给不同的书共用同张占位图而详情页也可能出现它
// 查缓存之前就要排除占位图以免旧记录里存的地址被当作封面
private const val fanqieSkeleton = "5cb03bd354145bc7815a5e09d4b15cfc"

internal fun studyCoverAddress(raw: String) =
    raw.takeIf { it.length in 1..2048 }
        ?.toHttpUrlOrNull()
        ?.takeIf {
            it.isHttps &&
                it.port == 443 &&
                it.username.isEmpty() &&
                it.password.isEmpty() &&
                isPublicStudyHost(it.host) &&
                !it.host.endsWith(".local") &&
                it.pathSegments.none { part -> part.contains(fanqieSkeleton, ignoreCase = true) }
        }

// 离线只保留检查过的封面而不直接保存下载的原始数据
internal fun encodeStudyCover(bytes: ByteArray): String {
    val o =
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    require(o.outWidth in 1..16384 && o.outHeight in 1..16384)
    while (maxOf(o.outHeight, o.outWidth) > 960 * o.inSampleSize) o.inSampleSize *= 2
    o.inJustDecodeBounds = false
    val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o))
    try {
        val out = ByteArrayOutputStream()
        for (quality in listOf(86, 68, 45)) {
            out.reset()
            if (image.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= 384 * 1024)
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
        return ""
    } finally {
        image.recycle()
    }
}

internal suspend fun fetchStudyCover(url: String): String {
    val address = studyCoverAddress(url) ?: return ""
    covers.get(url)?.let {
        return it
    }
    return coverSlots.withPermit {
        covers.get(url)?.let {
            return it
        }
        withContext(Dispatchers.IO) {
            val call =
                imageClient.newCall(
                    Request.Builder().url(address).header("Accept", "image/jpeg, image/png, image/webp").build()
                )
            val cancel =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
            try {
                val bytes =
                    call.execute().use { response ->
                        require(response.code == 200)
                        val body = requireNotNull(response.body)
                        val limit = 4L * 1024 * 1024
                        require(body.contentLength() <= limit && !body.source().request(limit + 1))
                        body.bytes()
                    }
                ensureActive()
                encodeStudyCover(bytes).also { if (it.isNotEmpty()) covers.put(url, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ""
            } finally {
                cancel.cancel()
            }
        }
    }
}

// 图片和榜单记录分开存以免翻看往期榜单时解码所有封面
// 只有榜单封面写入磁盘而搜索记录只留在内存
private val imageLocks = Array(32) { Mutex() }
private val imageWrites = Mutex()

internal suspend fun Context.radarImage(url: String, fetch: suspend (String) -> String = ::fetchStudyCover): String {
    if (url.isBlank()) return ""
    return withContext(Dispatchers.IO) {
        if (studyCoverAddress(url) == null) return@withContext ""
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val name = hash.joinToString("") { "%02x".format(it) } + ".jpg"
        val dir = File(filesDir, "radar-covers")
        val target = File(dir, name)
        imageLocks[hash.first().toInt() and 31].withLock {
            val disk = AtomicFile(target)
            val stored = runCatching { disk.readFully() }.getOrNull()
            if (stored != null && stored.size in 1..384 * 1024) {
                target.setLastModified(System.currentTimeMillis())
                return@withLock Base64.encodeToString(stored, Base64.NO_WRAP)
            }
            val image = fetch(url)
            if (image.isNotBlank())
                imageWrites.withLock {
                    try {
                        dir.mkdirs()
                        disk.writeAtomically { it.write(Base64.decode(image, Base64.DEFAULT)) }
                        var total = 0L
                        dir.listFiles()
                            .orEmpty()
                            .filter { it.extension == "jpg" }
                            .sortedByDescending { it.lastModified() }
                            .forEach {
                                total += it.length()
                                if (total > 32L * 1024 * 1024) AtomicFile(it).delete()
                            }
                    } catch (_: java.io.IOException) {
                        /* 磁盘写满时也要保留榜单 */
                    }
                }
            image
        }
    }
}

internal suspend fun Context.cacheRadarImages(day: RadarDay) = coroutineScope {
    day.books.map { it.coverUrl }.filter(String::isNotBlank).distinct().forEach { url -> launch { radarImage(url) } }
}

// 网络和磁盘返回的图片都经过统一转换
// 即使旧缓存也要检查尺寸并在解码成功前保留清楚可读的书名
internal fun decodeStudyCover(encoded: String): ImageBitmap? {
    if (encoded.length !in 4..512 * 1024) return null
    val bytes =
        try {
            Base64.decode(encoded, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            return null
        }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outMimeType != "image/jpeg" || options.outWidth !in 1..960 || options.outHeight !in 1..960) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

@Composable
internal fun RemoteStudyCover(title: String, url: String, modifier: Modifier = Modifier, ranking: Boolean = false) =
    key(url, ranking) {
        val context = LocalContext.current.applicationContext
        val image by
            produceState<ImageBitmap?>(null, url, ranking) {
                val encoded = if (ranking) context.radarImage(url) else fetchStudyCover(url)
                value = withContext(Dispatchers.Default) { decodeStudyCover(encoded) }
            }
        val colors = MaterialTheme.colorScheme
        Box(
            modifier.size(44.dp, 62.dp).clip(RoundedCornerShape(4.dp)).background(colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = image
            if (bitmap != null) Image(bitmap, "${title}的封面", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else
                Text(
                    title.ifBlank { "暂无封面" },
                    Modifier.padding(3.dp).clearAndSetSemantics { contentDescription = "${title}暂无封面" },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
        }
    }
