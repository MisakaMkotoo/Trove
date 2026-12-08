package com.exodidio.tune.library

import com.exodidio.tune.sync.LibraryTrack
import kotlin.test.Test
import kotlin.test.assertEquals

class M3uPlaylistParserTest {
    @Test
    fun parsesAndBuildsExtendedM3uAndMatchesTracks() {
        val raw = m3uContent(
            listOf(
                "First Song" to "/music/first.flac",
                "Second Song" to "C:\\Music\\second.mp3",
                "Duplicate" to "/other/first.flac",
            ),
        )
        val parsed = parseM3u(raw)
        assertEquals(listOf("/music/first.flac", "C:\\Music\\second.mp3", "/other/first.flac"), parsed)

        val tracks = listOf(
            LibraryTrack(id = "id1", audioPath = "/music/first.flac"),
            LibraryTrack(id = "id2", audioPath = "/sdcard/Music/second.mp3"),
        )
        assertEquals(listOf("id1", "id2"), matchTracks(parsed, tracks))
    }
}
