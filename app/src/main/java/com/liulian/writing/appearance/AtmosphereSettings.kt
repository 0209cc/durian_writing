package com.liulian.writing

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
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
            InkSettingSwitch(store.reduced, store::reduceMotion) {
                Text("减弱动态", style = MaterialTheme.typography.bodyMedium)
                Hint("开启后只留静态图案，也遵循系统动画设置。")
            }
            InkRule()
            AmbientSoundEntry()
            InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}

@Composable
internal fun AmbientSoundEntry() {
    val store = LocalAtmosphere.current ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val summary = when {
        store.sound == Ambience.Off -> "静音 · 选择环境音"
        store.soundError.isNotEmpty() -> "${store.sound.label} · 已暂停"
        else -> "${store.sound.label} · 音量 ${store.volume}%"
    }
    ActionLine(InkIcon.SlidersHorizontal, "环境音", summary) { open = true }
    if (open) AmbientSoundSettings { open = false }
}

/** 静态声纹表示选中的音源，不随播放闪动。 */
private val soundLevels = floatArrayOf(.1f, .24f, .42f, .19f, .31f, .17f, .07f)

@Composable
private fun SoundMark(silent: Boolean) {
    val c = MaterialTheme.colorScheme
    Canvas(Modifier.size(30.dp)) {
        if (silent) {
            drawLine(c.onSurfaceVariant, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), StrokeCap.Round)
        } else {
            soundLevels.forEachIndexed { i, level ->
                val x = (i + .5f) * size.width / soundLevels.size
                val reach = size.height * level
                drawLine(if (i == 2) c.tertiary else c.primary, Offset(x, center.y - reach), Offset(x, center.y + reach),
                    2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun AmbientSoundSettings(close: () -> Unit) {
    val store = LocalAtmosphere.current ?: return
    PaperSheet("环境音", close) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PaperSpace.group),
            ) {
                SoundMark(store.sound == Ambience.Off || store.volume == 0 || store.soundError.isNotEmpty())
                Column(Modifier.weight(1f)) {
                    Text(
                        if (store.sound == Ambience.Off) "已静音" else "已选：${store.sound.label}",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        "音量 ${store.volume}%",
                        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                LineButton({ store.selectSound(Ambience.Off) }, enabled = store.sound != Ambience.Off) {
                    Text("静音")
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NavIcon(InkIcon.Minus, "降低音量", store.volume > 0) { store.adjustVolume(store.volume - 5) }
                InkSlider(
                    title = "环境音量",
                    display = "${store.volume}%",
                    value = store.volume.toFloat(),
                    range = 0f..100f,
                    onValueChange = { store.adjustVolume(it.roundToInt()) },
                    modifier = Modifier.weight(1f),
                )
                NavIcon(InkIcon.Plus, "提高音量", store.volume < 100) { store.adjustVolume(store.volume + 5) }
            }
            if (store.soundError.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(end = 8.dp)) { Warning(store.soundError) }
                    LineButton({ store.selectSound(store.sound) }) { Text("重试") }
                }
            }
            Hint("选择后在所有页面循环播放，切到后台时暂停。")
            InkRule()
            SoundChoices(store)
            InkButton(close, Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}

@Composable
private fun SoundChoices(store: AtmosphereStore) {
    val recordings = remember { Ambience.entries.filter { it.recording != null } }
    val originals = remember { Ambience.entries.filter { it.recording == null && it != Ambience.Off } }
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(PaperSpace.inline)) {
        for ((title, tracks) in listOf("自然录音" to recordings, "经典环境音" to originals)) {
            SectionTitle(title)
            OptionRows(tracks, store.sound, { it.label }, store::selectSound, maxColumns = 3, spacious = true)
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
    Box(Modifier.fillMaxWidth().selectableGroup()) {
        OptionRows(items, selected, label, choose, maxColumns = items.size, enabled = enabled)
    }
}

@Composable
private fun <T> OptionRows(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    choose: (T) -> Unit,
    maxColumns: Int,
    enabled: Boolean = true,
    spacious: Boolean = false,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 四个字体名和四个动态效果字数不同，不能再按选项数量推断宽度。
        val textWidth = with(LocalDensity.current) {
            MaterialTheme.typography.bodyMedium.fontSize.toDp() * items.maxOf { label(it).length }
        }
        val gap = PaperSpace.inline
        val cell = textWidth + if (spacious) 64.dp else 34.dp
        val fit = ((maxWidth + gap) / (cell + gap)).toInt().coerceIn(1, maxColumns)
        val columns = if (items.size == 4 && fit == 3) 2 else fit
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            items.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    line.forEach { value ->
                        InkSettingChoice(label(value), selected == value, Modifier.weight(1f), enabled) { choose(value) }
                    }
                    if (spacious) repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
