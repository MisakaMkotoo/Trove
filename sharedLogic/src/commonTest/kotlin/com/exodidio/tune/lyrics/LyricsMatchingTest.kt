package com.exodidio.tune.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals

class LyricsMatchingTest {
    @Test fun kugouTieBreaksOnProviderScore() {
        val winner = bestLyricsCandidate(listOf(LyricsCandidate("Song", "Artist", 180.0, 1), LyricsCandidate("Song", "Artist", 180.0, 2)), "song", "artist", 180)
        assertEquals(2, winner?.providerScore)
    }

    @Test fun missingTrackDurationSkipsDurationPenalty() {
        // 元数据缺失时 duration=0，不能把所有候选都判成 -1。
        val winner = bestLyricsCandidate(
            listOf(LyricsCandidate("Song", "Artist", 180.0), LyricsCandidate("Other", "Artist", 181.0)),
            "song",
            "artist",
            0,
        )
        assertEquals("Song", winner?.title)
    }

    @Test fun knownDurationStillRejectsLargeMismatch() {
        val winner = bestLyricsCandidate(listOf(LyricsCandidate("Song", "Artist", 240.0)), "song", "artist", 180)
        assertEquals(null, winner)
    }
}
