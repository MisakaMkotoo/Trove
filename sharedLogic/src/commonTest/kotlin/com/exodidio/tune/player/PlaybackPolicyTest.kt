package com.exodidio.tune.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackPolicyTest {
    @Test
    fun seekClampAndCrossfadePolicies() {
        assertEquals(0L, clampSeekPosition(-50L, 10_000L))
        assertEquals(10_000L, clampSeekPosition(25_000L, 10_000L))

        assertTrue(shouldStartCrossfade(crossfadeSeconds = 5, positionMs = 96_000L, durationMs = 100_000L, hasPreloadedNext = true))
        assertFalse(shouldStartCrossfade(crossfadeSeconds = 5, positionMs = 99_700L, durationMs = 100_000L, hasPreloadedNext = true))
        assertFalse(shouldStartCrossfade(crossfadeSeconds = 5, positionMs = 96_000L, durationMs = 100_000L, hasPreloadedNext = false))
    }

    @Test
    fun gaplessAlbumDetectionAndShowPauseGlyph() {
        val t1 = PlaybackItem("1", "Track 1", "Band", "/a.flac", albumId = "alb1", trackNumber = 1)
        val t2 = PlaybackItem("2", "Track 2", "Band", "/b.flac", albumId = "alb1", trackNumber = 2)
        val t4 = PlaybackItem("4", "Track 4", "Band", "/d.flac", albumId = "alb2", trackNumber = 4)

        assertTrue(shouldPreferGaplessForAlbum(gaplessEnabled = true, current = t1, next = t2, isShuffled = false))
        assertFalse(shouldPreferGaplessForAlbum(gaplessEnabled = true, current = t1, next = t2, isShuffled = true))
        assertFalse(shouldPreferGaplessForAlbum(gaplessEnabled = true, current = t1, next = t4, isShuffled = false))

        assertTrue(PlaybackState.Preparing(t1, resumeIntent = true).showsPauseGlyph())
        assertFalse(PlaybackState.Preparing(t1, resumeIntent = false).showsPauseGlyph())
    }
}
