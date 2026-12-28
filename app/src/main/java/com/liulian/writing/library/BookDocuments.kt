package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri

enum class ExportFormat {
    TXT,
    MARKDOWN,
    CHAPTERS,
    JSON,
}

// 同时告诉预览页这份书稿是不是完整备份
internal fun ContentResolver.readManuscript(uri: Uri): Pair<Book, Boolean> {
    val name = documentName(uri) ?: "导入作品.txt"
    if (name.endsWith(".epub", true)) return epub(checkNotNull(openInputStream(uri)), name) to false
    val json = name.endsWith(".json", true)
    val limit = if (json) 16_000_000 else 4_000_000
    val content =
        checkNotNull(openInputStream(uri)).bufferedReader().use { reader ->
            reader.readLimited(limit) { throw IllegalArgumentException("Failed requirement.") }
        }
    return importBook(content, name) to json
}

internal fun ContentResolver.writeManuscript(uri: Uri, target: Book, format: ExportFormat) {
    val stream = checkNotNull(openOutputStream(uri, "wt"))
    if (format == ExportFormat.CHAPTERS) target.exportChapters(stream)
    else
        stream.bufferedWriter().use {
            it.write(
                when (format) {
                    ExportFormat.CHAPTERS -> error("需要 ZIP 输出流")
                    ExportFormat.JSON -> target.json().toString()
                    ExportFormat.MARKDOWN -> target.markdown()
                    ExportFormat.TXT -> target.txt()
                }
            )
        }
}
