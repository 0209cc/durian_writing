package com.liulian.writing

import android.content.Context
import android.media.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val RATE = 22050

/** 实时生成单声道底噪并沿用上段的滤波状态而不录音或读取音频文件 */
internal class AmbientSamples(private val sound: Ambience, private val random: Random = Random.Default) {
    private var low = 0f
    private var high = 0f
    private var drops = 0f
    private var frame = 0L
    private var gain = 0f

    fun fill(buffer: ShortArray, volume: Int) {
        val target = volume.coerceIn(0, 100) / 100f
        // 每段声音只计算一次起伏并让各路变化错开以免听起来过于规律
        val t = frame.toDouble() / RATE
        val swell = (.62 + .24 * sin(2 * PI * t / 7) + .13 * sin(2 * PI * t / 4.3)).toFloat()
        for (i in buffer.indices) {
            val noise = random.nextFloat() * 2 - 1
            low += .026f * (noise - low)
            high += .28f * (noise - high)
            val sample =
                when (sound) {
                    Ambience.Off -> 0f
                    Ambience.Rain -> {
                        drops = if (noise > .998f) .17f else drops * .992f
                        (.16f + drops) * (high + .22f * noise)
                    }
                    Ambience.Wind -> low * (.45f + swell)
                    Ambience.Sea -> (.75f * low + .38f * high * swell) * swell
                    else -> error("录音应由 PCM 循环播放器播放")
                }
            gain += (target - gain) * .002f
            buffer[i] = (sample.coerceIn(-1f, 1f) * gain * Short.MAX_VALUE).toInt().toShort()
        }
        frame += buffer.size
    }
}

private suspend fun stream(attributes: AudioAttributes, sound: Ambience, volume: State<Int>) =
    withContext(Dispatchers.IO) {
        val mono = AudioFormat.CHANNEL_OUT_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val minBytes = AudioTrack.getMinBufferSize(RATE, mono, pcm)
        check(minBytes > 0)
        val track =
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(pcm).setChannelMask(mono).setSampleRate(RATE).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBytes, RATE / 5))
                .build()
        try {
            val samples = AmbientSamples(sound)
            val block = ShortArray(RATE / 50)
            ensureActive()
            track.play()
            while (isActive) {
                samples.fill(block, volume.value)
                var offset = 0
                while (offset < block.size && isActive) {
                    val count = track.write(block, offset, block.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    check(count >= 0)
                    if (count == 0) delay(10) else offset += count
                }
            }
        } finally {
            // 立即停声而不等队列里的声音播完
            try {
                track.pause()
                track.flush()
            } finally {
                track.release()
            }
        }
    }

// 一次写入静态缓冲区，由 AudioTrack 按帧回绕，不在每圈末尾重新解码、定位或等待 Kotlin 回调。
internal fun AmbientLoop.buildTrack(attributes: AudioAttributes): AudioTrack {
    val track = AudioTrack.Builder()
        .setAudioAttributes(attributes)
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setSampleRate(rate)
                .build()
        )
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(end * Short.SIZE_BYTES)
        .build()
    try {
        check(track.write(samples, 0, end) == end)
        check(track.setLoopPoints(start, end, -1) == AudioTrack.SUCCESS)
        return track
    } catch (error: Throwable) {
        track.release()
        throw error
    }
}

private suspend fun loopRecording(context: Context, attributes: AudioAttributes, resource: Int, volume: State<Int>) =
    withContext(Dispatchers.IO) {
        val track = decodeAmbientRecording(context, resource).buildTrack(attributes)
        try {
            var started = false
            snapshotFlow { volume.value }.collect { level ->
                ensureActive()
                check(track.setVolume(level.coerceIn(0, 100) / 100f) == AudioTrack.SUCCESS)
                if (!started) {
                    track.play()
                    started = true
                }
            }
        } finally {
            track.release()
        }
    }

// AudioTrack 的取消需要等 IO 线程完成 pause/flush/release；快速换曲或重建 Activity 不能抢跑。
internal object AmbientOutput {
    private val mutex = Mutex()

    suspend fun play(block: suspend () -> Unit) = mutex.withLock {
        currentCoroutineContext().ensureActive()
        block()
    }
}

@Composable
internal fun AmbientPlayback(store: AtmosphereStore) {
    val sound = store.sound
    if (sound == Ambience.Off || store.volume == 0) return
    val context = LocalContext.current.applicationContext
    val volume = rememberUpdatedState(store.volume)
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(sound, store, store.soundRetry) {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val attributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        var active = true
        var playback: Job? = null
        var abandon: (() -> Unit)? = null
        fun stop(message: String? = null) {
            active = false
            playback?.cancel()
            abandon?.invoke()
            abandon = null
            if (message != null && sound == store.sound && store.volume > 0) store.soundError = message
        }
        fun play() {
            if (playback?.isActive == true) return
            store.soundError = ""
            playback = scope.launch {
                try {
                    AmbientOutput.play {
                        val resource = sound.recording
                        if (resource == null) stream(attributes, sound, volume)
                        else loopRecording(context, attributes, resource, volume)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (active && isActive) stop("无法播放${sound.label}，请重试或选择其他声音。")
                }
            }
        }
        val focus =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener { change ->
                    if (active)
                        when (change) {
                            AudioManager.AUDIOFOCUS_GAIN -> play()
                            AudioManager.AUDIOFOCUS_LOSS -> stop("其他应用正在使用音频，环境音已暂停。")
                            else -> playback?.cancel()
                        }
                }
                .build()
        val granted =
            runCatching { manager?.requestAudioFocus(focus) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) {
            abandon = { runCatching { manager?.abandonAudioFocusRequest(focus) } }
            play()
        } else stop("暂时无法获取音频焦点，请稍后重试。")
        onPauseOrDispose { stop() }
    }
}
