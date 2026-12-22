package com.liulian.writing

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

internal class LocalFontDocument : OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal const val FONT_LIMIT_MB = 32
private const val FONT_LIMIT = FONT_LIMIT_MB * 1024 * 1024

// Some document providers advertise fonts as octet-stream. Trust neither the name nor the MIME
// type. Bound the actual bytes, then check the single-face sfnt directory before native decoding.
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
        require(version == 0x00010000 || version == 0x4F54544F || version == 0x74727565) // TTF, OTTO, true
        val count = data.readUnsignedShort()
        val headerSize = 12 + count * 16
        require(count in 1..256 && headerSize <= size)
        data.seek(12)
        val tags = mutableSetOf<String>()
        repeat(count) {
            val tag = ByteArray(4).also { data.readFully(it) }.toString(Charsets.US_ASCII)
            data.readInt() // checksum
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
    // A file-backed Typeface can keep the staged file mapped (not replaceable on Windows).
    // Give the renderer its own immutable storage when the buffer API is available.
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

// Never write through a file already mapped by the renderer. Stage beside it, then on the
// main dispatcher publish the validated inode in one rename. Cancellation leaves the old copy.
internal suspend fun importWritingFont(context: Context, uri: Uri, target: File): FontFamily {
    require(uri.scheme == "content")
    var staged: File? = null
    try {
        val family = withContext(Dispatchers.IO) {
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
