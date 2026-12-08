package com.exodidio.tune.library

import com.exodidio.tune.sync.LibraryTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DuplicateTracksTest {
    private fun track(
        id: String,
        title: String = "Echoes",
        artists: String = "Aurora",
        durationSec: Int? = 200,
        lossless: Boolean = false,
        bitrate: Int = 320_000,
        size: Long = 5_000_000L,
    ): LibraryTrack {
        val parts = buildList {
            if (durationSec != null) add(""""duration":$durationSec""")
            add(""""lossless":$lossless""")
            add(""""bitrate":$bitrate""")
            add(""""size":$size""")
        }.joinToString(",")
        return LibraryTrack(id = id, title = title, artists = artists, metadataJson = "{$parts}")
    }

    @Test
    fun groupsWithinToleranceAndExcludesMissingDuration() {
        val t1 = track(id = "t1", durationSec = 200)
        val t2 = track(id = "t2", title = " echoes ", artists = "AURORA ", durationSec = 202)
        val t3 = track(id = "t3", durationSec = 206)
        val t4 = track(id = "t4", durationSec = null)

        val groups = groupDuplicateTracks(listOf(t1, t2, t3, t4))
        assertEquals(1, groups.size)
        assertEquals(listOf("t1", "t2"), groups.first().trackIds)
    }

    @Test
    fun choosesLosslessThenBitrateAndComputesRemovalIds() {
        val mp3 = track(id = "a_mp3", lossless = false, bitrate = 320_000)
        val flac = track(id = "b_flac", lossless = true, bitrate = 900_000)
        val map = mapOf(mp3.id to mp3, flac.id to flac)
        val group = DuplicateGroup("echoes | aurora", listOf("a_mp3", "b_flac"))

        assertEquals("b_flac", chooseKeepBest(group, map))
        assertEquals(listOf("a_mp3"), keepBestRemovalIds(group, map))
        assertNull(chooseKeepBest(DuplicateGroup("missing", listOf("unknown")), map))
    }
}
