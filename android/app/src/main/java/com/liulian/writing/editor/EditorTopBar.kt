package com.liulian.writing

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun EditorTopBar(
    keys: List<DeskKey>,
    compact: Boolean,
    enabled: (DeskKey) -> Boolean,
    run: (DeskKey) -> Unit,
    back: () -> Unit,
    more: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = if (compact) 2.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorIcon(InkIcon.ArrowLeft, "返回", click = back)
        Spacer(Modifier.width(16.dp))
        // 滚动自定义工具时导航按钮要留在原位
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                keys.forEach { key ->
                    IconButton({ run(key) }, Modifier.size(width = 40.dp, height = 48.dp), enabled = enabled(key)) {
                        DeskGlyph(key, key.description)
                    }
                }
            }
        }
        EditorIcon(InkIcon.Ellipsis, "更多操作", click = more)
    }
}
