package com.exodidio.tune.ui.navigation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.exodidio.tune.lyrics.LyricsGravitySolver
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.theme.LocalTuneColors
import kotlinx.coroutines.channels.Channel
import kotlin.math.hypot

internal class LyricsGravityBridgeState(
    val solver: LyricsGravitySolver,
    val layouts: HashMap<Long, TextLayoutResult> = HashMap(),
    val wakeChannel: Channel<Unit> = Channel(Channel.CONFLATED),
    val renderVersion: MutableIntState = mutableIntStateOf(0),
    val lastActiveIndex: MutableIntState = mutableIntStateOf(-1),
) {
    var lastSensorGravityX by mutableFloatStateOf(0f)
    var lastSensorGravityY by mutableFloatStateOf(Float.NaN)

    fun reset(currentActiveIndex: Int = -1) {
        solver.clear()
        layouts.clear()
        lastActiveIndex.intValue = currentActiveIndex
        renderVersion.intValue += 1
    }
}

@Composable
internal fun rememberLyricsGravityBridgeState(
    trackId: String,
    lines: List<PlayerLyricLine>,
    lyricsGravityEnabled: Boolean,
): LyricsGravityBridgeState {
    val density = LocalDensity.current
    val state = remember(trackId, density.density) {
        LyricsGravityBridgeState(
            solver = LyricsGravitySolver(maxBlocks = 56, pixelsPerDp = density.density),
        )
    }
    LaunchedEffect(lines, lyricsGravityEnabled, state) {
        if (!lyricsGravityEnabled) {
            state.reset(-1)
        }
    }
    return state
}

@Composable
internal fun LyricsGravityBridgeEffects(
    state: LyricsGravityBridgeState,
    lines: List<PlayerLyricLine>,
    activeIndex: Int,
    lyricsGravityEnabled: Boolean,
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    bottomInsetPx: Float,
    placedScreenYs: FloatArray,
    focusScreenY: (Int) -> Float,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val textMeasurer = rememberTextMeasurer()
    val gravityBlockStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    val latestBottomInsetPx by rememberUpdatedState(bottomInsetPx)
    val pillPadHPx = with(density) { 12.dp.roundToPx() }
    val pillPadVPx = with(density) { 6.dp.roundToPx() }
    val horizInsetPx = with(density) { LyricsContentHorizontalInset.roundToPx() }

    LaunchedEffect(state.solver) {
        if (!state.lastSensorGravityY.isNaN()) {
            state.solver.setGravity(state.lastSensorGravityX, state.lastSensorGravityY)
        }
    }
    LaunchedEffect(activeIndex, lines, lyricsGravityEnabled, state.solver, viewportWidthPx, viewportHeightPx) {
        if (!lyricsGravityEnabled || activeIndex < 0 || viewportWidthPx <= 0 || viewportHeightPx <= 0) return@LaunchedEffect
        val previousIdx = state.lastActiveIndex.intValue
        if (previousIdx < 0) {
            state.lastActiveIndex.intValue = activeIndex
            return@LaunchedEffect
        }
        if (activeIndex > previousIdx) {
            if (activeIndex - previousIdx <= 2) {
                val maxTextW = (viewportWidthPx - horizInsetPx * 2 - pillPadHPx * 2).coerceAtLeast(80)
                val floorHeight = (viewportHeightPx - latestBottomInsetPx).coerceAtLeast(120f)
                for (idx in previousIdx until activeIndex) {
                    val line = lines.getOrNull(idx) ?: continue
                    if (line.isCountdown || line.primary.isBlank()) continue
                    val layout = textMeasurer.measure(
                        text = AnnotatedString(line.primary),
                        style = gravityBlockStyle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        constraints = Constraints(maxWidth = maxTextW),
                    )
                    val pillW = (layout.size.width + pillPadHPx * 2).toFloat().coerceAtLeast(48f)
                    val pillH = (layout.size.height + pillPadVPx * 2).toFloat().coerceAtLeast(28f)
                    val maxY = (floorHeight - pillH).coerceAtLeast(0f)
                    val startY = placedScreenYs.getOrElse(idx) { focusScreenY(idx) }.coerceIn(0f, maxY)
                    val startX = if (line.alignEnd) {
                        (viewportWidthPx - horizInsetPx - pillW).coerceAtLeast(8f)
                    } else {
                        horizInsetPx.toFloat()
                    }
                    state.solver.spawnBlock(
                        lineIndex = idx,
                        text = line.primary,
                        startX = startX,
                        startY = startY,
                        width = pillW,
                        height = pillH,
                        viewportWidth = viewportWidthPx.toFloat(),
                    )
                    state.solver.blocks.lastOrNull()?.let { spawned ->
                        state.layouts[spawned.id] = layout
                    }
                }
                val activeIds = state.solver.blocks.mapTo(HashSet()) { it.id }
                state.layouts.keys.retainAll(activeIds)
                state.wakeChannel.trySend(Unit)
                state.renderVersion.intValue += 1
            } else {
                state.reset(activeIndex)
            }
        } else if (activeIndex < previousIdx) {
            state.reset(activeIndex)
        }
        state.lastActiveIndex.intValue = activeIndex
    }
    LaunchedEffect(bottomInsetPx, state.solver, lyricsGravityEnabled, viewportHeightPx) {
        if (!lyricsGravityEnabled || viewportHeightPx <= 0) return@LaunchedEffect
        val simHeight = (viewportHeightPx - bottomInsetPx).coerceAtLeast(120f)
        if (state.solver.onFloorBoundsChanging(simHeight)) {
            state.wakeChannel.trySend(Unit)
        }
    }
    LaunchedEffect(lyricsGravityEnabled, state.solver, viewportWidthPx, viewportHeightPx) {
        if (!lyricsGravityEnabled || viewportWidthPx <= 0 || viewportHeightPx <= 0) return@LaunchedEffect
        while (true) {
            if (!state.solver.hasAwakeBlocks()) {
                state.wakeChannel.receive()
                continue
            }
            var lastNanos = 0L
            while (state.solver.hasAwakeBlocks()) {
                withFrameNanos { frameNanos ->
                    if (lastNanos != 0L) {
                        val dtSec = (frameNanos - lastNanos) / 1_000_000_000f
                        val simHeight = (viewportHeightPx - latestBottomInsetPx).coerceAtLeast(120f)
                        state.solver.step(dtSec, viewportWidthPx.toFloat(), simHeight)
                        state.renderVersion.intValue += 1
                    }
                    lastNanos = frameNanos
                }
            }
        }
    }
    DisposableEffect(context, view, lyricsGravityEnabled, reduceMotion, density.density, state.solver) {
        if (!lyricsGravityEnabled || reduceMotion) {
            return@DisposableEffect onDispose {}
        }
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}
        val gravitySensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val linearSensor = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val accelFallback = if (gravitySensor == null) manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        if (gravitySensor == null && accelFallback == null) {
            return@DisposableEffect onDispose {}
        }

        val fullGravityPx = with(density) { 920.dp.toPx() }
        var hasLowPassGravity = false
        var lpGx = 0f
        var lpGy = 9.81f
        var lastLinearEventNs = 0L
        var lastHapticAtMs = 0L

        fun toScreenAxes(sx: Float, sy: Float): Pair<Float, Float> =
            when (view.display?.rotation ?: Surface.ROTATION_0) {
                Surface.ROTATION_90 -> sy to -sx
                Surface.ROTATION_180 -> sx to -sy
                Surface.ROTATION_270 -> -sy to sx
                else -> -sx to sy
            }

        fun updateGravityFromSensor(rawGx: Float, rawGy: Float) {
            val (screenGx, screenGy) = toScreenAxes(rawGx, rawGy)
            val planeMag = hypot(screenGx, screenGy)
            // When laid nearly flat on a table (< ~9°), blend a gentle downward component so lines still drift to the bottom.
            val flatFactor = ((1.6f - planeMag) / 1.6f).coerceIn(0f, 1f)
            val effectiveGy = screenGy + flatFactor * 2.8f
            val gxPx = (screenGx / 9.81f) * fullGravityPx
            val gyPx = (effectiveGy / 9.81f) * fullGravityPx
            state.lastSensorGravityX = gxPx
            state.lastSensorGravityY = gyPx
            val wasAwake = state.solver.hasAwakeBlocks()
            state.solver.setGravity(axPxPerSec2 = gxPx, ayPxPerSec2 = gyPx)
            if (!wasAwake && state.solver.hasAwakeBlocks()) {
                state.wakeChannel.trySend(Unit)
            }
        }

        fun applyLinearAccelerationSample(rawAx: Float, rawAy: Float, timestampNs: Long) {
            if (state.solver.blocks.isEmpty()) {
                lastLinearEventNs = timestampNs
                return
            }
            val (screenAx, screenAy) = toScreenAxes(rawAx, rawAy)
            val linMag = hypot(screenAx, screenAy)
            val dtSensor = if (lastLinearEventNs != 0L) {
                ((timestampNs - lastLinearEventNs) / 1_000_000_000f).coerceIn(0.005f, 0.035f)
            } else {
                0.02f
            }
            lastLinearEventNs = timestampNs
            if (linMag <= 1.45f) return

            val excessScale = (linMag - 1.45f) / linMag
            val impulseScale = (fullGravityPx / 9.81f) * 1.45f * dtSensor * excessScale
            val angNoise = if (linMag > 8.0f) ((linMag - 8.0f) * 0.25f).coerceAtMost(4.5f) else 0f
            val wasAwake = state.solver.hasAwakeBlocks()
            state.solver.applyLinearImpulse(
                dvxPxPerSec = screenAx * impulseScale,
                dvyPxPerSec = screenAy * impulseScale,
                angularNoiseFactor = angNoise,
            )
            if (!wasAwake && state.solver.hasAwakeBlocks()) {
                state.wakeChannel.trySend(Unit)
            }
            if (linMag > 14f) {
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastHapticAtMs > 420L) {
                    lastHapticAtMs = nowMs
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_GRAVITY -> updateGravityFromSensor(event.values[0], event.values[1])
                    Sensor.TYPE_LINEAR_ACCELERATION ->
                        applyLinearAccelerationSample(event.values[0], event.values[1], event.timestamp)
                    Sensor.TYPE_ACCELEROMETER -> {
                        val ax = event.values[0]
                        val ay = event.values[1]
                        if (!hasLowPassGravity) {
                            lpGx = ax
                            lpGy = ay
                            hasLowPassGravity = true
                        } else {
                            val alpha = 0.82f
                            lpGx = alpha * lpGx + (1f - alpha) * ax
                            lpGy = alpha * lpGy + (1f - alpha) * ay
                        }
                        updateGravityFromSensor(lpGx, lpGy)
                        applyLinearAccelerationSample(ax - lpGx, ay - lpGy, event.timestamp)
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        if (gravitySensor != null) {
            manager.registerListener(listener, gravitySensor, SensorManager.SENSOR_DELAY_GAME)
            if (linearSensor != null) {
                manager.registerListener(listener, linearSensor, SensorManager.SENSOR_DELAY_GAME)
            }
        } else {
            manager.registerListener(listener, accelFallback, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose {
            manager.unregisterListener(listener)
        }
    }
}

@Composable
internal fun LyricsGravityCanvasOverlay(
    state: LyricsGravityBridgeState,
    modifier: Modifier = Modifier,
) {
    val colors = LocalTuneColors.current
    val density = LocalDensity.current
    val pillPadHPx = with(density) { 12.dp.roundToPx() }
    val cornerRadiusPx = with(density) { 14.dp.toPx() }
    val strokeWidthPx = with(density) { 0.8.dp.toPx() }
    val blockBgColor = colors.glassElevated.copy(alpha = 0.78f)
    val blockBorderColor = colors.borderGlass
    val blockTextColor = colors.onPrimary.copy(alpha = 0.92f)
    Canvas(modifier = modifier.fillMaxSize()) {
        @Suppress("UNUSED_EXPRESSION")
        state.renderVersion.intValue
        val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
        for (block in state.solver.blocks) {
            val layout = state.layouts[block.id] ?: continue
            val cx = block.x + block.width / 2f
            val cy = block.y + block.height / 2f
            withTransform({
                rotate(degrees = block.angleDeg, pivot = Offset(cx, cy))
            }) {
                drawRoundRect(
                    color = blockBgColor,
                    topLeft = Offset(block.x, block.y),
                    size = Size(block.width, block.height),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = blockBorderColor,
                    topLeft = Offset(block.x, block.y),
                    size = Size(block.width, block.height),
                    cornerRadius = corner,
                    style = Stroke(width = strokeWidthPx),
                )
                drawText(
                    textLayoutResult = layout,
                    color = blockTextColor,
                    topLeft = Offset(
                        block.x + pillPadHPx,
                        block.y + (block.height - layout.size.height) / 2f,
                    ),
                )
            }
        }
    }
}
