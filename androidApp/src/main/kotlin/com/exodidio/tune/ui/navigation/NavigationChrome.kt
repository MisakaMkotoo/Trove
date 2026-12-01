package com.exodidio.tune.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.exodidio.tune.AppDestination
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.player.PlaybackQueueSnapshot

private val FloatingNavigationRetreatClearance = 16.dp
private val CompactNavigationStartClearance = 20.dp

internal fun navigationBarRetreatOffsetPx(
    expansionProgress: Float,
    navigationHeightPx: Float,
    bottomPaddingPx: Float,
    clearancePx: Float,
): Float {
    val progress = if (expansionProgress.isFinite()) expansionProgress.coerceIn(0f, 1f) else 0f
    val totalTravel = (navigationHeightPx + bottomPaddingPx + clearancePx).coerceAtLeast(0f)
    return totalTravel * progress
}

internal fun compactNavigationRetreatProgress(expansionProgress: Float): Float {
    val progress = if (expansionProgress.isFinite()) expansionProgress.coerceIn(0f, 1f) else 0f
    val remaining = 1f - progress
    return 1f - remaining * remaining
}

internal fun compactNavigationRetreatOffsetPx(
    expansionProgress: Float,
    navigationWidthPx: Float,
    navigationHeightPx: Float,
    startPaddingPx: Float,
    bottomPaddingPx: Float,
    clearancePx: Float,
): Offset {
    val retreatProgress = compactNavigationRetreatProgress(expansionProgress)
    val horizontalTravel = (navigationWidthPx + startPaddingPx + clearancePx).coerceAtLeast(0f)
    val verticalTravel = (navigationHeightPx + bottomPaddingPx + clearancePx).coerceAtLeast(0f)
    return Offset(
        x = -horizontalTravel * retreatProgress,
        y = verticalTravel * retreatProgress,
    )
}

internal fun PlaybackState.showsMiniPlayer(): Boolean = when (this) {
    PlaybackState.Idle, is PlaybackState.Failed -> false
    is PlaybackState.Preparing, is PlaybackState.Playing, is PlaybackState.Paused -> true
}

@Composable
internal fun NavigationChrome(
    selectedDestination: AppDestination,
    visibleDestinations: List<AppDestination> = AppDestination.entries,
    playbackState: PlaybackState,
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    hazeState: HazeState?,
    compact: Boolean = false,
    onExpandClick: () -> Unit = {},
    onDestinationSelected: (AppDestination) -> Unit,
    navigationActions: List<NavigationAction> = emptyList(),
    activeNavigationActionIndex: Int? = null,
    onPreviousClick: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onNextClick: () -> Unit,
    onMiniPlayerDismiss: () -> Unit,
    onOpenFullScreenPlayer: () -> Unit = {},
    onFullScreenPlayerDrag: (Float) -> Unit = {},
    onFullScreenPlayerDragEnd: (Boolean) -> Unit = {},
    fullScreenExpansionProgress: Float = 0f,
    bottomPadding: Dp = FloatingNavigationMinBottomClearance,
    onMiniPlayerBoundsChanged: (MiniPlayerTransitionBounds) -> Unit = {},
    pillHost: NavPillMotionHost? = null,
    modifier: Modifier = Modifier,
) {
    val isCompact = compact && playbackState.showsMiniPlayer()
    val geometryTransition = updateTransition(
        targetState = isCompact,
        label = "navigation-chrome-geometry",
    )
    BoxWithConstraints(
        modifier = modifier.widthIn(max = 420.dp).fillMaxWidth(),
    ) {
        val compactMiniPlayerWidth = (maxWidth - CompactNavigationHeight - MiniPlayerNavigationGap).coerceAtLeast(0.dp)
        val navigationWidth by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "navigation-width",
        ) { compactLayout -> if (compactLayout) CompactNavigationHeight else maxWidth }
        val navigationHeight by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "navigation-height",
        ) { compactLayout -> if (compactLayout) CompactNavigationHeight else FloatingNavigationHeight }
        val fullNavigationContentAlpha by animateFloatAsState(
            targetValue = if (!isCompact && navigationWidth >= maxWidth * 0.85f) 1f else 0f,
            animationSpec = tween(160),
            label = "full-navigation-content-alpha",
        )
        val miniPlayerWidth by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "mini-player-width",
        ) { compactLayout -> if (compactLayout) compactMiniPlayerWidth else maxWidth }
        val miniPlayerHorizontalOffset by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "mini-player-horizontal-offset",
        ) { compactLayout -> if (compactLayout) CompactNavigationHeight + MiniPlayerNavigationGap else 0.dp }
        val miniPlayerVerticalOffset by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "mini-player-vertical-offset",
        ) { compactLayout -> if (compactLayout) 0.dp else -(FloatingNavigationHeight + MiniPlayerNavigationGap) }
        val chromeHeight by geometryTransition.animateDp(
            transitionSpec = { tween(420, easing = FastOutSlowInEasing) },
            label = "navigation-chrome-height",
        ) { compactLayout ->
            if (compactLayout) CompactNavigationHeight else FloatingNavigationHeight + MiniPlayerHeight + MiniPlayerNavigationGap
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(chromeHeight),
        ) {
            AnimatedVisibility(
                visible = playbackState.showsMiniPlayer(),
                enter = miniPlayerEnterTransition,
                // Dismissal is driven by MiniPlayer's drag animation. Other state
                // changes keep their existing immediate removal behavior.
                exit = ExitTransition.None,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(miniPlayerWidth)
                    .offset(x = miniPlayerHorizontalOffset, y = miniPlayerVerticalOffset),
            ) {
                MiniPlayer(
                    playbackState = playbackState,
                    playbackQueue = playbackQueue,
                    hazeState = hazeState,
                    compact = isCompact,
                    onPreviousClick = onPreviousClick,
                    onPlayPauseClick = onPlayPauseClick,
                    onNextClick = onNextClick,
                    onDismiss = onMiniPlayerDismiss,
                    onOpenFullScreenPlayer = onOpenFullScreenPlayer,
                    onFullScreenPlayerDrag = onFullScreenPlayerDrag,
                    onFullScreenPlayerDragEnd = onFullScreenPlayerDragEnd,
                    stableGlassWidth = maxWidth,
                    fullScreenExpansionProgress = fullScreenExpansionProgress,
                    onBoundsChanged = onMiniPlayerBoundsChanged,
                    modifier = Modifier,
                )
            }
            FloatingNavigationBar(
                selectedDestination = selectedDestination,
                visibleDestinations = visibleDestinations,
                actions = navigationActions,
                activeActionIndex = activeNavigationActionIndex,
                hazeState = hazeState,
                onDestinationSelected = onDestinationSelected,
                fullNavigationContentAlpha = fullNavigationContentAlpha,
                onCompactClick = onExpandClick,
                height = navigationHeight,
                pillHost = pillHost,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .width(navigationWidth)
                    .graphicsLayer {
                        if (isCompact) {
                            val compactOffset = compactNavigationRetreatOffsetPx(
                                expansionProgress = fullScreenExpansionProgress,
                                navigationWidthPx = navigationWidth.toPx(),
                                navigationHeightPx = navigationHeight.toPx(),
                                startPaddingPx = CompactNavigationStartClearance.toPx(),
                                bottomPaddingPx = bottomPadding.toPx(),
                                clearancePx = FloatingNavigationRetreatClearance.toPx(),
                            )
                            translationX = compactOffset.x
                            translationY = compactOffset.y
                        } else {
                            translationX = 0f
                            translationY = navigationBarRetreatOffsetPx(
                                expansionProgress = fullScreenExpansionProgress,
                                navigationHeightPx = navigationHeight.toPx(),
                                bottomPaddingPx = bottomPadding.toPx(),
                                clearancePx = FloatingNavigationRetreatClearance.toPx(),
                            )
                        }
                    },
            )
        }
    }
}

private val miniPlayerEnterTransition: EnterTransition =
    slideInVertically(
        initialOffsetY = { fullHeight -> fullHeight },
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
    ) + fadeIn(animationSpec = tween(durationMillis = 180))
