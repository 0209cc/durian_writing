package com.liulian.writing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatTimeline(
    modifier: Modifier,
    endIndex: Int,
    streamKey: Any?,
    horizontalPadding: Dp = 6.dp,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) ->
            if (moving || !more) follow = !more
        }
    }
    LaunchedEffect(endIndex, streamKey) {
        if (follow && !list.isScrollInProgress) list.requestScrollToItem(endIndex)
    }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(horizontalPadding, 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            content()
            // 最后一条回复可能比屏幕高，定位到它后面的锚点才能看到末行。
            item { Spacer(Modifier.height(1.dp)) }
        }
        if (list.canScrollForward) {
            val colors = MaterialTheme.colorScheme
            Surface(
                onClick = {
                    follow = true
                    list.requestScrollToItem(endIndex)
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 8.dp).size(48.dp),
                shape = CircleShape,
                color = colors.surface,
                contentColor = colors.onSurface,
                border = BorderStroke(1.dp, colors.outlineVariant),
                shadowElevation = 3.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(InkIcon.ArrowDown, "回到底部", Modifier.size(24.dp))
                }
            }
        }
    }
}
