package com.liulian.writing

import java.security.MessageDigest
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = IsolatedWritingApp::class, sdk = [35])
class AmbientSoundTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test
    fun recordingsMatchTheSevenOriginalFilesInOrder() {
        val expected = linkedMapOf(
            "白浪逐沙" to "9c0ccd232fa379fbc2313ebc06ec0be6cc76d1800cee52a03f79be9fcd657792",
            "闲时听雨" to "242a6cda4bc061e5aa8bd58ef7168abddf538b431f79320d3bb0dd410a72f278",
            "风吹麦浪" to "4f497af656a59b1a00da608d000bdce5ad50649638cbcbced8852d3b9c688e5a",
            "林间鸟语" to "1f6c0b8e5b3ba6d45a855f1bdcb852ff5d5af4b8532dedfe44b4717a7531a417",
            "暖意篝火" to "8129e0647a1bcb893335b12936497a9d64bfc6983819f67c001b5be3ece8bb96",
            "夏夜虫鸣" to "d359b1dd7be5431c5e61458388409056ca222945c60ac12cb9aae1cda7a25baf",
            "潺潺流溪" to "4106f03e40c9ac45f61e5d945f9c3a8f7ef5d32d03a9b1f7dba2aa3738ff4850",
        )
        val tracks = Ambience.entries.filter { it.recording != null }
        assertEquals(expected.keys.toList(), tracks.map { it.label })
        tracks.forEach { track ->
            val bytes = app.resources.openRawResource(requireNotNull(track.recording)).use { it.readBytes() }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            assertEquals(track.label, expected[track.label], digest.joinToString("") { "%02x".format(it) })
        }
    }

    @Test
    fun preferencesSurviveSilenceAndPlaybackErrorsWithoutLosingTheChoice() = runBlocking {
        val store = AtmosphereStore(app, this)
        Ambience.entries.forEach { track ->
            store.selectSound(track)
            store.adjustVolume(43)
            val fresh = AtmosphereStore(app, this)
            assertEquals(track, fresh.sound)
            assertEquals(43, fresh.volume)
        }
        store.selectSound(Ambience.Surf)
        store.adjustVolume(0)
        val muted = AtmosphereStore(app, this)
        assertEquals(Ambience.Surf, muted.sound)
        assertEquals(0, muted.volume)
        muted.adjustVolume(60)
        muted.soundError = "音频焦点不可用"
        assertEquals(Ambience.Surf, AtmosphereStore(app, this).sound)
        muted.selectSound(Ambience.Surf)
        assertEquals("", muted.soundError)
        assertEquals(1, muted.soundRetry)
        muted.selectSound(Ambience.Surf)
        assertEquals(1, muted.soundRetry)
        muted.selectSound(Ambience.Off)
        assertEquals(60, AtmosphereStore(app, this).volume)
        assertEquals(Ambience.Off, AtmosphereStore(app, this).sound)
    }
}

class AmbientOutputTest {
    @Test
    fun rapidSwitchWaitsForReleaseAndSkipsCancelledChoice() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            AmbientOutput.play {
                events += "start"
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { release.await() }
                    events += "released"
                }
            }
        }
        first.cancel()
        val skipped = launch(start = CoroutineStart.UNDISPATCHED) {
            AmbientOutput.play { events += "skipped" }
        }
        skipped.cancel()
        val last = launch(start = CoroutineStart.UNDISPATCHED) {
            AmbientOutput.play { events += "last" }
        }
        try {
            assertEquals(listOf("start"), events)
        } finally {
            release.complete(Unit)
        }
        joinAll(first, skipped, last)
        assertEquals(listOf("start", "released", "last"), events)
    }
}
