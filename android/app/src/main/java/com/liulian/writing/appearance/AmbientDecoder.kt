package com.liulian.writing

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 仅在播放任务的 IO 线程解码当前选择的内置单声道 MP3；切换时不保留上一首的缓存。 */
internal suspend fun decodeAmbientRecording(context: Context, resource: Int): AmbientLoop {
    val extractor = MediaExtractor()
    try {
        context.resources.openRawResourceFd(resource).use { file ->
            checkNotNull(file)
            extractor.setDataSource(file.fileDescriptor, file.startOffset, file.length)
        }
        val format = extractor.getTrackFormat(0)
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1 && rate in 8000..48000)
        extractor.selectTrack(0)
        val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            return decoder.readAmbientLoop(extractor, rate)
        } finally {
            decoder.release()
        }
    } finally {
        extractor.release()
    }
}

private suspend fun MediaCodec.readAmbientLoop(extractor: MediaExtractor, rate: Int): AmbientLoop {
    // 最长一段为 58.632 秒。固定上限避免依赖 MP3 时长估计，也避免数组多次扩容。
    val samples = ShortArray(rate * 60)
    val info = MediaCodec.BufferInfo()
    var frames = 0
    var inputEnded = false
    var stalls = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val input = if (inputEnded) -1 else dequeueInputBuffer(0)
        if (input >= 0) {
            val size = extractor.readSampleData(checkNotNull(getInputBuffer(input)), 0)
            if (size < 0) {
                queueInputBuffer(input, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputEnded = true
            } else {
                queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                extractor.advance()
            }
        }
        // 还有输入可送时不阻塞；仅在背压或排空时短暂等待，以便及时响应取消。
        val output = dequeueOutputBuffer(info, if (input >= 0) 0L else 10_000L)
        if (output == MediaCodec.INFO_TRY_AGAIN_LATER && input < 0) {
            check(++stalls < 300) { "音频解码超时" }
            continue
        }
        stalls = 0
        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val pcm = outputFormat
            check(pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1 && pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate)
            check(!pcm.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                pcm.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
        }
        if (output < 0) continue
        try {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val count = info.size / 2
                check(info.size % 2 == 0 && count <= samples.size - frames)
                val buffer = checkNotNull(getOutputBuffer(output))
                buffer.position(info.offset)
                buffer.order(ByteOrder.nativeOrder()).asShortBuffer().get(samples, frames, count)
                frames += count
            }
        } finally {
            releaseOutputBuffer(output, false)
        }
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
    }
    return prepareAmbientLoop(samples, frames, rate)
}
