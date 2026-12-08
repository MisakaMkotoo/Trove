package com.exodidio.tune.ui.navigation

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

internal val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
internal val LocalPageAnimatedVisibilityScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * 该页面进入动画是否完整播完。打开途中被返回打断时为 false：
 * 此时退场不能再等 300ms 延后淡出，否则会留下一张裁剪后的静止帧。
 */
internal val LocalPageEnterCompleted = androidx.compose.runtime.compositionLocalOf { true }

/** 每个页面条目是否完整播完进入动画；供 AnimatedContent 的退场分支判断是否要延后淡出。 */
internal object ZoomEnterCompletion {
    val completed = androidx.compose.runtime.mutableStateMapOf<Any, Boolean>()
}

/**
 * 缩放落点的圆角：方形卡片用 12dp；整行列表展开（行本身没有圆角）用 0dp。
 * 由来源端在点击时写入，目标页面容器按此决定圆角渐变的终点。
 */
internal object ZoomCornerSpec {
    var endCornerDp by mutableStateOf(12.dp)
}

/** 设备屏幕自身的圆角半径；取不到（API < 31 或未附加）时为 0。 */
@Composable
internal fun rememberScreenCornerRadiusDp(): Dp {
    val view = LocalView.current
    var radiusDp by remember(view) { mutableStateOf(0.dp) }
    LaunchedEffect(view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = view.rootWindowInsets ?: return@LaunchedEffect
            val left = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
            val right = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
            val px = maxOf(left, right)
            if (px > 0) radiusDp = (px / view.resources.displayMetrics.density).dp
        }
    }
    return radiusDp
}

/**
 * 过渡期间随缩放进度把裁切圆角从卡片圆角渐变到屏幕圆角（或反向），
 * 让两端轮廓在交接时始终重合。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun rememberZoomCornerShape(
    visibilityScope: AnimatedVisibilityScope,
): Shape {
    val screenCornerDp = rememberScreenCornerRadiusDp()
    val progress: State<Float> = visibilityScope.transition.animateFloat(
        transitionSpec = { tween(durationMillis = 380, easing = FastOutSlowInEasing) },
        label = "zoom-corner-progress",
        targetValueByState = { state: EnterExitState -> if (state == EnterExitState.Visible) 1f else 0f },
    )
    return remember(visibilityScope, screenCornerDp) {
        ZoomCornerShape(screenCornerDp = screenCornerDp, progress = progress)
    }
}

internal class ZoomCornerShape(
    private val screenCornerDp: Dp,
    private val progress: State<Float>,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val p = progress.value.coerceIn(0f, 1f)
        val radiusPx = with(density) { lerp(ZoomCornerSpec.endCornerDp, screenCornerDp, p).toPx() }
        return Outline.Rounded(
            RoundRect(Rect(Offset.Zero, size), CornerRadius(radiusPx, radiusPx)),
        )
    }
}

/**
 * 详情页"主体"（Hero 下方的列表区）进入时的淡入：Hero 由共享元素负责缩放，
 * 列表不参与共享，需要在页面进入时自己淡入。退出时保持 1，交给页面自身的淡出。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun rememberDetailsBodyFadeAlpha(): State<Float> {
    val scope = LocalPageAnimatedVisibilityScope.current ?: return remember { mutableStateOf(1f) }
    return scope.transition.animateFloat(
        transitionSpec = { tween(durationMillis = 220, easing = FastOutSlowInEasing) },
        label = "details-body-fade-alpha",
        targetValueByState = { state: EnterExitState ->
            if (state == EnterExitState.PreEnter) 0f else 1f
        },
    )
}

/**
 * Material Container Transform：来源卡片/行与详情页根容器使用同一个 key，
 * 整块容器（含背景与真实子元素）在两端之间缩放；子元素按目标尺寸布局后整体缩放，
 * 不使用快照。
 * 默认 enter/exit 面向“来源端”（打开时快速淡出、作为落地端时延后淡入），
 * 页面容器/详情封面这类“目标端”请传入相反的顺序，保证交接时只有一端可见。
 * [clipShape] 用于过渡叠层裁切（例如整页缩放时套用屏幕圆角）。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.zoomSharedContainer(
    key: String?,
    clipShape: Shape? = null,
    enter: EnterTransition = fadeIn(animationSpec = tween(durationMillis = 120, delayMillis = 240)),
    exit: ExitTransition = fadeOut(animationSpec = tween(durationMillis = 100)),
): Modifier {
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val visibilityScope = LocalPageAnimatedVisibilityScope.current ?: return this
    if (key.isNullOrBlank()) return this
    return with(sharedScope) {
        this@zoomSharedContainer.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibilityScope,
            enter = enter,
            exit = exit,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
            boundsTransform = { _, _ ->
                tween(durationMillis = 380, easing = FastOutSlowInEasing)
            },
            clipInOverlayDuringTransition = OverlayClip(clipShape ?: RectangleShape),
        )
    }
}
