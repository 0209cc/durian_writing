package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class LocalFontDocument : ActivityResultContract<Unit, Uri?>() {
    // 有些文件管理器不认识字体类型所以先显示全部本地文件再检查内容
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

internal const val FONT_LIMIT_MB = 32
private const val FONT_LIMIT = FONT_LIMIT_MB * 1024 * 1024

// 文件名和系统报告的类型都不足以判断是不是字体
// 先限制实际大小再核对字体目录和字面数量最后才交给系统解码
internal suspend fun copyWritingFont(input: InputStream, file: File) {
    file.outputStream().buffered().use { out ->
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            require(n > 0 && n <= FONT_LIMIT - total)
            out.write(buffer, 0, n)
            total += n
        }
    }
}

internal fun checkWritingFont(file: File) {
    RandomAccessFile(file, "r").use { data ->
        val size = data.length()
        require(size in 12L..FONT_LIMIT.toLong())
        val version = data.readInt()
        require(version == 0x00010000 || version == 0x4F54544F || version == 0x74727565) // 只接受支持的字体文件头
        val count = data.readUnsignedShort()
        val headerSize = 12 + count * 16
        require(count in 1..256 && headerSize <= size)
        data.seek(12)
        val tags = mutableSetOf<String>()
        repeat(count) {
            val tag = ByteArray(4).also { data.readFully(it) }.toString(Charsets.US_ASCII)
            data.readInt() // 跳过校验值
            val offset = data.readInt().toLong()
            val length = data.readInt().toLong()
            require(offset >= headerSize && length >= 0 && offset + length <= size)
            if (length > 0) require(tags.add(tag))
        }
        require(tags.containsAll(listOf("cmap", "head", "maxp", "name")))
        require(if (version == 0x4F54544F) "CFF " in tags || "CFF2" in tags else "glyf" in tags && "loca" in tags)
    }
}

internal fun readWritingFont(file: File): FontFamily {
    checkWritingFont(file)
    // 系统可能仍在使用临时字体文件导致它无法被替换
    // 支持内存加载时就给绘制文字的组件单独留份只读数据
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val bytes = java.nio.ByteBuffer.allocateDirect(file.length().toInt())
        file.inputStream().channel.use { channel -> while (bytes.hasRemaining()) check(channel.read(bytes) > 0) }
        bytes.flip()
        val font = android.graphics.fonts.Font.Builder(bytes).build()
        val face = android.graphics.fonts.FontFamily.Builder(font).build()
        return FontFamily(Typeface.CustomFallbackBuilder(face).build())
    }
    return FontFamily(requireNotNull(Typeface.Builder(file).build()))
}

// 不直接改写正在使用的字体而在同目录先准备新文件
// 校验通过后在主线程改名替换以便取消时保留旧字体
internal suspend fun importWritingFont(context: Context, uri: Uri, target: File): FontFamily {
    require(uri.scheme == "content")
    var staged: File? = null
    try {
        val family =
            withContext(Dispatchers.IO) {
                val file = File.createTempFile("writing-", ".tmp", target.parentFile).also { staged = it }
                requireNotNull(context.contentResolver.openInputStream(uri)).use { copyWritingFont(it, file) }
                ensureActive()
                readWritingFont(file)
            }
        check(requireNotNull(staged).renameTo(target))
        return family
    } finally {
        staged?.delete()
    }
}
