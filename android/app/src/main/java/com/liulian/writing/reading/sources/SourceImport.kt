package com.liulian.writing

import android.graphics.BitmapFactory
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.InputStream
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val SOURCE_EXAMPLE =
    "https://cdn.gh-proxy.org/https://raw.githubusercontent.com/XIU2/Yuedu/master/shuyuan"
private const val QR_IMAGE_LIMIT = 12 * 1024 * 1024

internal data class SourceBatch(val additions: List<StudySource>, val duplicates: Int, val skipped: List<String>) {
    val summary
        get() = "新增 ${additions.size} 个，重复 $duplicates 个，不兼容 ${skipped.size} 个"
}

internal fun sourceAddress(text: String): HttpUrl {
    val raw = text.trim()
    val url = raw.toHttpUrlOrNull()
    if (
        raw.length > 4096 ||
            !raw.startsWith("https://", true) ||
            raw.any { it.isWhitespace() || it == '\\' || it.isISOControl() } ||
            url == null ||
            !url.isHttps ||
            url.username.isNotEmpty() ||
            url.password.isNotEmpty() ||
            url.fragment != null ||
            !isPublicStudyHost(url.host)
    )
        throw StudyError("请填写公网 HTTPS 书源直链，不含账号、密码或锚点")
    return url
}

// 和搜书共用公网地址检查和取消机制并只允许跳转到同源的加密地址
internal suspend fun downloadSources(text: String, existing: List<StudySource>): SourceBatch =
    readingRequest(okhttp3.Request.Builder().url(sourceAddress(text)).build(), SOURCE_LIMIT) { request, limit ->
        readBody(request) { body ->
            if (body.contentLength() > limit) throw StudyError(SOURCE_TOO_LARGE)
            readSourceBatch(body.byteStream(), existing)
        }
    }

private fun InputStream.boundedBytes(limit: Int, tooLarge: String): ByteArray {
    val bytes = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = read(buf)
        if (n < 0) break
        if (bytes.size() + n > limit) throw StudyError(tooLarge)
        bytes.write(buf, 0, n)
    }
    return bytes.toByteArray()
}

internal fun readSourceQr(input: InputStream): String {
    val data = input.boundedBytes(QR_IMAGE_LIMIT, "二维码图片超过 12 MB，请裁剪后重试")
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    val longest = maxOf(options.outWidth, options.outHeight)
    if (longest !in 1..32768) throw StudyError("图片尺寸无效，请重新选择二维码图片")
    while (longest / options.inSampleSize.coerceAtLeast(1) > 2048) options.inSampleSize =
        options.inSampleSize.coerceAtLeast(1) * 2
    options.inJustDecodeBounds = false
    val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: throw StudyError("无法读取图片，请换一张二维码截图")
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    try {
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    } finally {
        bitmap.recycle()
    }
    val luminance = RGBLuminanceSource(w, h, pixels)
    for (source in listOf(luminance, luminance.invert())) try {
        return QRCodeReader()
            .decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true))
            .text
    } catch (_: ReaderException) {
        /* 原图识别失败后再试黑白反转的图片 */
    }
    throw StudyError("未识别到二维码，请选择包含完整二维码的清晰图片")
}
