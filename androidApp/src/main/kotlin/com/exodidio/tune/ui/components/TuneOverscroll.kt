package com.exodidio.tune.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

internal const val RubberBandCoefficient = 0.55f
private const val FlingRelaxMultiplier = 4f
private const val OverscrollEpsilonPx = 0.01f
private const val MinOverscrollDeltaPx = 0.5f
private const val FlingBounceVelocityScale = 0.32f
private const val DragReleaseFlingScale = 0.14f
private const val MinFlingBounceVelocityDp = 160f
private const val MaxBounceVelocityDp = 1600f

internal fun rubberBandMaxOffsetPx(containerExtentPx: Float, density: Float): Float {
    val safeDensity = density.coerceAtLeast(0.5f)
    val minCap = 64f * safeDensity
    val maxCap = 128f * safeDensity
    return if (containerExtentPx <= 0f) {
        maxCap
    } else {
        (containerExtentPx * 0.42f).coerceIn(minCap, maxCap)
    }
}

internal fun rubberBandDamped(
    rawPx: Float,
    maxOffsetPx: Float,
    coefficient: Float = RubberBandCoefficient,
): Float {
    if (rawPx == 0f || maxOffsetPx <= 0f || coefficient <= 0f) return 0f
    val absRaw = abs(rawPx)
    val damped = (coefficient * absRaw * maxOffsetPx) / (maxOffsetPx + coefficient * absRaw)
    val clamped = damped.coerceAtMost(maxOffsetPx * 0.98f)
    return if (rawPx > 0f) clamped else -clamped
}

internal fun rubberBandInverse(
    dampedPx: Float,
    maxOffsetPx: Float,
    coefficient: Float = RubberBandCoefficient,
): Float {
    if (dampedPx == 0f || maxOffsetPx <= 0f || coefficient <= 0f) return 0f
    val absDamped = abs(dampedPx).coerceAtMost(maxOffsetPx * 0.98f)
    val raw = (maxOffsetPx * absDamped) / (coefficient * (maxOffsetPx - absDamped))
    return if (dampedPx > 0f) raw else -raw
}

internal fun filterOverscrollReleaseVelocity(
    currentOffsetPx: Float,
    velocityComponent: Float,
    minBounceVelPx: Float,
): Float {
    val isOpposite = isOppositeOverscrollDirection(currentOffsetPx, velocityComponent)
    return if (
        abs(currentOffsetPx) > OverscrollEpsilonPx &&
        isOpposite &&
        abs(velocityComponent) < minBounceVelPx
    ) {
        0f
    } else {
        velocityComponent
    }
}

internal fun isOppositeOverscrollDirection(offsetValue: Float, deltaOrVelocity: Float): Boolean =
    (offsetValue > 0f && deltaOrVelocity < 0f) || (offsetValue < 0f && deltaOrVelocity > 0f)

internal val LocalTuneBounceOverscrollEffect = compositionLocalOf<TuneBounceOverscrollEffect?> { null }

internal fun Modifier.rootHeaderAnchoredDuringTopOverscroll(
    overscrollEffect: OverscrollEffect?,
): Modifier {
    val bounceOverscroll = overscrollEffect as? TuneBounceOverscrollEffect ?: return this
    return this.graphicsLayer {
        val pull = bounceOverscroll.verticalOffsetPx.coerceAtLeast(0f)
        translationY = if (pull > OverscrollEpsilonPx) -pull else 0f
    }
}

internal object TuneBounceOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = TuneBounceOverscrollEffect()

    override fun equals(other: Any?): Boolean = other is TuneBounceOverscrollFactory

    override fun hashCode(): Int = javaClass.hashCode()
}

@Stable
internal class TuneBounceOverscrollEffect : OverscrollEffect {
    private val offsetX = Animatable(0f)
    private val offsetY = Animatable(0f)

    internal val horizontalOffsetPx: Float
        get() = offsetX.value

    internal val verticalOffsetPx: Float
        get() = offsetY.value

    internal var containerWidthPx: Float = 0f
    internal var containerHeightPx: Float = 0f
    internal var currentDensity: Float = 3f

    private var isPointerPressed: Boolean = false
    private var isFlingActive: Boolean = false

    private val releaseSpringSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 380f,
    )

    private val bounceNode = TuneBounceOverscrollNode(this)

    override val node: DelegatableNode
        get() = bounceNode

    override val isInProgress: Boolean
        get() = abs(offsetX.value) > OverscrollEpsilonPx || abs(offsetY.value) > OverscrollEpsilonPx

    internal fun onPointerPressedChanged(pressed: Boolean) {
        val wasPressed = isPointerPressed
        isPointerPressed = pressed
        if (wasPressed && !pressed) {
            scheduleSnapBackIfIdle()
        }
    }

    private fun scheduleSnapBackIfIdle() {
        if (!bounceNode.isAttached || !isInProgress) return
        bounceNode.coroutineScope.launch {
            yield()
            if (isPointerPressed || isFlingActive || !bounceNode.isAttached) return@launch
            if (abs(offsetX.value) > OverscrollEpsilonPx && !offsetX.isRunning) {
                launch { offsetX.animateTo(0f, animationSpec = releaseSpringSpec) }
            }
            if (abs(offsetY.value) > OverscrollEpsilonPx && !offsetY.isRunning) {
                launch { offsetY.animateTo(0f, animationSpec = releaseSpringSpec) }
            }
        }
    }

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        val maxX = rubberBandMaxOffsetPx(containerWidthPx, currentDensity)
        val maxY = rubberBandMaxOffsetPx(containerHeightPx, currentDensity)

        val consumedPreX = relaxAxis(offsetX, delta.x, maxX, source)
        val consumedPreY = relaxAxis(offsetY, delta.y, maxY, source)
        val consumedPre = Offset(consumedPreX, consumedPreY)

        val leftForScroll = delta - consumedPre
        val consumedByScroll = performScroll(leftForScroll)
        val overscrollDelta = leftForScroll - consumedByScroll

        if (leftForScroll.x != 0f && consumedByScroll.x != 0f && abs(offsetX.value) > MinOverscrollDeltaPx) {
            launchAnimateToZero(offsetX)
        }
        if (leftForScroll.y != 0f && consumedByScroll.y != 0f && abs(offsetY.value) > MinOverscrollDeltaPx) {
            launchAnimateToZero(offsetY)
        }

        if (source == NestedScrollSource.UserInput) {
            if (abs(overscrollDelta.x) > MinOverscrollDeltaPx) {
                pullAxis(offsetX, overscrollDelta.x, maxX)
            }
            if (abs(overscrollDelta.y) > MinOverscrollDeltaPx) {
                pullAxis(offsetY, overscrollDelta.y, maxY)
            }
        }

        return consumedPre + consumedByScroll
    }

    override suspend fun applyToFling(
        velocity: Velocity,
        performFling: suspend (Velocity) -> Velocity,
    ) {
        val minBounceVel = MinFlingBounceVelocityDp * currentDensity
        val maxBounceVel = MaxBounceVelocityDp * currentDensity
        // Suppress tiny finger-lift rebound velocity in the opposite direction so releasing a pull
        // settles directly via spring instead of feeding micro-decay into SideEffect.
        val effectiveVelocity = Velocity(
            x = filterOverscrollReleaseVelocity(offsetX.value, velocity.x, minBounceVel),
            y = filterOverscrollReleaseVelocity(offsetY.value, velocity.y, minBounceVel),
        )

        isFlingActive = true
        val remaining = try {
            val consumed = performFling(effectiveVelocity)
            effectiveVelocity - consumed
        } finally {
            isFlingActive = false
        }

        coroutineScope {
            if (abs(offsetX.value) > OverscrollEpsilonPx || abs(remaining.x) >= minBounceVel) {
                launch { animateAxisToRest(offsetX, remaining.x, minBounceVel, maxBounceVel) }
            }
            if (abs(offsetY.value) > OverscrollEpsilonPx || abs(remaining.y) >= minBounceVel) {
                launch { animateAxisToRest(offsetY, remaining.y, minBounceVel, maxBounceVel) }
            }
        }
    }

    private fun relaxAxis(
        anim: Animatable<Float, AnimationVector1D>,
        deltaComponent: Float,
        maxOffsetPx: Float,
        source: NestedScrollSource,
    ): Float {
        val currentOffset = anim.value
        if (abs(currentOffset) <= OverscrollEpsilonPx || deltaComponent == 0f) return 0f
        if (!isOppositeDirection(currentOffset, deltaComponent)) return 0f

        val multiplier = if (source == NestedScrollSource.SideEffect) FlingRelaxMultiplier else 1f
        val effectiveDelta = deltaComponent * multiplier
        val currentRaw = rubberBandInverse(currentOffset, maxOffsetPx)
        val newRaw = currentRaw + effectiveDelta
        val crossedZero = (currentRaw > 0f && newRaw <= 0f) || (currentRaw < 0f && newRaw >= 0f)
        return if (crossedZero) {
            snapAxis(anim, 0f)
            if (multiplier == 1f) -currentRaw else -currentRaw / multiplier
        } else {
            snapAxis(anim, rubberBandDamped(newRaw, maxOffsetPx))
            deltaComponent
        }
    }

    private fun pullAxis(
        anim: Animatable<Float, AnimationVector1D>,
        deltaComponent: Float,
        maxOffsetPx: Float,
    ) {
        val currentRaw = rubberBandInverse(anim.value, maxOffsetPx)
        val nextRaw = currentRaw + deltaComponent
        snapAxis(anim, rubberBandDamped(nextRaw, maxOffsetPx))
    }

    private fun snapAxis(anim: Animatable<Float, AnimationVector1D>, target: Float) {
        if (!bounceNode.isAttached) return
        bounceNode.coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            anim.snapTo(target)
        }
    }

    private fun launchAnimateToZero(anim: Animatable<Float, AnimationVector1D>) {
        if (!bounceNode.isAttached) return
        bounceNode.coroutineScope.launch {
            anim.animateTo(0f, animationSpec = releaseSpringSpec)
        }
    }

    private suspend fun animateAxisToRest(
        anim: Animatable<Float, AnimationVector1D>,
        remainingVelocity: Float,
        minBounceVel: Float,
        maxBounceVel: Float,
    ) {
        val current = anim.value
        val alreadyOffset = abs(current) > OverscrollEpsilonPx
        val sameDirection = (current > 0f && remainingVelocity > 0f) || (current < 0f && remainingVelocity < 0f)
        val initialVelocity = when {
            !alreadyOffset -> {
                if (abs(remainingVelocity) < minBounceVel) 0f
                else (remainingVelocity * FlingBounceVelocityScale).coerceIn(-maxBounceVel, maxBounceVel)
            }
            sameDirection -> (remainingVelocity * DragReleaseFlingScale).coerceIn(-maxBounceVel, maxBounceVel)
            else -> 0f
        }
        if (alreadyOffset || abs(initialVelocity) > 0f) {
            anim.animateTo(
                targetValue = 0f,
                initialVelocity = initialVelocity,
                animationSpec = releaseSpringSpec,
            )
        }
    }

    private fun isOppositeDirection(offsetValue: Float, deltaOrVelocity: Float): Boolean =
        isOppositeOverscrollDirection(offsetValue, deltaOrVelocity)
}

private class TuneBounceOverscrollNode(
    private val effect: TuneBounceOverscrollEffect,
) : Modifier.Node(), LayoutModifierNode, PointerInputModifierNode {
    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) {
        if (pass == PointerEventPass.Initial) {
            effect.onPointerPressedChanged(pressed = pointerEvent.changes.any { it.pressed })
        }
    }

    override fun onCancelPointerInput() {
        effect.onPointerPressedChanged(pressed = false)
    }

    override fun onDetach() {
        effect.onPointerPressedChanged(pressed = false)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        effect.containerWidthPx = placeable.width.toFloat()
        effect.containerHeightPx = placeable.height.toFloat()
        effect.currentDensity = density
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                translationX = effect.horizontalOffsetPx
                translationY = effect.verticalOffsetPx
            }
        }
    }
}
