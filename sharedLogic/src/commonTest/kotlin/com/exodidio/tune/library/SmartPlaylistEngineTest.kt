package com.exodidio.tune.library

import com.exodidio.tune.player.DailyTrackListeningStat
import com.exodidio.tune.sync.LibraryTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmartPlaylistEngineTest {
    @Test
    fun encodesEvaluatesAndAggregatesPlayCounts() {
        val spec = SmartPlaylistSpec(
            matchMode = SmartPlaylistMatchMode.All,
            rules = listOf(
                SmartPlaylistRule(SmartPlaylistField.Favorite, SmartPlaylistOperator.IsTrue),
                SmartPlaylistRule(SmartPlaylistField.Format, SmartPlaylistOperator.Contains, "lossless"),
            ),
            sortBy = SmartPlaylistSortBy.PlayCountDesc,
        )
        val json = SmartPlaylistEngine.encodeMetadataJson(spec)
        assertTrue(SmartPlaylistEngine.isSmartPlaylist(json))
        assertEquals(spec, SmartPlaylistEngine.parseSpec(json))

        val tracks = listOf(
            LibraryTrack(id = "t1", title = "A", audioPath = "/music/a.flac", metadataJson = """{"is_favorite":true}"""),
            LibraryTrack(id = "t2", title = "B", audioPath = "/music/b.mp3", metadataJson = """{"is_favorite":true}"""),
        )
        val counts = SmartPlaylistEngine.aggregatePlayCounts(
            listOf(DailyTrackListeningStat("local", "2026-12-01", "t1", 120, 4)),
        )
        val result = SmartPlaylistEngine.evaluate(spec, tracks, counts, nowMs = 1_765_000_000_000L)
        assertEquals(listOf("t1"), result.map { it.id })
    }
}
