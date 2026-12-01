package com.exodidio.tune.ui.components

import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.LibraryPlaylist
import com.exodidio.tune.player.PlaybackQueueSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackContextMenuTest {
    @Test
    fun mirrorsDesktopQueueActionAvailability() {
        val queue = PlaybackQueueSnapshot(
            activeTrackIds = listOf("current", "queued"),
            currentIndex = 0,
        )

        assertEquals(
            TrackContextQueueAvailability(showPlayNext = false, showAddToQueue = false, addToQueueEnabled = false),
            trackContextQueueAvailability("current", queue),
        )
        assertEquals(
            TrackContextQueueAvailability(showPlayNext = true, showAddToQueue = true, addToQueueEnabled = false),
            trackContextQueueAvailability("queued", queue),
        )
        assertEquals(
            TrackContextQueueAvailability(showPlayNext = true, showAddToQueue = true, addToQueueEnabled = true),
            trackContextQueueAvailability("new", queue),
        )
    }

    @Test
    fun readsDistinctNavigableArtistsFromTrackMetadata() {
        val track = LibraryTrack(
            id = "track-1",
            title = "Collaboration",
            artists = "A, B",
            metadataJson = """{"artists":[{"id":"artist-a","name":"Artist A"},{"id":"artist-b","name":"Artist B"},{"id":"artist-a","name":"Artist A"},{"name":"No identifier"}]}""",
        )

        assertEquals(
            listOf(TrackContextArtist("artist-a", "Artist A"), TrackContextArtist("artist-b", "Artist B")),
            trackContextArtists(track),
        )
    }

    @Test
    fun attachesNeteaseArtistIdsInOrderForMultiArtistTracks() {
        val track = LibraryTrack(
            id = "netease:1001",
            title = "Duet",
            artists = "周杰伦 / 费玉清",
            metadataJson = """{"artists":[{"id":"local-a","name":"周杰伦"},{"id":"local-b","name":"费玉清"}],"neteaseArtistId":6452,"neteaseArtistIds":[6452,5781]}""",
        )

        assertEquals(
            listOf(
                TrackContextArtist("local-a", "周杰伦", neteaseArtistId = 6452L),
                TrackContextArtist("local-b", "费玉清", neteaseArtistId = 5781L),
            ),
            trackContextArtists(track),
        )
    }

    @Test
    fun ignoresMalformedOrMissingArtistMetadata() {
        assertEquals(
            emptyList<TrackContextArtist>(),
            trackContextArtists(LibraryTrack(id = "track-1", title = "Track", artists = "Artist", metadataJson = "not-json")),
        )
    }

    @Test
    fun playlistPickerExcludesFavoritesAndSmartPlaylists() {
        assertEquals(false, playlistIsEditable(LibraryPlaylist(id = "favorites", name = "Favorites", metadataJson = "{}")))
        assertEquals(false, playlistIsEditable(LibraryPlaylist(id = "smart", name = "Smart", metadataJson = """{"playlist":{"is_smart":true}}""")))
        assertEquals(true, playlistIsEditable(LibraryPlaylist(id = "normal", name = "Normal", metadataJson = """{"playlist":{"is_smart":false}}""")))
    }

    @Test
    fun defaultLongPressMenuExcludesLyricsActions() {
        val actions = TrackContextMenuActions()
        assertEquals(false, actions.findLyrics)
        assertEquals(false, actions.lyricsControl)
    }
}
