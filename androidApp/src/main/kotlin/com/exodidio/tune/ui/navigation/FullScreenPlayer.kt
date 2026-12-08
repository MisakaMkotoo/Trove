package com.exodidio.tune.ui.navigation

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.exodidio.tune.R
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.AbLoopState
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.player.AppleBackdropSettings
import com.exodidio.tune.player.ArtworkCrossfadeTransition
import com.exodidio.tune.player.DynamicBackdropSettings
import com.exodidio.tune.player.FunFeaturesSettings
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.player.RepeatMode
import com.exodidio.tune.player.SleepTimerState
import com.exodidio.tune.player.showsPauseGlyph
import com.exodidio.tune.settings.PlayerTheme
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.metadataObject
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.LocalTuneBackdrop
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.rememberArtworkThumbnail
import com.exodidio.tune.ui.theme.LocalTuneColors
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.roundToInt

private const val LyricsControlsIdleHideDelayMs = 3_000L
private const val LyricsControlsFadeMs = 180

@Composable
internal fun FullScreenPlayer(
    visible: Boolean,
    prewarm: Boolean = false,
    dragProgress: Float,
    isDragging: Boolean,
    openingFromMiniPlayerSwipe: Boolean,
    playbackState: PlaybackState,
    queue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    queueTracks: List<LibraryTrack> = emptyList(),
    lyrics: String? = null,
    lyricsLoading: Boolean = false,
    translationVisible: Boolean = true,
    onTranslationToggle: () -> Unit = {},
    lyricSpringStrength: Float = 90f,
    lyricAutoFullscreen: Boolean = true,
    lyricFocusReturnDelayMs: Long = BrowseIdleReturnMs,
    lyricAutoFullscreenDelayMs: Long = LyricsControlsIdleHideDelayMs,
    artworkCrossfade: ArtworkCrossfadeTransition? = null,
    blendArtworkDuringCrossfade: Boolean = true,
    showQualityBadge: Boolean = false,
    appleBackdrop: AppleBackdropSettings = AppleBackdropSettings.Default,
    dynamicBackdrop: DynamicBackdropSettings = DynamicBackdropSettings.Default,
    adaptiveTextColor: Boolean = false,
    playerTheme: PlayerTheme = PlayerTheme.Standard,
    showVolumeSlider: Boolean = false,
    fullscreenArtwork: Boolean = false,
    fullscreenLyrics: Boolean = false,
    lyricsFontLevel: Int = 1,
    volume: Float,
    onSeek: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onQueueTrackSelected: (String) -> Unit = {},
    onQueueReordered: (List<String>) -> Unit = {},
    onQueueTrackRemoved: (String) -> Unit = {},
    onShuffleChange: (Boolean) -> Unit = {},
    onRepeatModeChange: (RepeatMode) -> Unit = {},
    isFavorite: Boolean = false,
    onFavoriteToggle: (String, Boolean) -> Unit = { _, _ -> },
    isNeteaseTrack: Boolean? = null,
    isNeteaseLiked: Boolean = false,
    onNeteaseLikeToggle: (String, Boolean) -> Unit = { _, _ -> },
    onTrackPlayNext: (String) -> Unit = {},
    onTrackAddToQueue: (String) -> Unit = {},
    moodRadioEligibleTrackIds: Set<String> = emptySet(),
    onStartMoodRadio: (String) -> Unit = {},
    moodRadioActive: Boolean = false,
    onTrackGoToAlbum: (String) -> Unit = {},
    onTrackGoToArtist: (String) -> Unit = {},
    onTrackContextBottomSheet: (TrackContextBottomSheetRequest) -> Unit = {},
    onCloseFullscreenThen: ((() -> Unit) -> Unit) = { action -> action() },
    playbackSpeed: Float = 1f,
    abLoopState: AbLoopState = AbLoopState(),
    sleepTimerState: SleepTimerState = SleepTimerState(),
    onPlaybackSpeedSelected: (Float) -> Unit = {},
    onSetAbLoopPointA: () -> Unit = {},
    onSetAbLoopPointB: () -> Unit = {},
    onFineTuneAbLoop: (isPointA: Boolean, deltaMs: Long) -> Unit = { _, _ -> },
    onClearAbLoop: () -> Unit = {},
    onDeduplicateQueue: () -> Int = { 0 },
    onSleepTimerMinutes: (Int) -> Unit = {},
    onSleepTimerAfterTrack: () -> Unit = {},
    onCancelSleepTimer: () -> Unit = {},
    onExportLrc: (title: String, artist: String, rawLyrics: String?, offsetMs: Long) -> Unit = { _, _, _, _ -> },
    funFeatures: FunFeaturesSettings = FunFeaturesSettings(),
    currentTrackPlayCount: Int = 0,
    onCassetteScrubChange: (Boolean, Float) -> Unit = { _, _ -> },
    onOpenMediaOutputSwitcher: () -> Unit,
    onDismiss: () -> Unit,
    onDismissAnimationFinished: () -> Unit = {},
    miniPlayerBounds: MiniPlayerTransitionBounds = MiniPlayerTransitionBounds(),
    onExpansionProgressChanged: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val item = playbackState.fullScreenItemOrNull() ?: return
    val reduceMotion = LocalReduceMotion.current
    val fullScreenHazeState = rememberHazeState()
    val glassHazeState = fullScreenHazeState.takeIf { hazeState != null }
    val coroutineScope = rememberCoroutineScope()
    var isDismissDragging by remember { mutableStateOf(false) }
    var dismissDragDistancePx by remember { mutableFloatStateOf(0f) }
    var dismissDragStartProgress by remember { mutableFloatStateOf(1f) }
    val expansionProgress = remember { Animatable(0f) }
    val closeThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }
    val playerDescription = stringResource(R.string.full_screen_player)
    var hasBeenVisible by remember { mutableStateOf(visible) }
    var artworkTargetRectInRoot by remember { mutableStateOf<Rect?>(null) }
    var compactArtworkTargetRectInRoot by remember { mutableStateOf<Rect?>(null) }
    var panelOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val hasMorphBounds = miniPlayerBounds.pillRectInRoot != null && !reduceMotion
    val latestOnExpansionProgressChanged by rememberUpdatedState(onExpansionProgressChanged)
    val shellSettledOpen by remember(visible, isDragging) {
        derivedStateOf {
            visible &&
                !isDragging &&
                !isDismissDragging &&
                !expansionProgress.isRunning &&
                expansionProgress.value >= 0.999f
        }
    }
    val flattenAnim = remember { Animatable(if (shellSettledOpen) 1f else 0f) }
    val playbackActive = playbackState is PlaybackState.Playing && !playbackState.isBuffering
    val isBackdropActive by remember(visible, isDragging, playbackActive) {
        derivedStateOf {
            playbackActive && (visible || isDragging || isDismissDragging || expansionProgress.value > 0f)
        }
    }

    LaunchedEffect(expansionProgress.value) {
        latestOnExpansionProgressChanged(expansionProgress.value)
    }

    LaunchedEffect(shellSettledOpen) {
        if (shellSettledOpen) {
            flattenAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = PlayerCornerFlattenMillis, easing = FastOutSlowInEasing),
            )
        } else {
            flattenAnim.snapTo(0f)
        }
    }

    LaunchedEffect(
        isDragging,
        isDismissDragging,
        dragProgress,
        visible,
        openingFromMiniPlayerSwipe,
        hasMorphBounds,
        reduceMotion,
    ) {
        if (isDragging) {
            isDismissDragging = false
            dismissDragDistancePx = 0f
            expansionProgress.snapTo(dragProgress)
        } else if (!isDismissDragging) {
            if (visible) hasBeenVisible = true
            val spec = when {
                reduceMotion -> snap()
                hasMorphBounds -> spring(
                    dampingRatio = 1f,
                    stiffness = if (visible) 360f else 420f,
                    visibilityThreshold = 0.001f,
                )
                else -> tween(
                    durationMillis = if (visible && openingFromMiniPlayerSwipe) 760 else if (visible) 520 else 400,
                    easing = FastOutSlowInEasing,
                )
            }
            expansionProgress.animateTo(targetValue = if (visible) 1f else 0f, animationSpec = spec)
            if (!visible) {
                dismissDragDistancePx = 0f
                if (hasBeenVisible) {
                    hasBeenVisible = false
                    onDismissAnimationFinished()
                }
            }
        }
    }

    if (expansionProgress.value <= 0f && !isDismissDragging && !prewarm) return
    val seedThumbnail = rememberArtworkThumbnail(item.artworkPath)
    val seedArtwork = remember(item.artworkPath, seedThumbnail) {
        seedThumbnail?.let { img ->
            val identity = artworkIdentity(item.artworkPath) ?: item.artworkPath
            val bmp = runCatching { img.asAndroidBitmap() }.getOrNull()
            val dom = FullScreenDominantCache.getOrSampleQuick(identity, bmp) ?: Color.Transparent
            FullScreenArtwork(img, dom, bmp, identity)
        }
    }
    val coverInfo by produceState<NeteaseRepository.PlaybackCoverInfo?>(initialValue = null, item.trackId) {
        value = withContext(Dispatchers.IO) {
            runCatching { NeteaseRepository.playbackCoverInfo(item.trackId) }.getOrNull()
        }
    }
    val coverUrl = coverInfo?.url
    val coverKey = coverInfo?.key
    val thumbArtwork = rememberCoilArtwork(coverUrl, 200, coverKey)
    val previewArtwork = rememberCoilArtwork(coverUrl, 600, coverKey)
    var hiResPath by remember(item.trackId) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.trackId, previewArtwork != null) {
        if (previewArtwork == null) return@LaunchedEffect
        delay(500)
        hiResPath = runCatching {
            NeteaseRepository.ensureHiResCover(item.trackId)
        }.getOrNull()?.also { path ->
            Log.d("HIRES", "use track=${item.trackId} file=${path.substringAfterLast('/')}")
        }
    }
    val hiResArtwork = rememberFullscreenArtwork(hiResPath)
    val fallbackArtwork = rememberFullscreenArtwork(
        if (thumbArtwork == null && previewArtwork == null) item.artworkPath else null,
    )
    val coverArtwork = hiResArtwork?.takeIf { it.identity != null && it.identity == coverKey }
        ?: previewArtwork
        ?: thumbArtwork
        ?: fallbackArtwork
        ?: seedArtwork
    var stableBackground by remember { mutableStateOf<FullScreenArtwork?>(null) }
    LaunchedEffect(previewArtwork) {
        if (previewArtwork != null) stableBackground = previewArtwork
    }
    val backgroundArtwork = stableBackground?.takeIf { it.identity == coverKey }
        ?: previewArtwork
        ?: coverArtwork
        ?: seedArtwork
    val artworkSwap = rememberArtworkSwap(coverArtwork)
    val activeArtworkCrossfade = artworkCrossfade.takeIf { blendArtworkDuringCrossfade }
    val incomingArtwork = rememberFullscreenArtwork(activeArtworkCrossfade?.toArtworkPath, keepPrevious = false)
    val crossfadeProgress = rememberArtworkCrossfadeProgress(artworkCrossfade)
    val outgoingArtwork = remember(activeArtworkCrossfade?.id) {
        activeArtworkCrossfade?.let { coverArtwork }
    }
    val isArtworkCrossfading = activeArtworkCrossfade != null &&
        outgoingArtwork != null && incomingArtwork != null
    val contextTrack = queueTracks.firstOrNull { it.id == item.trackId }
        ?: AndroidSyncRuntime.syncStore.trackForPlayback(item.trackId)
    val contextMetadata = remember(contextTrack?.metadataJson) { contextTrack?.metadataObject() }
    val metadataDurationMs = (contextMetadata?.get("duration") as? JsonPrimitive)
        ?.contentOrNull
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.times(1_000L)
    val playbackPositionFlow = AndroidPlaybackRuntime.controller().positionMs
    val displayedPositionMs = remember { mutableLongStateOf(playbackPositionFlow.value) }
    LaunchedEffect(item.trackId) {
        displayedPositionMs.longValue = 0L
        playbackPositionFlow.collect { position ->
            val transientZero = position == 0L && displayedPositionMs.longValue > 1_500L
            if (!transientZero) displayedPositionMs.longValue = position
        }
    }
    var lastKnownDurationMs by remember { mutableLongStateOf(0L) }
    val durationMs = when (playbackState) {
        is PlaybackState.Playing -> playbackState.durationMs
        is PlaybackState.Paused -> playbackState.durationMs
        else -> 0L
    }
    LaunchedEffect(durationMs) {
        if (durationMs > 0L) lastKnownDurationMs = durationMs
    }
    val displayedDurationMs = lastKnownDurationMs.takeIf { it > 0L } ?: metadataDurationMs
    val isPreparing = playbackState is PlaybackState.Preparing
    val isBuffering = isPreparing || (playbackState as? PlaybackState.Playing)?.isBuffering == true
    val isPlaying = playbackActive
    val showsPause = playbackState.showsPauseGlyph()
    val canNavigatePrevious = queue.canNavigatePrevious()
    val canNavigateNext = queue.canNavigateNext()
    var isTrackContextMenuExpanded by remember(item.trackId) { mutableStateOf(false) }
    var isMoreActionsSheetOpen by remember { mutableStateOf(false) }
    var selectedPanel by remember { mutableStateOf<FullScreenPlayerPanel?>(null) }
    val isPanelOpen = selectedPanel != null
    var isQueueReordering by remember { mutableStateOf(false) }
    LaunchedEffect(selectedPanel, visible) {
        if (!visible || selectedPanel != FullScreenPlayerPanel.Queue) {
            isQueueReordering = false
        }
    }
    val artworkScale by animateFloatAsState(
        targetValue = if (playbackState is PlaybackState.Paused && !isPanelOpen) 0.85f else 1f,
        animationSpec = tween(if (isPanelOpen) 320 else 500, easing = FastOutSlowInEasing),
        label = "full-screen-artwork-scale",
    )
    val artworkTransformOrigin by animateFloatAsState(
        targetValue = if (isPanelOpen) 0f else 0.5f,
        animationSpec = tween(320, easing = FastOutSlowInEasing),
        label = "full-screen-artwork-transform-origin",
    )
    var lyricsSeekPositionMs by remember(item.trackId) { mutableStateOf<Long?>(null) }
    var lyricsSeekRequestId by remember(item.trackId) { mutableLongStateOf(0L) }
    val horizontalSwipeState = remember { FullScreenPlayerSwipeState() }
    val displayedHorizontalSwipeOffset by animateFloatAsState(
        targetValue = if (horizontalSwipeState.isDragging) horizontalSwipeState.dragOffset else 0f,
        animationSpec = spring(),
        label = "full-screen-player-swipe",
    )

    val lyricsView = selectedPanel == FullScreenPlayerPanel.Lyrics
    val lyricsAvailable = !lyrics.isNullOrBlank()
    var lyricsOverlayVisible by remember(lyricsView) { mutableStateOf(true) }
    var playerInteractionTick by remember { mutableLongStateOf(0L) }
    var lyricsOverlayHeightPx by remember { mutableIntStateOf(0) }
    var lyricsControlsHeightPx by remember { mutableIntStateOf(0) }
    val lyricsOverlayAlpha by animateFloatAsState(
        targetValue = if (lyricsOverlayVisible) 1f else 0f,
        animationSpec = tween(LyricsControlsFadeMs),
        label = "lyrics-overlay-alpha",
    )
    val lyricsControlsInteractive = !lyricsView || lyricsOverlayAlpha > 0.01f
    val showLyricsControls: () -> Unit = {
        playerInteractionTick += 1
        lyricsOverlayVisible = true
    }
    val hideLyricsControls: () -> Unit = { lyricsOverlayVisible = false }
    val noteLyricsInteraction: () -> Unit = { playerInteractionTick += 1 }
    LaunchedEffect(
        visible,
        lyricsView,
        isPlaying,
        lyricsAvailable,
        lyricsOverlayVisible,
        playerInteractionTick,
        lyricAutoFullscreen,
        lyricAutoFullscreenDelayMs,
    ) {
        if (!lyricAutoFullscreen) return@LaunchedEffect
        if (!visible || !lyricsView || !lyricsAvailable) {
            if (!lyricsOverlayVisible) lyricsOverlayVisible = true
            return@LaunchedEffect
        }
        if (!isPlaying || !lyricsOverlayVisible) return@LaunchedEffect
        delay(lyricAutoFullscreenDelayMs.coerceAtLeast(500L))
        lyricsOverlayVisible = false
    }
    LaunchedEffect(visible) {
        if (!visible) lyricsOverlayVisible = true
    }

    val adaptiveEnabled = playerTheme == PlayerTheme.Adaptive
    val fullscreenArtworkEnabled = fullscreenArtwork
    val adaptiveColors = rememberAdaptivePlayerColors(
        bitmap = backgroundArtwork?.sourceBitmap,
        enabled = adaptiveEnabled || adaptiveTextColor,
    )
    val basePlayerColors = LocalTuneColors.current
    val effectivePlayerColors = when {
        adaptiveEnabled -> basePlayerColors.copy(
            playerBackdrop = adaptiveColors.background,
            onPrimary = adaptiveColors.accent,
            textMain = adaptiveColors.accent,
            textMuted = adaptiveColors.dim,
            foregroundSubtle = adaptiveColors.faint,
        )
        adaptiveTextColor -> basePlayerColors.copy(
            onPrimary = adaptiveColors.accent,
            textMain = adaptiveColors.accent,
            textMuted = adaptiveColors.dim,
            foregroundSubtle = adaptiveColors.faint,
        )
        else -> basePlayerColors
    }
    val overlayDominant by animateColorAsState(
        targetValue = backgroundArtwork?.dominant ?: effectivePlayerColors.playerBackdrop,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "lyrics-overlay-dominant",
    )
    val lyricsOverlayColor = remember(overlayDominant, fullscreenArtworkEnabled, effectivePlayerColors.playerBackdrop) {
        val base = if (fullscreenArtworkEnabled) overlayDominant else effectivePlayerColors.playerBackdrop
        val tinted = overlayDominant.copy(alpha = 0.66f).compositeOver(base)
        if (fullscreenArtworkEnabled) tinted
        else effectivePlayerColors.playerBackdrop.copy(alpha = 0.24f).compositeOver(tinted)
    }

    CompositionLocalProvider(
        LocalTuneColors provides effectivePlayerColors,
        LocalPlayerSurfaceColor provides lyricsOverlayColor,
        LocalTuneBackdrop provides null,
    ) {
        BoxWithConstraints(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (prewarm && expansionProgress.value <= 0f && !visible) 0f else 1f
                }
                .onGloballyPositioned { panelOriginInRoot = it.positionInRoot() },
        ) {
            val expandedArtworkSize = minOf(
                maxWidth - FullScreenArtworkHorizontalInset,
                (maxHeight - FullScreenPlayerArtworkVerticalReserve).coerceAtLeast(0.dp),
            )
            val compactMetadataWidth = maxWidth - 20.dp
            val queuePanelWidth = maxWidth
            val artworkSize by animateDpAsState(
                targetValue = if (isPanelOpen || lyricsView) FullScreenPlayerCompactArtworkSize else expandedArtworkSize,
                animationSpec = tween(320, easing = FastOutSlowInEasing),
                label = "full-screen-artwork-size",
            )
            val artworkHorizontalOffset by animateDpAsState(
                targetValue = if (isPanelOpen || lyricsView) FullScreenPlayerCompactLeftInset else ((maxWidth - 40.dp) - expandedArtworkSize) / 2,
                animationSpec = tween(320, easing = FastOutSlowInEasing),
                label = "full-screen-artwork-horizontal-offset",
            )
            val artworkCornerRadius by animateDpAsState(
                targetValue = if (isPanelOpen || lyricsView) FullScreenPlayerCompactCornerRadius else FullScreenArtworkCornerRadius,
                animationSpec = tween(320, easing = FastOutSlowInEasing),
                label = "full-screen-artwork-corner-radius",
            )
            val topBlockHeight by animateDpAsState(
                targetValue = when {
                    lyricsView -> FullScreenPlayerCompactArtworkSize
                    isQueueReordering -> maxHeight
                    else -> expandedArtworkSize + FullScreenArtworkMetadataGap + FullScreenArtworkMetadataHeight
                },
                animationSpec = tween(
                    if (isQueueReordering) QueueReorderTransitionDurationMs else 320,
                    easing = FastOutSlowInEasing,
                ),
                label = "full-screen-header-height",
            )
            val density = LocalDensity.current
            val displayCornerPx = rememberDisplayCornerPx()
            val displayCornerDp = with(density) { displayCornerPx.toDp().value }
            val p = expansionProgress.value.coerceIn(0f, 1f)
            val pillRect = miniPlayerBounds.pillRectInRoot?.translate(-panelOriginInRoot.x, -panelOriginInRoot.y)
            val useMorph = pillRect != null && !reduceMotion
            val panelWidthPx = with(density) { maxWidth.toPx() }
            val panelHeightPx = with(density) { maxHeight.toPx() }
            val panelOffsetPx = panelHeightPx * (1f - p)
            val dismissTravelPx = if (useMorph) {
                pillRect.top.coerceAtLeast(panelHeightPx * 0.65f).coerceAtLeast(closeThresholdPx * 2.5f)
            } else {
                panelHeightPx.coerceAtLeast(closeThresholdPx * 2f)
            }
            val contentRevealAlpha = if (useMorph) ((p - 0.30f) / 0.70f).coerceIn(0f, 1f) else 1f
            val sliderOverhangPx = with(density) { SliderTrackTopOverhang.toPx() }
            val lyricsBottomInsetPx =
                ((lyricsOverlayHeightPx - sliderOverhangPx).coerceAtLeast(0f)) * lyricsOverlayAlpha
            val lyricsControlsInsetPx = (lyricsOverlayHeightPx - sliderOverhangPx).coerceAtLeast(0f)
            val lyricsBottomInsetDp = with(density) { lyricsBottomInsetPx.toDp() }
            var doubleTapSeekFeedback by remember(item.trackId) { mutableStateOf<Pair<Boolean, Long>?>(null) }
            LaunchedEffect(doubleTapSeekFeedback) {
                if (doubleTapSeekFeedback != null) {
                    delay(700L)
                    doubleTapSeekFeedback = null
                }
            }
            var restingArtworkRectInRoot by remember { mutableStateOf<Rect?>(null) }
            var isCardInspectActive by remember(item.trackId) { mutableStateOf(false) }
            var cardInspectDragDelta by remember(item.trackId) { mutableStateOf(Offset.Zero) }
            var cardInspectLiftProgress by remember(item.trackId) { mutableFloatStateOf(0f) }
            val cardInspectEnabled = funFeatures.cardInspectPreview &&
                !isPanelOpen &&
                !lyricsView &&
                !isPreparing &&
                visible &&
                p >= 0.99f
            LaunchedEffect(cardInspectEnabled) {
                if (!cardInspectEnabled) {
                    isCardInspectActive = false
                    cardInspectDragDelta = Offset.Zero
                }
            }
            val latestOnDismiss by rememberUpdatedState(onDismiss)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (useMorph) {
                            Modifier.graphicsLayer {
                                val liveP = expansionProgress.value.coerceIn(0f, 1f)
                                val flatten = if (liveP >= 0.999f && !isDismissDragging && visible) flattenAnim.value else 0f
                                val shouldClip = liveP < 0.999f || flatten < 0.999f
                                clip = shouldClip
                                if (shouldClip) {
                                    val morphLeft = lerpFloat(pillRect.left, 0f, liveP)
                                    val morphTop = lerpFloat(pillRect.top, 0f, liveP)
                                    val morphRight = lerpFloat(pillRect.right, panelWidthPx, liveP)
                                    val morphBottom = lerpFloat(pillRect.bottom, panelHeightPx, liveP)
                                    val rectHalfHeightDp = (morphBottom - morphTop).coerceAtLeast(0f).toDp().value * 0.5f
                                    val cornerDp = playerShellCornerRadiusDp(
                                        progress = liveP,
                                        peakDp = displayCornerDp,
                                        rectHalfHeightDp = rectHalfHeightDp,
                                    ) * (1f - flatten)
                                    shape = MorphSmoothCornerShape(
                                        left = morphLeft,
                                        top = morphTop,
                                        right = morphRight,
                                        bottom = morphBottom,
                                        cornerRadiusPx = cornerDp.dp.toPx(),
                                    )
                                } else {
                                    shape = RectangleShape
                                }
                                alpha = (liveP / MiniPlayerMorphCrossfadeThreshold).coerceIn(0f, 1f)
                            }
                        } else {
                            Modifier
                                .offset { IntOffset(0, panelOffsetPx.roundToInt()) }
                                .alpha((p * 8f).coerceIn(0f, 1f))
                        },
                    )
                    .semantics { contentDescription = playerDescription }
                    .pointerInput(closeThresholdPx, dismissTravelPx) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDismissDragging = true
                                dismissDragDistancePx = 0f
                                dismissDragStartProgress = expansionProgress.value.coerceIn(0f, 1f)
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                if (dragAmount > 0f || dismissDragDistancePx > 0f) {
                                    dismissDragDistancePx = (dismissDragDistancePx + dragAmount)
                                        .coerceIn(0f, dismissTravelPx)
                                    val targetProgress = dismissDragExpansionProgress(
                                        dragDistancePx = dismissDragDistancePx,
                                        dismissTravelPx = dismissTravelPx,
                                        startProgress = dismissDragStartProgress,
                                    )
                                    coroutineScope.launch { expansionProgress.snapTo(targetProgress) }
                                }
                            },
                            onDragCancel = {
                                isDismissDragging = false
                                dismissDragDistancePx = 0f
                            },
                            onDragEnd = {
                                val shouldDismiss = dismissDragDistancePx >= closeThresholdPx
                                isDismissDragging = false
                                dismissDragDistancePx = 0f
                                if (shouldDismiss) latestOnDismiss()
                            },
                        )
                    },
            ) {
                FullScreenPlayerBackground(
                    artwork = backgroundArtwork,
                    outgoingArtwork = outgoingArtwork,
                    incomingArtwork = incomingArtwork,
                    crossfadeProgress = crossfadeProgress,
                    isArtworkCrossfading = isArtworkCrossfading,
                    adaptiveBackground = fullscreenArtworkEnabled,
                    playerTheme = playerTheme,
                    appleBackdrop = appleBackdrop,
                    dynamicBackdrop = dynamicBackdrop,
                    backdropActive = isBackdropActive,
                    lyricsVisible = lyricsView,
                    presetSeed = item.title,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (glassHazeState == null) Modifier else Modifier.hazeSource(glassHazeState)),
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                ) {
                    Spacer(Modifier.height(8.dp))
                    FullScreenPlayerDragHandle()
                    Spacer(Modifier.height(FullScreenArtworkTopGap))
                    FullScreenPlayerTopStage(
                        item = item,
                        topBlockHeight = topBlockHeight,
                        expandedArtworkSize = expandedArtworkSize,
                        compactMetadataWidth = compactMetadataWidth,
                        queuePanelWidth = queuePanelWidth,
                        artworkSize = artworkSize,
                        artworkHorizontalOffset = artworkHorizontalOffset,
                        artworkCornerRadius = artworkCornerRadius,
                        artworkScale = artworkScale,
                        artworkTransformOrigin = artworkTransformOrigin,
                        p = p,
                        useMorph = useMorph,
                        miniPlayerBounds = miniPlayerBounds,
                        artworkTargetRectInRoot = artworkTargetRectInRoot,
                        compactArtworkTargetRectInRoot = compactArtworkTargetRectInRoot,
                        onRestingArtworkRectChanged = { restingArtworkRectInRoot = it },
                        onArtworkTargetRectChanged = { artworkTargetRectInRoot = it },
                        onCompactArtworkTargetRectChanged = { compactArtworkTargetRectInRoot = it },
                        contentRevealAlpha = contentRevealAlpha,
                        displayedHorizontalSwipeOffset = displayedHorizontalSwipeOffset,
                        horizontalSwipeState = horizontalSwipeState,
                        canNavigatePrevious = canNavigatePrevious,
                        canNavigateNext = canNavigateNext,
                        onPrevious = onPrevious,
                        onNext = onNext,
                        coverArtwork = coverArtwork,
                        outgoingArtwork = outgoingArtwork,
                        incomingArtwork = incomingArtwork,
                        crossfadeProgress = crossfadeProgress,
                        isArtworkCrossfading = isArtworkCrossfading,
                        artworkSwap = artworkSwap,
                        artworkCrossfade = artworkCrossfade,
                        fullscreenArtworkEnabled = fullscreenArtworkEnabled,
                        funFeatures = funFeatures,
                        currentTrackPlayCount = currentTrackPlayCount,
                        selectedPanel = selectedPanel,
                        onSelectedPanelChanged = { selectedPanel = it },
                        lyricsView = lyricsView,
                        isPreparing = isPreparing,
                        isPlaying = isPlaying,
                        cardInspectEnabled = cardInspectEnabled,
                        cardInspectLiftProgress = cardInspectLiftProgress,
                        onCardInspectActiveChanged = { isCardInspectActive = it },
                        onCardInspectDragDeltaChanged = { cardInspectDragDelta = it },
                        displayedPositionMs = displayedPositionMs,
                        durationMs = durationMs,
                        onSeek = onSeek,
                        onDoubleTapSeekFeedback = { doubleTapSeekFeedback = it },
                        doubleTapSeekFeedback = doubleTapSeekFeedback,
                        onLyricsSeekRequested = { targetMs ->
                            lyricsSeekPositionMs = targetMs
                            lyricsSeekRequestId += 1
                        },
                        isFavorite = isFavorite,
                        onFavoriteToggle = onFavoriteToggle,
                        isNeteaseTrack = isNeteaseTrack,
                        isNeteaseLiked = isNeteaseLiked,
                        onNeteaseLikeToggle = onNeteaseLikeToggle,
                        contextTrack = contextTrack,
                        isTrackContextMenuExpanded = isTrackContextMenuExpanded,
                        onContextMenuOpen = { isTrackContextMenuExpanded = true },
                        onContextMenuDismiss = { isTrackContextMenuExpanded = false },
                        queue = queue,
                        queueTracks = queueTracks,
                        moodRadioEligibleTrackIds = moodRadioEligibleTrackIds,
                        onStartMoodRadio = onStartMoodRadio,
                        moodRadioActive = moodRadioActive,
                        onTrackPlayNext = onTrackPlayNext,
                        onTrackAddToQueue = onTrackAddToQueue,
                        onTrackGoToAlbum = onTrackGoToAlbum,
                        onTrackGoToArtist = onTrackGoToArtist,
                        onTrackContextBottomSheet = onTrackContextBottomSheet,
                        onCloseFullscreenThen = onCloseFullscreenThen,
                        onMoreClick = { isMoreActionsSheetOpen = true },
                        onQueueTrackSelected = onQueueTrackSelected,
                        onQueueTrackRemoved = onQueueTrackRemoved,
                        onQueueReordered = onQueueReordered,
                        onQueueReorderingChanged = { isQueueReordering = it },
                        onShuffleChange = onShuffleChange,
                        onRepeatModeChange = onRepeatModeChange,
                        onDeduplicateQueue = onDeduplicateQueue,
                        glassHazeState = glassHazeState,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = lyricsView,
                            modifier = Modifier.fillMaxSize(),
                            enter = fadeIn(tween(240, delayMillis = 60)) + slideInVertically(tween(240, delayMillis = 60)) { 12 },
                            exit = ExitTransition.None,
                        ) {
                            FullScreenPlayerLyricsPanel(
                                trackId = item.trackId,
                                lyrics = lyrics,
                                loading = lyricsLoading,
                                isPlaying = isPlaying,
                                translationVisible = translationVisible,
                                onTranslationToggle = onTranslationToggle,
                                springStrength = lyricSpringStrength,
                                browseIdleReturnMs = lyricFocusReturnDelayMs,
                                position = displayedPositionMs,
                                initialPositionMs = playbackPositionFlow.value,
                                pendingSeekPositionMs = lyricsSeekPositionMs,
                                seekRequestId = lyricsSeekRequestId,
                                onSeek = onSeek,
                                modifier = Modifier.fillMaxSize(),
                                fullscreen = true,
                                bottomInsetPx = lyricsBottomInsetPx,
                                controlsInsetPx = lyricsControlsInsetPx,
                                translationButtonVisible = lyricsOverlayVisible,
                                onShowControls = showLyricsControls,
                                onHideControls = hideLyricsControls,
                                onInteraction = noteLyricsInteraction,
                                onSeekInteraction = noteLyricsInteraction,
                                fontLevel = lyricsFontLevel,
                                lyricsGravityEnabled = funFeatures.lyricsGravity,
                            )
                        }
                    }
                }
                FullScreenPlayerBottomControlsOverlay(
                    lyricsView = lyricsView,
                    lyricsOverlayAlpha = lyricsOverlayAlpha,
                    contentRevealAlpha = contentRevealAlpha,
                    lyricsBottomInsetPx = lyricsBottomInsetPx,
                    lyricsBottomInsetDp = lyricsBottomInsetDp,
                    lyricsControlsInteractive = lyricsControlsInteractive,
                    lyricsControlsHeightPx = lyricsControlsHeightPx,
                    playerTheme = playerTheme,
                    lyricsOverlayColor = lyricsOverlayColor,
                    onOverlayHeightChanged = { lyricsOverlayHeightPx = it },
                    onControlsHeightChanged = { lyricsControlsHeightPx = it },
                    onNoteLyricsInteraction = noteLyricsInteraction,
                ) { controlsModifier ->
                    FullScreenPlayerControls(
                        trackId = item.trackId,
                        position = displayedPositionMs,
                        durationMs = durationMs,
                        displayedDurationMs = displayedDurationMs,
                        isPreparing = isPreparing,
                        isPlaying = showsPause,
                        isBuffering = isBuffering,
                        canNavigatePrevious = canNavigatePrevious,
                        canNavigateNext = canNavigateNext,
                        volume = volume,
                        queue = queue,
                        contextTrack = contextTrack,
                        showQualityBadge = showQualityBadge,
                        selectedPanel = selectedPanel,
                        isQueueReordering = isQueueReordering,
                        onPanelSelected = { selectedPanel = it },
                        onSeekRequested = { positionMs ->
                            lyricsSeekPositionMs = positionMs
                            lyricsSeekRequestId += 1
                            onSeek(positionMs)
                        },
                        onSeekConfirmed = { lyricsSeekPositionMs = null },
                        onVolumeChange = onVolumeChange,
                        onPrevious = onPrevious,
                        onPlayPause = onPlayPause,
                        onNext = onNext,
                        onOpenMediaOutputSwitcher = onOpenMediaOutputSwitcher,
                        showVolumeSlider = showVolumeSlider,
                        showLyricsButton = true,
                        abLoopState = abLoopState,
                        onFineTuneAbLoop = onFineTuneAbLoop,
                        onClearAbLoop = onClearAbLoop,
                        knobDetentAndInertia = funFeatures.gyroSheenAndKnobDetent,
                        onScrubVelocityChange = if (funFeatures.cassetteMode) onCassetteScrubChange else null,
                        modifier = controlsModifier,
                    )
                }
            }
            FullScreenPlayerCardInspectLayer(
                active = isCardInspectActive,
                dragDelta = cardInspectDragDelta,
                restingArtworkRectInRoot = restingArtworkRectInRoot,
                panelOriginInRoot = panelOriginInRoot,
                artworkScale = artworkScale,
                coverArtwork = coverArtwork,
                outgoingArtwork = outgoingArtwork,
                incomingArtwork = incomingArtwork,
                crossfadeProgress = crossfadeProgress,
                isArtworkCrossfading = isArtworkCrossfading,
                artworkSwap = artworkSwap,
                funFeatures = funFeatures,
                currentTrackPlayCount = currentTrackPlayCount,
                onLiftProgressChanged = { cardInspectLiftProgress = it },
            )
            if (isMoreActionsSheetOpen) {
                PlayerMoreActionsBottomSheet(
                    item = item,
                    contextTrack = contextTrack,
                    lyrics = lyrics,
                    playbackSpeed = playbackSpeed,
                    abLoopState = abLoopState,
                    sleepTimerState = sleepTimerState,
                    moodRadioEligibleTrackIds = moodRadioEligibleTrackIds,
                    onSpeedSelected = onPlaybackSpeedSelected,
                    onSetAbLoopPointA = onSetAbLoopPointA,
                    onSetAbLoopPointB = onSetAbLoopPointB,
                    onFineTuneAbLoop = onFineTuneAbLoop,
                    onClearAbLoop = onClearAbLoop,
                    onSleepTimerMinutes = onSleepTimerMinutes,
                    onSleepTimerAfterTrack = onSleepTimerAfterTrack,
                    onCancelSleepTimer = onCancelSleepTimer,
                    onExportLrc = onExportLrc,
                    onStartMoodRadio = onStartMoodRadio,
                    onTrackGoToAlbum = onTrackGoToAlbum,
                    onTrackGoToArtist = onTrackGoToArtist,
                    onTrackContextBottomSheet = onTrackContextBottomSheet,
                    onCloseFullscreenThen = onCloseFullscreenThen,
                    onDismiss = { isMoreActionsSheetOpen = false },
                )
            }
        }
    }
}
