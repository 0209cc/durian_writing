package com.liulian.writing

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.*

internal enum class WritingFace(val label: String) {
    WenKai("霞鹜文楷"),
    Serif("内置宋体"),
    System("跟随系统"),
    Local("导入字体"),
}

internal enum class PaperMotion(val label: String) {
    Off("关闭"),
    Rain("檐雨"),
    Snow("飘雪"),
    Ripples("水纹"),
}

// 枚举名同时是已保存的音源标识，保留原有四项以兼容旧偏好。
internal enum class Ambience(val label: String, @androidx.annotation.RawRes val recording: Int? = null) {
    Off("静音"),
    Rain("细雨"),
    Wind("松风"),
    Sea("潮汐"),
    Surf("白浪逐沙", R.raw.ambient_surf),
    Rainfall("闲时听雨", R.raw.ambient_rainfall),
    Wheat("风吹麦浪", R.raw.ambient_wheat),
    Birds("林间鸟语", R.raw.ambient_birds),
    Campfire("暖意篝火", R.raw.ambient_campfire),
    Crickets("夏夜虫鸣", R.raw.ambient_crickets),
    Brook("潺潺流溪", R.raw.ambient_brook),
}

internal class AtmosphereStore(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("writing-atmosphere", Context.MODE_PRIVATE)
    private val file
        get() = File(context.noBackupFilesDir, "writing-font.sfnt")

    private var imported by mutableStateOf<FontFamily?>(null)
    private val initial = prefs.all
    val hasFont
        get() = imported != null

    var face by mutableStateOf(WritingFace.entries.find { it.name == initial["face"] } ?: WritingFace.WenKai)
        private set

    val family
        get() =
            when (face) {
                WritingFace.WenKai -> WenKai
                WritingFace.Serif -> Song
                WritingFace.System -> FontFamily.Default
                WritingFace.Local -> imported ?: WenKai
            }

    var loading by mutableStateOf(false)
        private set

    var fontError by mutableStateOf("")
        private set

    var motion by mutableStateOf(PaperMotion.entries.find { it.name == initial["motion"] } ?: PaperMotion.Off)
        private set

    var reduced by mutableStateOf(initial["reduced"] == true)
        private set

    var sound by mutableStateOf(Ambience.entries.find { it.name == initial["sound"] } ?: Ambience.Off)
        private set

    var volume by mutableIntStateOf(((initial["volume"] as? Int) ?: 30).coerceIn(0, 100))
        private set

    var soundError by mutableStateOf("")
        internal set

    init {
        if (initial["imported"] == true || face == WritingFace.Local) {
            fontOperation("字体副本无法读取，请重新导入。") {
                try {
                    imported = withContext(Dispatchers.IO) { readWritingFont(file) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    removeCopy()
                    throw e
                }
            }
        }
    }

    private fun fontOperation(message: String, action: suspend () -> Unit) {
        if (loading) return
        loading = true
        fontError = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fontError = message
            } finally {
                loading = false
            }
        }
    }

    fun importFont(uri: Uri) =
        fontOperation("导入失败。请选用 ${FONT_LIMIT_MB} MB 以内的有效 TTF 或 OTF 字体，并检查可用空间。") {
            imported = importWritingFont(context, uri, file)
            selectFace(WritingFace.Local)
        }

    fun selectFace(value: WritingFace) {
        if (value == WritingFace.Local && !hasFont) return
        face = value
        prefs.edit {
            putString("face", value.name)
            putBoolean("imported", hasFont)
        }
    }

    private fun removeCopy() {
        check(!file.exists() || file.delete())
        imported = null
        selectFace(if (face == WritingFace.Local) WritingFace.WenKai else face)
    }

    fun removeFont() = fontOperation("无法移除字体副本，请重试。") { removeCopy() }

    fun selectMotion(value: PaperMotion) {
        motion = value
        prefs.edit { putString("motion", value.name) }
    }

    fun reduceMotion(value: Boolean) {
        reduced = value
        prefs.edit { putBoolean("reduced", value) }
    }

    var soundRetry by mutableIntStateOf(0)
        private set

    fun selectSound(value: Ambience) {
        if (value == sound && soundError.isNotEmpty()) soundRetry++
        soundError = ""
        if (sound == value) return
        sound = value
        prefs.edit { putString("sound", value.name) }
    }

    fun adjustVolume(value: Int) {
        val next = value.coerceIn(0, 100)
        if (next == volume) return
        if (next == 0) soundError = ""
        volume = next
        prefs.edit { putInt("volume", volume) }
    }
}

internal val LocalWritingFont: ProvidableCompositionLocal<FontFamily> = compositionLocalOf { WenKai }
internal val LocalAtmosphere = staticCompositionLocalOf<AtmosphereStore?> { null }

// 原生画布沿用默认字形，选用本地字体时复用 Compose 已加载的字面。
@Composable
internal fun writingTypeface(): android.graphics.Typeface? {
    val family = LocalWritingFont.current
    if (family == Song || family == FontFamily.Default) return null
    return LocalFontFamilyResolver.current.resolve(family).value as? android.graphics.Typeface
}

@Composable
internal fun WritingAtmosphere(external: AtmosphereStore? = null, content: @Composable () -> Unit) {
    val store = external ?: run {
        val context = LocalContext.current.applicationContext
        val scope = rememberCoroutineScope()
        remember(context, scope) { AtmosphereStore(context, scope) }
    }
    AmbientPlayback(store)
    CompositionLocalProvider(LocalAtmosphere provides store, LocalWritingFont provides store.family, content = content)
}
