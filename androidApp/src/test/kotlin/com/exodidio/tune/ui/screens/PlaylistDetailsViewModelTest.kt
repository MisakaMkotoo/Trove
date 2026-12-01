package com.exodidio.tune.ui.screens

import com.exodidio.tune.sync.LibraryPlaylist
import com.exodidio.tune.sync.LibraryTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistDetailsViewModelTest {
    private val first = LibraryTrack("first", "First", "Artist", metadataJson = """{"duration":61}""")
    private val second = LibraryTrack("second", "Second", "Artist", metadataJson = """{"duration":3660}""")

    @Test
    fun resolvesTracksInPlaylistOrderAndSkipsUnavailableIds() {
        val state = PlaylistDetailsUiState(
            playlists = listOf(LibraryPlaylist(id = "mix", name = "Mix", trackIds = listOf("second", "missing", "first"), metadataJson = "{}")),
            allTracks = listOf(first, second),
        )

        val result = playlistDetailsUiStateFor(state, "mix")

        assertEquals(listOf("second", "first"), result.tracks.map { it.id })
        assertEquals(3721L, playlistTotalDurationSeconds(result.tracks))
    }

    @Test
    fun derivesFavoritesTracksFromSyncedTrackMetadata() {
        val favorite = LibraryTrack("favorite", "Favorite", "Artist", metadataJson = """{"is_favorite":true}""")
        val notFavorite = LibraryTrack("other", "Other", "Artist", metadataJson = """{"is_favorite":false}""")
        val result = playlistDetailsUiStateFor(
            PlaylistDetailsUiState(allTracks = listOf(favorite, notFavorite)),
            FavoritesPlaylistId,
        )

        assertEquals(FavoritesPlaylistId, result.playlist?.id)
        assertEquals(listOf("favorite"), result.tracks.map { it.id })
    }

    @Test
    fun returnsEmptyStateForUnknownPlaylist() {
        assertNull(playlistDetailsUiStateFor(PlaylistDetailsUiState(), "missing").playlist)
    }

    @Test
    fun formatsDurationLikeDesktop() {
        val day = { value: Long -> "$value d" }
        val hour = { value: Long -> "$value hr" }
        val minute = { value: Long -> "$value min" }
        val second = { value: Long -> "$value s" }

        assertEquals("1 hr 1 min", formatPlaylistTotalDuration(3660L, day, hour, minute, second))
        assertEquals("2 min", formatPlaylistTotalDuration(120L, day, hour, minute, second))
        assertEquals("59 s", formatPlaylistTotalDuration(59L, day, hour, minute, second))
        assertEquals("52 d 3 hr", formatPlaylistTotalDuration(52L * 86_400L + 3L * 3_600L + 30L * 60L, day, hour, minute, second))
    }

    @Test
    fun deduplicatesExactIdsAndNormalizedTrackMetadataPreservingFirst() {
        val trackA = LibraryTrack("a", "Hello", "Singer", "Record")
        val trackADup = LibraryTrack("a_dup", "  hello ", "SINGER", "record ")
        val trackB = LibraryTrack("b", "World", "Other", "Album B")
        val blankA = LibraryTrack("blank1", "", "", "")
        val blankB = LibraryTrack("blank2", "", "", "")
        val tracksById = listOf(trackA, trackADup, trackB, blankA, blankB).associateBy { it.id }

        val deduped = deduplicatePlaylistTrackIds(
            listOf("a", "a", " ", "b", "a_dup", "blank1", "blank2"),
            tracksById,
        )

        assertEquals(listOf("a", "b", "blank1", "blank2"), deduped)
        assertEquals("", normalizedTrackDedupKey(blankA))
    }

    @Test
    fun usesPrecomputedMetadataMapsWithoutReparsingJson() {
        val state = PlaylistDetailsUiState(
            playlists = listOf(LibraryPlaylist(id = "mix", name = "Mix", trackIds = listOf("first", "second"), metadataJson = "{}")),
            allTracks = listOf(first, second),
            tracksById = mapOf("first" to first, "second" to second),
            favoriteTrackIds = listOf("second"),
            durationSecondsByTrackId = mapOf("first" to 61L, "second" to 3660L),
        )

        val mixResult = playlistDetailsUiStateFor(state, "mix")
        assertEquals(3721L, mixResult.totalDurationSeconds)

        val favResult = playlistDetailsUiStateFor(state, FavoritesPlaylistId)
        assertEquals(listOf("second"), favResult.tracks.map { it.id })
        assertEquals(3660L, favResult.totalDurationSeconds)
    }
}
