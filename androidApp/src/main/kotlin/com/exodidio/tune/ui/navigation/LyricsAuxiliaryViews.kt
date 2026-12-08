package com.exodidio.tune.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.exodidio.tune.R
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.theme.LocalTuneColors

internal val LyricsEdgeFadeStops = listOf(
    0.00f to 0.00f,
    0.20f to 0.15f,
    0.45f to 0.40f,
    0.70f to 0.75f,
    1.00f to 1.00f,
)

@Composable
internal fun LyricsLoadingState(modifier: Modifier) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    if (reduceMotion) {
        Column(modifier = modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(280.dp, 108.dp, 238.dp, 84.dp, 264.dp).forEach { width ->
                Box(
                    Modifier
                        .height(20.dp)
                        .width(width)
                        .background(colors.foregroundSubtle.copy(alpha = .10f), RoundedCornerShape(8.dp))
                        .testTag("lyrics_loading_skeleton"),
                )
            }
        }
    } else {
        val transition = rememberInfiniteTransition(label = "lyrics-loading")
        val shimmerOffset by transition.animateFloat(
            initialValue = -220f,
            targetValue = 500f,
            animationSpec = infiniteRepeatable(tween(1_700, easing = LinearEasing), RepeatMode.Restart),
            label = "lyrics-loading-shimmer",
        )
        val shimmer = Brush.linearGradient(
            colors = listOf(
                colors.foregroundSubtle.copy(alpha = .08f),
                colors.foregroundSubtle.copy(alpha = .16f),
                colors.foregroundSubtle.copy(alpha = .08f),
            ),
            start = Offset(shimmerOffset - 220f, 0f),
            end = Offset(shimmerOffset, 0f),
        )
        Column(modifier = modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(280.dp, 108.dp, 238.dp, 84.dp, 264.dp).forEach { width ->
                Box(
                    Modifier
                        .height(20.dp)
                        .width(width)
                        .background(shimmer, RoundedCornerShape(8.dp))
                        .testTag("lyrics_loading_skeleton"),
                )
            }
        }
    }
}

@Composable
internal fun PlainLyricsList(
    lines: List<PlayerLyricLine>,
    modifier: Modifier,
    translationVisible: Boolean,
    bottomInsetPx: Float = 0f,
    fullscreen: Boolean = false,
    fontScale: Float = 1f,
    onShowControls: () -> Unit = {},
    onHideControls: () -> Unit = {},
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val directionGate = remember(density) { density.lyricsDirectionGate() }
    val edgeRangePx = with(density) { 60.dp.toPx() }
    val maskPaints = remember { VerticalMaskPaints() }
    val primaryBase = if (fullscreen) {
        MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
    } else {
        MaterialTheme.typography.bodyLarge
    }
    val secondaryBase = if (fullscreen) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium
    val primaryStyle = remember(primaryBase, fontScale) { primaryBase.scaledBy(fontScale) }
    val secondaryStyle = remember(secondaryBase, fontScale) { secondaryBase.scaledBy(fontScale) }
    val enter = if (reduceMotion) fadeIn(tween(0)) else fadeIn(tween(180)) + expandVertically(tween(220))
    val exit = if (reduceMotion) fadeOut(tween(0)) else fadeOut(tween(140)) + shrinkVertically(tween(200))
    Box(
        modifier = modifier
            .clipToBounds()
            .lyricsOverlayDirections(
                gate = directionGate,
                onPullDown = onShowControls,
                onPullUp = onHideControls,
            )
            .drawWithContent {
                val cutoff = (size.height - bottomInsetPx).coerceIn(0f, size.height)
                drawLyricsEdgeFade(
                    bottomCutoff = cutoff,
                    edgeRange = edgeRangePx,
                    edgeFadeStops = LyricsEdgeFadeStops,
                    maskPaints = maskPaints,
                ) {
                    clipRect(top = 0f, bottom = cutoff) { this@drawWithContent.drawContent() }
                }
            },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("plain_lyrics_list"),
            contentPadding = PaddingValues(
                start = LyricsContentHorizontalInset,
                end = LyricsContentHorizontalInset,
            ),
        ) {
            itemsIndexed(lines, key = { index, _ -> index }) { _, line ->
                Column(Modifier.fillMaxWidth().padding(vertical = if (fullscreen) 12.dp else 8.dp)) {
                    Text(text = line.primary, color = colors.onPrimary, style = primaryStyle)
                    AnimatedVisibility(
                        visible = translationVisible && line.secondary != null,
                        enter = enter,
                        exit = exit,
                    ) {
                        Text(
                            text = line.secondary.orEmpty(),
                            color = colors.foregroundSubtle,
                            style = secondaryStyle,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LyricsEmptyState(modifier: Modifier) {
    val colors = LocalTuneColors.current
    Text(
        text = stringResource(R.string.player_lyrics_not_available),
        color = colors.foregroundSubtle,
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier.padding(top = 24.dp),
    )
}

internal fun isLyricRowClickableWithinViewport(
    rowTopY: Float,
    rowHeightPx: Int,
    viewportHeightPx: Int,
    bottomInsetPx: Float,
): Boolean {
    if (rowHeightPx <= 0 || viewportHeightPx <= 0) return false
    val cutoff = (viewportHeightPx.toFloat() - bottomInsetPx).coerceIn(0f, viewportHeightPx.toFloat())
    val rowBottomY = rowTopY + rowHeightPx.toFloat()
    return rowBottomY > 0f && rowTopY < cutoff
}

internal fun clampedFollowTargetScroll(
    targetTopPx: Float,
    focusScreenYPx: Float,
    maxScrollPx: Float,
): Float = (targetTopPx - focusScreenYPx).coerceIn(0f, maxScrollPx.coerceAtLeast(0f))

internal fun clampedFollowFinalScreenY(
    rowTopPx: Float,
    targetTopPx: Float,
    focusScreenYPx: Float,
    maxScrollPx: Float,
): Float = rowTopPx - clampedFollowTargetScroll(targetTopPx, focusScreenYPx, maxScrollPx)

internal fun isLyricsFollowAnimationSettled(
    elapsedMs: Float,
    maxDurationMs: Float = 8_000f,
    minDurationMs: Float = 120f,
    anchorProgress: Float,
    maxVisibleResidualPx: Float,
    tolerancePx: Float = 0.35f,
): Boolean {
    if (elapsedMs >= maxDurationMs) return true
    if (elapsedMs < minDurationMs) return false
    return anchorProgress >= 0.999f && maxVisibleResidualPx <= tolerancePx
}

internal fun shouldSnapLyricsForForegroundReturn(
    hasPendingReturn: Boolean,
    nowElapsedMs: Long,
    snapWindowUntilMs: Long,
): Boolean = hasPendingReturn || (snapWindowUntilMs > 0L && nowElapsedMs <= snapWindowUntilMs)
