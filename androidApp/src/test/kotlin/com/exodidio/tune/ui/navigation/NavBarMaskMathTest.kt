package com.exodidio.tune.ui.navigation

import androidx.compose.ui.geometry.RoundRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavBarMaskMathTest {
    @Test
    fun pillRectMatchesOffsetAndWidth() {
        val rect: RoundRect = navPillRectPx(offsetPx = 100f, widthPx = 80f, heightPx = 56f, radiusPx = 32f)
        assertEquals(100f, rect.left, 0f)
        assertEquals(180f, rect.right, 0f)
        assertEquals(0f, rect.top, 0f)
        assertEquals(56f, rect.bottom, 0f)
    }

    @Test
    fun zeroOffsetStartsAtZero() {
        val rect = navPillRectPx(0f, 80f, 56f, 32f)
        assertEquals(0f, rect.left, 0f)
        assertEquals(80f, rect.right, 0f)
    }

    @Test
    fun compactNavButtonRetreatsFasterTowardBottomLeftAndReturnsFromBottomLeft() {
        val resting = compactNavigationRetreatOffsetPx(
            expansionProgress = 0f,
            navigationWidthPx = 46f,
            navigationHeightPx = 46f,
            startPaddingPx = 20f,
            bottomPaddingPx = 24f,
            clearancePx = 16f,
        )
        assertEquals(0f, resting.x, 0.001f)
        assertEquals(0f, resting.y, 0.001f)

        val mid = compactNavigationRetreatOffsetPx(
            expansionProgress = 0.5f,
            navigationWidthPx = 46f,
            navigationHeightPx = 46f,
            startPaddingPx = 20f,
            bottomPaddingPx = 24f,
            clearancePx = 16f,
        )
        // Quadratic fast-out puts the button 75% of the way to the bottom-left at progress=0.5.
        assertEquals(-82f * 0.75f, mid.x, 0.001f)
        assertEquals(86f * 0.75f, mid.y, 0.001f)
        assertTrue(mid.x < 0f && mid.y > 0f)

        val full = compactNavigationRetreatOffsetPx(
            expansionProgress = 1f,
            navigationWidthPx = 46f,
            navigationHeightPx = 46f,
            startPaddingPx = 20f,
            bottomPaddingPx = 24f,
            clearancePx = 16f,
        )
        assertEquals(-82f, full.x, 0.001f)
        assertEquals(86f, full.y, 0.001f)
    }
}
