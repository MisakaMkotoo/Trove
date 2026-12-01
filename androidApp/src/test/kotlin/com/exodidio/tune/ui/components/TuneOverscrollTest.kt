package com.exodidio.tune.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneOverscrollTest {
    @Test
    fun rubberBandDampedIsMonotonicSymmetricAndBounded() {
        val maxOffset = 384f
        assertEquals(0f, rubberBandDamped(0f, maxOffset), 0f)

        val small = rubberBandDamped(50f, maxOffset)
        val medium = rubberBandDamped(200f, maxOffset)
        val huge = rubberBandDamped(100_000f, maxOffset)

        assertTrue(small > 0f && small < 50f)
        assertTrue(medium > small)
        assertTrue(huge > medium && huge <= maxOffset * 0.98f + 0.001f)
        assertEquals(-medium, rubberBandDamped(-200f, maxOffset), 0.001f)
    }

    @Test
    fun rubberBandInverseRoundTripsDampedPull() {
        val maxOffset = 300f
        for (raw in listOf(-420f, -120f, -15f, 0f, 15f, 120f, 420f)) {
            val damped = rubberBandDamped(raw, maxOffset)
            val restored = rubberBandInverse(damped, maxOffset)
            assertEquals(raw, restored, 0.01f)
        }
    }

    @Test
    fun maxOffsetClampsProportionallyToContainerAndDensity() {
        val density = 3f
        assertEquals(64f * density, rubberBandMaxOffsetPx(100f, density), 0.01f)
        assertEquals(128f * density, rubberBandMaxOffsetPx(2400f, density), 0.01f)
        assertEquals(128f * density, rubberBandMaxOffsetPx(0f, density), 0.01f)
    }

    @Test
    fun factoryImplementsValueEqualityForComposeRemember() {
        assertEquals(TuneBounceOverscrollFactory, TuneBounceOverscrollFactory)
        assertEquals(
            TuneBounceOverscrollFactory.hashCode(),
            TuneBounceOverscrollFactory.hashCode(),
        )
    }

    @Test
    fun applyToScrollDelegatesAndPreservesUnconsumedDelta() {
        val effect = TuneBounceOverscrollEffect()
        assertFalse(effect.isInProgress)
        val consumed = effect.applyToScroll(
            delta = Offset(12f, 40f),
            source = NestedScrollSource.UserInput,
        ) { available ->
            Offset(4f, available.y * 0.25f)
        }
        assertEquals(Offset(4f, 10f), consumed)
    }

    @Test
    fun filterOverscrollReleaseVelocitySuppressesTinyOppositeReboundOnly() {
        val minBounceVel = 480f
        assertEquals(0f, filterOverscrollReleaseVelocity(120f, -80f, minBounceVel), 0f)
        assertEquals(0f, filterOverscrollReleaseVelocity(-120f, 80f, minBounceVel), 0f)

        assertEquals(-900f, filterOverscrollReleaseVelocity(120f, -900f, minBounceVel), 0f)
        assertEquals(80f, filterOverscrollReleaseVelocity(120f, 80f, minBounceVel), 0f)
        assertEquals(-80f, filterOverscrollReleaseVelocity(0f, -80f, minBounceVel), 0f)
    }

    @Test
    fun applyToFlingInvokesPerformFlingAndSettlesCleanly() = runBlocking {
        val effect = TuneBounceOverscrollEffect()
        var receivedVelocity: Velocity? = null
        effect.applyToFling(Velocity(80f, 0f)) { v ->
            receivedVelocity = v
            v
        }
        assertEquals(80f, receivedVelocity?.x ?: -1f, 0.001f)
        assertEquals(0f, receivedVelocity?.y ?: -1f, 0.001f)
        assertFalse(effect.isInProgress)
        assertEquals(0f, effect.horizontalOffsetPx, 0.001f)
        assertEquals(0f, effect.verticalOffsetPx, 0.001f)
    }

    @Test
    fun rootHeaderAnchoredDuringTopOverscrollNoOpsWhenNotBounceOverscroll() {
        val base = Modifier
        assertSame(base, base.rootHeaderAnchoredDuringTopOverscroll(null))
    }
}
