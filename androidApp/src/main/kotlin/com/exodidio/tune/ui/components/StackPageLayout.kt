package com.exodidio.tune.ui.components

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exodidio.tune.R
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.kyant.backdrop.asAndroidRuntimeShader
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import org.intellij.lang.annotations.Language

private val PageHorizontalPadding = 24.dp
private val HeaderTopPadding = 12.dp
private val HeaderBottomPadding = 10.dp
private val HeaderHeight = 48.dp
private val HeaderButtonVisualSize = 40.dp
private val HeaderGlassFeatherHeight = 26.dp
internal val StackPageHeaderContentGap = 12.dp
private val HeaderControlGap = 12.dp
internal const val StackPageTitleTag = "stack-page-title"
private const val LargeTitleCollapseThresholdRatio = 0.72f
private const val LargeTitleFadeStartRatio = 0.30f

internal data class HeaderScrollMetrics(
    val isScrolled: Boolean = false,
    val isTitleCollapsed: Boolean = false,
)

@Stable
internal class PageHeaderScrollController {
    private val states = mutableStateMapOf<Any, HeaderScrollMetrics>()

    fun metricsFor(pageKey: Any?): HeaderScrollMetrics =
        if (pageKey == null) HeaderScrollMetrics() else (states[pageKey] ?: HeaderScrollMetrics())

    fun update(pageKey: Any, metrics: HeaderScrollMetrics) {
        if (states[pageKey] != metrics) {
            states[pageKey] = metrics
        }
    }

    fun clear(pageKey: Any) {
        states.remove(pageKey)
    }
}

internal val LocalPageHeaderScrollController = compositionLocalOf<PageHeaderScrollController?> { null }
internal val LocalPageHeaderPageKey = compositionLocalOf<Any?> { null }

@Composable
internal fun ReportPageHeaderScroll(
    isScrolled: () -> Boolean,
    isTitleCollapsed: () -> Boolean = { false },
) {
    val controller = LocalPageHeaderScrollController.current ?: return
    val pageKey = LocalPageHeaderPageKey.current ?: return
    DisposableEffect(controller, pageKey) {
        onDispose { controller.clear(pageKey) }
    }
    LaunchedEffect(controller, pageKey) {
        snapshotFlow {
            HeaderScrollMetrics(
                isScrolled = isScrolled(),
                isTitleCollapsed = isTitleCollapsed(),
            )
        }
            .distinctUntilChanged()
            .collect { metrics ->
                controller.update(pageKey, metrics)
            }
    }
}

@Composable
internal fun ReportLazyListHeaderScroll(
    listState: LazyListState,
    titleHeightPx: () -> Int = { 0 },
    hasTitle: Boolean = false,
) {
    val fallbackThresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    ReportPageHeaderScroll(
        isScrolled = {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        },
        isTitleCollapsed = {
            if (!hasTitle) {
                false
            } else {
                val measured = titleHeightPx()
                val threshold = if (measured > 0) measured * LargeTitleCollapseThresholdRatio else fallbackThresholdPx
                listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset >= threshold
            }
        },
    )
}

@Composable
internal fun ReportScrollStateHeaderScroll(
    scrollState: ScrollState,
    titleHeightPx: () -> Int = { 0 },
    hasTitle: Boolean = false,
) {
    val fallbackThresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    ReportPageHeaderScroll(
        isScrolled = { scrollState.value > 0 },
        isTitleCollapsed = {
            if (!hasTitle) {
                false
            } else {
                val measured = titleHeightPx()
                val threshold = if (measured > 0) measured * LargeTitleCollapseThresholdRatio else fallbackThresholdPx
                scrollState.value >= threshold
            }
        },
    )
}

@Language("AGSL")
private const val ProgressiveHeaderBlurHorizontalSksl = """
    uniform shader content;
    uniform float blurRadius;
    uniform vec2 size;

    const half maxRadius = 80.0;

    float gaussian(float x, float sigma) {
        return exp(-(x * x) / (2.0 * sigma * sigma));
    }

    float headerWeight(float y) {
        float t = clamp(y / max(size.y, 1.0), 0.0, 1.0);
        float u = pow(t, 1.25);
        return 0.5 * (1.0 + cos(3.14159265 * u));
    }

    vec4 main(vec2 coord) {
        float radius = blurRadius * headerWeight(coord.y);
        half r = floor(radius + 0.5);
        if (r < 1.0) {
            return content.eval(coord);
        }
        float sigma = max(radius / 2.0, 1.0);
        float weightSum = 1.0;
        vec4 result = content.eval(coord);
        float minX = 0.5;
        float maxX = max(size.x - 0.5, 0.5);

        for (half i = 1.0; i < maxRadius; i += 2.0) {
            if (i >= r) { break; }
            float weightL = gaussian(i, sigma);
            float weightH = gaussian(i + 1.0, sigma);
            float weight = weightL + weightH;
            float offset = i + weightH / weight;

            float leftX = coord.x - offset;
            if (leftX >= minX) {
                result += weight * content.eval(vec2(leftX, coord.y));
                weightSum += weight;
            }
            float rightX = coord.x + offset;
            if (rightX <= maxX) {
                result += weight * content.eval(vec2(rightX, coord.y));
                weightSum += weight;
            }
        }

        if (r < maxRadius && mod(r, 2.0) == 1.0) {
            float weight = gaussian(r, sigma);
            float leftX = coord.x - r;
            if (leftX >= minX) {
                result += weight * content.eval(vec2(leftX, coord.y));
                weightSum += weight;
            }
            float rightX = coord.x + r;
            if (rightX <= maxX) {
                result += weight * content.eval(vec2(rightX, coord.y));
                weightSum += weight;
            }
        }

        return result / weightSum;
    }
"""

@Language("AGSL")
private const val ProgressiveHeaderBlurVerticalSksl = """
    uniform shader content;
    uniform float blurRadius;
    uniform vec2 size;

    const half maxRadius = 80.0;

    float gaussian(float x, float sigma) {
        return exp(-(x * x) / (2.0 * sigma * sigma));
    }

    float headerWeight(float y) {
        float t = clamp(y / max(size.y, 1.0), 0.0, 1.0);
        float u = pow(t, 1.25);
        return 0.5 * (1.0 + cos(3.14159265 * u));
    }

    vec4 main(vec2 coord) {
        float radius = blurRadius * headerWeight(coord.y);
        half r = floor(radius + 0.5);
        if (r < 1.0) {
            return content.eval(coord);
        }
        float sigma = max(radius / 2.0, 1.0);
        float weightSum = 1.0;
        vec4 result = content.eval(coord);
        float minY = 0.5;
        float maxY = max(size.y - 0.5, 0.5);

        for (half i = 1.0; i < maxRadius; i += 2.0) {
            if (i >= r) { break; }
            float weightL = gaussian(i, sigma);
            float weightH = gaussian(i + 1.0, sigma);
            float weight = weightL + weightH;
            float offset = i + weightH / weight;

            float topY = coord.y - offset;
            if (topY >= minY) {
                result += weight * content.eval(vec2(coord.x, topY));
                weightSum += weight;
            }
            float bottomY = coord.y + offset;
            if (bottomY <= maxY) {
                result += weight * content.eval(vec2(coord.x, bottomY));
                weightSum += weight;
            }
        }

        if (r < maxRadius && mod(r, 2.0) == 1.0) {
            float weight = gaussian(r, sigma);
            float topY = coord.y - r;
            if (topY >= minY) {
                result += weight * content.eval(vec2(coord.x, topY));
                weightSum += weight;
            }
            float bottomY = coord.y + r;
            if (bottomY <= maxY) {
                result += weight * content.eval(vec2(coord.x, bottomY));
                weightSum += weight;
            }
        }

        return result / weightSum;
    }
"""

internal fun headerGlassWeight(fraction: Float): Float {
    val t = fraction.coerceIn(0f, 1f).toDouble()
    val u = t.pow(1.25)
    return (0.5 * (1.0 + cos(PI * u))).toFloat().coerceIn(0f, 1f)
}

private val SmoothHeaderGlassEasing = Easing { fraction ->
    1f - headerGlassWeight(fraction)
}

internal fun headerGlassTintStops(
    baseColor: Color,
    maxAlpha: Float,
    steps: Int = 16,
): Array<Pair<Float, Color>> {
    val safeSteps = steps.coerceAtLeast(2)
    return Array(safeSteps + 1) { index ->
        val stop = index.toFloat() / safeSteps.toFloat()
        val alpha = (maxAlpha * headerGlassWeight(stop)).coerceIn(0f, 1f)
        stop to if (alpha <= 0.001f) Color.Transparent else baseColor.copy(alpha = alpha)
    }
}

/**
 * 顶栏液态玻璃：单次模糊 + 强度渐变（Haze HazeProgressive.verticalGradient）。
 * 上端最强、向下渐弱，一次绘制完成，取代"多层高斯叠加近似渐进模糊"的昂贵做法。
 */
@Composable
private fun Modifier.headerHazeGlass(
    hazeState: HazeState,
    colors: com.exodidio.tune.ui.theme.TuneColors,
    glassTint: Color?,
    alpha: Float,
): Modifier {
    val dark = colors.background.luminance() < 0.5f
    val baseSurface = glassTint ?: colors.background
    val maxTintAlpha = if (dark) 0.40f else 0.44f
    val tintBrush = Brush.verticalGradient(colorStops = headerGlassTintStops(baseSurface, maxTintAlpha))
    val blurDp = (LocalLiquidGlassBlurDp.current.dp * 1.15f).coerceIn(10.dp, 18.dp)
    return hazeBlur(
        input = HazeInput.Sources(hazeState),
        style = remember(blurDp, tintBrush, alpha) {
            HazeBlurStyle {
                blurRadius(blurDp)
                alpha(alpha.coerceIn(0f, 1f))
                colorEffects(listOf(HazeColorEffect.tint(tintBrush)))
                progressive(
                    HazeProgressive.verticalGradient(
                        startIntensity = 1f,
                        endIntensity = 0f,
                    ),
                )
            }
        },
    )
}

/**
 * Progressive / gradient frosted or liquid glass surface for the top header:
 * smooth C-infinity progressive blur & tint from top edge (`y = 0`) down to zero,
 * with no border highlight, drop shadow, or midpoint slope break.
 */
@Composable
internal fun Modifier.headerGlassSurface(
    hazeState: HazeState?,
    colors: com.exodidio.tune.ui.theme.TuneColors,
    glassTint: Color? = null,
): Modifier {
    val dark = colors.background.luminance() < 0.5f
    val baseSurface = glassTint ?: colors.background
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !LocalReduceMotion.current
    val backdrop = if (isLiquidGlass) tuneGlassBackdrop() else null
    val glassBlurDp = LocalLiquidGlassBlurDp.current.dp

    if (isLiquidGlass && backdrop != null) {
        val liquidBlurDp = (glassBlurDp * 1.15f).coerceIn(10.dp, 18.dp)
        val maxTintAlpha = if (dark) 0.40f else 0.44f
        val tintBrush = Brush.verticalGradient(
            colorStops = headerGlassTintStops(baseSurface, maxTintAlpha),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return clip(RectangleShape)
                .drawPlainBackdrop(
                    backdrop = backdrop,
                    shape = { RectangleShape },
                    effects = {
                        val blurPx = liquidBlurDp.toPx()
                        if (blurPx > 0.5f && size.width > 1f && size.height > 1f) {
                            val horizontalShader = obtainRuntimeShader(
                                "ProgressiveHeaderBlurH",
                                ProgressiveHeaderBlurHorizontalSksl,
                            ).apply {
                                setFloatUniform("blurRadius", blurPx)
                                setFloatUniform("size", size.width, size.height)
                            }.asAndroidRuntimeShader()
                            val verticalShader = obtainRuntimeShader(
                                "ProgressiveHeaderBlurV",
                                ProgressiveHeaderBlurVerticalSksl,
                            ).apply {
                                setFloatUniform("blurRadius", blurPx)
                                setFloatUniform("size", size.width, size.height)
                            }.asAndroidRuntimeShader()
                            val hEffect = android.graphics.RenderEffect.createRuntimeShaderEffect(
                                horizontalShader,
                                "content",
                            )
                            val vEffect = android.graphics.RenderEffect.createRuntimeShaderEffect(
                                verticalShader,
                                "content",
                            )
                            renderEffect = android.graphics.RenderEffect
                                .createChainEffect(vEffect, hEffect)
                                .asComposeRenderEffect()
                        }
                    },
                    onDrawSurface = {
                        drawRect(tintBrush)
                    },
                )
        }
        val maskBrush = Brush.verticalGradient(
            colorStops = headerGlassTintStops(Color.Black, 1f),
        )
        return clip(RectangleShape)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(brush = maskBrush, blendMode = BlendMode.DstIn)
            }
            .drawPlainBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = {
                    val blurPx = liquidBlurDp.toPx()
                    if (blurPx > 0.5f) {
                        blur(blurPx)
                    }
                },
                onDrawSurface = {
                    drawRect(tintBrush)
                },
            )
    }

    if (hazeState != null) {
        val maxTintAlpha = if (dark) 0.42f else 0.44f
        val tintBrush = Brush.verticalGradient(
            colorStops = headerGlassTintStops(baseSurface, maxTintAlpha),
        )
        val performanceMode = HazePerformanceMode.Balanced
        return clip(RectangleShape)
            .hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = remember {
                    HazeBlurStyle {
                        blurRadius(16.dp)
                        noiseFactor(0f)
                        progressive(
                            HazeProgressive.verticalGradient(
                                easing = SmoothHeaderGlassEasing,
                                startIntensity = 1f,
                                endIntensity = 0f,
                            ),
                        )
                    }
                },
                performanceMode = performanceMode,
            )
            .background(tintBrush)
    }

    val solidFallbackBrush = Brush.verticalGradient(
        colorStops = headerGlassTintStops(baseSurface, 0.94f),
    )
    return clip(RectangleShape).background(solidFallbackBrush)
}

private data class HeaderTitle(
    val stackKey: String,
    val text: String,
)

/** Common stack page chrome. The content stays beneath the header and persistent navigation. */
@Composable
fun StackPageLayout(
    title: String,
    hazeState: HazeState?,
    contentBottomPadding: Dp,
    isContentScrolled: Boolean,
    onBackClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    reserveHeaderSpace: Boolean = true,
    hasActions: Boolean = false,
    animateChanges: Boolean = true,
    titleStackKey: String = "",
    isForward: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (Modifier, PaddingValues) -> Unit,
) {
    val density = LocalDensity.current
    val statusBarPadding = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val contentPadding = PaddingValues(
        start = PageHorizontalPadding,
        top = if (reserveHeaderSpace) {
            statusBarPadding + HeaderTopPadding + HeaderHeight + HeaderBottomPadding + StackPageHeaderContentGap
        } else {
            statusBarPadding + 16.dp
        },
        end = PageHorizontalPadding,
        bottom = contentBottomPadding,
    )
    Box(modifier = modifier.fillMaxSize()) {
        content(Modifier.fillMaxSize(), contentPadding)
        if (showHeader) {
            StackPageHeader(
                title = title,
                hazeState = hazeState,
                isContentScrolled = isContentScrolled,
                onBackClick = onBackClick,
                hasActions = hasActions,
                animateChanges = animateChanges,
                titleStackKey = titleStackKey,
                isForward = isForward,
                solidBackButton = false,
                actions = actions,
            )
        }
    }
}

@Composable
fun StackPageHeader(
    title: String,
    hazeState: HazeState?,
    isContentScrolled: Boolean,
    onBackClick: (() -> Unit)?,
    hasActions: Boolean = false,
    reservedActionWidth: Dp = 0.dp,
    animateChanges: Boolean = true,
    titleStackKey: String = "",
    isForward: Boolean = true,
    solidBackButton: Boolean = false,
    backGlassTintAlpha: Float? = null,
    showBackControl: Boolean = true,
    showTitle: Boolean = true,
    hasLeftControl: Boolean = (onBackClick != null),
    centerTitle: Boolean = true,
    useCompactTitle: Boolean = hasLeftControl,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LocalTuneColors.current
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val statusBarPadding = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val headerBaseHeight = statusBarPadding + HeaderTopPadding + HeaderHeight + HeaderBottomPadding
    val hasVisibleTitle = showTitle && title.isNotBlank()
    val headerTintColor = rememberAnimatedGlassTint(
        colors = colors,
        glassTint = colors.background,
        animate = !reduceMotion,
    )
    val animatedGlassAlpha by animateFloatAsState(
        targetValue = if (isContentScrolled) 1f else 0f,
        animationSpec = if (isContentScrolled) {
            tween(200, easing = FastOutSlowInEasing)
        } else {
            tween(180, easing = FastOutSlowInEasing)
        },
        label = "header-glass-alpha",
    )
    val glassAlpha = if (!animateChanges || reduceMotion) {
        if (isContentScrolled) 1f else 0f
    } else {
        animatedGlassAlpha
    }

    // 模糊只铺到顶栏按钮上边缘；按钮自身有玻璃，下方内容保持清晰。
    val headerGlassHeight = statusBarPadding + HeaderTopPadding

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(headerBaseHeight + HeaderGlassFeatherHeight),
    ) {
        if (glassAlpha > 0.001f) {
            val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !LocalReduceMotion.current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerGlassHeight)
                    .then(
                        when {
                            hazeState != null -> Modifier.hazeSource(hazeState, zIndex = 1f)
                            else -> Modifier
                        },
                    )
                    .then(
                        if (isLiquidGlass && hazeState != null) {
                            // 单次模糊 + 强度渐变（Haze HazeProgressive），取代原先的多层高斯近似。
                            Modifier.headerHazeGlass(hazeState, colors, headerTintColor, glassAlpha)
                        } else {
                            Modifier.graphicsLayer { alpha = glassAlpha }
                                .headerGlassSurface(hazeState, colors, glassTint = headerTintColor)
                        },
                    ),
            )
        }
        // Interactive hit-blocking strip strictly covers the header chrome height
        // (leaving the soft glass feather below it pass-through).
        if (isContentScrolled || hasVisibleTitle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(headerBaseHeight)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var change = down
                            while (change.pressed) {
                                change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            }
                        }
                    },
            )
        }
        val leftSlotWidth = if (hasLeftControl) {
            PageHorizontalPadding + HeaderHeight + HeaderControlGap
        } else {
            PageHorizontalPadding
        }
        val effectiveActionSlotWidth = maxOf(
            if (hasActions) HeaderHeight else 0.dp,
            reservedActionWidth,
        )
        val rightSlotWidth = PageHorizontalPadding + if (effectiveActionSlotWidth > 0.dp) {
            effectiveActionSlotWidth + HeaderControlGap
        } else {
            0.dp
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarPadding + HeaderTopPadding)
                .height(HeaderHeight),
        ) {
            AnimatedVisibility(
                visible = hasVisibleTitle,
                modifier = Modifier.fillMaxSize(),
                enter = if (animateChanges && !reduceMotion) {
                    fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 3 }
                } else {
                    EnterTransition.None
                },
                exit = if (animateChanges && !reduceMotion) {
                    fadeOut(tween(130, easing = FastOutLinearInEasing))
                } else {
                    ExitTransition.None
                },
            ) {
                Layout(
                    content = {
                        AnimatedContent(
                            targetState = HeaderTitle(stackKey = titleStackKey, text = title),
                            // 行容器是满高约束：内容必须垂直居中，否则标题会被顶对齐（比按钮高约 13dp）。
                            contentAlignment = Alignment.Center,
                            transitionSpec = {
                                if (animateChanges && !reduceMotion) {
                                    (
                                        (slideInHorizontally(animationSpec = tween(200)) { width -> if (isForward) width / 4 else -width / 4 } +
                                            fadeIn(animationSpec = tween(200))) togetherWith
                                            ExitTransition.None
                                    ).using(null)
                                } else {
                                    (EnterTransition.None togetherWith ExitTransition.None).using(null)
                                }
                            },
                            label = "page-title",
                        ) { currentTitle ->
                            Text(
                                text = currentTitle.text,
                                modifier = Modifier
                                    .wrapContentWidth(Alignment.CenterHorizontally)
                                    .testTag(StackPageTitleTag),
                                color = colors.textMain,
                                style = if (useCompactTitle) {
                                    MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 17.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        // lineHeight 多出的 leading 默认加在基线下方，会让字形整体偏高；
                                        // 居中行高让标题视觉中心与右侧按钮中心对齐。
                                        lineHeightStyle = LineHeightStyle(
                                            alignment = LineHeightStyle.Alignment.Center,
                                            trim = LineHeightStyle.Trim.None,
                                        ),
                                    )
                                } else {
                                    MaterialTheme.typography.headlineLarge
                                },
                                fontWeight = if (useCompactTitle) FontWeight.SemiBold else FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                ) { measurables, constraints ->
                    val leftBoundPx = leftSlotWidth.roundToPx().coerceIn(0, constraints.maxWidth)
                    val rightBoundPx = (constraints.maxWidth - rightSlotWidth.roundToPx()).coerceIn(leftBoundPx, constraints.maxWidth)
                    val maxTitleWidth = (rightBoundPx - leftBoundPx).coerceAtLeast(0)
                    val placeable = measurables.firstOrNull()?.measure(
                        // minHeight 必须放开：满高约束会让文字在 156px 盒子里按顶部绘制，
                        // 即使外层居中也会整体偏高。
                        constraints.copy(minWidth = 0, minHeight = 0, maxWidth = maxTitleWidth),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        if (placeable != null) {
                            val x = if (centerTitle) {
                                val idealX = (constraints.maxWidth - placeable.width) / 2
                                val maxStart = (rightBoundPx - placeable.width).coerceAtLeast(leftBoundPx)
                                idealX.coerceIn(leftBoundPx, maxStart)
                            } else {
                                leftBoundPx
                            }
                            val y = ((constraints.maxHeight - placeable.height) / 2).coerceAtLeast(0)
                            placeable.placeRelative(x, y)
                        }
                    }
                }
            }
            if (hasActions) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = PageHorizontalPadding),
                ) {
                    HeaderActionSlot(
                        visible = true,
                        animateChanges = animateChanges,
                        reservedWidth = reservedActionWidth,
                        actions = actions,
                    )
                }
            }
        }
        if (showBackControl) {
            Box(
                modifier = Modifier
                    .padding(
                        start = PageHorizontalPadding,
                        top = statusBarPadding + HeaderTopPadding,
                    )
                    .size(HeaderHeight),
            ) {
                TuneGlassBackButton(
                    visible = onBackClick != null,
                    hazeState = hazeState,
                    solid = solidBackButton,
                    glassTint = backGlassTintAlpha?.let { colors.glass.copy(alpha = it) },
                    onClick = onBackClick ?: {},
                )
            }
        }
    }
}

/**
 * Unified 34sp bold inline large title inside scrollable containers.
 * Fades out cleanly just before sliding underneath the glass top bar so there is
 * never a double-title ghost when handing off to the inline header title.
 */
@Composable
fun TuneScrollablePageTitle(
    title: String,
    modifier: Modifier = Modifier,
    scrollOffsetPx: () -> Float = { 0f },
    onHeightPxChanged: (Int) -> Unit = {},
) {
    val colors = LocalTuneColors.current
    var titleHeightPx by remember { mutableIntStateOf(0) }
    Text(
        text = title,
        style = MaterialTheme.typography.headlineMedium.copy(
            fontSize = 34.sp,
            lineHeight = 41.sp,
            fontWeight = FontWeight.Bold,
        ),
        color = colors.textMain,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .onSizeChanged { size ->
                if (size.height > 0 && size.height != titleHeightPx) {
                    titleHeightPx = size.height
                    onHeightPxChanged(size.height)
                }
            }
            .graphicsLayer {
                val h = titleHeightPx.toFloat()
                if (h > 0f) {
                    val scrolled = scrollOffsetPx().coerceAtLeast(0f)
                    val fadeStart = h * LargeTitleFadeStartRatio
                    val fadeEnd = h * LargeTitleCollapseThresholdRatio
                    val span = (fadeEnd - fadeStart).coerceAtLeast(1f)
                    alpha = (1f - ((scrolled - fadeStart) / span)).coerceIn(0f, 1f)
                }
            },
    )
}

/**
 * Hosts a large scrollable title above pinned tabs/filters so scrolling the active
 * list collapses the title smoothly underneath the glass top bar.
 */
@Composable
fun CollapsingPageTitleContainer(
    title: String,
    topPadding: Dp,
    isChildAtTop: () -> Boolean,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 24.dp,
    bottomPadding: Dp = 6.dp,
    onCollapseMetricsChanged: (collapsedPx: Float, heightPx: Int, isCollapsed: Boolean) -> Unit = { _, _, _ -> },
    content: @Composable (Modifier) -> Unit,
) {
    var titleHeightPx by remember { mutableIntStateOf(0) }
    var collapseOffsetPx by remember { mutableFloatStateOf(0f) }
    fun notifyMetrics(nextCollapse: Float, height: Int) {
        val threshold = height * LargeTitleCollapseThresholdRatio
        val isCollapsed = height > 0 && -nextCollapse >= threshold
        onCollapseMetricsChanged(-nextCollapse, height, isCollapsed)
    }
    val scrollConnection = remember(isChildAtTop) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val maxCollapse = titleHeightPx.toFloat()
                if (maxCollapse <= 0f) return Offset.Zero
                if (available.y < 0f && collapseOffsetPx > -maxCollapse) {
                    val prev = collapseOffsetPx
                    val next = (prev + available.y).coerceIn(-maxCollapse, 0f)
                    collapseOffsetPx = next
                    notifyMetrics(next, titleHeightPx)
                    return Offset(0f, next - prev)
                }
                if (available.y > 0f && isChildAtTop() && collapseOffsetPx < 0f) {
                    val prev = collapseOffsetPx
                    val next = (prev + available.y).coerceIn(-maxCollapse, 0f)
                    collapseOffsetPx = next
                    notifyMetrics(next, titleHeightPx)
                    return Offset(0f, next - prev)
                }
                return Offset.Zero
            }
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollConnection),
    ) {
        Spacer(modifier = Modifier.height(topPadding))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    if (placeable.height > 0 && titleHeightPx != placeable.height) {
                        titleHeightPx = placeable.height
                        notifyMetrics(collapseOffsetPx, placeable.height)
                    }
                    val visibleHeight = (placeable.height + collapseOffsetPx.roundToInt())
                        .coerceIn(0, placeable.height)
                    layout(placeable.width, visibleHeight) {
                        placeable.placeRelative(0, collapseOffsetPx.roundToInt())
                    }
                },
        ) {
            TuneScrollablePageTitle(
                title = title,
                scrollOffsetPx = { -collapseOffsetPx },
                modifier = Modifier.padding(
                    start = horizontalPadding,
                    end = horizontalPadding,
                    bottom = bottomPadding,
                ),
            )
        }
        content(Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun HeaderActionSlot(
    visible: Boolean,
    animateChanges: Boolean,
    reservedWidth: Dp = 0.dp,
    actions: @Composable RowScope.() -> Unit,
) {
    // Reserve at least one header-control slot (or the unified action cluster width)
    // so changing actions or long titles do not overlap top-right controls.
    val minSlotWidth = maxOf(HeaderHeight, reservedWidth)
    Box(
        modifier = Modifier
            .widthIn(min = minSlotWidth)
            .then(
                if (animateChanges) {
                    Modifier.animateContentSize(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.CenterEnd,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = if (animateChanges) fadeIn() else EnterTransition.None,
            exit = if (animateChanges) fadeOut() else ExitTransition.None,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = actions,
            )
        }
    }
}

@Composable
fun TuneGlassIconButton(
    hazeState: HazeState?,
    symbol: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    surfaceColor: Color? = null,
    borderColor: Color? = null,
    glassTint: Color? = null,
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val isLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass && !reduceMotion
    val useOpticalGlass = isLiquidGlass && surfaceColor == null && borderColor == null && tuneGlassBackdrop() != null
    val glassBlurDp = LocalLiquidGlassBlurDp.current.dp
    val effectiveGlassTint = if (isLiquidGlass) {
        glassTint
    } else {
        rememberAnimatedGlassTint(colors, glassTint = glassTint, animate = !reduceMotion)
    }
    val pulseScale = rememberHeaderShellPulseScale(
        pulseKey = symbol,
        reduceMotion = reduceMotion,
        peakScale = 1.11f,
    )
    val physics = rememberTuneLiquidButtonPhysics(
        maxDisplacementDp = 5.dp,
        pressedScale = if (isLiquidGlass) 1.15f else 1.06f,
    )
    val buttonLayerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit = {
        physics.layerBlock(this)
        scaleX *= pulseScale
        scaleY *= pulseScale
    }
    // Apple Music 的顶栏按钮：48dp 触摸区，可见玻璃圆 40dp，图标 24dp；按住拖动时弹性形变与微位移。
    Box(
        modifier = modifier
            .size(HeaderHeight)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onClick()
                    true
                }
            }
            .liquidButtonGesture(
                physics = physics,
                reduceMotion = reduceMotion,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(HeaderButtonVisualSize)
                .then(
                    if (surfaceColor == null) {
                        Modifier.tuneLiquidGlassBackground(
                            hazeState = hazeState,
                            colors = colors,
                            shape = CircleShape,
                            hazeBlurRadius = 30.dp,
                            glassBlurRadius = glassBlurDp,
                            glassTint = effectiveGlassTint,
                            enableLens = true,
                            lensRadius = 16.dp,
                            refractionHeight = 10.dp,
                            chromaticAberration = isLiquidGlass,
                            pressProgress = physics.pressProgress,
                            layerBlock = buttonLayerBlock,
                        )
                    } else {
                        Modifier
                            .graphicsLayer(buttonLayerBlock)
                            .clip(CircleShape)
                            .background(surfaceColor)
                    },
                )
                .then(
                    if (!useOpticalGlass) {
                        Modifier.border(0.5.dp, borderColor ?: colors.borderGlass, CircleShape)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            BlurReplaceHeaderSymbol(
                symbol = symbol,
                tint = colors.textMain,
                reduceMotion = reduceMotion,
                size = 24.dp,
            )
        }
    }
}
