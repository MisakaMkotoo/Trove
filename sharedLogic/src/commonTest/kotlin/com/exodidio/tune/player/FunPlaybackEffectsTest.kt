package com.exodidio.tune.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FunPlaybackEffectsTest {
    @Test
    fun cassettePitchRespectsActiveAndVelocityDirection() {
        assertEquals(1f, computeCassetteScrubPitch(active = false, normalizedVelocity = 2f))
        assertEquals(0.92f, computeCassetteScrubPitch(active = true, normalizedVelocity = 0.01f))
        assertTrue(computeCassetteScrubPitch(active = true, normalizedVelocity = 1.5f) > 1.06f)
        assertTrue(computeCassetteScrubPitch(active = true, normalizedVelocity = -1.5f) < 0.92f)
    }

    @Test
    fun radioCrosstalkAndVinylWearBounds() {
        assertFalse(shouldTriggerRadioCrosstalk(enabled = false, isStreamingTrack = true, elapsedPrepareMs = 900L, roll = 0.1f))
        assertFalse(shouldTriggerRadioCrosstalk(enabled = true, isStreamingTrack = false, elapsedPrepareMs = 900L, roll = 0.1f))
        assertTrue(shouldTriggerRadioCrosstalk(enabled = true, isStreamingTrack = true, elapsedPrepareMs = 700L, roll = 0.99f))
        assertEquals(0f, computeVinylWearProgress(0))
        assertEquals(0.5f, computeVinylWearProgress(16), 1e-4f)
    }
}
