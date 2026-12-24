package com.liulian.writing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class PosterEntry(val file: File, val design: CoverDesign, val source: String, val timestamp: Long) {
    val thumbnail
        get() = File(file.parentFile, "${file.nameWithoutExtension}.thumb")
}

private const val maxSourceBytes = 24 * 1024 * 1024
private const val historyLimit = 16

/** 各本书分别保存封面历史并把共用的背景与可编辑图层分开存放 */
internal class PosterHistory(private val context: Context, owner: String) {
    private val folder = File(context.filesDir, "cover-studio/${UUID.nameUUIDFromBytes(owner.toByteArray())}")

    private fun image(id: String) = File(folder, "${UUID.fromString(id)}.jpg")

    fun load(id: String): Bitmap? = if (id.isEmpty()) null else checkNotNull(BitmapFactory.decodeFile(image(id).path))

    suspend fun ingest(uri: Uri): Pair<String, Bitmap> {
        require(uri.scheme == "content")
        return requireNotNull(context.contentResolver.openInputStream(uri)).use { ingest(it) }
    }

    suspend fun ingest(input: InputStream): Pair<String, Bitmap> {
        val dst = decodeArtwork(context, input)
        folder.mkdirs()
        val id = uid()
        image(id).outputStream().use { check(dst.compress(Bitmap.CompressFormat.JPEG, 96, it)) }
        return id to dst
    }

    companion object {
        // 封面和壁纸共用有大小限制的解码流程且不保留原地址或附带信息
        suspend fun decodeArtwork(context: Context, input: InputStream, maxSide: Int = 1920): Bitmap {
            val file = File.createTempFile("art-", ".bin", context.cacheDir)
            try {
                file.outputStream().use { stream ->
                    val bytes = ByteArray(32768)
                    var total = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(bytes)
                        if (n < 0) break
                        total += n
                        require(total <= maxSourceBytes)
                        stream.write(bytes, 0, n)
                    }
                }
                val opts =
                    BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                        inSampleSize = 1
                    }
                BitmapFactory.decodeFile(file.path, opts)
                require(opts.outWidth in 1..32768 && opts.outHeight in 1..32768)
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 2880) opts.inSampleSize *= 2
                opts.inJustDecodeBounds = false
                val orientation = runCatching {
                    ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                }.getOrDefault(1)
                val raw = requireNotNull(BitmapFactory.decodeFile(file.path, opts))
                val factor = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
                val w = (raw.width * factor).roundToInt().coerceAtLeast(1)
                val h = (raw.height * factor).roundToInt().coerceAtLeast(1)
                val dst =
                    if (orientation in 5..8) Bitmap.createBitmap(h, w, Bitmap.Config.ARGB_8888)
                    else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    val transform =
                        Matrix().apply {
                            setTranslate(-raw.width / 2f, -raw.height / 2f)
                            postScale(if (orientation in listOf(2, 4, 5, 7)) -factor else factor, factor)
                            postRotate(
                                when (orientation) {
                                    3,
                                    4 -> 180f
                                    5,
                                    8 -> -90f
                                    6,
                                    7 -> 90f
                                    else -> 0f
                                }
                            )
                            postTranslate(dst.width / 2f, dst.height / 2f)
                        }
                    android.graphics.Canvas(dst).apply {
                        drawColor(android.graphics.Color.WHITE)
                        drawBitmap(raw, transform, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    }
                    currentCoroutineContext().ensureActive()
                    return dst
                } finally {
                    raw.recycle()
                }
            } finally {
                file.delete()
            }
        }
    }

    fun entries(): List<PosterEntry> =
        folder
            .listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .mapNotNull { file ->
                runCatching {
                    val json = JSONObject(file.readText())
                    PosterEntry(
                        file,
                        CoverDesign.decode(json.getString("design")),
                        json.getString("source"),
                        json.getLong("time"),
                    )
                }
                    .getOrNull()
            }
            .sortedByDescending { it.timestamp }

    fun save(design: CoverDesign, source: String, background: Bitmap?, song: Typeface) {
        folder.mkdirs()
        require(source.isEmpty() || image(source).isFile && background != null)
        val entry = PosterEntry(File(folder, "${uid()}.json"), design, source, System.currentTimeMillis())
        val preview = renderPoster(design, background, song, 256)
        try {
            entry.thumbnail.outputStream().use { check(preview.compress(Bitmap.CompressFormat.JPEG, 86, it)) }
            entry.file.writeText(
                JSONObject()
                    .put("design", design.encode())
                    .put("source", source)
                    .put("time", entry.timestamp)
                    .toString()
            )
        } finally {
            preview.recycle()
        }
        val list = entries()
        list.drop(historyLimit).forEach {
            it.file.delete()
            it.thumbnail.delete()
        }
        cleanup(source)
    }

    fun delete(entry: PosterEntry, workingSource: String) {
        check(entry.file.parentFile == folder && entry.file.delete())
        entry.thumbnail.delete()
        cleanup(workingSource)
    }

    private fun cleanup(workingSource: String) {
        val keep = entries().map { it.source }.toSet() + workingSource
        folder
            .listFiles()
            ?.filter { it.extension == "jpg" && it.nameWithoutExtension !in keep }
            ?.forEach { it.delete() }
    }
}
