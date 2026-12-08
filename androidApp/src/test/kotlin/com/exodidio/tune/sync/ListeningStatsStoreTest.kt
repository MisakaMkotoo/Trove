package com.exodidio.tune.sync

import com.exodidio.tune.player.ListeningSession
import com.exodidio.tune.player.ListeningWrite
import com.exodidio.tune.player.PlaybackAttempt
import com.exodidio.tune.player.PlaybackEndReason
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningStatsStoreTest {
    @Test
    fun `session writes update existing key without sorting and throttle disk persistence until AttemptFinished`() = runBlocking {
        val dir = createTempDirectory("listening-stats-test").toFile()
        try {
            val file = File(dir, "listening-stats.json")
            val loaded = AtomicBoolean(true)
            val store = ListeningStatsStore(file, loaded) { null }
            val baseTime = 1_700_000_000_000L

            store.recordListening(
                ListeningWrite.Session(
                    ListeningSession(
                        id = "s1",
                        sourceDeviceId = "local",
                        trackId = "track-1",
                        startedAt = baseTime,
                        endedAt = baseTime + 5_000L,
                        listenedSeconds = 5,
                        qualifiedPlay = false,
                    ),
                ),
            )
            assertTrue("First session past epoch 0 should persist", file.isFile)
            file.delete()

            store.recordListening(
                ListeningWrite.Session(
                    ListeningSession(
                        id = "s2",
                        sourceDeviceId = "local",
                        trackId = "track-1",
                        startedAt = baseTime + 5_000L,
                        endedAt = baseTime + 10_000L,
                        listenedSeconds = 5,
                        qualifiedPlay = false,
                    ),
                ),
            )
            assertFalse("Immediate follow-up session within 30s should defer disk write", file.exists())
            assertEquals(10, store.dailyTrackListeningStats.value.single().listenedSeconds)

            store.recordListening(
                ListeningWrite.AttemptFinished(
                    PlaybackAttempt(
                        id = "a1",
                        sourceDeviceId = "local",
                        trackId = "track-1",
                        startedAt = baseTime,
                        endedAt = baseTime + 10_000L,
                        startPositionMs = 0L,
                        listenedSeconds = 10,
                        endReason = PlaybackEndReason.COMPLETED,
                    ),
                ),
            )
            assertTrue("AttemptFinished should flush listening stats immediately", file.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
