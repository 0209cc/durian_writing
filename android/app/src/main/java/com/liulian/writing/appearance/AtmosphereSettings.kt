package com.liulian.writing

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun AtmosphereSettings(close: () -> Unit) {
    val store = LocalAtmosphere.current ?: return
    PaperSheet("写作氛围", close) {
        Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FontControls(store)
            InkRule()
            SectionTitle("动态背景")
            Options(PaperMotion.entries, store.motion, { it.label }, store::selectMotion)
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(store.reduced, role = Role.Switch, onValueChange = store::reduceMotion),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text("减弱动态", style = MaterialTheme.typography.bodyMedium)
                    Hint("开启后只留静态图案，也遵循系统动画设置。")
                }
                Switch(store.reduced, onCheckedChange = null)
            }
            InkRule()
            SectionTitle("环境音效")
            Options(Ambience.entries, store.sound, { it.label }, store::selectSound)
            if (store.soundError.isNotEmpty()) Warning(store.soundError)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("音量  ${store.volume}%", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                NavIcon(InkIcon.Minus, "降低音量", store.volume > 0) { store.adjustVolume(store.volume - 5) }
                NavIcon(InkIcon.Plus, "提高音量", store.volume < 100) { store.adjustVolume(store.volume + 5) }
            }
            Slider(
                store.volume.toFloat(),
                { store.adjustVolume(it.roundToInt()) },
                Modifier.semantics { contentDescription = "环境音量" },
                valueRange = 0f..100f,
            )
            Hint("应用内切换页面时继续播放。进入后台暂停，回到前台恢复。")
            InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}

@Composable
internal fun FontSettings(close: () -> Unit) {
    val store = LocalAtmosphere.current ?: return
    PaperSheet("字体导入", close) {
        FontControls(store)
        InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
    }
}

@Composable
private fun FontControls(store: AtmosphereStore) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = 96.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(c.surfaceContainerLow),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.matchParentSize()) {
            PagePaper()
            AtmosphereLayer()
        }
        Text(
            "推窗时，远山只剩一行淡墨。\n我把灯拨亮，翻到下一页。",
            Modifier.padding(16.dp),
            fontFamily = LocalWritingFont.current,
            fontSize = 17.sp,
            lineHeight = 30.sp,
        )
    }
    var pickerError by rememberSaveable { mutableStateOf(false) }
    val pick =
        rememberLauncherForActivityResult(LocalFontDocument()) { uri ->
            if (uri != null) store.importFont(uri)
        }
    SectionTitle("全局字体")
    Options(
        WritingFace.entries.filter { store.hasFont || it != WritingFace.Local },
        store.face,
        { it.label },
        store::selectFace,
        !store.loading,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LineButton(
            {
                pickerError = false
                try {
                    pick.launch(Unit)
                } catch (_: ActivityNotFoundException) {
                    pickerError = true
                }
            },
            Modifier.weight(1f),
            enabled = !store.loading,
        ) {
            Text(if (store.loading) "正在读取字体…" else if (store.hasFont) "更换本地字体" else "导入本地字体")
        }
        if (store.hasFont) NavIcon(InkIcon.Trash, "移除字体副本", !store.loading, store::removeFont)
    }
    Hint("支持 ${FONT_LIMIT_MB} MB 以内的 TTF、OTF。仅在本机保留一份副本，不改动原文件。")
    if (pickerError) Warning("无法打开文件选择器，请检查系统文件管理器。") else if (store.fontError.isNotEmpty()) Warning(store.fontError)
}

@Composable
private fun SectionTitle(text: String) =
    Text(
        text,
        Modifier.padding(top = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )

@Composable
private fun Hint(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
private fun Warning(text: String) =
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )

@Composable
private fun <T> Options(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    choose: (T) -> Unit,
    enabled: Boolean = true,
) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val unit = if (items.size == 4) 62 else 88
        val fit = (maxWidth.value / (unit * LocalDensity.current.fontScale)).toInt()
        val columns = if (fit >= items.size) items.size else if (items.size == 4 && fit >= 2) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    line.forEach { value ->
                        val active = selected == value
                        Row(
                            Modifier.weight(1f)
                                .clip(MaterialTheme.shapes.small)
                                .background(if (active) c.primaryContainer else c.surfaceContainerLow)
                                .selectable(active, enabled, Role.RadioButton) { choose(value) }
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (active) Icon(InkIcon.Check, null, Modifier.size(16.dp), tint = c.tertiary)
                            Text(
                                label(value),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                                color =
                                    if (!enabled) c.onSurfaceVariant
                                    else if (active) c.onPrimaryContainer else c.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}
