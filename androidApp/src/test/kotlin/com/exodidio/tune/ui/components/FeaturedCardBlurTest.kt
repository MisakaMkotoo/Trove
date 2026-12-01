package com.exodidio.tune.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturedCardBlurTest {
    @Test
    fun `uniform color stays unchanged after blur`() {
        val color = 0xFF3366CC.toInt()
        val pixels = IntArray(16 * 16) { color }
        val blurred = boxBlurArgb(pixels, 16, 16, radius = 3, passes = 3)
        assertTrue(blurred.all { it == color })
    }

    @Test
    fun `impulse spreads to neighbours and keeps center brighter`() {
        val size = 21
        val pixels = IntArray(size * size)
        val center = (size / 2) * size + size / 2
        pixels[center] = 0xFFFFFFFF.toInt()
        val blurred = boxBlurArgb(pixels, size, size, radius = 2, passes = 3)
        val centerAlpha = (blurred[center] ushr 24) and 0xFF
        val neighborAlpha = (blurred[center - 1] ushr 24) and 0xFF
        val farAlpha = (blurred[0] ushr 24) and 0xFF
        assertTrue("center=$centerAlpha neighbor=$neighborAlpha", centerAlpha > neighborAlpha)
        assertTrue("neighbor should pick up energy", neighborAlpha > 0)
        assertTrue("center brighter than far corner", centerAlpha > farAlpha)
    }

    @Test
    fun `zero radius keeps pixels intact`() {
        val pixels = IntArray(4 * 4) { 0xFF000000.toInt() or it }
        val blurred = boxBlurArgb(pixels, 4, 4, radius = 0, passes = 1)
        assertEquals(pixels.toList(), blurred.toList())
    }

    @Test
    fun `disk file name is stable and key sensitive`() {
        val a = FeaturedBlurCache.diskFileName("/a/cover.jpg|500x700|smooth|123")
        val b = FeaturedBlurCache.diskFileName("/a/cover.jpg|500x700|smooth|123")
        val c = FeaturedBlurCache.diskFileName("/a/cover.jpg|500x700|smooth|124")
        assertEquals(a, b)
        assertTrue(a != c)
        assertTrue(a.endsWith(".webp"))
    }
}
