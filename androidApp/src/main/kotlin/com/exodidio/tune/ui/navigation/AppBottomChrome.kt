package com.exodidio.tune.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.exodidio.tune.AppDestination
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.player.PlaybackState
import dev.chrisbanes.haze.HazeState

/**
 * 底栏 chrome 的独立组合边界（C6 slot 拆分）：页面内容切换的结构变化不应波及这里。
 */
@Composable
internal fun AppBottomChrome(
    visible: Boolean,
    selectedDestination: AppDestination,
    visibleDestinations: List<AppDestination>,
    playbackState: PlaybackState,
    playbackQueue: PlaybackQueueSnapshot,
    hazeState: HazeState?,
    compact: Boolean,
    chromeBottomPadding: Dp,
    fullScreenExpansionProgress: Float,
    reduceMotion: Boolean,
    onExpand: () -> Unit,
    onDestinationSelected: (AppDestination) -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onMiniPlayerDismiss: () -> Unit,
    onOpenFullScreenPlayer: () -> Unit,
    onFullScreenPlayerDrag: (Float) -> Unit,
    onFullScreenPlayerDragEnd: (Boolean) -> Unit,
    onMiniPlayerBoundsChanged: (MiniPlayerTransitionBounds) -> Unit,
    pillHost: NavPillMotionHost? = null,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            EnterTransition.None
        } else {
            fadeIn(animationSpec = tween(280, delayMillis = 60, easing = FastOutSlowInEasing)) +
                slideInVertically(
                    initialOffsetY = { it / 2 },
                    animationSpec = tween(300, delayMillis = 40, easing = FastOutSlowInEasing),
                )
        },
        exit = if (reduceMotion) {
            ExitTransition.None
        } else {
            fadeOut(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                slideOutVertically(
                    targetOffsetY = { it / 2 },
                    animationSpec = tween(240, easing = FastOutSlowInEasing),
                )
        },
        modifier = modifier,
    ) {
        NavigationChrome(
            selectedDestination = selectedDestination,
            visibleDestinations = visibleDestinations,
            playbackState = playbackState,
            playbackQueue = playbackQueue,
            hazeState = hazeState,
            compact = compact,
            onExpandClick = onExpand,
            onDestinationSelected = onDestinationSelected,
            onPreviousClick = onPrevious,
            onPlayPauseClick = onPlayPause,
            onNextClick = onNext,
            onMiniPlayerDismiss = onMiniPlayerDismiss,
            onOpenFullScreenPlayer = onOpenFullScreenPlayer,
            onFullScreenPlayerDrag = onFullScreenPlayerDrag,
            onFullScreenPlayerDragEnd = onFullScreenPlayerDragEnd,
            fullScreenExpansionProgress = fullScreenExpansionProgress,
            bottomPadding = chromeBottomPadding,
            onMiniPlayerBoundsChanged = onMiniPlayerBoundsChanged,
            pillHost = pillHost,
        )
    }
}
