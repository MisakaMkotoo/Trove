package com.exodidio.tune.sync

import android.content.Context
import android.content.ContextWrapper
import com.exodidio.tune.library.LOCAL_PLAN_ID
import com.exodidio.tune.library.LocalImport
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryStoreHiddenTest {
    private class TempFilesContext(private val root: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = root
    }

    private fun sampleImport(vararg ids: String) = LocalImport(
        planId = LOCAL_PLAN_ID,
        tracks = ids.mapIndexed { index, id ->
            SyncTrackEntity(
                planId = LOCAL_PLAN_ID,
                trackId = id,
                title = "Title $id",
                artists = "Artist",
                album = "Album",
                albumId = "album-1",
                artworkKey = null,
                playCount = 0,
                createdAt = "2026-01-01T00:00:00Z",
                discNumber = 1,
                trackNumber = index + 1,
                syncOrder = index,
                rawJson = """{"title":"Title $id"}""",
            )
        },
        audioAssets = ids.map { id ->
            SyncAssetEntity(
                planId = LOCAL_PLAN_ID,
                assetId = "audio:$id",
                kind = "audio",
                sha256 = "",
                size = 1024L,
                relativePath = "content://media/audio/$id",
            )
        },
        artworkAssets = emptyList(),
        searchDocuments = emptyList(),
        skipped = 0,
    )

    @Test
    fun `setHiddenBatch persists across store restart and can be unhidden`() = runTest {
        val dir = Files.createTempDirectory("tune-hidden-store").toFile()
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ctx = TempFilesContext(dir)
            val store1 = AndroidLibrarySyncStore(ctx, scope1)
            store1.awaitLoaded()
            store1.commitLocalLibrary(sampleImport("local-1", "local-2", "local-3"))
            assertEquals(listOf("local-1", "local-2", "local-3"), store1.tracks.value.map { it.id })

            store1.setHiddenBatch(listOf("local-2", "local-3"), hide = true)
            assertEquals(setOf("local-2", "local-3"), store1.hiddenIds.value)
            assertEquals(listOf("local-1"), store1.tracks.value.map { it.id })
            assertEquals(setOf("local-2", "local-3"), store1.hiddenTracks.value.map { it.id }.toSet())

            // Simulate process restart with a fresh store reading persisted files from disk.
            val store2 = AndroidLibrarySyncStore(ctx, scope2)
            store2.awaitLoaded()
            assertEquals(setOf("local-2", "local-3"), store2.hiddenIds.value)
            assertEquals(listOf("local-1"), store2.tracks.value.map { it.id })
            assertEquals(setOf("local-2", "local-3"), store2.hiddenTracks.value.map { it.id }.toSet())

            store2.setHidden("local-2", false)
            assertEquals(setOf("local-3"), store2.hiddenIds.value)
            assertEquals(listOf("local-1", "local-2"), store2.tracks.value.map { it.id })
        } finally {
            scope1.cancel()
            scope2.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `removeLocalTracks purges deleted local tracks from disk and hiddenIds`() = runTest {
        val dir = Files.createTempDirectory("tune-remove-local").toFile()
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ctx = TempFilesContext(dir)
            val store1 = AndroidLibrarySyncStore(ctx, scope1)
            store1.awaitLoaded()
            store1.commitLocalLibrary(sampleImport("local-1", "local-2"))
            store1.setHidden("local-2", true)

            store1.removeLocalTracks(listOf("local-1", "local-2"))
            assertTrue(store1.tracks.value.isEmpty())
            assertTrue(store1.hiddenIds.value.isEmpty())
            assertTrue(store1.localTracksSnapshot().isEmpty())

            val store2 = AndroidLibrarySyncStore(ctx, scope2)
            store2.awaitLoaded()
            assertFalse(store2.tracks.value.isNotEmpty())
            assertTrue(store2.hiddenIds.value.isEmpty())
        } finally {
            scope1.cancel()
            scope2.cancel()
            dir.deleteRecursively()
        }
    }
}
