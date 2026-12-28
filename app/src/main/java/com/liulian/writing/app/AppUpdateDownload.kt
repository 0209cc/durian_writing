package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Response

class UpdateFileProvider : FileProvider()

internal fun <T> matchesUpdate(
    installedPackage: String, installedCode: Long, installedKeys: Set<T>,
    apkPackage: String, apkCode: Long, apkKeys: Set<T>, expectedBuild: Int,
) = installedPackage == apkPackage && apkCode == expectedBuild.toLong() && apkCode > installedCode &&
    installedKeys.isNotEmpty() && installedKeys == apkKeys

@Suppress("DEPRECATION")
internal fun verifyUpdatePackage(context: Context, file: File, build: Int) {
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    fun PackageInfo.keys() = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners.orEmpty().toSet()
        else signatures.orEmpty().toSet()
    val installed = pm.getPackageInfo(context.packageName, flags)
    val apk = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
    require(matchesUpdate(
        installed.packageName, PackageInfoCompat.getLongVersionCode(installed), installed.keys(),
        apk.packageName, PackageInfoCompat.getLongVersionCode(apk), apk.keys(), build,
    ))
}

internal fun copyUpdate(
    input: InputStream, file: File, update: AppUpdate, length: Long,
    progress: (Long, Long?) -> Unit,
) {
    require(length == -1L || length in 1..maxApkBytes)
    require(length == -1L || update.size == null || update.size == length)
    val expected = update.size ?: length.takeIf { it > 0 }
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = ByteArray(64 * 1024)
    var count = 0L
    var last = 0L
    file.outputStream().buffered().use { output ->
        while (true) {
            val n = input.read(bytes)
            if (n == -1) break
            count += n
            require(count <= (expected ?: maxApkBytes))
            digest.update(bytes, 0, n)
            output.write(bytes, 0, n)
            if (count - last >= 256 * 1024) {
                progress(count, expected)
                last = count
            }
        }
    }
    require(count > 0 && (expected == null || count == expected))
    val hash = digest.digest().joinToString("") { "%02x".format(it) }
    require(update.sha256 == null || hash.equals(update.sha256, true))
    progress(count, expected)
}

internal suspend fun downloadUpdate(
    context: Context, update: AppUpdate, progress: (String, Long, Long?) -> Unit,
): File = withContext(Dispatchers.IO) {
    require(update.build > BuildConfig.VERSION_CODE)
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
    val apk = File.createTempFile("build-${update.build}-", ".apk", dir)
    var verified = false
    try {
        for (source in update.sources) {
            ensureActive()
            val label = if (source == update.url) "GitHub" else source.toHttpUrl().host
            progress(label, 0, update.size)
            fun save(response: Response) {
                if (response.code != 200) throw IOException("HTTP ${response.code}")
                val body = requireNotNull(response.body)
                copyUpdate(body.byteStream(), apk, update, body.contentLength()) { count, total ->
                    ensureActive()
                    progress(label, count, total)
                }
            }
            try {
                val redirect = updateRequest(source, download = true) { response ->
                    if (source == update.url && response.isRedirect) {
                        githubAssetRedirect(requireNotNull(response.header("Location")))
                    } else {
                        save(response)
                        null
                    }
                }
                if (redirect != null) updateRequest(redirect, download = true, read = ::save)
                ensureActive()
                progress("", apk.length(), apk.length())
                verifyUpdatePackage(context, apk, update.build)
                ensureActive()
                verified = true
                return@withContext apk
            } catch (e: Exception) {
                ensureActive()
                if (source == update.url) throw e
            }
        }
        throw IOException()
    } finally {
        if (!verified) apk.delete()
    }
}

internal fun openUpdateInstaller(context: Context, apk: File) {
    require(apk.isFile && context.packageManager.canRequestPackageInstalls())
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })
}
