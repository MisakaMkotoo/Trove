package com.exodidio.tune.player

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateStoreTest {

    private class FakeBridge : PlaybackServiceControlBridge {
        var syncCalls = 0
        var lastScrub: Pair<Boolean, Float>? = null
        var nextLevels: FloatArray? = null

        override fun syncPositionFromForeground() {
            syncCalls += 1
        }

        override fun updateCassetteScrub(active: Boolean, pitchFactor: Float) {
            lastScrub = active to pitchFactor
        }

        override fun readAudioLevels(outLevels: FloatArray): Boolean {
            val source = nextLevels ?: return false
            val count = minOf(source.size, outLevels.size)
            for (i in 0 until count) outLevels[i] = source[i]
            return true
        }
    }

    private class TestContext(private val dir: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = dir
    }

    @Test
    fun `attach and detach manage running flag and control bridge safely`() {
        val store = PlaybackStateStore()
        val bridgeA = FakeBridge()
        val bridgeB = FakeBridge()

        assertFalse(store.isRunning)
        store.syncPositionNow()
        assertEquals(0, bridgeA.syncCalls)

        store.attachService(bridgeA)
        assertTrue(store.isRunning)
        assertTrue(store.isRunningFlow.value)

        store.syncPositionNow()
        assertEquals(1, bridgeA.syncCalls)

        // Detaching a stale bridge does not clear a newer active bridge.
        store.attachService(bridgeB)
        store.detachService(bridgeA)
        assertTrue(store.isRunning)
        store.syncPositionNow()
        assertEquals(1, bridgeA.syncCalls)
        assertEquals(1, bridgeB.syncCalls)

        store.detachService(bridgeB)
        assertFalse(store.isRunning)
        assertFalse(store.isRunningFlow.value)
    }

    @Test
    fun `cassette scrub only forwards when enabled unless disabling`() {
        val store = PlaybackStateStore()
        val bridge = FakeBridge().apply { nextLevels = floatArrayOf(0.25f, 0.75f) }
        store.attachService(bridge)

        store.funFeaturesSettings = FunFeaturesSettings(cassetteMode = false)
        store.updateCassetteScrub(active = true, pitchFactor = 1.4f)
        assertNull(bridge.lastScrub)

        // Disabling scrub should always forward to clear residual pitch modulation.
        store.updateCassetteScrub(active = false, pitchFactor = 1f)
        assertEquals(false to 1f, bridge.lastScrub)

        store.funFeaturesSettings = FunFeaturesSettings(cassetteMode = true)
        store.updateCassetteScrub(active = true, pitchFactor = 0.8f)
        assertEquals(true to 0.8f, bridge.lastScrub)

        val levels = FloatArray(2)
        assertTrue(store.readAudioLevels(levels))
        assertEquals(0.25f, levels[0], 0.0001f)
        assertEquals(0.75f, levels[1], 0.0001f)
    }

    @Test
    fun `resetSessionState clears volatile playback state and preserves crossfade ids monotonic`() {
        val store = PlaybackStateStore()
        val id1 = store.nextArtworkCrossfadeId()
        val id2 = store.nextArtworkCrossfadeId()
        assertTrue(id2 > id1)

        val item = PlaybackItem("t1", "Song", "Artist", "/tmp/a.flac", null)
        store.state.value = PlaybackState.Playing(item, 4_000L, 120_000L)
        store.moodRadioActive.value = true
        store.playbackSpeed.value = 1.25f
        store.abLoopState.value = AbLoopState(trackId = "t1", pointA = 1_000L, pointB = 5_000L)
        store.sleepTimerState.value = SleepTimerState(mode = SleepTimerMode.AfterCurrentTrack)

        store.resetSessionState()

        assertEquals(PlaybackState.Idle, store.state.value)
        assertFalse(store.moodRadioActive.value)
        assertEquals(1f, store.playbackSpeed.value, 0.0001f)
        assertEquals(AbLoopState(), store.abLoopState.value)
        assertEquals(SleepTimerState(), store.sleepTimerState.value)
    }

    @Test
    fun `controllers backed by distinct PlaybackStateStores stay isolated`() {
        val tempDir = File.createTempFile("state-store-test", "").apply {
            delete()
            mkdirs()
        }
        val context = TestContext(tempDir)
        val scopeA = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scopeB = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val storeA = PlaybackStateStore()
            val storeB = PlaybackStateStore()
            val controllerA = PlaybackController(context, { null }, storeA, scopeA) { null }
            val controllerB = PlaybackController(context, { null }, storeB, scopeB) { null }

            val item = PlaybackItem("track-a", "Alpha", "Artist", "/tmp/a.mp3", null)
            storeA.state.value = PlaybackState.Playing(item, 1_500L, 60_000L)

            assertTrue(controllerA.state.value is PlaybackState.Playing)
            assertEquals(PlaybackState.Idle, controllerB.state.value)

            controllerA.close()
            controllerB.close()
        } finally {
            scopeA.cancel()
            scopeB.cancel()
            tempDir.deleteRecursively()
        }
    }
}
