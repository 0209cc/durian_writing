package com.liulian.writing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect

// 只存正文原文的光标位置，不存像素、选中文字、输入法组词或书稿副本。
internal fun String.caretAt(saved: Int): TextRange {
    val offset = saved.coerceIn(0, length)
    val split = offset in 1 until length && this[offset].isLowSurrogate() && this[offset - 1].isHighSurrogate()
    return TextRange(if (split) offset - 1 else offset)
}

@Composable
internal fun rememberChapterBuffer(bookId: String, chapter: Chapter): EditorBuffer {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("editor-caret", android.content.Context.MODE_PRIVATE) }
    val key = remember(bookId, chapter.id) { "${bookId.length}:$bookId:${chapter.id}" }
    val buffer = rememberSaveable(key, saver = EditorBuffer.saver(chapter.body)) {
        EditorBuffer(chapter.body, chapter.body.caretAt(prefs.getInt(key, 0)))
    }
    // 切章、离开编辑器、应用进入后台都要保存；不在每次按键时写磁盘。
    LifecycleResumeEffect(key, buffer) {
        onPauseOrDispose {
            val offset = buffer.value.selection.end
            if (offset != prefs.getInt(key, 0)) prefs.edit {
                if (offset == 0) remove(key) else putInt(key, offset)
            }
        }
    }
    return buffer
}
