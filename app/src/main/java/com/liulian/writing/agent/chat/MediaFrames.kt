package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

private const val FRAME_BYTES = 256 * 1024
private const val MAX_EDGE = 1280
private const val MAX_FRAMES = 8

/** 原始地址和来源标识以及图片数据和编码后的网址都不传给脚本或写入聊天记录 */
internal class MediaFrame(val label: String, val jpeg: ByteArray)

internal class MediaTurn(private val frames: List<MediaFrame>) {
    init {
        require(frames.size <= MAX_FRAMES && frames.all { it.jpeg.size in 1..FRAME_BYTES })
    }

    val count
        get() = frames.size

    fun attachTo(request: String): String {
        if (frames.isEmpty()) return request
        val body = JSONObject(request)
        val messages = body.getJSONArray("messages")
        val user =
            (messages.length() - 1 downTo 0)
                .map { messages.getJSONObject(it) }
                .firstOrNull { it.optString("role") == "user" } ?: throw AttachmentException("请求缺少用户消息，未发送附件")
        val parts =
            when (val original = user.get("content")) {
                is String -> JSONArray().put(textPart(original))
                is JSONArray -> original
                else -> throw AttachmentException("模型消息格式不兼容，未发送附件")
            }
        frames.forEach { frame ->
            val data = Base64.getEncoder().encodeToString(frame.jpeg)
            parts
                .put(textPart(frame.label))
                .put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$data"))
                )
        }
        user.put("content", parts)
        return body.toString()
    }

    private fun textPart(text: String) = JSONObject().put("type", "text").put("text", text)
}

internal fun List<ChatFile>.framesPerFile(): Int {
    val count = count { it.visual && it.sourceId != null }
    return if (count == 0) 0 else minOf(4, MAX_FRAMES / count)
}

/** 作者发送当前草稿后才在后台准备附件并在本轮工具调用中反复使用 */
internal fun Context.prepareMedia(files: List<ChatFile>): MediaTurn {
    require(files.size <= 4)
    val visual = files.filter { it.visual && it.sourceId != null }
    val frames = mutableListOf<MediaFrame>()
    val limit = files.framesPerFile()
    for (file in visual) {
        val src = original(file)
        val name = JSONObject.quote(file.name)
        try {
            when (file.kind) {
                "image" -> frames.add(MediaFrame("附件 $name · 缩放静态图", readImage(src)))
                "video" -> frames.addAll(videoSamples(src, name, limit))
                "pdf" -> frames.addAll(pdfPages(src, name, limit))
            }
        } catch (_: Exception) {
            throw AttachmentException("${file.name} 无法解码，可能已加密、损坏、尺寸过大或系统不支持。请移除或转换后重试。")
        }
    }
    return MediaTurn(frames)
}

internal fun videoSampleTimes(durationMs: Long, count: Int): List<Long> {
    require(durationMs in 1..86_400_000L && count in 1..4)
    return List(count) { i -> durationMs * 1000L * (2 * i + 1) / (2 * count) }
}

private fun videoSamples(file: File, name: String, count: Int): List<MediaFrame> {
    val reader = MediaMetadataRetriever()
    try {
        file.inputStream().use { reader.setDataSource(it.fd) }
        val width = checkNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)).toInt()
        val height = checkNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)).toInt()
        val ms = checkNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
        val scaled = Build.VERSION.SDK_INT >= 27
        require(width in 1..8192 && height in 1..8192 && width * height <= if (scaled) 34_000_000 else 4_200_000)
        val times = videoSampleTimes(ms, count)
        return times
            .mapNotNull { time ->
                val bitmap =
                    if (Build.VERSION.SDK_INT >= 27)
                        reader.getScaledFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST, 896, 896)
                    else reader.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST)
                bitmap?.let { MediaFrame("附件 $name · 视频约 ${time / 1000} / $ms 毫秒，仅抽帧，无音频", it.encodeFrame(896)) }
            }
            .also { require(it.isNotEmpty()) }
    } finally {
        reader.release()
    }
}

private fun pdfPages(file: File, name: String, count: Int): List<MediaFrame> {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            require(renderer.pageCount > 0)
            return List(minOf(renderer.pageCount, count)) { index ->
                renderer.openPage(index).use { page ->
                    require(page.width in 1..20_000 && page.height in 1..20_000)
                    val scale = MAX_EDGE.toFloat() / maxOf(page.width, page.height)
                    val bitmap =
                        Bitmap.createBitmap(
                            (page.width * scale).roundToInt().coerceAtLeast(1),
                            (page.height * scale).roundToInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888,
                        )
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        MediaFrame(
                            "附件 $name · PDF 第 ${index + 1} / ${renderer.pageCount} 页，仅所附页面",
                            bitmap.encodeFrame(MAX_EDGE),
                        )
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            }
        }
    }
}

private fun readImage(file: File): ByteArray =
    decodeImage(file, 1800) { bitmap, orientation -> bitmap.encodeFrame(MAX_EDGE, orientation) }

/** 仅从本轮已选择的应用内副本取图，复用附件的尺寸、方向和隐私处理，符合书架 JPEG 上限。 */
internal fun Context.attachmentCover(file: ChatFile): String {
    require(file.kind == "image")
    val jpeg = decodeImage(original(file), 1920) { bitmap, orientation -> bitmap.encodeFrame(960, orientation) }
    return Base64.getEncoder().encodeToString(jpeg)
}

/** 预览只使用受信任的本机副本，不生成模型请求里的 JPEG，也不把位图写入书库。 */
internal fun Context.attachmentBitmap(file: ChatFile, expanded: Boolean): Bitmap {
    require(file.kind == "image")
    val edge = if (expanded) MAX_EDGE else 320
    return decodeImage(original(file), edge) { bitmap, orientation ->
        if (orientation !in 2..8) bitmap
        else try {
            bitmap.renderFrame(edge, orientation, Color.TRANSPARENT)
        } finally {
            bitmap.recycle()
        }
    }
}

private inline fun <T> decodeImage(file: File, maxEdge: Int, use: (Bitmap, Int) -> T): T {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
    val edge = maxOf(options.outWidth, options.outHeight)
    require(
        options.outWidth > 0 &&
            options.outHeight > 0 &&
            edge <= 32_768 &&
            options.outWidth.toLong() * options.outHeight <= 100_000_000L
    )
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (edge > maxEdge * options.inSampleSize) options.inSampleSize *= 2
    val orientation = runCatching {
        file.inputStream().use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }
        .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val bitmap = file.inputStream().use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
    return use(bitmap, orientation)
}

private fun Bitmap.renderFrame(target: Int, orientation: Int, background: Int): Bitmap {
    val degrees =
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSPOSE -> 90f
            ExifInterface.ORIENTATION_ROTATE_180,
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180f
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSVERSE -> 270f
            else -> 0f
        }
    val mirror = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
        ExifInterface.ORIENTATION_FLIP_VERTICAL,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE -> true
        else -> false
    }
    val swap = degrees == 90f || degrees == 270f
    val scale = minOf(1f, target.toFloat() / maxOf(width, height))
    val w = ((if (swap) height else width) * scale).roundToInt().coerceAtLeast(1)
    val h = ((if (swap) width else height) * scale).roundToInt().coerceAtLeast(1)
    val matrix = Matrix().apply {
        setTranslate(-width / 2f, -height / 2f)
        postRotate(degrees)
        postScale(if (mirror) -scale else scale, scale)
        postTranslate(w / 2f, h / 2f)
    }
    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    result.eraseColor(background)
    Canvas(result).drawBitmap(this, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    return result
}

/** 用白色填上透明区域并重新编码以去掉位置等附带信息和内嵌缩略图 */
private fun Bitmap.encodeFrame(edge: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL): ByteArray {
    try {
        for (target in listOf(edge, 768, 512)) {
            val result = renderFrame(target, orientation, Color.WHITE)
            try {
                val out = ByteArrayOutputStream()
                check(result.compress(Bitmap.CompressFormat.JPEG, 82, out))
                if (out.size() in 1..FRAME_BYTES) return out.toByteArray()
            } finally {
                result.recycle()
            }
        }
        error("图片压缩后仍过大")
    } finally {
        recycle()
    }
}
