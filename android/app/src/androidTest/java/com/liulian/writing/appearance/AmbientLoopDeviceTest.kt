package com.liulian.writing

import android.media.AudioAttributes
import android.media.AudioTrack
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AmbientLoopDeviceTest {
    @Test
    fun allRecordingsHaveAudibleSeamsAndLoadIntoStaticTracks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        val recordings = Ambience.entries.mapNotNull { it.recording }
        assertEquals(7, recordings.size)
        for (resource in recordings) {
            val loop = decodeAmbientRecording(context, resource)
            assertEquals(48000, loop.rate)
            assertTrue(loop.end - loop.start > loop.rate * 20)
            // 逐个检查整个交叠区及回绕点后 100 ms，不能出现整块静音。
            val block = loop.rate / 100
            for (i in -100 until 10) {
                val offset = (if (i < 0) loop.end else loop.start) + i * block
                assertTrue("$resource: $i", (offset until offset + block).any { abs(loop.samples[it].toInt()) > 32 })
            }
            val track = loop.buildTrack(attributes)
            try {
                assertEquals(AudioTrack.STATE_INITIALIZED, track.state)
                assertEquals(AudioTrack.PLAYSTATE_STOPPED, track.playState)
            } finally {
                track.release()
            }
        }
    }
}
