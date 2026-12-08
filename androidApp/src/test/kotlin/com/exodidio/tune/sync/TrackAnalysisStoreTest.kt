package com.exodidio.tune.sync

import com.exodidio.tune.player.TrackAnalysis
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackAnalysisStoreTest {
    @Test
    fun `save debounces small writes until flushIfDirty and flushes at batch threshold`() = runBlocking {
        val dir = createTempDirectory("track-analysis-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(dir, "track-analyses.json")
            val store = TrackAnalysisStore(file, scope)

            store.save("t1", TrackAnalysis(-14.2f, 0.91f))
            store.save("t2", TrackAnalysis(-12.8f, 0.95f))
            assertFalse("Small saves below threshold should defer disk write", file.exists())

            store.flushIfDirty()
            assertTrue("flushIfDirty should persist pending analyses", file.isFile)

            val reloaded = TrackAnalysisStore(file, scope)
            reloaded.loadFromDisk()
            assertEquals(-14.2f, reloaded.get("t1")!!.loudnessLufs, 0.001f)
            assertEquals(-12.8f, reloaded.get("t2")!!.loudnessLufs, 0.001f)

            for (i in 3..12) {
                store.save("t$i", TrackAnalysis(-10f - i, 0.8f))
            }
            val reloadedBatch = TrackAnalysisStore(file, scope)
            reloadedBatch.loadFromDisk()
            assertEquals(12, reloadedBatch.snapshot().size)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
