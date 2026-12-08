package com.exodidio.tune.library

import com.exodidio.tune.sync.LibraryTrack
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalIncrementalScanTest {
    private fun row(
        mediaId: Long,
        sizeBytes: Long = 5_000_000L,
        dateAddedSec: Long = 1_700_000_000L,
    ) = MediaRow(
        mediaId = mediaId,
        uri = "content://media/external/audio/media/$mediaId",
        displayName = "song_$mediaId.flac",
        title = "Song $mediaId",
        artist = "Artist",
        album = "Album",
        albumArtist = null,
        genre = null,
        composer = null,
        year = 2024,
        trackNo = mediaId.toInt(),
        discNo = 1,
        totalTracks = null,
        totalDiscs = null,
        durationMs = 200_000L,
        bitrate = null,
        sizeBytes = sizeBytes,
        dateAddedSec = dateAddedSec,
        mimeType = "audio/flac",
        label = null,
        copyright = null,
    )

    private fun existing(
        mediaId: Long,
        sizeBytes: Long = 5_000_000L,
        dateAddedSec: Long = 1_700_000_000L,
        syncOrder: Int = 0,
    ) = LibraryTrack(
        id = trackIdFor(mediaId),
        title = "Song $mediaId",
        artists = "Artist",
        album = "Album",
        audioPath = "content://media/external/audio/media/$mediaId",
        createdAt = Instant.ofEpochSecond(dateAddedSec).toString(),
        syncOrder = syncOrder,
        metadataJson = """{"file_size":$sizeBytes}""",
    )

    @Test
    fun `unchanged rows produce no scan work`() {
        val rows = listOf(row(1L), row(2L))
        val existingTracks = listOf(existing(1L, syncOrder = 0), existing(2L, syncOrder = 1))

        val diff = computeLocalScanDiff(rows, existingTracks)
        assertFalse(diff.hasChanges)
        assertTrue(diff.rowsToScan.isEmpty())
        assertTrue(diff.removedIds.isEmpty())
        assertEquals(2, diff.unchangedTracks.size)
    }

    @Test
    fun `added modified and removed rows are isolated accurately`() {
        val rows = listOf(
            row(1L), // unchanged
            row(2L, sizeBytes = 9_999_999L), // size modified
            row(4L), // newly added
        )
        val existingTracks = listOf(
            existing(1L, syncOrder = 0),
            existing(2L, sizeBytes = 5_000_000L, syncOrder = 1),
            existing(3L, syncOrder = 2), // deleted from device
        )

        val diff = computeLocalScanDiff(rows, existingTracks)
        assertTrue(diff.hasChanges)
        assertEquals(listOf("local-1"), diff.unchangedTracks.map { it.id })
        assertEquals(listOf(2L, 4L), diff.rowsToScan.map { it.mediaId })
        assertEquals(setOf("local-3"), diff.removedIds)
        assertEquals(listOf("local-1", "local-2", "local-4"), diff.orderedTrackIds)
    }
}
