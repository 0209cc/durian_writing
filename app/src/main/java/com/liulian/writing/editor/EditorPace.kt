package com.liulian.writing

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import java.time.LocalDate
import kotlinx.coroutines.delay

/** 每秒只刷新计时标签以免正文输入框也跟着刷新 */
@Composable
internal fun EditorPace(words: String, log: WritingLog, daily: Map<String, Long>, finalized: Boolean) {
    val c = MaterialTheme.colorScheme
    val burst = log.burst.takeUnless { finalized }
    var now by remember(burst?.start) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var details by remember(burst?.start) { mutableStateOf(false) }
    LaunchedEffect(burst?.start) {
        if (burst == null) return@LaunchedEffect
        while (log.burst?.active(SystemClock.elapsedRealtime()) == true) {
            delay(1000)
            now = SystemClock.elapsedRealtime()
        }
        now = SystemClock.elapsedRealtime()
    }
    val sample = burst?.takeIf { it.active(maxOf(now, it.last)) }
    val rate = sample?.rate(now)
    Box {
        Column(
            Modifier.heightIn(min = 48.dp)
                .widthIn(min = 60.dp)
                .clickable(
                    enabled = sample != null,
                    role = Role.Button,
                    onClickLabel = "查看码字详情",
                ) {
                    details = !details
                }
                .padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                if (finalized) "定稿 · $words" else words,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = c.onSurfaceVariant,
            )
            if (rate != null)
                Text(
                    "$rate 字/时",
                    Modifier.semantics { contentDescription = "码字时速" },
                    color = c.tertiary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        if (sample != null && details) {
            DropdownMenu(
                true,
                { details = false },
                properties = PopupProperties(focusable = false),
                shape = RoundedCornerShape(10.dp),
                containerColor = c.inverseSurface,
            ) {
                val seconds = sample.seconds(now)
                Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompositionLocalProvider(LocalContentColor provides c.inverseOnSurface) {
                        ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                            Text("本次净增  ${sample.words} 字")
                            Text("时速  $rate 字/时")
                            Text("时长  ${seconds / 60} 分 ${seconds % 60} 秒")
                            Text("今日净增  ${daily[LocalDate.now().toString()] ?: 0L} 字")
                        }
                    }
                }
            }
        }
    }
}
