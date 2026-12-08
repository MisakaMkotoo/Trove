package com.exodidio.tune.lyrics

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class LyricsGravitySolverTest {
    @Test
    fun blocksFallAndStayWithinViewportBounds() {
        val solver = LyricsGravitySolver(maxBlocks = 24)
        solver.spawnBlock(0, "First", startX = 40f, startY = 80f, width = 200f, height = 40f, viewportWidth = 800f)
        solver.spawnBlock(1, "Second", startX = 45f, startY = 60f, width = 200f, height = 40f, viewportWidth = 800f)

        repeat(200) {
            solver.step(dtSec = 0.016f, width = 800f, height = 600f)
        }

        val first = solver.blocks[0]
        val second = solver.blocks[1]
        assertTrue(first.y + first.height <= 600.5f)
        assertTrue(second.y + second.height <= 600.5f)
        assertTrue(abs(first.y - second.y) >= 35f || abs(first.x - second.x) >= 180f)
    }
}
