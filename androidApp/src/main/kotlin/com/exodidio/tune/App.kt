package com.exodidio.tune

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.sync.metadataObject
import com.exodidio.tune.ui.components.AnchoredPopupMenuHost
import com.exodidio.tune.ui.components.BatchChromeHostState
import com.exodidio.tune.ui.components.BatchChromeOverlay
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalControlStyle
import com.exodidio.tune.ui.components.LocalFeaturedCardStyle
import com.exodidio.tune.ui.components.LocalGlassAppearanceColor
import com.exodidio.tune.ui.components.LocalIconStyle
import com.exodidio.tune.ui.components.LocalLiquidGlassBlurDp
import com.exodidio.tune.ui.components.LocalLyricsMenuActions
import com.exodidio.tune.ui.components.LocalMoodRadioMenuActions
import com.exodidio.tune.ui.components.LocalNeteaseEntityMenuActions
import com.exodidio.tune.ui.components.LocalPageHeaderScrollController
import com.exodidio.tune.ui.components.LocalPageTopBarHost
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.LocalSimilarSongsMenuActions
import com.exodidio.tune.ui.components.LocalTuneBackdrop
import com.exodidio.tune.ui.components.PageHeaderScrollController
import com.exodidio.tune.ui.components.PageTopBarHostState
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.navigation.AppBottomChrome
import com.exodidio.tune.ui.navigation.AppDestinationContent
import com.exodidio.tune.ui.navigation.AppHeaderChrome
import com.exodidio.tune.ui.navigation.AppModalOverlays
import com.exodidio.tune.ui.navigation.AppShell
import com.exodidio.tune.ui.navigation.AppTrackContextSheetHost
import com.exodidio.tune.ui.navigation.CardInspectHostOverlay
import com.exodidio.tune.ui.navigation.CardInspectHostState
import com.exodidio.tune.ui.navigation.CompactNavigationHeight
import com.exodidio.tune.ui.navigation.EqualizerProfileSheet
import com.exodidio.tune.ui.navigation.FloatingNavigationContentGap
import com.exodidio.tune.ui.navigation.FloatingNavigationHeight
import com.exodidio.tune.ui.navigation.FullScreenPlayer
import com.exodidio.tune.ui.navigation.LocalCardInspectHost
import com.exodidio.tune.ui.navigation.LocalMenuScrim
import com.exodidio.tune.ui.navigation.LocalPageEntryOwners
import com.exodidio.tune.ui.navigation.MenuScrimState
import com.exodidio.tune.ui.navigation.MiniPlayerNavigationGap
import com.exodidio.tune.ui.navigation.MiniPlayerHeight
import com.exodidio.tune.ui.navigation.MiniPlayerTransitionBounds
import com.exodidio.tune.ui.navigation.NavPillMotionHost
import com.exodidio.tune.ui.navigation.NavigationChromeScrollAccumulator
import com.exodidio.tune.ui.navigation.NeteaseSessionExpiredBannerOverlay
import com.exodidio.tune.ui.navigation.PageEntryOwners
import com.exodidio.tune.ui.navigation.TerminalPlayerScreen
import com.exodidio.tune.ui.navigation.navigationChromeBottomPadding
import com.exodidio.tune.ui.navigation.showsMiniPlayer
import com.exodidio.tune.ui.screens.isFavoriteOf
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneTheme
import com.exodidio.tune.ui.theme.adaptiveTuneColors
import com.exodidio.tune.ui.theme.rememberAnimatedTuneColors
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

internal fun shouldShowHeaderBlur(
    isContentScrolled: Boolean,
    destinationChanged: Boolean,
    previousHeaderWasBlurred: Boolean,
): Boolean = isContentScrolled || (destinationChanged && previousHeaderWasBlurred)

internal fun homeGreetingTitleRes(hour: Int): Int = when (hour) {
    in 0..11 -> R.string.home_greeting_morning
    in 12..16 -> R.string.home_greeting_afternoon
    in 17..20 -> R.string.home_greeting_evening
    else -> R.string.home_greeting_night
}

@Composable
private fun AlbumHeroHeaderGradient(color: Color?, visible: Boolean) {
    val fadeState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(1500, easing = FastOutSlowInEasing),
        label = "album-header-glass-colour-fade",
    )
    val brush = remember(color) {
        color?.let {
            Brush.verticalGradient(
                0f to it.copy(alpha = 0.36f),
                1f to it.copy(alpha = 0f),
            )
        }
    }
    if (brush != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .graphicsLayer { alpha = fadeState.value }
                .background(brush),
        )
    }
}

@Composable
private fun LazyListState.resetAfterPagePop(generation: Int) {
    LaunchedEffect(generation) {
        if (generation > 0) scrollToItem(0)
    }
}

@Composable
internal fun App(
    uiState: AppUiState = AppUiState(),
    destinations: AppDestinationModels = AppDestinationModels(),
    playback: PlaybackModel = PlaybackModel(),
    onIntent: (AppIntent) -> Unit = {},
    restoreFullScreenPlayerNonce: Int = 0,
    onFullScreenPlayerVisibilityChanged: (Boolean) -> Unit = {},
    onTerminalModeChanged: (Boolean) -> Unit = {},
) {
    val library = destinations.library
    val settings = destinations.settings
    val tracksUiState = library.tracks.state
    val artistsUiState = library.artists.state
    val albumsUiState = library.albums.state
    val foldersUiState = library.folders.state
    val genresUiState = library.genres.state
    val composersUiState = library.composers.state
    val playbackState = playback.state
    val playbackQueue = playback.queue
    var isTerminalMode by rememberSaveable { mutableStateOf(false) }
    fun setTerminalMode(enabled: Boolean) {
        if (isTerminalMode == enabled) return
        isTerminalMode = enabled
        onTerminalModeChanged(enabled)
    }
    LaunchedEffect(isTerminalMode) {
        onTerminalModeChanged(isTerminalMode)
    }
    // 终端模式只替换 shell 的显示：这两者必须活在分支之外，否则进出终端会丢页面 VM 与滚动位置。
    val pageEntryOwners = remember { PageEntryOwners() }
    val appContentStateHolder = rememberSaveableStateHolder()
    if (isTerminalMode) {
        BackHandler { setTerminalMode(false) }
        TerminalPlayerScreen(
            playback = playback,
            onExitTerminalMode = { setTerminalMode(false) },
        )
        return
    }
    appContentStateHolder.SaveableStateProvider("app-shell") {
        TuneTheme(
            themeMode = uiState.themeMode,
            accentColor = uiState.accentColor,
        ) {
            val context = LocalContext.current
            val isLowRamDevice = remember(context) {
                (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
            }
            val reduceMotion = uiState.reduceTransparency || isLowRamDevice
            val baseTuneColors = LocalTuneColors.current
            val currentStackPage = uiState.stackFor(uiState.selectedDestination).currentStackPage(uiState.selectedDestination)
            val currentPage = currentStackPage.page
            var albumHeroColor by remember { mutableStateOf<Color?>(null) }
            val isThemeTintedDetailPage = currentPage == AppStackPage.AlbumDetails ||
                currentPage == AppStackPage.PlaylistDetails ||
                currentPage == AppStackPage.NeteasePlaylistDetails ||
                currentPage == AppStackPage.NeteaseAlbumDetails
            val playlistTint = if (isThemeTintedDetailPage) albumHeroColor else null
            val targetHeaderTuneColors = remember(baseTuneColors, playlistTint) {
                adaptiveTuneColors(baseTuneColors, playlistTint)
            }
            val headerTuneColors = rememberAnimatedTuneColors(
                target = targetHeaderTuneColors,
                animate = !reduceMotion,
                durationMillis = 220,
            )
            val batchChromeHost = remember { BatchChromeHostState() }
            val cardInspectHost = remember { CardInspectHostState() }
            cardInspectHost.enabled = settings.funFeatures.cardInspectPreview
            LaunchedEffect(currentStackPage) {
                batchChromeHost.dismissAll()
                cardInspectHost.dismiss()
                albumHeroColor = null
            }
            val isBatchChromeActive = batchChromeHost.isActive
            val rootBackdrop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) rememberLayerBackdrop() else null
            val activeBackdrop = if (uiState.controlStyle == ControlStyle.LiquidGlass && !reduceMotion) rootBackdrop else null
            val headerControlsBackdrop = activeBackdrop
            val headerScrollController = remember { PageHeaderScrollController() }
            val pageTopBarHost = remember { PageTopBarHostState() }
            val menuScrim = remember { MenuScrimState() }
            val densityForPill = LocalDensity.current
            val navPillScope = rememberCoroutineScope()
            val navPillHost = remember(densityForPill, reduceMotion, navPillScope) {
                NavPillMotionHost(densityForPill, reduceMotion, navPillScope)
            }
            val pageEntryActiveKeys = remember(uiState.destinationStacks) {
                buildSet {
                    uiState.destinationStacks.forEach { (destination, pages) ->
                        pages.forEachIndexed { index, page ->
                            add(pageEntryOwners.keyOf(destination, page, index))
                        }
                    }
                }
            }
            LaunchedEffect(pageEntryActiveKeys) {
                pageEntryOwners.retain(pageEntryActiveKeys)
            }
            CompositionLocalProvider(
                LocalTuneColors provides baseTuneColors,
                LocalGlassAppearanceColor provides baseTuneColors.background,
                LocalIconStyle provides uiState.iconStyle,
                LocalFeaturedCardStyle provides uiState.featuredCardStyle,
                LocalControlStyle provides uiState.controlStyle,
                LocalLiquidGlassBlurDp provides uiState.liquidGlassBlurDp,
                LocalPageHeaderScrollController provides headerScrollController,
                LocalPageTopBarHost provides pageTopBarHost,
                LocalMenuScrim provides menuScrim,
                LocalPageEntryOwners provides pageEntryOwners,
                LocalTuneBackdrop provides activeBackdrop,
                LocalBatchChromeHost provides batchChromeHost,
                LocalCardInspectHost provides cardInspectHost,
                LocalMoodRadioMenuActions provides com.exodidio.tune.ui.components.MoodRadioMenuActions(
                    playback.moodRadioEligibleTrackIds,
                    playback.onStartMoodRadio,
                ),
                LocalSimilarSongsMenuActions provides com.exodidio.tune.ui.components.SimilarSongsMenuActions(
                    available = true,
                    isAvailable = { trackId -> NeteaseRepository.songIdForTrack(trackId) != null },
                    onOpen = { trackId -> onIntent(AppIntent.OpenSimilarSongs(trackId)) },
                ),
                LocalReduceMotion provides reduceMotion,
                LocalNeteaseEntityMenuActions provides com.exodidio.tune.ui.components.NeteaseEntityMenuActions(
                    onOpenArtist = { artistId, name -> onIntent(AppIntent.OpenNeteaseArtist(artistId, name)) },
                    onOpenAlbum = { albumId, name, coverUrl ->
                        onIntent(AppIntent.OpenNeteaseAlbum(albumId, name, coverUrl.orEmpty()))
                    },
                ),
                LocalLyricsMenuActions provides playback.lyricsMenu,
            ) {
                val hazeState = if (uiState.reduceTransparency) null else rememberHazeState()
                val homeListState = remember(uiState.pageStateGenerationFor(AppDestination.Home, AppStackPage.Root)) { LazyListState() }
                val discoverListState = remember(uiState.pageStateGenerationFor(AppDestination.Discover, AppStackPage.Root)) { LazyListState() }
                val mineListState = remember(uiState.pageStateGenerationFor(AppDestination.Mine, AppStackPage.Root)) { LazyListState() }
                val insightListState = remember(uiState.pageStateGenerationFor(AppDestination.Insight, AppStackPage.Root)) { LazyListState() }
                val libraryListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.Root)) { LazyListState() }
                val tracksListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryTracks), tracksUiState.sortOption, tracksUiState.sortOrder) { LazyListState() }
                val artistsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryArtists), artistsUiState.sortOption, artistsUiState.sortOrder) { LazyListState() }
                val albumsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryAlbums), albumsUiState.sortOption, albumsUiState.sortOrder, albumsUiState.layoutMode) { LazyListState() }
                val artistDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ArtistDetails), uiState.selectedArtistId) { LazyListState() }
                val folderDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolderDetails), uiState.selectedFolderId) { LazyListState() }
                val genreDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.GenreDetails), uiState.selectedGenreId) { LazyListState() }
                val composerDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ComposerDetails), uiState.selectedComposerId) { LazyListState() }
                val foldersListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolders), foldersUiState.sortOption, foldersUiState.sortOrder) { LazyListState() }
                val genresListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryGenres), genresUiState.sortOption, genresUiState.sortOrder) { LazyListState() }
                val composersListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryComposers), composersUiState.sortOption, composersUiState.sortOrder) { LazyListState() }
                val playlistsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryPlaylists)) { LazyListState() }
                val duplicatesListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryDuplicates)) { LazyListState() }
                homeListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Home, AppStackPage.Root))
                discoverListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Discover, AppStackPage.Root))
                mineListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Mine, AppStackPage.Root))
                insightListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Insight, AppStackPage.Root))
                libraryListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.Root))
                tracksListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryTracks))
                artistsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryArtists))
                albumsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryAlbums))
                artistDetailsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ArtistDetails))
                folderDetailsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolderDetails))
                genreDetailsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.GenreDetails))
                composerDetailsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ComposerDetails))
                foldersListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolders))
                genresListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryGenres))
                composersListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryComposers))
                playlistsListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryPlaylists))
                duplicatesListState.resetAfterPagePop(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryDuplicates))

                val coroutineScope = rememberCoroutineScope()
                var previousDestination by remember { mutableStateOf(uiState.selectedDestination) }
                var previousHeaderWasBlurred by remember { mutableStateOf(false) }
                val destinationChanged = previousDestination != uiState.selectedDestination
                val animateHeaderChanges = !destinationChanged
                var previousStackPage by remember { mutableStateOf(currentStackPage) }
                val isForwardHeaderTransition = currentStackPage.index >= previousStackPage.index
                val showsMiniPlayer = playbackState.showsMiniPlayer()
                var isFullScreenPlayerVisible by rememberSaveable { mutableStateOf(false) }
                var isFullScreenPlayerPrewarming by remember { mutableStateOf(false) }
                val playerPrewarmScope = rememberCoroutineScope()
                var isFullScreenPlayerOpeningFromSwipe by remember { mutableStateOf(false) }
                var fullScreenPlayerDragProgress by remember { mutableFloatStateOf(0f) }
                var isFullScreenPlayerDragging by remember { mutableStateOf(false) }
                var miniPlayerBounds by remember { mutableStateOf(MiniPlayerTransitionBounds()) }
                var fullScreenExpansionProgress by remember { mutableFloatStateOf(0f) }
                var pendingFullScreenPlayerAction by remember { mutableStateOf<(() -> Unit)?>(null) }
                var trackContextSheet by remember { mutableStateOf<TrackContextBottomSheetRequest?>(null) }
                var trackContextSheetFromPlayer by remember { mutableStateOf(false) }
                val persistedHiddenIds by com.exodidio.tune.sync.AndroidSyncRuntime.syncStore.hiddenIds
                    .collectAsStateWithLifecycle(initialValue = emptySet())
                var pendingRemovedTrackIds by remember { mutableStateOf(emptySet<String>()) }
                val removedTrackIds = persistedHiddenIds + pendingRemovedTrackIds
                var equalizerProfileSheet by remember { mutableStateOf<EqualizerProfileSheet?>(null) }
                var isNavigationCompact by remember { mutableStateOf(false) }
                val navigationScrollAccumulator = remember { NavigationChromeScrollAccumulator() }
                val navigationScrollThresholdPx = with(LocalDensity.current) { 8.dp.toPx() }
                fun setFullScreenPlayerVisible(visible: Boolean) {
                    if (isFullScreenPlayerVisible == visible) return
                    isFullScreenPlayerVisible = visible
                    onFullScreenPlayerVisibilityChanged(visible)
                }
                fun openPlayerWithPrewarm() {
                    if (isFullScreenPlayerVisible || isFullScreenPlayerPrewarming) return
                    isFullScreenPlayerPrewarming = true
                    playerPrewarmScope.launch {
                        awaitFrame()
                        isFullScreenPlayerPrewarming = false
                        setFullScreenPlayerVisible(true)
                    }
                }
                fun closeFullScreenPlayerThen(action: () -> Unit) {
                    if (!isFullScreenPlayerVisible) {
                        action()
                        return
                    }
                    pendingFullScreenPlayerAction = action
                    setFullScreenPlayerVisible(false)
                    isFullScreenPlayerOpeningFromSwipe = false
                    isFullScreenPlayerDragging = false
                    fullScreenPlayerDragProgress = 0f
                }
                LaunchedEffect(restoreFullScreenPlayerNonce) {
                    if (restoreFullScreenPlayerNonce > 0 && showsMiniPlayer) {
                        pendingFullScreenPlayerAction = null
                        isFullScreenPlayerOpeningFromSwipe = false
                        setFullScreenPlayerVisible(true)
                    }
                }
                LaunchedEffect(showsMiniPlayer) {
                    if (!showsMiniPlayer) {
                        isNavigationCompact = false
                        navigationScrollAccumulator.reset()
                        setFullScreenPlayerVisible(false)
                        isFullScreenPlayerOpeningFromSwipe = false
                        isFullScreenPlayerDragging = false
                        fullScreenPlayerDragProgress = 0f
                        fullScreenExpansionProgress = 0f
                    }
                }
                val mergeBottomBars = uiState.mergeBottomBars
                val separatePlayerPadding = if (!isBatchChromeActive && !mergeBottomBars && showsMiniPlayer) {
                    MiniPlayerHeight + MiniPlayerNavigationGap
                } else {
                    0.dp
                }
                val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val chromeBottomPadding = navigationChromeBottomPadding(navBarBottomInset)
                val targetNavigationBottomPadding = FloatingNavigationHeight + chromeBottomPadding + FloatingNavigationContentGap +
                    separatePlayerPadding
                val navigationBottomPadding by animateDpAsState(
                    targetValue = targetNavigationBottomPadding,
                    animationSpec = tween(420, easing = FastOutSlowInEasing),
                    label = "navigation-bottom-padding",
                )
                val isHeroDetailPage = currentPage in setOf(
                    AppStackPage.AlbumDetails,
                    AppStackPage.PlaylistDetails,
                    AppStackPage.ArtistDetails,
                    AppStackPage.LibraryFolderDetails,
                    AppStackPage.GenreDetails,
                    AppStackPage.ComposerDetails,
                    AppStackPage.NeteasePlaylistDetails,
                    AppStackPage.NeteaseAlbumDetails,
                    AppStackPage.NeteaseArtistDetails,
                )
                val isRootTabWithoutHeaderTitle = currentPage == AppStackPage.Root &&
                    uiState.selectedDestination in setOf(
                        AppDestination.Home,
                        AppDestination.Library,
                        AppDestination.Discover,
                        AppDestination.Mine,
                        AppDestination.Search,
                    )
                val isSearchPage = currentPage == AppStackPage.LibrarySearch
                val showBack = currentPage != AppStackPage.Root ||
                    (uiState.selectedDestination == AppDestination.Settings && uiState.settingsReturnDestination != null) ||
                    (uiState.selectedDestination == AppDestination.Account && uiState.accountReturnDestination != null)
                val showSettingsButton = currentPage == AppStackPage.Root &&
                    uiState.selectedDestination != AppDestination.Settings
                val showCreatePlaylistAction = currentPage == AppStackPage.Root &&
                    uiState.selectedDestination == AppDestination.Library
                val hideRootHeader = currentPage == AppStackPage.Root &&
                    uiState.selectedDestination in setOf(
                        AppDestination.Home,
                        AppDestination.Library,
                        AppDestination.Discover,
                        AppDestination.Mine,
                        AppDestination.Search,
                    )
                val dockDestinations = remember(uiState.visibleTabs, uiState.mergeMineAndLibrary) {
                    uiState.visibleTabs
                        .distinct()
                        .filter { it in AppDestination.dockable && (!uiState.mergeMineAndLibrary || it != AppDestination.Mine) }
                        .ifEmpty {
                            AppDestination.dockable.filter { !uiState.mergeMineAndLibrary || it != AppDestination.Mine }
                        }
                }
                var mergedLibraryRootTab by rememberSaveable { mutableIntStateOf(0) }
                var mergedPlaylistsTab by rememberSaveable { mutableIntStateOf(0) }
                var mergedArtistsTab by rememberSaveable { mutableIntStateOf(1) }
                val showPlaylistAddAction = currentPage == AppStackPage.LibraryPlaylists &&
                    (!uiState.mergeMineAndLibrary || mergedPlaylistsTab == 2)
                val neteaseLoggedIn by NeteaseRepository.loggedIn.collectAsStateWithLifecycle()
                val neteaseSessionExpired by NeteaseRepository.sessionExpired.collectAsStateWithLifecycle()
                val reloginPromptNonce by NeteaseRepository.reloginPromptNonce.collectAsStateWithLifecycle()
                var sessionExpiredBannerDismissed by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(neteaseSessionExpired) {
                    sessionExpiredBannerDismissed = false
                }
                LaunchedEffect(reloginPromptNonce) {
                    if (reloginPromptNonce > 0) sessionExpiredBannerDismissed = false
                }
                val showMinePlaylistAddAction = (
                    currentPage == AppStackPage.MineCreatedPlaylists ||
                        (currentPage == AppStackPage.LibraryPlaylists && uiState.mergeMineAndLibrary && mergedPlaylistsTab == 0)
                    ) && neteaseLoggedIn
                var showCreatePlaylistSheet by rememberSaveable { mutableStateOf(false) }
                var showCreateNeteasePlaylistSheet by rememberSaveable { mutableStateOf(false) }
                var createNeteaseBusy by remember { mutableStateOf(false) }
                var createNeteaseError by remember { mutableStateOf<String?>(null) }
                var showLyricsInfoSheet by rememberSaveable { mutableStateOf(false) }
                var createPlaylistForTracks by remember { mutableStateOf<List<String>?>(null) }
                BackHandler(enabled = showBack) { onIntent(AppIntent.NavigateBack) }

                val headerMetrics by remember(currentStackPage, headerScrollController) {
                    derivedStateOf { headerScrollController.metricsFor(currentStackPage) }
                }
                SideEffect {
                    previousDestination = uiState.selectedDestination
                    previousStackPage = currentStackPage
                }
                AnchoredPopupMenuHost(
                    hazeState = hazeState,
                    dismissKey = currentStackPage,
                ) {
                    var cardInspectHostOrigin by remember { mutableStateOf(Offset.Zero) }
                    LaunchedEffect(isFullScreenPlayerVisible, cardInspectHost.enabled) {
                        if (isFullScreenPlayerVisible || !cardInspectHost.enabled) {
                            cardInspectHost.dismiss()
                        }
                    }
                    AppShell(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { cardInspectHostOrigin = it.positionInRoot() },
                        underHeaderScrim = {
                            if (menuScrim.active) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) { menuScrim.onDismiss?.invoke() },
                                )
                            }
                        },
                        content = {
                            @Composable
                            fun PageContentHost() {
                                AppDestinationContent(
                                    stackPage = currentStackPage,
                                    themeMode = uiState.themeMode,
                                    reduceTransparency = uiState.reduceTransparency,
                                    playerTheme = uiState.playerTheme,
                                    showVolumeSlider = uiState.showVolumeSlider,
                                    fullscreenArtwork = uiState.fullscreenArtwork,
                                    fullscreenLyrics = uiState.fullscreenLyrics,
                                    keepScreenOn = uiState.keepScreenOn,
                                    onKeepScreenOnChanged = { enabled -> onIntent(AppIntent.SetKeepScreenOn(enabled)) },
                                    lyricsFontLevel = uiState.lyricsFontLevel,
                                    visibleTabs = uiState.visibleTabs,
                                    onVisibleTabsChanged = { tabs -> onIntent(AppIntent.SetVisibleTabs(tabs)) },
                                    hazeState = hazeState,
                                    navigationBottomPadding = navigationBottomPadding,
                                    homeListState = homeListState,
                                    discoverListState = discoverListState,
                                    mineListState = mineListState,
                                    insightListState = insightListState,
                                    libraryListState = libraryListState,
                                    tracksListState = tracksListState,
                                    artistsListState = artistsListState,
                                    albumsListState = albumsListState,
                                    genresListState = genresListState,
                                    foldersListState = foldersListState,
                                    composersListState = composersListState,
                                    playlistsListState = playlistsListState,
                                    duplicatesListState = duplicatesListState,
                                    selectedAlbumId = uiState.selectedAlbumId,
                                    selectedPlaylistId = uiState.selectedPlaylistId,
                                    detailPageIdsByEntry = uiState.detailPageIdsByEntry,
                                    neteasePageIdsByEntry = uiState.neteasePageIdsByEntry,
                                    selectedSimilarSongId = uiState.selectedSimilarSongId,
                                    selectedArtistId = uiState.selectedArtistId,
                                    selectedFolderId = uiState.selectedFolderId,
                                    selectedGenreId = uiState.selectedGenreId,
                                    selectedComposerId = uiState.selectedComposerId,
                                    showGenres = uiState.showGenres,
                                    showComposers = uiState.showComposers,
                                    rememberTabPage = uiState.rememberTabPage,
                                    mergeBottomBars = uiState.mergeBottomBars,
                                    iconStyle = uiState.iconStyle,
                                    featuredCardStyle = uiState.featuredCardStyle,
                                    controlStyle = uiState.controlStyle,
                                    liquidGlassBlurDp = uiState.liquidGlassBlurDp,
                                    accentColor = uiState.accentColor,
                                    mergeMineAndLibrary = uiState.mergeMineAndLibrary,
                                    mergedLibraryRootTab = mergedLibraryRootTab,
                                    onMergedLibraryRootTabSelected = { mergedLibraryRootTab = it },
                                    mergedPlaylistsTab = mergedPlaylistsTab,
                                    onMergedPlaylistsTabSelected = { mergedPlaylistsTab = it },
                                    mergedArtistsTab = mergedArtistsTab,
                                    onMergedArtistsTabSelected = { mergedArtistsTab = it },
                                    artistDetailsListState = artistDetailsListState,
                                    folderDetailsListState = folderDetailsListState,
                                    genreDetailsListState = genreDetailsListState,
                                    composerDetailsListState = composerDetailsListState,
                                    onIntent = onIntent,
                                    destinations = destinations,
                                    playbackQueue = playbackQueue,
                                    onTrackPlayNext = playback.onTrackPlayNext,
                                    onTrackAddToQueue = playback.onTrackAddToQueue,
                                    onTrackFavoriteToggle = playback.onFavoriteToggle,
                                    onTrackContextBottomSheet = { request -> trackContextSheet = request },
                                    removedTrackIds = removedTrackIds,
                                    onTracksRemovedFromLibrary = { ids ->
                                        val idSet = ids.toSet()
                                        if (idSet.isNotEmpty()) {
                                            pendingRemovedTrackIds = pendingRemovedTrackIds + idSet
                                            ids.forEach(playback.onQueueTrackRemoved)
                                            coroutineScope.launch {
                                                try {
                                                    com.exodidio.tune.sync.AndroidSyncRuntime.syncStore
                                                        .setHiddenBatch(ids, hide = true)
                                                } finally {
                                                    pendingRemovedTrackIds = pendingRemovedTrackIds - idSet
                                                }
                                            }
                                        }
                                    },
                                    onTracksDeletedFromDevice = { ids ->
                                        val idSet = ids.toSet()
                                        if (idSet.isNotEmpty()) {
                                            pendingRemovedTrackIds = pendingRemovedTrackIds + idSet
                                            ids.forEach(playback.onQueueTrackRemoved)
                                            coroutineScope.launch {
                                                try {
                                                    com.exodidio.tune.sync.AndroidSyncRuntime.syncStore
                                                        .removeLocalTracks(ids)
                                                } finally {
                                                    pendingRemovedTrackIds = pendingRemovedTrackIds - idSet
                                                }
                                            }
                                        }
                                    },
                                    onAlbumHeroColorChanged = { color ->
                                        val resolved = color.takeIf { it != Color.Unspecified && it != Color.Transparent }
                                        albumHeroColor = resolved
                                        if (resolved != null) library.details.onHeroColorChanged(resolved)
                                    },
                                    onEnterTerminalMode = { setTerminalMode(true) },
                                    canReturnFromAccount = uiState.accountReturnDestination != null,
                                    onContentScroll = { delta ->
                                        if (!showsMiniPlayer) return@AppDestinationContent
                                        if (navigationScrollAccumulator.update(delta, navigationScrollThresholdPx)) {
                                            isNavigationCompact = navigationScrollAccumulator.compact
                                        }
                                    },
                                    pageStateHolder = appContentStateHolder,
                                    pageEntryOwners = pageEntryOwners,
                                )
                            }
                            PageContentHost()
                            AlbumHeroHeaderGradient(
                                color = albumHeroColor,
                                visible = isHeroDetailPage && !isThemeTintedDetailPage,
                            )
                        },
                        header = {
                            AppHeaderChrome(
                                currentStackPage = currentStackPage,
                                selectedDestination = uiState.selectedDestination,
                                currentPage = currentPage,
                                previousStackPage = previousStackPage,
                                destinationChanged = destinationChanged,
                                animateHeaderChanges = animateHeaderChanges,
                                isForwardHeaderTransition = isForwardHeaderTransition,
                                isHeroDetailPage = isHeroDetailPage,
                                isRootTabWithoutHeaderTitle = isRootTabWithoutHeaderTitle,
                                isSearchPage = isSearchPage,
                                hideRootHeader = hideRootHeader,
                                showBack = showBack,
                                showSettingsButton = showSettingsButton,
                                showCreatePlaylistAction = showCreatePlaylistAction,
                                showPlaylistAddAction = showPlaylistAddAction,
                                showMinePlaylistAddAction = showMinePlaylistAddAction,
                                mergeMineAndLibrary = uiState.mergeMineAndLibrary,
                                mergedArtistsTab = mergedArtistsTab,
                                library = library,
                                pageTopBarHost = pageTopBarHost,
                                headerMetrics = headerMetrics,
                                previousHeaderWasBlurred = previousHeaderWasBlurred,
                                onPreviousHeaderWasBlurredChanged = { previousHeaderWasBlurred = it },
                                hazeState = hazeState,
                                headerControlsBackdrop = headerControlsBackdrop,
                                headerTuneColors = headerTuneColors,
                                onIntent = onIntent,
                                onShowCreatePlaylistSheet = { showCreatePlaylistSheet = true },
                                onShowCreateNeteasePlaylistSheet = {
                                    createNeteaseError = null
                                    showCreateNeteasePlaylistSheet = true
                                },
                                onOpenEqualizerMenu = { equalizerProfileSheet = EqualizerProfileSheet.Menu },
                                onShowLyricsInfoSheet = { showLyricsInfoSheet = true },
                            )
                        },
                        overlays = {
                            AppModalOverlays(
                                showCreatePlaylistSheet = showCreatePlaylistSheet,
                                createPlaylistForTracks = createPlaylistForTracks,
                                onDismissCreatePlaylist = {
                                    showCreatePlaylistSheet = false
                                    createPlaylistForTracks = null
                                },
                                library = library,
                                showCreateNeteasePlaylistSheet = showCreateNeteasePlaylistSheet,
                                createNeteaseBusy = createNeteaseBusy,
                                createNeteaseError = createNeteaseError,
                                onSetCreateNeteaseBusy = { createNeteaseBusy = it },
                                onSetCreateNeteaseError = { createNeteaseError = it },
                                onDismissCreateNeteasePlaylist = {
                                    showCreateNeteasePlaylistSheet = false
                                    createNeteaseError = null
                                },
                                showLyricsInfoSheet = showLyricsInfoSheet,
                                onDismissLyricsInfoSheet = { showLyricsInfoSheet = false },
                                equalizerProfileSheet = equalizerProfileSheet,
                                onEqualizerProfileSheetChange = { equalizerProfileSheet = it },
                                settings = settings,
                            )
                        },
                        bottom = {
                            AppBottomChrome(
                                visible = !isBatchChromeActive,
                                selectedDestination = uiState.selectedDestination,
                                visibleDestinations = dockDestinations,
                                playbackState = playbackState,
                                playbackQueue = playbackQueue,
                                hazeState = hazeState,
                                compact = showsMiniPlayer && isNavigationCompact && mergeBottomBars,
                                chromeBottomPadding = chromeBottomPadding,
                                fullScreenExpansionProgress = fullScreenExpansionProgress,
                                reduceMotion = reduceMotion,
                                onExpand = {
                                    isNavigationCompact = false
                                    navigationScrollAccumulator.reset()
                                },
                                onDestinationSelected = { destination ->
                                    if (destination == uiState.selectedDestination) {
                                        val targetList = when (destination) {
                                            AppDestination.Home -> homeListState
                                            AppDestination.Discover -> discoverListState
                                            AppDestination.Mine -> mineListState
                                            AppDestination.Insight -> insightListState
                                            AppDestination.Library -> if (currentPage == AppStackPage.Root) libraryListState else null
                                            else -> null
                                        }
                                        targetList?.let { list ->
                                            coroutineScope.launch { list.animateScrollToItem(0) }
                                        }
                                    }
                                    onIntent(AppIntent.SelectDestination(destination))
                                },
                                onPrevious = playback.onPrevious,
                                onPlayPause = playback.onPlayPause,
                                onNext = playback.onNext,
                                onMiniPlayerDismiss = {
                                    isNavigationCompact = false
                                    navigationScrollAccumulator.reset()
                                    playback.onMiniPlayerDismiss()
                                },
                                onOpenFullScreenPlayer = {
                                    isFullScreenPlayerOpeningFromSwipe = false
                                    openPlayerWithPrewarm()
                                },
                                onFullScreenPlayerDrag = { progress ->
                                    isFullScreenPlayerDragging = true
                                    fullScreenPlayerDragProgress = progress
                                },
                                onFullScreenPlayerDragEnd = { shouldOpen ->
                                    isFullScreenPlayerDragging = false
                                    fullScreenPlayerDragProgress = 0f
                                    isFullScreenPlayerOpeningFromSwipe = shouldOpen
                                    setFullScreenPlayerVisible(shouldOpen)
                                },
                                onMiniPlayerBoundsChanged = { miniPlayerBounds = it },
                                pillHost = navPillHost,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(start = 20.dp, end = 20.dp, bottom = chromeBottomPadding),
                            )
                            BatchChromeOverlay(
                                host = batchChromeHost,
                                hazeState = hazeState,
                                reduceMotion = reduceMotion,
                            )
                        },
                        topOverlays = {
                            CardInspectHostOverlay(
                                host = cardInspectHost,
                                containerOriginInRoot = cardInspectHostOrigin,
                                modifier = Modifier.fillMaxSize().zIndex(15f),
                            )
                            val currentPlayingId = when (val state = playbackState) {
                                is PlaybackState.Preparing -> state.item.trackId
                                is PlaybackState.Playing -> state.item.trackId
                                is PlaybackState.Paused -> state.item.trackId
                                else -> ""
                            }
                            val currentPlayingTrack = playback.queueTracks.firstOrNull { it.id == currentPlayingId }
                                ?: com.exodidio.tune.sync.AndroidSyncRuntime.syncStore.trackForPlayback(currentPlayingId)
                            val currentPlayingMetadata = remember(currentPlayingTrack?.metadataJson) {
                                currentPlayingTrack?.metadataObject()
                            }
                            val isCurrentFavorite = remember(currentPlayingMetadata) { isFavoriteOf(currentPlayingMetadata) }
                            val neteaseLikedIds by NeteaseRepository.likedSongIds.collectAsStateWithLifecycle()
                            val currentNeteaseSongId = remember(currentPlayingId) {
                                NeteaseRepository.songIdForTrack(currentPlayingId)
                            }
                            val isCurrentNeteaseTrack = currentNeteaseSongId != null
                            val isCurrentNeteaseLiked = currentNeteaseSongId != null && currentNeteaseSongId in neteaseLikedIds
                            CompositionLocalProvider(
                                LocalTuneColors provides baseTuneColors,
                                LocalSimilarSongsMenuActions provides com.exodidio.tune.ui.components.SimilarSongsMenuActions(
                                    available = true,
                                    isAvailable = { trackId -> NeteaseRepository.songIdForTrack(trackId) != null },
                                    onOpen = { trackId ->
                                        closeFullScreenPlayerThen {
                                            onIntent(AppIntent.OpenSimilarSongs(trackId, returnToPlayer = true))
                                        }
                                    },
                                ),
                                LocalNeteaseEntityMenuActions provides com.exodidio.tune.ui.components.NeteaseEntityMenuActions(
                                    onOpenArtist = { artistId, name ->
                                        closeFullScreenPlayerThen {
                                            onIntent(AppIntent.OpenNeteaseArtist(artistId, name, returnToPlayer = true))
                                        }
                                    },
                                    onOpenAlbum = { albumId, name, coverUrl ->
                                        closeFullScreenPlayerThen {
                                            onIntent(AppIntent.OpenNeteaseAlbum(albumId, name, coverUrl.orEmpty(), returnToPlayer = true))
                                        }
                                    },
                                ),
                            ) {
                                FullScreenPlayer(
                                    visible = isFullScreenPlayerVisible,
                                    prewarm = isFullScreenPlayerPrewarming,
                                    dragProgress = fullScreenPlayerDragProgress,
                                    isDragging = isFullScreenPlayerDragging,
                                    openingFromMiniPlayerSwipe = isFullScreenPlayerOpeningFromSwipe,
                                    playbackState = playbackState,
                                    queue = playbackQueue,
                                    queueTracks = playback.queueTracks,
                                    lyrics = playback.lyrics,
                                    lyricsLoading = playback.lyricsLoading,
                                    translationVisible = playback.translationVisible,
                                    onTranslationToggle = playback.onTranslationToggle,
                                    lyricSpringStrength = playback.lyricSpringStrength,
                                    lyricAutoFullscreen = playback.lyricAutoFullscreen,
                                    lyricFocusReturnDelayMs = playback.lyricFocusReturnDelayMs,
                                    lyricAutoFullscreenDelayMs = playback.lyricAutoFullscreenDelayMs,
                                    artworkCrossfade = playback.artworkCrossfade,
                                    blendArtworkDuringCrossfade = playback.blendArtworkDuringCrossfade,
                                    showQualityBadge = playback.showFullscreenQualityBadge,
                                    appleBackdrop = playback.appleBackdrop,
                                    dynamicBackdrop = playback.dynamicBackdrop,
                                    adaptiveTextColor = playback.adaptiveTextColor,
                                    playerTheme = uiState.playerTheme,
                                    showVolumeSlider = uiState.showVolumeSlider,
                                    fullscreenArtwork = uiState.fullscreenArtwork,
                                    fullscreenLyrics = uiState.fullscreenLyrics,
                                    lyricsFontLevel = uiState.lyricsFontLevel,
                                    volume = playback.systemVolume,
                                    onSeek = playback.onSeek,
                                    onVolumeChange = playback.onSystemVolumeChange,
                                    onPrevious = playback.onPrevious,
                                    onPlayPause = playback.onPlayPause,
                                    onNext = playback.onNext,
                                    onQueueTrackSelected = playback.onQueueTrackSelected,
                                    onQueueReordered = playback.onQueueReordered,
                                    onQueueTrackRemoved = playback.onQueueTrackRemoved,
                                    onShuffleChange = playback.onShuffleChange,
                                    onRepeatModeChange = playback.onRepeatModeChange,
                                    moodRadioEligibleTrackIds = playback.moodRadioEligibleTrackIds,
                                    onStartMoodRadio = playback.onStartMoodRadio,
                                    moodRadioActive = playback.moodRadioActive,
                                    isFavorite = isCurrentFavorite,
                                    onFavoriteToggle = playback.onFavoriteToggle,
                                    isNeteaseTrack = isCurrentNeteaseTrack,
                                    isNeteaseLiked = isCurrentNeteaseLiked,
                                    onNeteaseLikeToggle = playback.onNeteaseLikeToggle,
                                    onTrackPlayNext = playback.onTrackPlayNext,
                                    onTrackAddToQueue = playback.onTrackAddToQueue,
                                    onTrackGoToAlbum = { albumId ->
                                        closeFullScreenPlayerThen {
                                            onIntent(AppIntent.OpenAlbumDetails(albumId, returnToPlayer = true))
                                        }
                                    },
                                    onTrackGoToArtist = { artistId ->
                                        closeFullScreenPlayerThen {
                                            onIntent(AppIntent.OpenArtistDetails(artistId, returnToPlayer = true))
                                        }
                                    },
                                    onTrackContextBottomSheet = { request ->
                                        trackContextSheetFromPlayer = true
                                        trackContextSheet = request
                                    },
                                    onCloseFullscreenThen = ::closeFullScreenPlayerThen,
                                    playbackSpeed = playback.playbackSpeed,
                                    abLoopState = playback.abLoopState,
                                    sleepTimerState = playback.sleepTimerState,
                                    onPlaybackSpeedSelected = playback.onPlaybackSpeedSelected,
                                    onSetAbLoopPointA = playback.onSetAbLoopPointA,
                                    onSetAbLoopPointB = playback.onSetAbLoopPointB,
                                    onFineTuneAbLoop = playback.onFineTuneAbLoop,
                                    onClearAbLoop = playback.onClearAbLoop,
                                    onDeduplicateQueue = playback.onDeduplicateQueue,
                                    onSleepTimerMinutes = playback.onSleepTimerMinutes,
                                    onSleepTimerAfterTrack = playback.onSleepTimerAfterTrack,
                                    onCancelSleepTimer = playback.onCancelSleepTimer,
                                    onExportLrc = playback.onExportLrc,
                                    funFeatures = playback.funFeatures,
                                    currentTrackPlayCount = playback.currentTrackPlayCount,
                                    onCassetteScrubChange = playback.onCassetteScrubChange,
                                    onOpenMediaOutputSwitcher = playback.onOpenMediaOutputSwitcher,
                                    onDismiss = {
                                        setFullScreenPlayerVisible(false)
                                        isFullScreenPlayerOpeningFromSwipe = false
                                    },
                                    onDismissAnimationFinished = {
                                        pendingFullScreenPlayerAction?.let { action ->
                                            pendingFullScreenPlayerAction = null
                                            action()
                                        }
                                    },
                                    miniPlayerBounds = miniPlayerBounds,
                                    onExpansionProgressChanged = { fullScreenExpansionProgress = it },
                                    hazeState = hazeState,
                                )
                            }
                            val showSessionExpiredBanner = neteaseLoggedIn &&
                                neteaseSessionExpired &&
                                !sessionExpiredBannerDismissed &&
                                !isBatchChromeActive &&
                                uiState.selectedDestination != AppDestination.Account &&
                                uiState.selectedDestination != AppDestination.Settings &&
                                (!isFullScreenPlayerVisible || isCurrentNeteaseTrack)
                            NeteaseSessionExpiredBannerOverlay(
                                visible = showSessionExpiredBanner,
                                reduceMotion = reduceMotion,
                                reduceTransparency = uiState.reduceTransparency,
                                isFullScreenPlayerVisible = isFullScreenPlayerVisible,
                                hazeState = hazeState,
                                onRelogin = {
                                    closeFullScreenPlayerThen {
                                        onIntent(AppIntent.OpenAccount)
                                    }
                                },
                                onDismiss = { sessionExpiredBannerDismissed = true },
                            )
                            AppTrackContextSheetHost(
                                request = trackContextSheet,
                                fromPlayer = trackContextSheetFromPlayer,
                                playback = playback,
                                library = library,
                                onDismiss = {
                                    trackContextSheet = null
                                    trackContextSheetFromPlayer = false
                                },
                                onCreatePlaylistForTracks = { trackIds ->
                                    trackContextSheet = null
                                    createPlaylistForTracks = trackIds
                                    showCreatePlaylistSheet = true
                                },
                                closeFullScreenPlayerThen = ::closeFullScreenPlayerThen,
                                onIntent = onIntent,
                            )
                        },
                    )
                }
                BackHandler(enabled = isFullScreenPlayerVisible) {
                    setFullScreenPlayerVisible(false)
                    isFullScreenPlayerOpeningFromSwipe = false
                }
            }
        }
    }
}
