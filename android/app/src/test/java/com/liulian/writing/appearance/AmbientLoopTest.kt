package com.liulian.writing

import org.junit.Assert.*
import org.junit.Test

class AmbientLoopTest {
    @Test
    fun wrapPicksUpAtTheNextHeadFrameAndExcludesBothFadedEdges() {
        // 每帧数值标记原始位置；最后 10 项模拟未写入的解码缓冲区。
        val frames = ShortArray(60) { it.toShort() }
        val loop = prepareAmbientLoop(frames, 50, 10)
        assertSame(frames, loop.samples)
        assertEquals(12, loop.start)
        assertEquals(48, loop.end)
        assertArrayEquals(ShortArray(39) { it.toShort() }, frames.copyOf(39))
        assertEquals(11, frames[loop.end - 1].toInt())
        assertEquals(12, frames[loop.start].toInt())
        assertEquals(48, frames[loop.end].toInt())
    }

    @Test
    fun equalPowerMidpointCombinesBothEndsAndSaturatesInsteadOfWrapping() {
        fun midpoint(head: Short, tail: Short): Int {
            val frames = ShortArray(20)
            frames[3] = head
            frames[16] = tail
            return prepareAmbientLoop(frames, 20, 5).samples[16].toInt()
        }
        assertEquals(707, midpoint(1000, 0))
        assertEquals(707, midpoint(0, 1000))
        assertEquals(0, midpoint(1000, -1000))
        assertEquals(32767, midpoint(32000, 32000))
        assertEquals(-32768, midpoint(-32000, -32000))
    }

    @Test
    fun shortRecordingKeepsDisjointOverlapAndRejectsTruncatedInput() {
        val frames = ShortArray(24) { it.toShort() }
        val loop = prepareAmbientLoop(frames, frames.size, 48000)
        assertEquals(9, loop.start)
        assertEquals(21, loop.end)
        assertEquals(8, frames[loop.end - 1].toInt())
        assertThrows(IllegalArgumentException::class.java) { prepareAmbientLoop(frames, 0, 48000) }
        assertThrows(IllegalArgumentException::class.java) { prepareAmbientLoop(frames, 25, 48000) }
    }
}
