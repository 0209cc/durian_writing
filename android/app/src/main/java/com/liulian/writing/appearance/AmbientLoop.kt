package com.liulian.writing

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 单声道 PCM。首次播放保留原始渐入，此后只循环 [start, end) 帧。 */
internal class AmbientLoop(val samples: ShortArray, val rate: Int, val start: Int, val end: Int)

// 七段原始录音均在两端约 200 ms 内淡入、淡出；跳过这一段及 MP3 填充再做等功率交叠。
internal fun prepareAmbientLoop(samples: ShortArray, frames: Int, rate: Int): AmbientLoop {
    require(frames in 1..samples.size && rate > 0)
    val edge = minOf(rate / 5, frames / 8)
    val end = frames - edge
    val overlap = minOf(rate, (end - edge) / 3)
    require(overlap >= 2)
    // 原位改写尾部。末帧正好是已混入的头部最后一帧，回绕后接它的下一帧，不重播头部。
    for (i in 0 until overlap) {
        val angle = i * (PI / 2) / (overlap - 1)
        val tail = end - overlap + i
        val mixed = samples[tail] * cos(angle) + samples[edge + i] * sin(angle)
        samples[tail] = mixed.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }
    return AmbientLoop(samples, rate, edge + overlap, end)
}
