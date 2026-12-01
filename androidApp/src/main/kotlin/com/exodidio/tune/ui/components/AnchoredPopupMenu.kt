package com.exodidio.tune.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneColors
import com.kyant.backdrop.Backdrop
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

@Stable
internal class PopupMenuHoverState {
    var pointerRootPosition by mutableStateOf<Offset?>(null)
    var isGliding by mutableStateOf(false)
    var canTriggerInteractions by mutableStateOf(false)
    private val rowActions = mutableMapOf<Any, Pair<Rect, () -> Unit>>()

    fun registerAction(key: Any, boundsInRoot: Rect, onTrigger: () -> Unit) {
        rowActions[key] = boundsInRoot to onTrigger
    }

    fun unregisterAction(key: Any) {
        rowActions.remove(key)
    }

    fun triggerAt(rootPosition: Offset): Boolean {
        if (!canTriggerInteractions) return false
        val match = rowActions.values.firstOrNull { (bounds, _) -> bounds.contains(rootPosition) } ?: return false
        match.second.invoke()
        return true
    }

    fun clear() {
        pointerRootPosition = null
        isGliding = false
    }
}

internal val LocalPopupMenuHoverState = staticCompositionLocalOf<PopupMenuHoverState?> { null }

internal data class AnchoredPopupMenuRequest(
    val id: Any,
    val anchorLeftPx: Float,
    val anchorRightPx: Float,
    val anchorTopPx: Float,
    val anchorBottomPx: Float,
    val offset: DpOffset,
    val width: Dp,
    val shape: Shape,
    val hazeState: HazeState?,
    val backdrop: Backdrop?,
    val colors: TuneColors,
    val morphFromAnchor: Boolean,
    val anchorCornerRadius: Dp,
    val targetCornerRadius: Dp,
    val morphAnchorSymbol: String?,
    val morphAnchorTint: Color?,
    val morphAnchorFilled: Boolean,
    /** 多按钮胶囊：展开时不画锚点图标（整颗胶囊形变），收起时画，便于缩回按钮。 */
    val morphAnchorOnlyOnClose: Boolean = false,
    /** 多按钮胶囊收起时，随形变玻璃一起缩回的完整锚点内容（如两枚图标）。 */
    val morphAnchorContent: (@Composable () -> Unit)? = null,
    /** 是否播放“收成球再展开”的下坠形变；长按菜单只做面板放大。 */
    val morphBall: Boolean = true,
    val onDismissRequest: () -> Unit,
    val menu: @Composable () -> Unit,
)

internal class AnchoredPopupMenuHostState {
    var request by mutableStateOf<AnchoredPopupMenuRequest?>(null)
    var activeMorphOwnerId by mutableStateOf<Any?>(null)
    /** 页面切换等场景：关闭不做收起形变，直接消失。 */
    var snapNextClose by mutableStateOf(false)

    fun show(request: AnchoredPopupMenuRequest) {
        val current = this.request
        if (
            current == null ||
            current.id !== request.id ||
            current.anchorLeftPx != request.anchorLeftPx ||
            current.anchorRightPx != request.anchorRightPx ||
            current.anchorTopPx != request.anchorTopPx ||
            current.anchorBottomPx != request.anchorBottomPx ||
            current.offset != request.offset ||
            current.width != request.width ||
            current.shape != request.shape ||
            current.hazeState !== request.hazeState ||
            current.backdrop !== request.backdrop ||
            current.colors != request.colors ||
            current.morphFromAnchor != request.morphFromAnchor ||
            current.morphAnchorSymbol != request.morphAnchorSymbol ||
            current.morphAnchorOnlyOnClose != request.morphAnchorOnlyOnClose ||
            current.morphBall != request.morphBall
        ) {
            this.request = request
        }
    }

    fun dismiss(id: Any) {
        if (request?.id === id) request = null
    }

    fun dismissAll() {
        snapNextClose = true
        request = null
    }
}

internal val LocalAnchoredPopupMenuHost = staticCompositionLocalOf<AnchoredPopupMenuHostState?> { null }

internal data class MorphPanelGeometry(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
    val renderAbove: Boolean,
)

internal fun computeAnchoredMenuMorphGeometry(
    anchorLeftPx: Float,
    anchorTopPx: Float,
    anchorRightPx: Float,
    anchorBottomPx: Float,
    targetWidthPx: Float,
    targetHeightPx: Float,
    hostWidthPx: Float,
    hostHeightPx: Float,
    edgeInsetPx: Float,
    widthProgress: Float,
    heightProgress: Float,
): MorphPanelGeometry {    val maxRight = (hostWidthPx - edgeInsetPx).coerceAtLeast(edgeInsetPx + targetWidthPx)
    val minRight = edgeInsetPx + targetWidthPx
    val targetRight = anchorRightPx.coerceIn(minRight, maxRight)
    val targetLeft = targetRight - targetWidthPx
    val fitsBelow = anchorTopPx + targetHeightPx <= hostHeightPx - edgeInsetPx
    val renderAbove = !fitsBelow && (anchorBottomPx - targetHeightPx >= edgeInsetPx)
    val maxTop = (hostHeightPx - targetHeightPx - edgeInsetPx).coerceAtLeast(edgeInsetPx)
    val rawTop = if (renderAbove) anchorBottomPx - targetHeightPx else anchorTopPx
    val targetTop = rawTop.coerceIn(edgeInsetPx, maxTop)
    val targetBottom = targetTop + targetHeightPx

    val left = lerp(anchorLeftPx, targetLeft, widthProgress)
    val right = lerp(anchorRightPx, targetRight, widthProgress)
    val top = lerp(anchorTopPx, targetTop, heightProgress)
    val bottom = lerp(anchorBottomPx, targetBottom, heightProgress)
    return MorphPanelGeometry(
        leftPx = left,
        topPx = top,
        widthPx = (right - left).coerceAtLeast(1f),
        heightPx = (bottom - top).coerceAtLeast(1f),
        renderAbove = renderAbove,
    )
}

internal fun computeAnchoredMenuMorphGeometry(
    anchorLeftPx: Float,
    anchorTopPx: Float,
    anchorRightPx: Float,
    anchorBottomPx: Float,
    targetWidthPx: Float,
    targetHeightPx: Float,
    hostWidthPx: Float,
    hostHeightPx: Float,
    edgeInsetPx: Float,
    progress: Float,
): MorphPanelGeometry = computeAnchoredMenuMorphGeometry(
    anchorLeftPx = anchorLeftPx,
    anchorTopPx = anchorTopPx,
    anchorRightPx = anchorRightPx,
    anchorBottomPx = anchorBottomPx,
    targetWidthPx = targetWidthPx,
    targetHeightPx = targetHeightPx,
    hostWidthPx = hostWidthPx,
    hostHeightPx = hostHeightPx,
    edgeInsetPx = edgeInsetPx,
    widthProgress = progress,
    heightProgress = progress,
)

/** 以矩形中心为圆心、边长为 [sidePx] 的正方形：长按菜单的球形起点。 */
internal fun centeredMorphAnchorRect(
    leftPx: Float,
    topPx: Float,
    rightPx: Float,
    bottomPx: Float,
    sidePx: Float,
): Rect {
    val half = (sidePx / 2f).coerceAtLeast(1f)
    val centerX = (leftPx + rightPx) / 2f
    val centerY = (topPx + bottomPx) / 2f
    return Rect(centerX - half, centerY - half, centerX + half, centerY + half)
}

/**
 * App-level host for [AnchoredPopupMenu]. It keeps popup content in the same
 * Compose tree as the Haze source, unlike Android's separate-window [Popup].
 */
@Composable
fun AnchoredPopupMenuHost(
    hazeState: HazeState?,
    dismissKey: Any? = Unit,
    content: @Composable () -> Unit,
) {
    val host = remember { AnchoredPopupMenuHostState() }
    LaunchedEffect(dismissKey) {
        host.dismissAll()
    }
    CompositionLocalProvider(LocalAnchoredPopupMenuHost provides host) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            AnchoredPopupMenuOverlay(host, hazeState)
        }
    }
}

@Composable
private fun AnchoredPopupMenuOverlay(
    host: AnchoredPopupMenuHostState,
    defaultHazeState: HazeState?,
) {
    // 只在叠加层内读取 request：宿主函数若直接读，会被每一次弹层开合整棵重组。
    val request = host.request
    // 返回键优先关闭当前的弹层，而不是退出应用/返回上一页。
    androidx.activity.compose.BackHandler(enabled = request != null) {
        request?.onDismissRequest?.invoke()
    }
    val reduceMotion = LocalReduceMotion.current
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !reduceMotion
    // 弹层面板比常规玻璃再多 12dp 模糊，拉开与背景/按钮的层次。
    val liquidGlassBlurDp = LocalLiquidGlassBlurDp.current.dp + 12.dp
    var retainedRequest by remember { mutableStateOf<AnchoredPopupMenuRequest?>(null) }
    var hazeEnabled by remember { mutableStateOf(false) }
    // 不得用 retainedRequest?.id 作为 remember key：首帧为 null 时 LaunchedEffect 会捕获旧 State 实例导致死锁。
    var menuHeightPx by remember { mutableIntStateOf(0) }
    val widthProgress = remember { Animatable(0f) }
    val heightProgress = remember { Animatable(0f) }
    val contentProgress = remember { Animatable(0f) }
    // 苹果式三段动的“下坠/挤压”进度（0=按钮形态，1=完全展开）
    val morphDrop = remember { Animatable(0f) }
    // 不播球的菜单（长按）：收起用淡出，避免缩到中心时变成一个球。
    val morphExitAlpha = remember { Animatable(1f) }

    val openSpring = remember { spring<Float>(dampingRatio = 0.74f, stiffness = 460f, visibilityThreshold = 0.001f) }
    val closeSpring = remember { spring<Float>(dampingRatio = 0.94f, stiffness = 580f, visibilityThreshold = 0.001f) }

    // Apple iOS 26/27 & Glasmio 液态玻璃双轴弹性形变弹簧：
    // 宽度略先张开、高度延迟 24ms 跟进并带轻微液态回弹；内容清晰度临界阻尼无过冲。
    val morphWidthOpenSpring = remember {
        spring<Float>(dampingRatio = 0.72f, stiffness = loupeSpringStiffness(0.34f), visibilityThreshold = 0.001f)
    }
    val morphHeightOpenSpring = remember {
        spring<Float>(dampingRatio = 0.70f, stiffness = loupeSpringStiffness(0.40f), visibilityThreshold = 0.001f)
    }
    val morphContentOpenSpring = remember {
        spring<Float>(dampingRatio = 1.0f, stiffness = loupeSpringStiffness(0.30f), visibilityThreshold = 0.001f)
    }
    val morphWidthCloseSpring = remember {
        spring<Float>(dampingRatio = 0.82f, stiffness = loupeSpringStiffness(0.30f), visibilityThreshold = 0.001f)
    }
    val morphHeightCloseSpring = remember {
        spring<Float>(dampingRatio = 0.84f, stiffness = loupeSpringStiffness(0.27f), visibilityThreshold = 0.001f)
    }
    val morphContentCloseSpring = remember {
        spring<Float>(dampingRatio = 0.85f, stiffness = loupeSpringStiffness(0.22f), visibilityThreshold = 0.001f)
    }

    LaunchedEffect(request?.id) {
        if (request == null) {
            val wasMorph = retainedRequest?.morphFromAnchor == true
            val wasBall = retainedRequest?.morphBall == true
            val snap = host.snapNextClose
            host.snapNextClose = false
            if (snap) {
                widthProgress.snapTo(0f)
                heightProgress.snapTo(0f)
                contentProgress.snapTo(0f)
                host.activeMorphOwnerId = null
                retainedRequest = null
                menuHeightPx = 0
            } else if (reduceMotion) {
                widthProgress.snapTo(0f)
                heightProgress.snapTo(0f)
                contentProgress.snapTo(0f)
                morphDrop.snapTo(0f)
                host.activeMorphOwnerId = null
                retainedRequest = null
                menuHeightPx = 0
            } else if (wasMorph && !wasBall) {
                // 长按菜单：整块面板原位淡出，不收缩成球。
                morphDrop.snapTo(0f)
                coroutineScope {
                    launch { contentProgress.animateTo(0f, animationSpec = tween(110)) }
                    launch { morphExitAlpha.animateTo(0f, animationSpec = tween(140)) }
                }
                widthProgress.snapTo(0f)
                heightProgress.snapTo(0f)
                host.activeMorphOwnerId = null
                retainedRequest = null
                menuHeightPx = 0
            } else if (wasMorph) {
                // 胶囊保持隐藏直到缩回完成；结束那一帧同帧换回胶囊（带图标），全程只有一块玻璃。
                val closeSpec = tween<Float>(170)
                coroutineScope {
                    launch { contentProgress.animateTo(0f, animationSpec = closeSpec) }
                    launch { heightProgress.animateTo(0f, animationSpec = closeSpec) }
                    launch {
                        delay(16.milliseconds)
                        widthProgress.animateTo(0f, animationSpec = closeSpec)
                    }
                    launch {
                        if (wasBall) {
                            morphDrop.animateTo(0f, animationSpec = closeSpec)
                        } else {
                            morphDrop.snapTo(0f)
                        }
                    }
                }
                host.activeMorphOwnerId = null
                retainedRequest = null
                menuHeightPx = 0
            } else {
                widthProgress.animateTo(0f, animationSpec = closeSpring)
                heightProgress.snapTo(0f)
                contentProgress.snapTo(0f)
                host.activeMorphOwnerId = null
                retainedRequest = null
                menuHeightPx = 0
            }
        } else {
            val isSameRetained = retainedRequest?.id === request.id
            if (!isSameRetained) {
                menuHeightPx = 0
                widthProgress.snapTo(0f)
                heightProgress.snapTo(0f)
                contentProgress.snapTo(0f)
                morphExitAlpha.snapTo(1f)
                morphDrop.snapTo(if (request.morphFromAnchor && !request.morphBall) 1f else 0f)
            }
            retainedRequest = request
            hazeEnabled = true
            host.activeMorphOwnerId = if (request.morphFromAnchor) request.id else null
            if (request.morphFromAnchor && !reduceMotion) {
                // 等待首帧完成菜单目标高度测量，再启动无缝形变动画。
                snapshotFlow { menuHeightPx }.first { it > 0 }
            }
            if (reduceMotion) {
                widthProgress.snapTo(1f)
                heightProgress.snapTo(1f)
                contentProgress.snapTo(1f)
                morphDrop.snapTo(1f)
            } else if (request.morphFromAnchor) {
                if (!request.morphBall) morphDrop.snapTo(1f)
                coroutineScope {
                    // 苹果式：500ms、软弹簧（stiffness≈160, damping≈0.62），高度先收、宽度随后展开。
                    launch {
                        heightProgress.animateTo(
                            1f,
                            animationSpec = spring(dampingRatio = 0.68f, stiffness = 300f),
                        )
                    }
                    launch {
                        delay(60.milliseconds)
                        widthProgress.animateTo(
                            1f,
                            animationSpec = spring(dampingRatio = 0.70f, stiffness = 320f),
                        )
                    }
                    if (request.morphBall) {
                        launch { morphDrop.animateTo(1f, animationSpec = tween(340)) }
                    }
                    launch {
                        delay(85.milliseconds)
                        contentProgress.animateTo(1f, animationSpec = morphContentOpenSpring)
                    }
                }
            } else {
                heightProgress.snapTo(1f)
                contentProgress.snapTo(1f)
                widthProgress.animateTo(1f, animationSpec = openSpring)
            }
        }
    }
    DisposableEffect(host) {
        onDispose { host.activeMorphOwnerId = null }
    }
    // 页面切换触发的 dismissAll：无论当前是否已在收起动画中，都立刻消失，不留残影。
    LaunchedEffect(host.snapNextClose) {
        if (host.snapNextClose) {
            widthProgress.snapTo(0f)
            heightProgress.snapTo(0f)
            contentProgress.snapTo(0f)
            host.activeMorphOwnerId = null
            retainedRequest = null
            menuHeightPx = 0
            host.snapNextClose = false
        }
    }
    val activeRequest = retainedRequest ?: return
    val colors = activeRequest.colors

    val hoverState = remember(activeRequest.id) { PopupMenuHoverState() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val menuDragOffset = remember(activeRequest.id) { Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold) }
    val menuPressProgress = remember(activeRequest.id) { Animatable(0f) }
    val menuSpringBack = remember { spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = Offset.VisibilityThreshold) }
    val pressSpring = remember { spring<Float>(dampingRatio = 0.625f, stiffness = loupeSpringStiffness(0.314f), visibilityThreshold = 0.001f) }
    val releaseSpring = remember { spring<Float>(dampingRatio = 0.60f, stiffness = loupeSpringStiffness(0.360f), visibilityThreshold = 0.001f) }
    var menuBoundsInRoot by remember(activeRequest.id) { mutableStateOf<Rect?>(null) }
    var backdropFreshDownSeen by remember(activeRequest.id) { mutableStateOf(false) }

    fun currentMorphVisualProgress(): Float =
        ((widthProgress.value + heightProgress.value) * 0.5f).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (request != null) {
                    Modifier
                        .pointerInput(activeRequest.id) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                val ready = !activeRequest.morphFromAnchor ||
                                    reduceMotion ||
                                    currentMorphVisualProgress() >= 0.22f
                                if (ready) {
                                    backdropFreshDownSeen = true
                                    hoverState.canTriggerInteractions = true
                                }
                                while (true) {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    if (event.changes.none { it.pressed }) break
                                }
                            }
                        }
                        .clickable(
                            onClick = {
                                if (
                                    backdropFreshDownSeen &&
                                    (!activeRequest.morphFromAnchor || reduceMotion || currentMorphVisualProgress() >= 0.22f)
                                ) {
                                    activeRequest.onDismissRequest()
                                }
                            },
                            indication = null,
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        )
                } else {
                    Modifier
                },
            ),
    ) {
        val edgeInsetDp = 16.dp
        val edgeInsetPx = with(density) { edgeInsetDp.roundToPx() }
        val hostWidthPx = with(density) { maxWidth.roundToPx() }
        val hostHeightPx = with(density) { maxHeight.roundToPx() }
        val menuWidthPx = with(density) { activeRequest.width.roundToPx() }
        val maxMenuHeightDp = (maxHeight - edgeInsetDp * 2).coerceAtLeast(120.dp)
        val offsetX = with(density) { activeRequest.offset.x.roundToPx() }
        val offsetY = with(density) { activeRequest.offset.y.roundToPx() }
        val animatedGlassTint = if (isLiquidGlass) null else rememberAnimatedGlassTint(colors, animate = !reduceMotion)
        val useOpticalGlass = isLiquidGlass && hazeEnabled &&
            (activeRequest.backdrop != null || tuneGlassBackdrop() != null)

        val gesturePointerModifier = Modifier.pointerInput(activeRequest.id) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val readyForInteraction = !activeRequest.morphFromAnchor ||
                    reduceMotion ||
                    currentMorphVisualProgress() >= 0.22f
                hoverState.canTriggerInteractions = readyForInteraction
                val rootTopLeft = menuBoundsInRoot?.topLeft ?: Offset.Zero
                hoverState.pointerRootPosition = if (readyForInteraction) rootTopLeft + down.position else null
                hoverState.isGliding = false
                if (!reduceMotion) {
                    scope.launch { menuPressProgress.animateTo(1f, pressSpring) }
                }
                var activeId = down.id
                var gliding = false
                var dragJob: Job? = null
                val touchSlop = viewConfiguration.touchSlop
                try {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == activeId }
                            ?: event.changes.firstOrNull { it.pressed }
                        if (change == null) break
                        val currentRootTopLeft = menuBoundsInRoot?.topLeft ?: rootTopLeft
                        val rootPos = currentRootTopLeft + change.position
                        hoverState.pointerRootPosition = if (hoverState.canTriggerInteractions) rootPos else null
                        if (change.changedToUpIgnoreConsumed()) {
                            if (gliding && hoverState.canTriggerInteractions && !change.isConsumed) {
                                if (hoverState.triggerAt(rootPos)) {
                                    change.consume()
                                }
                            }
                            break
                        }
                        activeId = change.id
                        val delta = change.position - down.position
                        if (!gliding && hypot(delta.x, delta.y) > touchSlop) {
                            gliding = true
                            hoverState.isGliding = true
                        }
                        if (!reduceMotion) {
                            val safeDelta = Offset(delta.x.finiteOrZero(), delta.y.finiteOrZero())
                            dragJob?.cancel()
                            dragJob = scope.launch { menuDragOffset.snapTo(safeDelta) }
                        }
                    }
                } finally {
                    dragJob?.cancel()
                    hoverState.clear()
                    if (!reduceMotion) {
                        scope.launch {
                            launch { menuPressProgress.animateTo(0f, releaseSpring) }
                            launch { menuDragOffset.animateTo(Offset.Zero, menuSpringBack) }
                        }
                    }
                }
            }
        }

        if (activeRequest.morphFromAnchor) {
            val wp = widthProgress.value
            val hp = heightProgress.value
            val clampedContentP = contentProgress.value.coerceIn(0f, 1f)
            val visualP = ((wp + hp) * 0.5f).coerceIn(0f, 1f)
            val cornerP = (wp * 0.45f + hp * 0.55f).coerceIn(0f, 1f)
            val normVelocity = (hypot(widthProgress.velocity, heightProgress.velocity) / 14f).coerceIn(0f, 1f)
            val morphPulse = if (reduceMotion) {
                0f
            } else {
                maxOf(sin(PI.toFloat() * visualP), normVelocity * 0.65f).coerceIn(0f, 1f).finiteOrZero()
            }

            val anchorWidthPx = (activeRequest.anchorRightPx - activeRequest.anchorLeftPx).coerceAtLeast(1f)
            val anchorHeightPx = (activeRequest.anchorBottomPx - activeRequest.anchorTopPx).coerceAtLeast(1f)
            val effectiveTargetHeightPx = if (menuHeightPx > 0) {
                menuHeightPx.toFloat().coerceAtLeast(anchorHeightPx)
            } else {
                anchorHeightPx
            }
            val geom = computeAnchoredMenuMorphGeometry(
                anchorLeftPx = activeRequest.anchorLeftPx,
                anchorTopPx = activeRequest.anchorTopPx,
                anchorRightPx = activeRequest.anchorRightPx,
                anchorBottomPx = activeRequest.anchorBottomPx,
                targetWidthPx = menuWidthPx.toFloat(),
                targetHeightPx = effectiveTargetHeightPx,
                hostWidthPx = hostWidthPx.toFloat(),
                hostHeightPx = hostHeightPx.toFloat(),
                edgeInsetPx = edgeInsetPx.toFloat(),
                widthProgress = wp,
                heightProgress = hp,
            )
            // 脉冲段把圆角推到“全圆”，配合挤压形成明显的球状。
            val dropPulseForCorner = kotlin.math.sin(Math.PI.toFloat() * morphDrop.value.coerceIn(0f, 1f))
                .coerceIn(0f, 1f)
            val baseCorner = lerp(activeRequest.anchorCornerRadius, activeRequest.targetCornerRadius, cornerP)
            val ballCornerRadius = with(density) {
                (minOf(geom.widthPx, geom.heightPx) / 2f).toDp()
            }
            val morphCornerRadius = lerp(baseCorner, ballCornerRadius, dropPulseForCorner)
            val morphShape = RoundedCornerShape(morphCornerRadius)
            val currentWidthDp = with(density) { geom.widthPx.toDp() }
            val currentHeightDp = with(density) { geom.heightPx.toDp() }
            val anchorWidthDp = with(density) { anchorWidthPx.toDp() }
            val anchorHeightDp = with(density) { anchorHeightPx.toDp() }

            val menuReveal = ((clampedContentP - 0.10f) / 0.78f).coerceIn(0f, 1f)
            val menuBlurDp = if (reduceMotion) 0.dp else ((1f - menuReveal) * 9f).dp
            val menuContentScale = if (reduceMotion) 1f else lerp(0.84f, 1f, menuReveal)
            val menuDriftPx = if (reduceMotion) {
                0f
            } else {
                with(density) { (if (geom.renderAbove) 10.dp else (-10).dp).toPx() * (1f - menuReveal) }
            }
            val iconExitProgress = (clampedContentP / 0.32f).coerceIn(0f, 1f)
            val iconAlpha = 1f - iconExitProgress
            val iconScale = if (reduceMotion) 1f else lerp(1f, 0.76f, iconExitProgress)
            val iconBlurDp = if (reduceMotion) 0.dp else (iconExitProgress * 8f).dp

            val dynamicPressProgress = if (isLiquidGlass) {
                maxOf(menuPressProgress.value * 0.4f, morphPulse * 0.35f)
            } else {
                0f
            }

            val morphLayerBlock: GraphicsLayerScope.() -> Unit = {
                val rawOffset = menuDragOffset.value
                val minDim = minOf(size.width, size.height).coerceAtLeast(1f)
                val maxMenuTranslation = minDim * 0.25f
                val stretch = computeGlassDragScale(
                    rawOffsetPx = rawOffset,
                    widthPx = size.width,
                    heightPx = size.height,
                    pressProgress = menuPressProgress.value,
                    pressedScale = if (isLiquidGlass) 1.018f else 1.008f,
                    maxStretch = 0.048f,
                )
                scaleX = stretch.scaleX
                scaleY = stretch.scaleY
                translationX = applyGlassDragDisplacement(rawOffset.x, maxMenuTranslation)
                translationY = applyGlassDragDisplacement(rawOffset.y, maxMenuTranslation)
                // 苹果复刻参数（spring response 0.5 / damping 0.5）：明显下坠 + 挤压成球，随后展开。
                val dropP = morphDrop.value.coerceIn(0f, 1f)
                val dropPulse = kotlin.math.sin(Math.PI.toFloat() * dropP).coerceIn(0f, 1f)
                scaleY *= 1f - 0.40f * dropPulse
                scaleX *= 1f + 0.15f * dropPulse
                translationY += with(density) { 44.dp.toPx() } * dropPulse
                alpha *= morphExitAlpha.value.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(1f, if (geom.renderAbove) 1f else 0f)
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        IntOffset(geom.leftPx.roundToInt(), geom.topPx.roundToInt())
                    }
                    .width(currentWidthDp)
                    .height(currentHeightDp)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) menuBoundsInRoot = coords.boundsInRoot()
                    }
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .then(gesturePointerModifier)
                    .tuneLiquidGlassBackground(
                        hazeState = if (hazeEnabled) activeRequest.hazeState ?: defaultHazeState else null,
                        colors = colors,
                        shape = morphShape,
                        glassBlurRadius = liquidGlassBlurDp,
                        glassTint = animatedGlassTint,
                        whiteOverlayAlpha = 0.10f,
                        enableLens = true,
                        lensRadius = 30.dp,
                        refractionHeight = 20.dp,
                        chromaticAberration = isLiquidGlass,
                        pressProgress = dynamicPressProgress,
                        layerBlock = morphLayerBlock,
                        backdropOverride = if (hazeEnabled) activeRequest.backdrop else null,
                    )
                    .then(
                        if (!useOpticalGlass) {
                            Modifier.border(0.5.dp, colors.borderGlass, morphShape)
                        } else {
                            Modifier
                        },
                    )
                    .clip(morphShape),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (geom.renderAbove) Alignment.BottomEnd else Alignment.TopEnd)
                        .requiredWidth(activeRequest.width)
                        .requiredHeightIn(max = maxMenuHeightDp)
                        .onSizeChanged { size ->
                            if (menuHeightPx != size.height) menuHeightPx = size.height
                        }
                        .graphicsLayer {
                            alpha = menuReveal
                            scaleX = menuContentScale
                            scaleY = menuContentScale
                            translationY = menuDriftPx
                            transformOrigin = TransformOrigin(1f, if (geom.renderAbove) 1f else 0f)
                        }
                        .then(
                            if (menuBlurDp > 0.1.dp) {
                                Modifier.blur(menuBlurDp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    CompositionLocalProvider(
                        LocalTuneColors provides colors,
                        LocalPopupMenuHoverState provides hoverState,
                    ) {
                        activeRequest.menu()
                    }
                }
                val anchorSymbol = activeRequest.morphAnchorSymbol
                // 多按钮胶囊：收起时让按钮内容留在同一块形变玻璃里一起缩回，
                // 结束那一帧交给真正的胶囊，全程只有一个玻璃面。
                val anchorContent = activeRequest.morphAnchorContent
                if (anchorContent != null && request == null) {
                    Box(
                        modifier = Modifier
                            .align(if (geom.renderAbove) Alignment.BottomEnd else Alignment.TopEnd)
                            .requiredSize(anchorWidthDp, anchorHeightDp),
                        contentAlignment = Alignment.Center,
                    ) {
                        anchorContent()
                    }
                }
                if (
                    anchorSymbol != null && iconAlpha > 0.01f &&
                    // 多按钮胶囊自己就是锚点：面板全程不画图标，避免和胶囊图标重复/空胶囊。
                    !activeRequest.morphAnchorOnlyOnClose
                ) {
                    Box(
                        modifier = Modifier
                            .align(if (geom.renderAbove) Alignment.BottomEnd else Alignment.TopEnd)
                            .requiredSize(anchorWidthDp, anchorHeightDp)
                            .graphicsLayer {
                                alpha = iconAlpha
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                            .then(
                                if (iconBlurDp > 0.1.dp) {
                                    Modifier.blur(iconBlurDp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        MaterialSymbol(
                            symbol = anchorSymbol,
                            contentDescription = null,
                            size = 24.dp,
                            tint = activeRequest.morphAnchorTint ?: colors.textMain,
                            filled = activeRequest.morphAnchorFilled,
                        )
                    }
                }
            }
        } else {
            val preferredX = (activeRequest.anchorRightPx - menuWidthPx + offsetX).roundToInt()
            val maxX = (hostWidthPx - menuWidthPx - edgeInsetPx).coerceAtLeast(edgeInsetPx)
            val constrainedX = preferredX.coerceIn(edgeInsetPx, maxX)
            val belowY = (activeRequest.anchorBottomPx + offsetY).roundToInt()
            val aboveY = (activeRequest.anchorTopPx - offsetY - menuHeightPx).roundToInt()
            val renderAbove = menuHeightPx > 0 && belowY + menuHeightPx > hostHeightPx - edgeInsetPx
            val preferredY = if (renderAbove) aboveY else belowY
            val maxY = (hostHeightPx - menuHeightPx - edgeInsetPx).coerceAtLeast(edgeInsetPx)
            val constrainedY = preferredY.coerceIn(edgeInsetPx, maxY)
            val emergeOffsetPx = with(density) { (if (renderAbove) 10.dp else (-10).dp).toPx() }

            val menuLayerBlock: GraphicsLayerScope.() -> Unit = {
                val p = widthProgress.value
                val clampedAlpha = (p * 1.4f).coerceIn(0f, 1f)
                val openScaleX = 0.78f + (0.22f * p)
                val openScaleY = 0.62f + (0.38f * p)
                val rawOffset = menuDragOffset.value
                val minDim = minOf(size.width, size.height).coerceAtLeast(1f)
                val maxMenuTranslation = minDim * 0.25f
                val stretch = computeGlassDragScale(
                    rawOffsetPx = rawOffset,
                    widthPx = size.width,
                    heightPx = size.height,
                    pressProgress = menuPressProgress.value,
                    pressedScale = if (isLiquidGlass) 1.018f else 1.008f,
                    maxStretch = 0.048f,
                )
                alpha = clampedAlpha
                scaleX = openScaleX * stretch.scaleX
                scaleY = openScaleY * stretch.scaleY
                translationX = applyGlassDragDisplacement(rawOffset.x, maxMenuTranslation)
                translationY = emergeOffsetPx * (1f - p.coerceIn(0f, 1.15f)) +
                    applyGlassDragDisplacement(rawOffset.y, maxMenuTranslation)
                transformOrigin = TransformOrigin(1f, if (renderAbove) 1f else 0f)
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        IntOffset(constrainedX, constrainedY)
                    }
                    .width(activeRequest.width)
                    .heightIn(max = maxMenuHeightDp)
                    .onSizeChanged { size -> if (menuHeightPx != size.height) menuHeightPx = size.height }
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) menuBoundsInRoot = coords.boundsInRoot()
                    }
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .then(gesturePointerModifier)
                    .tuneLiquidGlassBackground(
                        hazeState = if (hazeEnabled) activeRequest.hazeState ?: defaultHazeState else null,
                        colors = colors,
                        shape = activeRequest.shape,
                        glassBlurRadius = liquidGlassBlurDp,
                        glassTint = animatedGlassTint,
                        whiteOverlayAlpha = 0.10f,
                        enableLens = true,
                        lensRadius = 36.dp,
                        refractionHeight = 20.dp,
                        chromaticAberration = isLiquidGlass,
                        pressProgress = if (isLiquidGlass) menuPressProgress.value * 0.4f else 0f,
                        layerBlock = menuLayerBlock,
                        backdropOverride = if (hazeEnabled) activeRequest.backdrop else null,
                    )
                    .then(
                        if (!useOpticalGlass) {
                            Modifier.border(0.5.dp, colors.borderGlass, activeRequest.shape)
                        } else {
                            Modifier
                        },
                    )
                    .clip(activeRequest.shape),
            ) {
                CompositionLocalProvider(
                    LocalTuneColors provides colors,
                    LocalPopupMenuHoverState provides hoverState,
                ) {
                    activeRequest.menu()
                }
            }
        }
    }
}

/**
 * 轻量级锚点坐标持有者：滚动/布局只写普通引用，不触发 Compose 状态读写与重组；
 * 仅在用户实际点击弹出菜单时读取 `boundsInRoot()`。
 */
internal class TrackMenuAnchorCoordinates {
    var coordinates: LayoutCoordinates? = null
    fun boundsInRoot(): Rect? = coordinates?.takeIf { it.isAttached }?.boundsInRoot()
}

internal fun Modifier.trackMenuAnchor(holder: TrackMenuAnchorCoordinates): Modifier =
    onGloballyPositioned { holder.coordinates = it }

/**
 * Renders [menu] in the app-level [AnchoredPopupMenuHost], top-end aligned to
 * [anchor]. The host is required for Haze; without one the anchor still works
 * but no menu is rendered, which keeps isolated previews safe.
 */
@Composable
fun AnchoredPopupMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    width: Dp,
    hazeState: HazeState? = null,
    shape: Shape = RoundedCornerShape(28.dp),
    anchorBoundsInRoot: Rect? = null,
    morphFromAnchor: Boolean = false,
    anchorCornerRadius: Dp = 20.dp,
    targetCornerRadius: Dp = 28.dp,
    morphAnchorSymbol: String? = null,
    morphAnchorTint: Color? = null,
    morphAnchorFilled: Boolean = false,
    morphAnchorOnlyOnClose: Boolean = false,
    /** 形变起点改为锚点矩形中心的一颗小球（长按菜单），而不是整块锚点。 */
    morphAnchorCenter: Boolean = false,
    /** 是否保留“球”形态的下坠挤压；false 时长按菜单只做面板放大。 */
    morphBall: Boolean = true,
    /** 多按钮胶囊收起时，随形变玻璃一起缩回的完整锚点内容（如两枚图标）。 */
    morphAnchorContent: (@Composable () -> Unit)? = null,
    menuOwnerId: Any? = null,
    anchor: @Composable () -> Unit = {},
    menu: @Composable () -> Unit,
) {
    val host = LocalAnchoredPopupMenuHost.current
    val backdrop = LocalTuneBackdrop.current
    val colors = LocalTuneColors.current
    val ballSidePx = with(LocalDensity.current) { 44.dp.toPx() }
    val localId = remember { Any() }
    val id = menuOwnerId ?: localId
    var anchorLeftPx by remember { mutableStateOf<Float?>(null) }
    var anchorRightPx by remember { mutableStateOf<Float?>(null) }
    var anchorTopPx by remember { mutableStateOf<Float?>(null) }
    var anchorBottomPx by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(host, id) {
        onDispose { host?.dismiss(id) }
    }

    SideEffect {
        val rawLeft = anchorBoundsInRoot?.left ?: anchorLeftPx
        val rawRight = anchorBoundsInRoot?.right ?: anchorRightPx
        val rawTop = anchorBoundsInRoot?.top ?: anchorTopPx
        val rawBottom = anchorBoundsInRoot?.bottom ?: anchorBottomPx
        val centered = if (rawLeft != null && rawRight != null && rawTop != null && rawBottom != null) {
            centeredMorphAnchorRect(rawLeft, rawTop, rawRight, rawBottom, ballSidePx)
        } else {
            null
        }
        val left = if (morphAnchorCenter) centered?.left else rawLeft
        val right = if (morphAnchorCenter) centered?.right else rawRight
        val top = if (morphAnchorCenter) centered?.top else rawTop
        val bottom = if (morphAnchorCenter) centered?.bottom else rawBottom
        if (expanded && host != null && left != null && right != null && top != null && bottom != null) {
            host.show(
                AnchoredPopupMenuRequest(
                    id = id,
                    anchorLeftPx = left,
                    anchorRightPx = right,
                    anchorTopPx = top,
                    anchorBottomPx = bottom,
                    offset = offset,
                    width = width,
                    shape = shape,
                    hazeState = hazeState,
                    backdrop = backdrop,
                    colors = colors,
                    morphFromAnchor = morphFromAnchor,
                    anchorCornerRadius = anchorCornerRadius,
                    targetCornerRadius = targetCornerRadius,
                    morphAnchorSymbol = morphAnchorSymbol,
                    morphAnchorTint = morphAnchorTint,
                    morphAnchorFilled = morphAnchorFilled,
                    morphAnchorOnlyOnClose = morphAnchorOnlyOnClose,
                    morphAnchorContent = morphAnchorContent,
                    morphBall = morphBall,
                    onDismissRequest = onDismissRequest,
                    menu = menu,
                ),
            )
        } else if (!expanded) {
            host?.dismiss(id)
        }
    }

    if (anchorBoundsInRoot == null) {
        Box(
            modifier = modifier.onGloballyPositioned { coordinates ->
                coordinates.boundsInRoot().let { bounds ->
                    anchorLeftPx = bounds.left
                    anchorRightPx = bounds.right
                    anchorTopPx = bounds.top
                    anchorBottomPx = bounds.bottom
                }
            },
        ) {
            anchor()
        }
    } else {
        anchor()
    }
}
