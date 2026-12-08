package com.exodidio.tune.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.zIndex
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.ArtworkCrossfadeTransition
import com.exodidio.tune.player.FunFeaturesSettings
import com.exodidio.tune.player.PlaybackItem
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.player.RepeatMode
import com.exodidio.tune.player.computeVinylWearProgress
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import dev.chrisbanes.haze.HazeState
import kotlin.math.abs

internal val FullScreenPlayerCompactArtworkSize = 60.dp
internal val FullScreenPlayerCompactLeftInset = 15.dp
internal val FullScreenPlayerCompactCornerRadius = 3.5.dp
internal val FullScreenArtworkHorizontalInset = 48.dp
internal val FullScreenArtworkTopGap = 35.dp
internal val FullScreenArtworkMetadataGap = 59.dp
internal val FullScreenArtworkMetadataHeight = 56.dp
internal val FullScreenPlayerCompactGap = 9.dp
internal val FullScreenPlayerCompactRightOverflow = 20.dp
internal val FullScreenPlayerArtworkVerticalReserve = 448.dp

@Composable
internal fun FullScreenPlayerTopStage(
    item: PlaybackItem,
    topBlockHeight: Dp,
    expandedArtworkSize: Dp,
    compactMetadataWidth: Dp,
    queuePanelWidth: Dp,
    artworkSize: Dp,
    artworkHorizontalOffset: Dp,
    artworkCornerRadius: Dp,
    artworkScale: Float,
    artworkTransformOrigin: Float,
    p: Float,
    useMorph: Boolean,
    miniPlayerBounds: MiniPlayerTransitionBounds,
    artworkTargetRectInRoot: Rect?,
    compactArtworkTargetRectInRoot: Rect?,
    onRestingArtworkRectChanged: (Rect) -> Unit,
    onArtworkTargetRectChanged: (Rect) -> Unit,
    onCompactArtworkTargetRectChanged: (Rect) -> Unit,
    contentRevealAlpha: Float,
    displayedHorizontalSwipeOffset: Float,
    horizontalSwipeState: FullScreenPlayerSwipeState,
    canNavigatePrevious: Boolean,
    canNavigateNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    coverArtwork: FullScreenArtwork?,
    outgoingArtwork: FullScreenArtwork?,
    incomingArtwork: FullScreenArtwork?,
    crossfadeProgress: Float,
    isArtworkCrossfading: Boolean,
    artworkSwap: ArtworkSwap,
    artworkCrossfade: ArtworkCrossfadeTransition?,
    fullscreenArtworkEnabled: Boolean,
    funFeatures: FunFeaturesSettings,
    currentTrackPlayCount: Int,
    selectedPanel: FullScreenPlayerPanel?,
    onSelectedPanelChanged: (FullScreenPlayerPanel?) -> Unit,
    lyricsView: Boolean,
    isPreparing: Boolean,
    isPlaying: Boolean,
    cardInspectEnabled: Boolean,
    cardInspectLiftProgress: Float,
    onCardInspectActiveChanged: (Boolean) -> Unit,
    onCardInspectDragDeltaChanged: (Offset) -> Unit,
    displayedPositionMs: MutableLongState,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onDoubleTapSeekFeedback: (Pair<Boolean, Long>) -> Unit,
    doubleTapSeekFeedback: Pair<Boolean, Long>?,
    onLyricsSeekRequested: (Long) -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: (String, Boolean) -> Unit,
    isNeteaseTrack: Boolean?,
    isNeteaseLiked: Boolean,
    onNeteaseLikeToggle: (String, Boolean) -> Unit,
    contextTrack: LibraryTrack?,
    isTrackContextMenuExpanded: Boolean,
    onContextMenuOpen: () -> Unit,
    onContextMenuDismiss: () -> Unit,
    queue: PlaybackQueueSnapshot,
    queueTracks: List<LibraryTrack>,
    moodRadioEligibleTrackIds: Set<String>,
    onStartMoodRadio: (String) -> Unit,
    moodRadioActive: Boolean,
    onTrackPlayNext: (String) -> Unit,
    onTrackAddToQueue: (String) -> Unit,
    onTrackGoToAlbum: (String) -> Unit,
    onTrackGoToArtist: (String) -> Unit,
    onTrackContextBottomSheet: (TrackContextBottomSheetRequest) -> Unit,
    onCloseFullscreenThen: ((() -> Unit) -> Unit),
    onMoreClick: () -> Unit,
    onQueueTrackSelected: (String) -> Unit,
    onQueueTrackRemoved: (String) -> Unit,
    onQueueReordered: (List<String>) -> Unit,
    onQueueReorderingChanged: (Boolean) -> Unit,
    onShuffleChange: (Boolean) -> Unit,
    onRepeatModeChange: (RepeatMode) -> Unit,
    onDeduplicateQueue: () -> Int,
    glassHazeState: HazeState?,
) {
    val haptics = LocalHapticFeedback.current
    val latestDurationMs = rememberUpdatedState(durationMs)
    val latestOnSeek = rememberUpdatedState(onSeek)
    val isPanelOpen = selectedPanel != null

    @Composable
    fun metadataTransition(compact: Boolean) {
        FullScreenPlayerMetadataTransition(
            item = item,
            crossfade = artworkCrossfade,
            displayedHorizontalSwipeOffset = displayedHorizontalSwipeOffset,
            hazeState = glassHazeState,
            compact = compact,
            isFavorite = isFavorite,
            onFavoriteToggle = onFavoriteToggle,
            isNeteaseTrack = isNeteaseTrack ?: (NeteaseRepository.songIdForTrack(item.trackId) != null),
            isNeteaseLiked = isNeteaseLiked,
            onNeteaseLikeToggle = onNeteaseLikeToggle,
            contextTrack = contextTrack,
            contextMenuExpanded = isTrackContextMenuExpanded,
            onContextMenuOpen = onContextMenuOpen,
            onContextMenuDismiss = onContextMenuDismiss,
            playbackQueue = queue,
            onTrackPlayNext = onTrackPlayNext,
            onTrackAddToQueue = onTrackAddToQueue,
            moodRadioEligibleTrackIds = moodRadioEligibleTrackIds,
            onStartMoodRadio = onStartMoodRadio,
            onTrackGoToAlbum = onTrackGoToAlbum,
            onTrackGoToArtist = onTrackGoToArtist,
            onTrackContextBottomSheet = onTrackContextBottomSheet,
            onCloseFullscreenThen = onCloseFullscreenThen,
            onMoreClick = onMoreClick,
        )
    }

    FullScreenPlayerSwipeTarget(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .zIndex(1f),
        testTag = FullScreenPlayerArtworkSwipeTestTag,
        swipeState = horizontalSwipeState,
        displayedOffset = displayedHorizontalSwipeOffset,
        onPrevious = onPrevious,
        onNext = onNext,
        canNavigatePrevious = canNavigatePrevious,
        canNavigateNext = canNavigateNext,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(topBlockHeight),
        ) {
            val miniArtRect = miniPlayerBounds.artworkRectInRoot
            val targetArtRect = if (isPanelOpen || lyricsView) {
                compactArtworkTargetRectInRoot ?: artworkTargetRectInRoot
            } else {
                artworkTargetRectInRoot
            }
            val shouldFlyArtwork = useMorph &&
                p < 0.999f &&
                miniArtRect != null &&
                targetArtRect != null &&
                targetArtRect.width > 0f &&
                targetArtRect.height > 0f
            val flightScale = if (shouldFlyArtwork) {
                val minScale = (miniArtRect.width / targetArtRect.width).coerceIn(0.05f, 1f)
                lerpFloat(minScale, 1f, p)
            } else {
                1f
            }
            val flightTx = if (shouldFlyArtwork) {
                lerpFloat(miniArtRect.center.x - targetArtRect.center.x, 0f, p)
            } else {
                0f
            }
            val flightTy = if (shouldFlyArtwork) {
                lerpFloat(miniArtRect.center.y - targetArtRect.center.y, 0f, p)
            } else {
                0f
            }
            val effectiveArtworkScale = lerpFloat(1f, artworkScale, p)
            val effectiveTransformOrigin = if (shouldFlyArtwork) {
                lerpFloat(0.5f, artworkTransformOrigin, p)
            } else {
                artworkTransformOrigin
            }
            val displayedArtworkCornerRadius = if (useMorph && p < 0.999f) {
                lerp(8.dp, artworkCornerRadius, p)
            } else {
                artworkCornerRadius
            }
            Box(
                modifier = Modifier
                    .size(artworkSize)
                    .offset(x = artworkHorizontalOffset)
                    .onGloballyPositioned { coords ->
                        val rect = coords.boundsInRoot()
                        if (rect.width > 0f && rect.height > 0f) {
                            if (!isPanelOpen && !lyricsView &&
                                abs(artworkSize.value - expandedArtworkSize.value) < 0.5f
                            ) {
                                onRestingArtworkRectChanged(rect)
                            }
                            if (useMorph) {
                                if (isPanelOpen || lyricsView) {
                                    if (abs(artworkSize.value - FullScreenPlayerCompactArtworkSize.value) < 0.5f) {
                                        onCompactArtworkTargetRectChanged(rect)
                                    }
                                } else {
                                    if (abs(artworkSize.value - expandedArtworkSize.value) < 0.5f) {
                                        onArtworkTargetRectChanged(rect)
                                    }
                                }
                            }
                        }
                    },
            ) {
                FullScreenPlayerArtwork(
                    artwork = coverArtwork,
                    outgoingArtwork = outgoingArtwork,
                    incomingArtwork = incomingArtwork,
                    crossfadeProgress = crossfadeProgress,
                    isArtworkCrossfading = isArtworkCrossfading,
                    fullscreen = fullscreenArtworkEnabled,
                    swap = artworkSwap,
                    cornerRadius = displayedArtworkCornerRadius,
                    vinylRingWearEnabled = funFeatures.vinylRingWear,
                    vinylWearProgress = computeVinylWearProgress(currentTrackPlayCount),
                    gyroSheenEnabled = funFeatures.gyroSheenAndKnobDetent,
                    isCompactPanelOpen = isPanelOpen || lyricsView,
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { testTag = FullScreenPlayerArtworkTestTag }
                        .then(
                            if (isPanelOpen) {
                                Modifier.clickable(
                                    onClick = { onSelectedPanelChanged(null) },
                                    role = Role.Button,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                )
                            } else {
                                Modifier
                                    .artworkCardInspectGesture(
                                        enabled = cardInspectEnabled,
                                        trackKey = item.trackId,
                                        onInspectStart = { onCardInspectActiveChanged(true) },
                                        onInspectDragDelta = onCardInspectDragDeltaChanged,
                                        onInspectEnd = {
                                            onCardInspectActiveChanged(false)
                                            onCardInspectDragDeltaChanged(Offset.Zero)
                                        },
                                    )
                                    .pointerInput(item.trackId, isPreparing) {
                                        if (isPreparing) return@pointerInput
                                        detectTapGestures(
                                            onDoubleTap = { tapOffset ->
                                                val dur = latestDurationMs.value
                                                if (dur <= 0L) return@detectTapGestures
                                                val isForward = tapOffset.x >= size.width / 2f
                                                val targetMs = (displayedPositionMs.longValue + if (isForward) 10_000L else -10_000L)
                                                    .coerceIn(0L, dur)
                                                onLyricsSeekRequested(targetMs)
                                                latestOnSeek.value(targetMs)
                                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                                onDoubleTapSeekFeedback(isForward to System.nanoTime())
                                            },
                                        )
                                    }
                            },
                        )
                        .graphicsLayer {
                            alpha = if (cardInspectLiftProgress > 0.01f) 0f else 1f
                            translationX = flightTx
                            translationY = flightTy
                            scaleX = effectiveArtworkScale * flightScale
                            scaleY = effectiveArtworkScale * flightScale
                            transformOrigin = TransformOrigin(effectiveTransformOrigin, effectiveTransformOrigin)
                        },
                )
                if (!isPanelOpen) {
                    DoubleTapSeekFeedbackBadge(feedback = doubleTapSeekFeedback)
                }
            }
            AnimatedVisibility(
                visible = !isPanelOpen,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 15.dp)
                    .offset(y = expandedArtworkSize + FullScreenArtworkMetadataGap)
                    .alpha(contentRevealAlpha),
                enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { 10 },
                exit = fadeOut(tween(280)) + slideOutVertically(tween(280)) { -10 },
            ) {
                metadataTransition(compact = false)
            }
            AnimatedVisibility(
                visible = isPanelOpen,
                modifier = Modifier
                    .offset(x = FullScreenPlayerCompactRightOverflow / 2)
                    .requiredWidth(compactMetadataWidth)
                    .height(FullScreenPlayerCompactArtworkSize),
                enter = fadeIn(tween(200, delayMillis = 120)) + slideInVertically(tween(200, delayMillis = 120)) { 12 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -10 },
            ) {
                Row(Modifier.fillMaxSize()) {
                    Spacer(
                        Modifier.width(
                            FullScreenPlayerCompactLeftInset +
                                FullScreenPlayerCompactArtworkSize +
                                FullScreenPlayerCompactGap,
                        ),
                    )
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                        metadataTransition(compact = true)
                    }
                }
            }
            AnimatedVisibility(
                visible = selectedPanel == FullScreenPlayerPanel.Queue,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = FullScreenPlayerCompactArtworkSize + 8.dp),
                enter = fadeIn(tween(200, delayMillis = 120)) + slideInVertically(tween(200, delayMillis = 120)) { 12 },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -10 },
            ) {
                AnimatedContent(
                    targetState = selectedPanel,
                    transitionSpec = {
                        (fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(200, easing = FastOutSlowInEasing)) { 12 }) togetherWith
                            (fadeOut(tween(120, easing = FastOutSlowInEasing)) +
                                slideOutVertically(tween(120, easing = FastOutSlowInEasing)) { -10 })
                    },
                    label = "full-screen-player-panel-content",
                ) { panel ->
                    if (panel == FullScreenPlayerPanel.Queue) {
                        FullScreenQueuePanel(
                            queue = queue,
                            moodRadioActive = moodRadioActive,
                            tracks = queueTracks,
                            currentTrackId = item.trackId,
                            isPlaying = isPlaying,
                            onTrackSelected = onQueueTrackSelected,
                            onTrackRemoved = onQueueTrackRemoved,
                            onTrackPlayNext = onTrackPlayNext,
                            onReorder = onQueueReordered,
                            onReorderDragStateChange = onQueueReorderingChanged,
                            onShuffleChange = onShuffleChange,
                            onRepeatModeChange = onRepeatModeChange,
                            onDeduplicateQueue = onDeduplicateQueue,
                            onFavoriteChange = onFavoriteToggle,
                            onTrackGoToAlbum = onTrackGoToAlbum,
                            onTrackGoToArtist = onTrackGoToArtist,
                            onTrackContextBottomSheet = onTrackContextBottomSheet,
                            onCloseFullscreenThen = onCloseFullscreenThen,
                            hazeState = glassHazeState,
                            modifier = Modifier
                                .requiredWidth(queuePanelWidth)
                                .fillMaxSize(),
                        )
                    } else {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
