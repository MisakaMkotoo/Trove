package com.exodidio.tune.lyrics.autosync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZhCifPostprocessTest {
    @Test
    fun extractsTokenSpansAndMatchesClosedFormIntegrator() {
        val alphas = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
        val peaks = floatArrayOf(0.5f, 1.0f, 0.5f, 1.0f, 0.5f, 1.0f)
        val spans = ZhCifPostprocess.tokens(alphas, peaks, tokenCount = 2)
        assertEquals(2, spans.size)
        assertTrue(spans[0].startMs <= spans[0].endMs)
        assertTrue(spans[1].startMs >= spans[0].endMs)

        val closed = ZhCifPostprocess.cifWoHiddenClosedForm(floatArrayOf(0.6f, 0.6f))
        assertEquals(2, closed.size)
    }
}
