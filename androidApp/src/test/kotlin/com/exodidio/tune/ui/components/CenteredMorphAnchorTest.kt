package com.exodidio.tune.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class CenteredMorphAnchorTest {
    @Test
    fun centeredSquareKeepsCenterAndUsesSideLength() {
        val rect = centeredMorphAnchorRect(
            leftPx = 100f,
            topPx = 200f,
            rightPx = 900f,
            bottomPx = 300f,
            sidePx = 132f,
        )

        assertEquals(500f, (rect.left + rect.right) / 2f, 0.001f)
        assertEquals(250f, (rect.top + rect.bottom) / 2f, 0.001f)
        assertEquals(132f, rect.width, 0.001f)
        assertEquals(132f, rect.height, 0.001f)
    }

    @Test
    fun centeredSquareOfMenuButtonIsTheButtonCenter() {
        val rect = centeredMorphAnchorRect(
            leftPx = 900f,
            topPx = 40f,
            rightPx = 948f,
            bottomPx = 88f,
            sidePx = 132f,
        )

        assertEquals(924f, (rect.left + rect.right) / 2f, 0.001f)
        assertEquals(64f, (rect.top + rect.bottom) / 2f, 0.001f)
        assertEquals(132f, rect.width, 0.001f)
    }
}
