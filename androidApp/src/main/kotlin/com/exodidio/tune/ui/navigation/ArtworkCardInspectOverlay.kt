package com.exodidio.tune.ui.navigation

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneRadii
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.tanh

internal const val CardInspectHoldThresholdMs = 300L
private const val CardInspectMaxTiltDeg = 18f
private const val CardInspectReducedMotionMaxTiltDeg = 4f
private val CardInspectLiftedCornerRadius = 18.dp

@Immutable
internal data class InspectTiltAngles(
    val rotationX: Float,
    val rotationY: Float,
    val rotationZ: Float,
)

/**
 * 全局 3D 卡牌检视宿主状态：供专辑/歌单详情页封面在不被父级滚动容器与顶底栏裁切的前提下，
 * 借用应用根层覆盖区实现全屏升起放大与全息流光检视。
 */
@Stable
internal class CardInspectHostState {
    var enabled by mutableStateOf(false)
    var active by mutableStateOf(false)
        private set
    var dragDelta by mutableStateOf(Offset.Zero)
        private set
    var restingRectInRoot by mutableStateOf<Rect?>(null)
        private set
    var restingCornerRadius by mutableStateOf(TuneRadii.LargeArtwork)
        private set
    var dominantColor by mutableStateOf(Color.Transparent)
        private set
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set
    var liftProgress by mutableFloatStateOf(0f)
    var activeOwnerId by mutableStateOf<Any?>(null)
        private set

    fun startInspect(
        ownerId: Any,
        restingRect: Rect?,
        cornerRadius: Dp,
        dominant: Color,
        artworkContent: @Composable () -> Unit,
    ) {
        if (!enabled) return
        activeOwnerId = ownerId
        restingRectInRoot = restingRect
        restingCornerRadius = cornerRadius
        dominantColor = dominant
        content = artworkContent
        dragDelta = Offset.Zero
        active = true
    }

    fun updateDrag(ownerId: Any, delta: Offset) {
        if (active && activeOwnerId === ownerId) {
            dragDelta = delta
        }
    }

    fun endInspect(ownerId: Any) {
        if (activeOwnerId === ownerId) {
            active = false
            dragDelta = Offset.Zero
        }
    }

    fun dismissIfOwner(ownerId: Any) {
        if (activeOwnerId === ownerId) {
            dismiss()
        }
    }

    fun onOverlaySettled() {
        if (!active && liftProgress <= 0.001f) {
            activeOwnerId = null
            content = null
            restingRectInRoot = null
            dragDelta = Offset.Zero
        }
    }

    fun dismiss() {
        active = false
        dragDelta = Offset.Zero
        activeOwnerId = null
        content = null
        restingRectInRoot = null
        liftProgress = 0f
    }
}

internal val LocalCardInspectHost = compositionLocalOf<CardInspectHostState?> { null }

/**
 * 将长按后手指相对起点的拖拽位移平滑映射为归一化的二维倾斜量 [-1, 1]。
 * 使用双曲正切柔和饱和，既让细微滑动跟手，又避免大幅拖动时撞墙突变。
 */
internal fun computeInspectTiltFromDrag(
    dragDeltaX: Float,
    dragDeltaY: Float,
    cardSizePx: Float,
): Offset {
    val referenceSpan = (cardSizePx * 0.46f).coerceAtLeast(120f)
    val nx = tanh((dragDeltaX / referenceSpan) * 1.15).toFloat().coerceIn(-1f, 1f)
    val ny = tanh((dragDeltaY / referenceSpan) * 1.15).toFloat().coerceIn(-1f, 1f)
    return Offset(nx, ny)
}

internal fun inspectTiltAngles(
    tiltX: Float,
    tiltY: Float,
    reduceMotion: Boolean = false,
): InspectTiltAngles {
    val cx = tiltX.coerceIn(-1f, 1f)
    val cy = tiltY.coerceIn(-1f, 1f)
    if (reduceMotion) {
        return InspectTiltAngles(
            rotationX = -cy * CardInspectReducedMotionMaxTiltDeg,
            rotationY = cx * CardInspectReducedMotionMaxTiltDeg,
            rotationZ = 0f,
        )
    }
    return InspectTiltAngles(
        rotationX = -cy * CardInspectMaxTiltDeg,
        rotationY = cx * CardInspectMaxTiltDeg,
        rotationZ = cx * 2.0f,
    )
}

/** 计算全屏检视态居中放大后卡牌的目标矩形（像素坐标，相对于全屏容器）。 */
internal fun inspectCardTargetBounds(
    viewportWidth: Float,
    viewportHeight: Float,
): Rect {
    if (viewportWidth <= 0f || viewportHeight <= 0f) return Rect.Zero
    val targetSize = minOf(viewportWidth * 0.84f, viewportHeight * 0.56f).coerceAtLeast(0f)
    val left = (viewportWidth - targetSize) * 0.5f
    val top = ((viewportHeight * 0.48f) - targetSize * 0.5f)
        .coerceIn(0f, (viewportHeight - targetSize).coerceAtLeast(0f))
    return Rect(left, top, left + targetSize, top + targetSize)
}

internal fun clampInspectProgress(progress: Float): Float = progress.coerceIn(0f, 1f)

/**
 * 为封面添加不抢占轻触、双击与左右/上下滑动的长按检视手势：
 * - 按下后等待 [CardInspectHoldThresholdMs]；若期间抬手、超 slop 移动或被父层消费，立即放行退出。
 * - 达到长按阈值后触发触感反馈并激活检视，随后在 Initial 通道消费所有移动与抬手事件，
 *   持续输出相对长按起点的拖拽向量，直到松手或取消。
 */
@Composable
internal fun Modifier.artworkCardInspectGesture(
    enabled: Boolean,
    trackKey: Any?,
    onInspectStart: () -> Unit,
    onInspectDragDelta: (Offset) -> Unit,
    onInspectEnd: () -> Unit,
): Modifier {
    if (!enabled) return this
    val haptics = LocalHapticFeedback.current
    val latestStart by rememberUpdatedState(onInspectStart)
    val latestDrag by rememberUpdatedState(onInspectDragDelta)
    val latestEnd by rememberUpdatedState(onInspectEnd)
    return this.pointerInput(trackKey) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val holdTimeoutMs = minOf(viewConfiguration.longPressTimeoutMillis, CardInspectHoldThresholdMs)
                .coerceAtLeast(220L)
            var originPosition = down.position
            var cancelledBeforeHold = false
            val waitResult = withTimeoutOrNull(holdTimeoutMs) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed || change.isConsumed) {
                        cancelledBeforeHold = true
                        return@withTimeoutOrNull true
                    }
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        cancelledBeforeHold = true
                        return@withTimeoutOrNull true
                    }
                    originPosition = change.position
                }
            }
            if (waitResult != null || cancelledBeforeHold) {
                return@awaitEachGesture
            }

            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            latestStart()
            latestDrag(Offset.Zero)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null) break
                    change.consume()
                    if (!change.pressed) break
                    latestDrag(change.position - originPosition)
                }
            } finally {
                latestDrag(Offset.Zero)
                latestEnd()
            }
        }
    }
}

@Composable
internal fun CardInspectHostOverlay(
    host: CardInspectHostState,
    containerOriginInRoot: Offset,
    modifier: Modifier = Modifier,
) {
    val cardContent = host.content ?: return
    val localRect = host.restingRectInRoot?.translate(-containerOriginInRoot.x, -containerOriginInRoot.y)
    ArtworkCardInspectOverlay(
        active = host.active,
        dragDelta = host.dragDelta,
        restingArtworkRect = localRect,
        restingCornerRadius = host.restingCornerRadius,
        dominantColor = host.dominantColor,
        onLiftProgressChanged = { progress ->
            host.liftProgress = progress
            if (!host.active && progress <= 0.001f) {
                host.onOverlaySettled()
            }
        },
        modifier = modifier,
        content = cardContent,
    )
}

@Composable
internal fun ArtworkCardInspectOverlay(
    active: Boolean,
    dragDelta: Offset,
    restingArtworkRect: Rect?,
    restingCornerRadius: Dp = FullScreenArtworkCornerRadius,
    dominantColor: Color = Color.Transparent,
    onLiftProgressChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val liftAnim = remember { Animatable(0f) }
    val latestLiftCallback by rememberUpdatedState(onLiftProgressChanged)

    LaunchedEffect(active, reduceMotion) {
        val target = if (active) 1f else 0f
        val spec = when {
            reduceMotion -> tween(durationMillis = 160, easing = FastOutSlowInEasing)
            active -> spring(dampingRatio = 0.78f, stiffness = 360f, visibilityThreshold = 0.001f)
            else -> spring(dampingRatio = 0.88f, stiffness = 440f, visibilityThreshold = 0.001f)
        }
        liftAnim.animateTo(targetValue = target, animationSpec = spec)
    }

    val liftProgress = clampInspectProgress(liftAnim.value)
    LaunchedEffect(liftProgress) {
        latestLiftCallback(liftProgress)
    }

    if (!active && liftProgress <= 0.001f) return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val targetRect = remember(viewportWidthPx, viewportHeightPx) {
            inspectCardTargetBounds(viewportWidthPx, viewportHeightPx)
        }
        val startRect = remember(restingArtworkRect, targetRect) {
            restingArtworkRect?.takeIf { it.width > 0f && it.height > 0f } ?: targetRect
        }

        val normalizedTilt = remember(active, dragDelta, targetRect.width) {
            if (!active) Offset.Zero
            else computeInspectTiltFromDrag(dragDelta.x, dragDelta.y, targetRect.width)
        }
        val animatedTiltX by animateFloatAsState(
            targetValue = normalizedTilt.x,
            animationSpec = if (reduceMotion) tween(120) else spring(dampingRatio = 0.82f, stiffness = 560f),
            label = "card-inspect-tilt-x",
        )
        val animatedTiltY by animateFloatAsState(
            targetValue = normalizedTilt.y,
            animationSpec = if (reduceMotion) tween(120) else spring(dampingRatio = 0.82f, stiffness = 560f),
            label = "card-inspect-tilt-y",
        )
        val (rotX, rotY, rotZ) = remember(animatedTiltX, animatedTiltY, reduceMotion) {
            inspectTiltAngles(animatedTiltX, animatedTiltY, reduceMotion = reduceMotion)
        }

        val dominantGlowColor = dominantColor.takeIf { it != Color.Transparent }
            ?: LocalTuneColors.current.playerBackdrop

        // 背景压暗 + 贴近封面主色的氛围光晕
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(Color.Black.copy(alpha = 0.72f * liftProgress))
            if (liftProgress > 0.01f) {
                val auraCenter = Offset(
                    x = targetRect.center.x + animatedTiltX * targetRect.width * 0.14f,
                    y = targetRect.center.y + animatedTiltY * targetRect.height * 0.14f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            dominantGlowColor.copy(alpha = 0.34f * liftProgress),
                            dominantGlowColor.copy(alpha = 0.10f * liftProgress),
                            Color.Transparent,
                        ),
                        center = auraCenter,
                        radius = targetRect.width * 0.95f,
                    ),
                    center = auraCenter,
                    radius = targetRect.width * 0.95f,
                )
            }
        }

        val targetSizeDp = with(density) { targetRect.width.toDp() }
        val minScale = (startRect.width / targetRect.width.coerceAtLeast(1f)).coerceIn(0.05f, 1f)
        val scale = minScale + (1f - minScale) * liftProgress
        val parallaxPx = with(density) { 8.dp.toPx() }
        val tx = (startRect.center.x - targetRect.center.x) * (1f - liftProgress) +
            animatedTiltX * parallaxPx * liftProgress
        val ty = (startRect.center.y - targetRect.center.y) * (1f - liftProgress) +
            animatedTiltY * parallaxPx * liftProgress
        val cornerRadius = lerp(restingCornerRadius, CardInspectLiftedCornerRadius, liftProgress)
        val cardShape = RoundedCornerShape(cornerRadius)

        val shadowPaint = remember(density.density) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                val blurPx = with(density) { 28.dp.toPx() }.coerceAtLeast(1f)
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }

        val borderShiftX = 0.5f + animatedTiltX * 0.45f
        val borderShiftY = 0.5f + animatedTiltY * 0.45f
        val tiltMagnitude = hypot(animatedTiltX, animatedTiltY).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = targetRect.left.roundToInt(),
                        y = targetRect.top.roundToInt(),
                    )
                }
                .size(targetSizeDp)
                .graphicsLayer {
                    translationX = tx
                    translationY = ty
                    scaleX = scale
                    scaleY = scale
                    cameraDistance = 14f * density.density
                    rotationX = rotX * liftProgress
                    rotationY = rotY * liftProgress
                    rotationZ = rotZ * liftProgress
                    transformOrigin = TransformOrigin.Center
                }
                .drawBehind {
                    if (size.width <= 0f || size.height <= 0f || liftProgress <= 0.01f) return@drawBehind
                    val cornerPx = cornerRadius.toPx().coerceIn(0f, minOf(size.width, size.height) * 0.5f)
                    val dropOffsetX = -animatedTiltX * 20.dp.toPx() * liftProgress
                    val dropOffsetY = (20.dp.toPx() - animatedTiltY * 14.dp.toPx()) * liftProgress
                    shadowPaint.color = Color.Black.copy(alpha = 0.42f * liftProgress).toArgb()
                    drawContext.canvas.nativeCanvas.drawRoundRect(
                        dropOffsetX,
                        dropOffsetY,
                        size.width + dropOffsetX,
                        size.height + dropOffsetY,
                        cornerPx,
                        cornerPx,
                        shadowPaint,
                    )
                }
                .clip(cardShape)
                .background(LocalTuneColors.current.glassElevated),
        ) {
            content()
            if (!reduceMotion && liftProgress > 0.02f) {
                HoloCardFoilOverlay(
                    tiltX = animatedTiltX,
                    tiltY = animatedTiltY,
                    intensity = liftProgress,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 物理压边棱镜高光边框：随倾角将冷暖高光切向受光边
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = 1.25.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (0.38f + 0.34f * tiltMagnitude) * liftProgress),
                                Color(0xFF8BE9FD).copy(alpha = (0.20f + 0.25f * tiltMagnitude) * liftProgress),
                                Color(0xFFFF9CE3).copy(alpha = (0.16f + 0.24f * tiltMagnitude) * liftProgress),
                                Color.White.copy(alpha = 0.14f * liftProgress),
                            ),
                            start = Offset(
                                x = borderShiftX * targetRect.width - targetRect.width * 0.7f,
                                y = borderShiftY * targetRect.height - targetRect.height * 0.7f,
                            ),
                            end = Offset(
                                x = borderShiftX * targetRect.width + targetRect.width * 0.7f,
                                y = borderShiftY * targetRect.height + targetRect.height * 0.7f,
                            ),
                        ),
                        shape = cardShape,
                    ),
            )
        }
    }
}

@Composable
private fun HoloCardFoilOverlay(
    tiltX: Float,
    tiltY: Float,
    intensity: Float,
    modifier: Modifier = Modifier,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        AgslHoloCardFoilOverlay(
            tiltX = tiltX,
            tiltY = tiltY,
            intensity = intensity,
            modifier = modifier,
        )
    } else {
        CanvasHoloCardFoilOverlay(
            tiltX = tiltX,
            tiltY = tiltY,
            intensity = intensity,
            modifier = modifier,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslHoloCardFoilOverlay(
    tiltX: Float,
    tiltY: Float,
    intensity: Float,
    modifier: Modifier = Modifier,
) {
    val runtimeShader = remember {
        runCatching { RuntimeShader(CardHoloFoilAgsl) }.getOrNull()
    }
    if (runtimeShader == null) {
        CanvasHoloCardFoilOverlay(
            tiltX = tiltX,
            tiltY = tiltY,
            intensity = intensity,
            modifier = modifier,
        )
        return
    }
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            blendMode = android.graphics.BlendMode.SCREEN
        }
    }
    Box(
        modifier = modifier.drawWithContent {
            if (size.width <= 0f || size.height <= 0f) return@drawWithContent
            runtimeShader.setFloatUniform("resolution", size.width, size.height)
            runtimeShader.setFloatUniform("tilt", tiltX, tiltY)
            runtimeShader.setFloatUniform("intensity", intensity.coerceIn(0f, 1f))
            paint.shader = runtimeShader
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        },
    )
}

@Composable
private fun CanvasHoloCardFoilOverlay(
    tiltX: Float,
    tiltY: Float,
    intensity: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val tiltMag = hypot(tiltX, tiltY).coerceIn(0f, 1f)
        val lightCenter = Offset(
            x = w * (0.5f + tiltX * 0.40f),
            y = h * (0.5f + tiltY * 0.40f),
        )
        // 1. 视角联动棱镜彩虹带
        val bandShift = (tiltX * 0.55f + tiltY * 0.35f) * size.minDimension
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFF4CC9F0).copy(alpha = (0.09f + 0.14f * tiltMag) * intensity),
                    Color(0xFFF72585).copy(alpha = (0.08f + 0.14f * tiltMag) * intensity),
                    Color(0xFFFFD166).copy(alpha = (0.09f + 0.14f * tiltMag) * intensity),
                    Color(0xFF06D6A0).copy(alpha = (0.07f + 0.12f * tiltMag) * intensity),
                    Color.Transparent,
                ),
                start = Offset(bandShift - w * 0.3f, -h * 0.2f),
                end = Offset(bandShift + w * 1.1f, h * 1.2f),
            ),
            blendMode = BlendMode.Screen,
        )
        // 2. 跟随倾角的镜面反光热点
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = (0.20f + 0.18f * tiltMag) * intensity),
                    Color.White.copy(alpha = 0.06f * intensity),
                    Color.Transparent,
                ),
                center = lightCenter,
                radius = size.minDimension * 0.62f,
            ),
            blendMode = BlendMode.Screen,
        )
    }
}

private val CardHoloFoilAgsl = """
    uniform float2 resolution;
    uniform float2 tilt;
    uniform float intensity;

    float hash21(float2 p) {
        p = fract(p * float2(123.34, 456.21));
        p += dot(p, p + 45.32);
        return fract(p.x * p.y);
    }

    float3 spectrum(float t) {
        return 0.5 + 0.5 * cos(6.283185 * (t + float3(0.0, 0.33, 0.67)));
    }

    half4 main(float2 fragCoord) {
        float2 uv = fragCoord / max(resolution, float2(1.0));
        float tiltMag = clamp(length(tilt), 0.0, 1.0);
        float2 lightPos = float2(0.5 + tilt.x * 0.38, 0.5 + tilt.y * 0.38);

        // 1. 衍射彩虹全息带：随手指倾斜角度移动与变色
        float diag = uv.x * 0.72 + uv.y * 0.58;
        float wave = sin(uv.x * 9.0 - uv.y * 7.0 + tilt.x * 4.5 - tilt.y * 3.5) * 0.06;
        float phase = diag * 1.35 + tilt.x * 0.85 + tilt.y * 0.65 + wave;
        float3 holo = spectrum(phase);

        // 细斜向激光纹理（类似宝可梦闪卡微刻纹）
        float scan = 0.82 + 0.18 * sin((uv.x * 110.0 + uv.y * 95.0) + tilt.x * 6.0);
        float beamDist = abs((uv.x - lightPos.x) * 0.75 + (uv.y - lightPos.y) * 0.65);
        float beamMask = smoothstep(0.62, 0.0, beamDist);
        float holoAlpha = (0.07 + 0.22 * tiltMag) * (0.45 + 0.55 * beamMask) * scan;

        // 2. 闪卡微星点闪烁（仅在亮区和倾斜角度对齐时点亮）
        float2 gridUv = uv * 28.0;
        float2 cell = floor(gridUv);
        float2 localUv = fract(gridUv) - 0.5;
        float rnd = hash21(cell);
        float sparkGate = smoothstep(0.76, 0.98, rnd);
        float twinkle = pow(max(0.0, sin(rnd * 24.0 + tilt.x * 5.2 + tilt.y * 4.4)), 6.0);
        float starDist = length(localUv);
        float spark = smoothstep(0.28, 0.02, starDist) * sparkGate * twinkle * (0.25 + 0.75 * tiltMag);

        // 3. 镜面聚光高光 + 边缘菲涅尔反光
        float spotDist = length(uv - lightPos);
        float specular = smoothstep(0.58, 0.0, spotDist);
        specular = specular * specular * (0.16 + 0.20 * tiltMag);

        float edgeDist = min(min(uv.x, 1.0 - uv.x), min(uv.y, 1.0 - uv.y));
        float fresnel = smoothstep(0.14, 0.0, edgeDist) * (0.05 + 0.14 * tiltMag);

        float3 color = holo * holoAlpha
            + float3(1.0, 0.98, 0.94) * specular
            + mix(float3(1.0), holo, 0.5) * (spark * 0.55 + fresnel);

        float outAlpha = clamp((holoAlpha + specular + spark * 0.55 + fresnel) * intensity, 0.0, 0.78);
        float3 premul = clamp(color * intensity, 0.0, 1.0);
        return half4(half3(premul), half(outAlpha));
    }
""".trimIndent()
