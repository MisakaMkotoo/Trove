package com.exodidio.tune.netease

import com.exodidio.tune.sync.LibraryTrack
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseCloudDiskCacheTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `cloud disk snapshot roundtrips`() {
        val snapshot = CachedCloudDisk(
            fetchedAt = 123L,
            items = listOf(
                CachedCloudDiskItem(
                    songId = 42L,
                    track = LibraryTrack(id = "netease:42", title = "歌名", artists = "歌手"),
                    fileName = "a.flac",
                    fileSizeBytes = 1024L,
                    addTimeMs = 456L,
                ),
            ),
            totalCount = 1,
            sizeBytes = 2048L,
            maxSizeBytes = 4096L,
            hasMore = false,
        )
        val decoded = json.decodeFromString<CachedCloudDisk>(
            json.encodeToString(CachedCloudDisk.serializer(), snapshot),
        )
        assertEquals(1, decoded.items.size)
        assertEquals("netease:42", decoded.items.first().track.id)
        assertEquals(4096L, decoded.maxSizeBytes)
    }

    @Test
    fun `owner key separates accounts`() {
        val a = NeteaseCloudDiskCache.ownerKey("1001")
        val b = NeteaseCloudDiskCache.ownerKey("1002")
        assertEquals(64, a.length)
        assertTrue(a != b)
        assertEquals(a, NeteaseCloudDiskCache.ownerKey("1001"))
    }
}
