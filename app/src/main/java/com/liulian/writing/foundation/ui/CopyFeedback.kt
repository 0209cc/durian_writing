package com.liulian.writing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

// 成功回执只在系统接受写入后发出；不回读剪贴板，也不在提示中暴露正文。
internal fun Context.copyPlainText(
    text: String,
    success: String,
    onMessage: (String) -> Unit = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
) {
    val message =
        if (text.isEmpty()) "没有可复制的内容"
        else
            try {
                val clipboard = checkNotNull(getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText(null, text))
                success
            } catch (_: Exception) {
                "复制失败，请重试或选择更短的段落"
            }
    onMessage(message)
}
