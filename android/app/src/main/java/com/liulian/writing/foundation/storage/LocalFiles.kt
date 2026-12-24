package com.liulian.writing

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.io.Reader

// 写完才换掉旧文件以免保存中断时丢掉原来的内容
internal inline fun AtomicFile.writeAtomically(write: (FileOutputStream) -> Unit) {
    val out = startWrite()
    try {
        write(out)
        finishWrite(out)
    } catch (e: Exception) {
        failWrite(out)
        throw e
    }
}

// 保存被打断后可能只剩备份所以也要让系统尝试恢复
internal fun AtomicFile.hasSnapshot() = baseFile.exists() || File(baseFile.path + ".bak").exists()

internal fun ContentResolver.documentName(uri: Uri): String? =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

// 边读边检查字数以免把过大的文件整个装进内存
internal inline fun Reader.readLimited(limit: Int, tooLarge: () -> Nothing): String {
    val buffer = CharArray(8192)
    return buildString {
        while (true) {
            val n = this@readLimited.read(buffer)
            if (n < 0) break
            if (length + n > limit) tooLarge()
            append(buffer, 0, n)
        }
    }
}
