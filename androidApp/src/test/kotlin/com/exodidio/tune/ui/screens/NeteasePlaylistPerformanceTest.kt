package com.exodidio.tune.ui.screens

import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.components.cachedArtworkDominantColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NeteasePlaylistPerformanceTest {

    @Test
    fun buildNeteasePlaylistTrackMaps_doesNotMaterializeEntriesOrTouchSyncStore() {
        val entries = List(2_000) { idx ->
            NeteaseEntryRecord(
                songId = 10_000L + idx,
                title = "Song $idx",
                artists = "Artist $idx",
                album = "Album $idx",
                durationMs = 180_000L,
            )
        }
        val importedTrack = LibraryTrack(
            id = NeteaseRepository.entryTrackId(entries[42].songId),
            title = entries[42].title,
            artists = entries[42].artists,
            audioPath = "/data/local/song42.flac",
        )
        val streamingTrack = LibraryTrack(
            id = NeteaseRepository.entryTrackId(entries[42].songId),
            title = entries[42].title,
            artists = entries[42].artists,
            audioPath = "netease://${entries[42].songId}",
        )

        val maps = buildNeteasePlaylistTrackMaps(
            entries = entries,
            libraryTracks = listOf(importedTrack),
            playbackOnlyTracks = listOf(streamingTrack),
        )

        assertSame(entries, maps.entries)
        assertEquals(mapOf(importedTrack.id to importedTrack), maps.libraryById)
        assertEquals(mapOf(importedTrack.id to importedTrack), maps.playableById)
    }

    @Test
    fun cachedArtworkDominantColor_returnsNullForBlankOrMissingPath() {
        assertNull(cachedArtworkDominantColor(null))
        assertNull(cachedArtworkDominantColor(""))
        assertNull(cachedArtworkDominantColor("/nonexistent/cover.jpg"))
    }
}
