package com.exodidio.tune.lyrics.autosync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CtcForcedAlignerTest {
    @Test
    fun alignsMonotonicTokensAndRejectsInsufficientFrames() {
        assertEquals(3, CtcForcedAligner.minimumFrames(listOf(1, 1)))
        val insufficient = CtcForcedAligner.align(
            logProbs = arrayOf(doubleArrayOf(-0.1, -2.0)),
            targets = listOf(1, 1),
        )
        assertFalse(insufficient.feasible)

        val logProbs = arrayOf(
            CtcForcedAligner.logSoftmax(floatArrayOf(5f, 0f, 0f)),
            CtcForcedAligner.logSoftmax(floatArrayOf(0f, 6f, 0f)),
            CtcForcedAligner.logSoftmax(floatArrayOf(5f, 0f, 0f)),
            CtcForcedAligner.logSoftmax(floatArrayOf(0f, 0f, 6f)),
        )
        val result = CtcForcedAligner.align(logProbs, targets = listOf(1, 2))
        assertTrue(result.feasible)
        assertEquals(1, result.spans[0]?.startFrame)
        assertEquals(3, result.spans[1]?.startFrame)
    }
}
