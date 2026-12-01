package com.exodidio.tune

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.netease.NeteaseRepository
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import java.time.LocalTime
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import com.exodidio.tune.ui.components.TuneDialog
import com.exodidio.tune.ui.components.TuneBottomSheet
import com.exodidio.tune.ui.components.TunePillButtonVariant
import com.exodidio.tune.ui.components.AnchoredPopupMenuHost
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.ContextActionMenuEntry
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.tuneLiquidGlassBackground
import com.exodidio.tune.ui.components.StackPageHeader
import com.exodidio.tune.ui.components.TuneGlassBackButton
import com.exodidio.tune.ui.components.LocalPageHeaderScrollController
import com.exodidio.tune.ui.components.LocalPageTopBarHost
import com.exodidio.tune.ui.components.PageHeaderScrollController
import com.exodidio.tune.ui.components.PageTopBarHostState
import com.exodidio.tune.ui.components.LibrarySortMenu
import com.exodidio.tune.ui.components.LibrarySortOption
import com.exodidio.tune.ui.components.HeaderActionEndPaddingDp
import com.exodidio.tune.ui.components.HeaderActionTopPaddingDp
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TuneTopBarActionCluster
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.hasNoActions
import com.exodidio.tune.ui.components.headerClusterReservedWidthDp
import com.exodidio.tune.ui.navigation.AppDestinationContent
import com.exodidio.tune.ui.navigation.LocalPageEntryOwners
import com.exodidio.tune.ui.navigation.PageEntryOwners
import com.exodidio.tune.ui.navigation.CompactNavigationHeight
import com.exodidio.tune.ui.navigation.ContentScrollDirection
import com.exodidio.tune.ui.navigation.FloatingNavigationContentGap
import com.exodidio.tune.ui.navigation.FloatingNavigationHeight
import com.exodidio.tune.ui.navigation.FullScreenPlayer
import com.exodidio.tune.ui.navigation.MiniPlayerHeight
import com.exodidio.tune.ui.navigation.MiniPlayerNavigationGap
import com.exodidio.tune.ui.navigation.NavigationChrome
import com.exodidio.tune.ui.navigation.NavigationChromeScrollAccumulator
import com.exodidio.tune.ui.navigation.navigationChromeBottomPadding
import com.exodidio.tune.ui.navigation.showsMiniPlayer
import com.exodidio.tune.ui.navigation.titleRes
import com.exodidio.tune.sync.metadataObject
import com.exodidio.tune.ui.screens.ArtistSortOption
import com.exodidio.tune.ui.screens.AlbumSortOption
import com.exodidio.tune.ui.screens.FolderSortOption
import com.exodidio.tune.ui.screens.GenreSortOption
import com.exodidio.tune.ui.screens.ComposerSortOption
import com.exodidio.tune.ui.screens.TrackSortOption
import com.exodidio.tune.ui.screens.isFavoriteOf
import com.exodidio.tune.ui.screens.CreatePlaylistBottomSheet
import com.exodidio.tune.ui.screens.CreateEqualizerProfileBottomSheet
import com.exodidio.tune.ui.screens.EqualizerProfileMenuBottomSheet
import com.exodidio.tune.ui.components.TrackContextBottomSheet
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.theme.TuneTheme
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneColors
import com.exodidio.tune.ui.theme.adaptiveTuneColors
import com.exodidio.tune.ui.theme.rememberAnimatedTuneColors
import android.app.ActivityManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import com.exodidio.tune.ui.components.BatchChromeHostState
import com.exodidio.tune.ui.components.BatchChromeOverlay
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalControlStyle
import com.exodidio.tune.ui.components.LocalIconStyle
import com.exodidio.tune.ui.components.LocalLiquidGlassBlurDp
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.LocalTuneBackdrop
import com.exodidio.tune.ui.screens.NeteasePlaylistEditorBottomSheet
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.settings.ControlStyle
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

private enum class EqualizerProfileSheet { Menu, Create, DeleteConfirmation }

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
    val playlistsUiState = library.playlists.state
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
    if (isTerminalMode) {
        BackHandler {
            setTerminalMode(false)
        }
        com.exodidio.tune.ui.navigation.TerminalPlayerScreen(
            playback = playback,
            onExitTerminalMode = { setTerminalMode(false) },
        )
        return
    }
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
        // 歌单与专辑详情页的局部染色已下沉到 PlaylistTintedContainer；根级只保留顶部标题栏的颜色适配，避免重整棵树。
        val isThemeTintedDetailPage = currentPage == AppStackPage.AlbumDetails ||
            currentPage == AppStackPage.PlaylistDetails ||
            currentPage == AppStackPage.NeteasePlaylistDetails
        val playlistTint = if (isThemeTintedDetailPage) {
            albumHeroColor
        } else {
            null
        }
        val targetHeaderTuneColors = remember(baseTuneColors, playlistTint) {
            adaptiveTuneColors(baseTuneColors, playlistTint)
        }
        val headerTuneColors = rememberAnimatedTuneColors(
            target = targetHeaderTuneColors,
            animate = !reduceMotion,
            durationMillis = 220,
        )
        val batchChromeHost = remember { BatchChromeHostState() }
        val cardInspectHost = remember { com.exodidio.tune.ui.navigation.CardInspectHostState() }
        cardInspectHost.enabled = destinations.settings.funFeatures.cardInspectPreview
        LaunchedEffect(currentStackPage) {
            batchChromeHost.dismissAll()
            cardInspectHost.dismiss()
            // 换页时清掉上一页的封面取色，避免新页面（含同页型跳转如歌单->在线专辑）套用旧色。
            albumHeroColor = null
        }
        val isBatchChromeActive = batchChromeHost.isActive
        val rootBackdrop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) rememberLayerBackdrop() else null
        val activeBackdrop = if (uiState.controlStyle == ControlStyle.LiquidGlass && !reduceMotion) rootBackdrop else null
        // 顶栏与顶栏按钮共用页面级 backdrop，不再单独捕获顶栏条带。
        val headerControlsBackdrop = activeBackdrop
        val headerScrollController = remember { PageHeaderScrollController() }
        val pageTopBarHost = remember { PageTopBarHostState() }
        val menuScrim = remember { com.exodidio.tune.ui.navigation.MenuScrimState() }
        // 底栏滑块动画状态：App 持有，底栏组合重建不丢动画。
        val densityForPill = LocalDensity.current
        val navPillScope = rememberCoroutineScope()
        val navPillHost = remember(densityForPill, reduceMotion, navPillScope) {
            com.exodidio.tune.ui.navigation.NavPillMotionHost(densityForPill, reduceMotion, navPillScope)
        }
        // 页面条目 owner（独立 ViewModelStore/Lifecycle/SavedState），方案 C 基础设施。
        val pageEntryOwners = remember { PageEntryOwners() }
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
        // 页面内容可能因运行时把子树重建而丢 remember；用 holder 让页面 rememberSaveable 状态可恢复。
        val appContentStateHolder = rememberSaveableStateHolder()
        CompositionLocalProvider(
            LocalTuneColors provides baseTuneColors,
            com.exodidio.tune.ui.components.LocalGlassAppearanceColor provides baseTuneColors.background,
            LocalIconStyle provides uiState.iconStyle,
            com.exodidio.tune.ui.components.LocalFeaturedCardStyle provides uiState.featuredCardStyle,
            LocalControlStyle provides uiState.controlStyle,
            LocalLiquidGlassBlurDp provides uiState.liquidGlassBlurDp,
            LocalPageHeaderScrollController provides headerScrollController,
            LocalPageTopBarHost provides pageTopBarHost,
            com.exodidio.tune.ui.navigation.LocalMenuScrim provides menuScrim,
            LocalPageEntryOwners provides pageEntryOwners,
            LocalTuneBackdrop provides activeBackdrop,
            LocalBatchChromeHost provides batchChromeHost,
            com.exodidio.tune.ui.navigation.LocalCardInspectHost provides cardInspectHost,
            com.exodidio.tune.ui.components.LocalMoodRadioMenuActions provides com.exodidio.tune.ui.components.MoodRadioMenuActions(
                playback.moodRadioEligibleTrackIds, playback.onStartMoodRadio,
            ),
            com.exodidio.tune.ui.components.LocalSimilarSongsMenuActions provides
                com.exodidio.tune.ui.components.SimilarSongsMenuActions(
                    available = true,
                    isAvailable = { trackId -> com.exodidio.tune.netease.NeteaseRepository.songIdForTrack(trackId) != null },
                    onOpen = { trackId -> onIntent(AppIntent.OpenSimilarSongs(trackId)) },
                ),
            LocalReduceMotion provides reduceMotion,
            com.exodidio.tune.ui.components.LocalNeteaseEntityMenuActions provides
                com.exodidio.tune.ui.components.NeteaseEntityMenuActions(
                    onOpenArtist = { artistId, name -> onIntent(AppIntent.OpenNeteaseArtist(artistId, name)) },
                    onOpenAlbum = { albumId, name, coverUrl ->
                        onIntent(AppIntent.OpenNeteaseAlbum(albumId, name, coverUrl.orEmpty()))
                    },
                ),
            com.exodidio.tune.ui.components.LocalLyricsMenuActions provides playback.lyricsMenu,
        ) {
        val hazeState = if (uiState.reduceTransparency) null else rememberHazeState()
        val homeListState = remember(uiState.pageStateGenerationFor(AppDestination.Home, AppStackPage.Root)) { LazyListState() }
        val discoverListState = remember(uiState.pageStateGenerationFor(AppDestination.Discover, AppStackPage.Root)) { LazyListState() }
        val mineListState = remember(uiState.pageStateGenerationFor(AppDestination.Mine, AppStackPage.Root)) { LazyListState() }
        val insightListState = remember(uiState.pageStateGenerationFor(AppDestination.Insight, AppStackPage.Root)) { LazyListState() }
        val libraryListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.Root)) { LazyListState() }
        val tracksListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryTracks), tracksUiState.sortOption, tracksUiState.sortOrder) {
            LazyListState()
        }
        val artistsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryArtists), artistsUiState.sortOption, artistsUiState.sortOrder) {
            LazyListState()
        }
        val albumsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryAlbums), albumsUiState.sortOption, albumsUiState.sortOrder, albumsUiState.layoutMode) {
            LazyListState()
        }
        val artistDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ArtistDetails), uiState.selectedArtistId) { LazyListState() }
        val folderDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolderDetails), uiState.selectedFolderId) { LazyListState() }
        val genreDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.GenreDetails), uiState.selectedGenreId) { LazyListState() }
        val composerDetailsListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.ComposerDetails), uiState.selectedComposerId) { LazyListState() }
        val foldersListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryFolders), foldersUiState.sortOption, foldersUiState.sortOrder) {
            LazyListState()
        }
        val genresListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryGenres), genresUiState.sortOption, genresUiState.sortOrder) {
            LazyListState()
        }
        val composersListState = remember(uiState.pageStateGenerationFor(AppDestination.Library, AppStackPage.LibraryComposers), composersUiState.sortOption, composersUiState.sortOrder) {
            LazyListState()
        }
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
        // 打开前先以不可见状态组合/布局一帧播放页，把首帧建树成本挪出展开动画。
        var isFullScreenPlayerPrewarming by remember { mutableStateOf(false) }
        val playerPrewarmScope = rememberCoroutineScope()
        var isFullScreenPlayerOpeningFromSwipe by remember { mutableStateOf(false) }
        var fullScreenPlayerDragProgress by remember { mutableFloatStateOf(0f) }
        var isFullScreenPlayerDragging by remember { mutableStateOf(false) }
        var miniPlayerBounds by remember { mutableStateOf(com.exodidio.tune.ui.navigation.MiniPlayerTransitionBounds()) }
        var fullScreenExpansionProgress by remember { mutableFloatStateOf(0f) }
        var pendingFullScreenPlayerAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        var trackContextSheet by remember { mutableStateOf<TrackContextBottomSheetRequest?>(null) }
        var trackContextSheetFromPlayer by remember { mutableStateOf(false) }
        // F1: hoisted library-removal set. No per-track delete/hide mutation exists
        // in the store (library is scan-replaced), so keep-best losers + confirmed
        // device-deletes accumulate here and are filtered out of every library
        // surface + the playback queue in AppDestinationContent. Entries only,
        // never files (delete-from-device files go through MediaStore consent).
        // In-memory only by design (plain `remember`, not persisted): a library
        // rescan/scan-replace rebuilds the store from disk and removed copies
        // reappear — files were never deleted. Dismissed duplicate groups behave
        // the same way. Deliberate, and surfaced to the user via
        // `duplicates_rescan_note`; not an accident.
        var removedTrackIds by remember { mutableStateOf(emptySet<String>()) }
        var equalizerProfileSheet by remember { mutableStateOf<EqualizerProfileSheet?>(null) }
        var isNavigationCompact by remember { mutableStateOf(false) }
        val navigationScrollAccumulator = remember { NavigationChromeScrollAccumulator() }
        val navigationScrollThresholdPx = with(LocalDensity.current) { 8.dp.toPx() }
        fun setFullScreenPlayerVisible(visible: Boolean) {
            if (isFullScreenPlayerVisible == visible) return
            isFullScreenPlayerVisible = visible
            // System-bar content must be updated in the same user interaction as
            // the panel. Deferring this callback to LaunchedEffect can leave it
            // stale until an unrelated playback-state recomposition occurs.
            onFullScreenPlayerVisibilityChanged(visible)
        }
        fun openPlayerWithPrewarm() {
            if (isFullScreenPlayerVisible || isFullScreenPlayerPrewarming) return
            isFullScreenPlayerPrewarming = true
            playerPrewarmScope.launch {
                // 等这一帧（不可见）完成组合与布局，再开始原有展开动画。
                kotlinx.coroutines.android.awaitFrame()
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
                // Keep the chrome geometry while destinations and pages change.
                // Playback ending is the only transition that invalidates a
                // compact mini-player layout.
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
        val showCompactChrome = showsMiniPlayer && isNavigationCompact && mergeBottomBars
        val navigationChromeHeight = when {
            showCompactChrome -> CompactNavigationHeight
            showsMiniPlayer -> FloatingNavigationHeight + MiniPlayerHeight + MiniPlayerNavigationGap
            else -> FloatingNavigationHeight
        }
        // 合并开启时底部留白只算固定底栏（音乐条可收起，避免滚动回弹）；
        // 关闭合并后音乐条始终单独显示，留白必须把它算进去，否则内容会被挡住。
        // 批量多选模式时底栏和音乐条会淡出，底部操作栏占一个底栏高度。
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
        // 首页/资料库/新发现/我的/搜索 一级页不要顶栏，只保留右上角悬浮按钮；二级页保留顶栏。
        val hideRootHeader = currentPage == AppStackPage.Root &&
            uiState.selectedDestination in setOf(
                AppDestination.Home,
                AppDestination.Library,
                AppDestination.Discover,
                AppDestination.Mine,
                AppDestination.Search,
            )
        // 底栏标签：只允许可停靠的目的地，并保留用户调整后的顺序；合并模式下隐藏“我的”。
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
            com.exodidio.tune.ui.navigation.AppShell(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { cardInspectHostOrigin = it.positionInRoot() },
                underHeaderScrim = {
                    if (menuScrim.active) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = null,
                                ) { menuScrim.onDismiss?.invoke() },
                        )
                    }
                },
                content = {
            // 页面宿主：零参数局部组合，参数/状态的读取只在本作用域内失效；
            // App 根重组时该调用可被整体跳过，页面子树不受 chrome 更新波及。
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
                onTracksRemovedFromLibrary = { ids -> removedTrackIds = removedTrackIds + ids.toSet() },
                onAlbumHeroColorChanged = { color ->
                    val resolved = color.takeIf { it != Color.Unspecified && it != Color.Transparent }
                    albumHeroColor = resolved
                    if (resolved != null) {
                        library.details.onHeroColorChanged(resolved)
                    }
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
            // 顶栏自成组合作用域：pageTopBarHost / headerMetrics 的读取只失效这里，
            // 不再让 App 根作用域因顶栏状态变化而重组（进而波及页面子树）。
            @Composable
            fun AppHeaderChrome() {
                val topBarOverride = pageTopBarHost.overrideFor(currentStackPage)
                // 二级页的“设置”按钮与主页一致：先展开菜单（设置 / 账户），而不是直接进设置。
                val stackSettingsLabel = stringResource(R.string.destination_settings)
                val stackAccountLabel = stringResource(R.string.account_title)
                val stackSettingsMenu = TuneHeaderPrimaryMenuSpec(
                    key = "stack-settings-menu",
                    width = 220.dp,
                    offset = DpOffset(x = (-8).dp, y = 8.dp),
                    shape = RoundedCornerShape(28.dp),
                ) { dismiss ->
                    ContextActionMenu(
                        entries = listOf(
                            ContextActionMenuEntry.Action(
                                label = stackSettingsLabel,
                                symbol = MaterialSymbols.Settings,
                            ) {
                                dismiss()
                                onIntent(AppIntent.OpenSettings)
                            },
                            ContextActionMenuEntry.Action(
                                label = stackAccountLabel,
                                symbol = MaterialSymbols.Person,
                            ) {
                                dismiss()
                                onIntent(AppIntent.OpenAccount)
                            },
                        ),
                    )
                }
                val pageTitle = topBarOverride?.title ?: if (isHeroDetailPage || isRootTabWithoutHeaderTitle) {
                    ""
                } else {
                    stringResource(currentPage.titleRes(uiState.selectedDestination))
                }
                val showInlineHeaderTitle = pageTitle.isNotBlank() && (
                    topBarOverride?.title != null || isSearchPage || headerMetrics.isTitleCollapsed
                )
                val isContentScrolled = headerMetrics.isScrolled
                val showHeaderBlur = shouldShowHeaderBlur(
                    isContentScrolled = isContentScrolled,
                    destinationChanged = destinationChanged,
                    previousHeaderWasBlurred = previousHeaderWasBlurred,
                )
                SideEffect { previousHeaderWasBlurred = isContentScrolled }
                val fallbackTopBarActionsSpec = when {
                hideRootHeader -> {
                    val auxActions = buildList {
                        when (uiState.selectedDestination) {
                            AppDestination.Library -> {
                                if (uiState.mergeMineAndLibrary) {
                                    add(
                                        TuneHeaderActionItem(
                                            id = "root-downloads",
                                            symbol = MaterialSymbols.ArrowDownward,
                                            label = stringResource(R.string.mine_downloads_title),
                                            onClick = { onIntent(AppIntent.OpenPageHere(AppStackPage.MineDownloads)) },
                                        ),
                                    )
                                }
                                add(
                                    TuneHeaderActionItem(
                                        id = "root-create-playlist",
                                        symbol = MaterialSymbols.PlaylistAdd,
                                        label = stringResource(R.string.playlist_create),
                                        onClick = { showCreatePlaylistSheet = true },
                                    ),
                                )
                            }
                            AppDestination.Mine -> {
                                add(
                                    TuneHeaderActionItem(
                                        id = "root-downloads",
                                        symbol = MaterialSymbols.ArrowDownward,
                                        label = stringResource(R.string.mine_downloads_title),
                                        onClick = { onIntent(AppIntent.OpenPageHere(AppStackPage.MineDownloads)) },
                                    ),
                                )
                            }
                            else -> Unit
                        }
                    }
                    val settingsLabel = stringResource(R.string.destination_settings)
                    val accountLabel = stringResource(R.string.account_title)
                    TuneTopBarActionsSpec(
                        capsuleActions = auxActions,
                        primaryAction = TuneHeaderActionItem(
                            id = "root-settings-menu",
                            symbol = MaterialSymbols.Settings,
                            label = settingsLabel,
                            onClick = {},
                        ),
                        primaryMenu = TuneHeaderPrimaryMenuSpec(
                            key = "root-settings-menu",
                            width = 220.dp,
                            offset = DpOffset(x = (-8).dp, y = 8.dp),
                            shape = RoundedCornerShape(28.dp),
                        ) { dismiss ->
                            ContextActionMenu(
                                entries = listOf(
                                    ContextActionMenuEntry.Action(
                                        label = settingsLabel,
                                        symbol = MaterialSymbols.Settings,
                                    ) {
                                        dismiss()
                                        onIntent(AppIntent.OpenSettings)
                                    },
                                    ContextActionMenuEntry.Action(
                                        label = accountLabel,
                                        symbol = MaterialSymbols.Person,
                                    ) {
                                        dismiss()
                                        onIntent(AppIntent.OpenAccount)
                                    },
                                ),
                            )
                        },
                    )
                }
                showSettingsButton -> TuneTopBarActionsSpec(
                    capsuleActions = if (showCreatePlaylistAction) {
                        listOf(
                            TuneHeaderActionItem(
                                id = "stack-create-playlist",
                                symbol = MaterialSymbols.PlaylistAdd,
                                label = stringResource(R.string.playlist_create),
                                onClick = { showCreatePlaylistSheet = true },
                            ),
                        )
                    } else {
                        emptyList()
                    },
                    primaryAction = TuneHeaderActionItem(
                        id = "stack-settings",
                        symbol = MaterialSymbols.Settings,
                        label = stringResource(R.string.destination_settings),
                        menu = stackSettingsMenu,
                        onClick = {},
                    ),
                    primaryMenu = stackSettingsMenu,
                )
                showPlaylistAddAction -> TuneTopBarActionsSpec(
                    capsuleActions = listOf(
                        TuneHeaderActionItem(
                            id = "playlists-create",
                            symbol = MaterialSymbols.Add,
                            label = stringResource(R.string.playlist_create),
                            onClick = { showCreatePlaylistSheet = true },
                        ),
                        TuneHeaderActionItem(
                            id = "playlists-import",
                            symbol = MaterialSymbols.FileImport,
                            label = stringResource(R.string.playlist_import_m3u),
                            onClick = { onIntent(AppIntent.ImportM3u) },
                        ),
                    ),
                )
                showMinePlaylistAddAction -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "netease-playlist-add",
                        symbol = MaterialSymbols.Add,
                        label = stringResource(R.string.netease_create_playlist_action),
                        onClick = {
                            createNeteaseError = null
                            showCreateNeteasePlaylistSheet = true
                        },
                    ),
                )
                currentPage == AppStackPage.SettingsEqualizer -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "equalizer-profile-menu",
                        symbol = MaterialSymbols.MoreVert,
                        label = stringResource(R.string.equalizer_profile_menu),
                        onClick = { equalizerProfileSheet = EqualizerProfileSheet.Menu },
                    ),
                )
                currentPage == AppStackPage.SettingsLyrics -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "lyrics-info",
                        symbol = MaterialSymbols.Info,
                        label = stringResource(R.string.lyrics_info_action),
                        onClick = { showLyricsInfoSheet = true },
                    ),
                )
                currentPage == AppStackPage.LibraryTracks -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-tracks",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.sort_by),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-tracks",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(TrackSortOption.Name, R.string.sort_name),
                                LibrarySortOption(TrackSortOption.Artist, R.string.sort_artist),
                                LibrarySortOption(TrackSortOption.PlayCount, R.string.sort_play_count),
                                LibrarySortOption(TrackSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = tracksUiState.sortOption,
                            sortOrder = tracksUiState.sortOrder,
                            onSortOptionSelected = {
                                library.tracks.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.tracks.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = null,
                            onLayoutModeSelected = null,
                        )
                    },
                )
                currentPage == AppStackPage.LibraryArtists && (!uiState.mergeMineAndLibrary || mergedArtistsTab == 1) -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-artists",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.sort_by),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-artists",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(ArtistSortOption.Name, R.string.sort_name),
                                LibrarySortOption(ArtistSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = artistsUiState.sortOption,
                            sortOrder = artistsUiState.sortOrder,
                            onSortOptionSelected = {
                                library.artists.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.artists.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = null,
                            onLayoutModeSelected = null,
                        )
                    },
                )
                currentPage == AppStackPage.LibraryAlbums -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-albums",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.album_display_options),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-albums",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(AlbumSortOption.Name, R.string.sort_name),
                                LibrarySortOption(AlbumSortOption.Artist, R.string.sort_artist),
                                LibrarySortOption(AlbumSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = albumsUiState.sortOption,
                            sortOrder = albumsUiState.sortOrder,
                            onSortOptionSelected = {
                                library.albums.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.albums.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = albumsUiState.layoutMode,
                            onLayoutModeSelected = {
                                library.albums.onLayoutModeSelected(it)
                                dismiss()
                            },
                        )
                    },
                )
                currentPage == AppStackPage.LibraryFolders -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-folders",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.sort_by),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-folders",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(FolderSortOption.Name, R.string.sort_name),
                                LibrarySortOption(FolderSortOption.TrackCount, R.string.sort_play_count),
                                LibrarySortOption(FolderSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = foldersUiState.sortOption,
                            sortOrder = foldersUiState.sortOrder,
                            onSortOptionSelected = {
                                library.folders.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.folders.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = null,
                            onLayoutModeSelected = null,
                        )
                    },
                )
                currentPage == AppStackPage.LibraryGenres -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-genres",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.sort_by),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-genres",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(GenreSortOption.Name, R.string.sort_name),
                                LibrarySortOption(GenreSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = genresUiState.sortOption,
                            sortOrder = genresUiState.sortOrder,
                            onSortOptionSelected = {
                                library.genres.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.genres.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = null,
                            onLayoutModeSelected = null,
                        )
                    },
                )
                currentPage == AppStackPage.LibraryComposers -> TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "sort-composers",
                        symbol = MaterialSymbols.FilterList,
                        label = stringResource(R.string.sort_by),
                        onClick = {},
                    ),
                    primaryMenu = TuneHeaderPrimaryMenuSpec(
                        key = "sort-composers",
                        width = 220.dp,
                        shape = RoundedCornerShape(24.dp),
                    ) { dismiss ->
                        LibrarySortMenu(
                            options = listOf(
                                LibrarySortOption(ComposerSortOption.Name, R.string.sort_name),
                                LibrarySortOption(ComposerSortOption.DateAdded, R.string.sort_date_added),
                            ),
                            selectedOption = composersUiState.sortOption,
                            sortOrder = composersUiState.sortOrder,
                            onSortOptionSelected = {
                                library.composers.onSortOptionSelected(it)
                                dismiss()
                            },
                            onToggleSortOrder = {
                                library.composers.onToggleSortOrder()
                                dismiss()
                            },
                            layoutMode = null,
                            onLayoutModeSelected = null,
                        )
                    },
                )
                else -> TuneTopBarActionsSpec()
            }
            // 跨页面（尤其跨 Destination）时覆盖态会晚一帧才到达；这期间沿用上一组按钮，
            // 让“旧按钮 → 新按钮”能走 blur/缩放过渡，而不是先被清空再蹦出来。
            var lastTopBarActionsSpec by remember { mutableStateOf<TuneTopBarActionsSpec?>(null) }
            val resolvedTopBarActionsSpec = topBarOverride?.actionsSpec ?: fallbackTopBarActionsSpec
            val topBarActionsSpec = if (
                currentPage != AppStackPage.Root &&
                (destinationChanged || currentStackPage != previousStackPage) &&
                topBarOverride?.actionsSpec == null &&
                resolvedTopBarActionsSpec.hasNoActions() &&
                lastTopBarActionsSpec != null
            ) {
                lastTopBarActionsSpec!!
            } else {
                resolvedTopBarActionsSpec
            }
            SideEffect {
                if (!topBarActionsSpec.hasNoActions()) lastTopBarActionsSpec = topBarActionsSpec
            }
            // 歌单详情页对齐资料库布局：左边一颗胶囊放页面动作，右侧单独一颗常驻设置按钮，
            // 保证进出页面时设置按钮的身份/位置不变。
            val persistentSettingsPages = currentPage == AppStackPage.PlaylistDetails ||
                currentPage == AppStackPage.NeteasePlaylistDetails
            val mergedTopBarActionsSpec = if (
                persistentSettingsPages &&
                topBarActionsSpec.primaryAction?.id != "stack-settings"
            ) {
                val settingsLabel = stringResource(R.string.destination_settings)
                val pagePrimary = topBarActionsSpec.primaryAction
                val capsuleWithPagePrimary = if (pagePrimary != null) {
                    topBarActionsSpec.capsuleActions + pagePrimary.copy(
                        menu = pagePrimary.menu ?: topBarActionsSpec.primaryMenu,
                    )
                } else {
                    topBarActionsSpec.capsuleActions
                }
                TuneTopBarActionsSpec(
                    capsuleActions = capsuleWithPagePrimary,
                    primaryAction = TuneHeaderActionItem(
                        id = "stack-settings",
                        symbol = MaterialSymbols.Settings,
                        label = settingsLabel,
                        menu = stackSettingsMenu,
                        onClick = {},
                    ),
                    primaryMenu = stackSettingsMenu,
                )
            } else {
                topBarActionsSpec
            }
            val reservedActionWidth = headerClusterReservedWidthDp(mergedTopBarActionsSpec).dp
            CompositionLocalProvider(LocalTuneColors provides headerTuneColors) {
                StackPageHeader(
                    title = pageTitle,
                    hazeState = hazeState,
                    isContentScrolled = showHeaderBlur,
                    onBackClick = if (showBack) {
                        { onIntent(AppIntent.NavigateBack) }
                    } else {
                        null
                    },
                    hasActions = false,
                    reservedActionWidth = reservedActionWidth,
                    animateChanges = animateHeaderChanges,
                    titleStackKey = "${uiState.selectedDestination.name}:${currentPage.name}",
                    isForward = isForwardHeaderTransition,
                    showBackControl = false,
                    showTitle = showInlineHeaderTitle,
                    hasLeftControl = showBack,
                    centerTitle = true,
                    useCompactTitle = true,
                )
                CompositionLocalProvider(LocalTuneBackdrop provides headerControlsBackdrop) {
                    val headerActionGlassTint = if (isHeroDetailPage) headerTuneColors.glass.copy(alpha = 0.08f) else null
                    TuneGlassBackButton(
                        visible = showBack,
                        hazeState = hazeState,
                        glassTint = headerActionGlassTint,
                        onClick = { onIntent(AppIntent.NavigateBack) },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(start = HeaderActionEndPaddingDp.dp, top = HeaderActionTopPaddingDp.dp),
                    )
                    TuneTopBarActionCluster(
                        spec = mergedTopBarActionsSpec,
                        hazeState = hazeState,
                        glassTint = headerActionGlassTint,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(top = HeaderActionTopPaddingDp.dp, end = HeaderActionEndPaddingDp.dp),
                    )
                }
            }
            }
            AppHeaderChrome()
                },
                overlays = {
            if (showCreatePlaylistSheet) {
                CreatePlaylistBottomSheet(
                    onDismiss = { showCreatePlaylistSheet = false; createPlaylistForTracks = null },
                    onCreate = { name, artworkUri ->
                        showCreatePlaylistSheet = false
                        createPlaylistForTracks?.let { library.playlists.onCreateWithTracks(name, artworkUri, it) }
                            ?: library.playlists.onCreate(name, artworkUri)
                        createPlaylistForTracks = null
                    },
                )
            }
            if (showCreateNeteasePlaylistSheet) {
                val createdToast = stringResource(R.string.netease_playlist_created)
                val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
                val appContext = LocalContext.current
                NeteasePlaylistEditorBottomSheet(
                    isCreate = true,
                    busy = createNeteaseBusy,
                    errorMessage = createNeteaseError,
                    onDismiss = {
                        if (!createNeteaseBusy) {
                            showCreateNeteasePlaylistSheet = false
                            createNeteaseError = null
                        }
                    },
                    onSubmit = { name, description, isPrivate ->
                        if (createNeteaseBusy) return@NeteasePlaylistEditorBottomSheet
                        createNeteaseBusy = true
                        createNeteaseError = null
                        coroutineScope.launch {
                            NeteaseRepository.createNeteasePlaylist(
                                context = appContext,
                                name = name,
                                description = description,
                                privacyPrivate = isPrivate,
                            ).onSuccess {
                                createNeteaseBusy = false
                                showCreateNeteasePlaylistSheet = false
                                Toast.makeText(appContext, createdToast, Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                createNeteaseBusy = false
                                val msg = err.message.orEmpty()
                                createNeteaseError = msg
                                Toast.makeText(appContext, failedTemplate.replace("{err}", msg), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
            if (showLyricsInfoSheet) {
                TuneBottomSheet(
                    title = { Text(stringResource(R.string.lyrics_info_title)) },
                    onDismiss = { showLyricsInfoSheet = false },
                ) {
                    Text(
                        text = stringResource(R.string.lyrics_info_description),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        color = LocalTuneColors.current.textMuted,
                    )
                }
            }
            when (equalizerProfileSheet) {
                EqualizerProfileSheet.Menu -> EqualizerProfileMenuBottomSheet(
                    isDefault = settings.equalizer.selectedProfile.isDefault,
                    onDismiss = { equalizerProfileSheet = null },
                    onCreate = { equalizerProfileSheet = EqualizerProfileSheet.Create },
                    onReset = {
                        settings.onEqualizerProfileReset(settings.equalizer.presetKey)
                        equalizerProfileSheet = null
                    },
                    onDelete = { equalizerProfileSheet = EqualizerProfileSheet.DeleteConfirmation },
                )
                EqualizerProfileSheet.Create -> CreateEqualizerProfileBottomSheet(
                    onDismiss = { equalizerProfileSheet = null },
                    onCreate = { name ->
                        settings.onEqualizerProfileCreate(name)
                        equalizerProfileSheet = null
                    },
                )
                EqualizerProfileSheet.DeleteConfirmation -> TuneDialog(
                    title = stringResource(R.string.equalizer_profile_delete_title),
                    description = stringResource(R.string.equalizer_profile_delete_description),
                    dismissLabel = stringResource(R.string.cancel),
                    onDismiss = { equalizerProfileSheet = null },
                    confirmLabel = stringResource(R.string.equalizer_profile_delete),
                    onConfirm = {
                        settings.onEqualizerProfileDelete(settings.equalizer.presetKey)
                        equalizerProfileSheet = null
                    },
                    confirmVariant = TunePillButtonVariant.Destructive,
                )
                null -> Unit
            }
                },
                bottom = {
            com.exodidio.tune.ui.navigation.AppBottomChrome(
                visible = !isBatchChromeActive,
                selectedDestination = uiState.selectedDestination,
                visibleDestinations = dockDestinations,
                playbackState = playbackState,
                playbackQueue = playbackQueue,
                hazeState = hazeState,
                compact = showCompactChrome,
                chromeBottomPadding = chromeBottomPadding,
                fullScreenExpansionProgress = fullScreenExpansionProgress,
                reduceMotion = reduceMotion,
                onExpand = {
                    isNavigationCompact = false
                    navigationScrollAccumulator.reset()
                },
                onDestinationSelected = { destination ->
                    if (destination == uiState.selectedDestination) {
                        if (destination == AppDestination.Home) {
                            coroutineScope.launch {
                                homeListState.animateScrollToItem(0)
                            }
                        } else if (destination == AppDestination.Discover) {
                            coroutineScope.launch {
                                discoverListState.animateScrollToItem(0)
                            }
                        } else if (destination == AppDestination.Mine) {
                            coroutineScope.launch {
                                mineListState.animateScrollToItem(0)
                            }
                        } else if (destination == AppDestination.Insight) {
                            coroutineScope.launch {
                                insightListState.animateScrollToItem(0)
                            }
                        } else if (destination == AppDestination.Library && currentPage == AppStackPage.Root) {
                            coroutineScope.launch {
                                libraryListState.animateScrollToItem(0)
                            }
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
            com.exodidio.tune.ui.navigation.CardInspectHostOverlay(
                host = cardInspectHost,
                containerOriginInRoot = cardInspectHostOrigin,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(15f),
            )
            val currentPlayingId = when (val state = playbackState) {
                is PlaybackState.Preparing -> state.item.trackId
                is PlaybackState.Playing -> state.item.trackId
                is PlaybackState.Paused -> state.item.trackId
                else -> ""
            }
            // 队列可能包含在线流播曲目（网易云/心动模式），曲库里没有，回退到播放专用表。
            val currentPlayingTrack = playback.queueTracks.firstOrNull { it.id == currentPlayingId }
                ?: com.exodidio.tune.sync.AndroidSyncRuntime.syncStore.trackForPlayback(currentPlayingId)
            val currentPlayingMetadata = remember(currentPlayingTrack?.metadataJson) {
                currentPlayingTrack?.metadataObject()
            }
            val isCurrentFavorite = remember(currentPlayingMetadata) { isFavoriteOf(currentPlayingMetadata) }
            val neteaseLikedIds by com.exodidio.tune.netease.NeteaseRepository.likedSongIds.collectAsStateWithLifecycle()
            val currentNeteaseSongId = remember(currentPlayingId) {
                com.exodidio.tune.netease.NeteaseRepository.songIdForTrack(currentPlayingId)
            }
            val isCurrentNeteaseTrack = currentNeteaseSongId != null
            val isCurrentNeteaseLiked = currentNeteaseSongId != null && currentNeteaseSongId in neteaseLikedIds
            // 播放器主题独立于页面染色，使用进入歌单前的主题色。
            CompositionLocalProvider(
                LocalTuneColors provides baseTuneColors,
                com.exodidio.tune.ui.components.LocalSimilarSongsMenuActions provides
                    com.exodidio.tune.ui.components.SimilarSongsMenuActions(
                        available = true,
                        isAvailable = { trackId -> com.exodidio.tune.netease.NeteaseRepository.songIdForTrack(trackId) != null },
                        onOpen = { trackId ->
                            closeFullScreenPlayerThen {
                                onIntent(AppIntent.OpenSimilarSongs(trackId, returnToPlayer = true))
                            }
                        },
                    ),
                com.exodidio.tune.ui.components.LocalNeteaseEntityMenuActions provides
                    com.exodidio.tune.ui.components.NeteaseEntityMenuActions(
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
            AnimatedVisibility(
                visible = showSessionExpiredBanner,
                enter = if (reduceMotion) {
                    EnterTransition.None
                } else {
                    fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                        slideInVertically(
                            initialOffsetY = { -it / 2 },
                            animationSpec = tween(240, easing = FastOutSlowInEasing),
                        )
                },
                exit = if (reduceMotion) {
                    ExitTransition.None
                } else {
                    fadeOut(animationSpec = tween(180, easing = FastOutSlowInEasing)) +
                        slideOutVertically(
                            targetOffsetY = { -it / 2 },
                            animationSpec = tween(200, easing = FastOutSlowInEasing),
                        )
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 66.dp, start = 16.dp, end = 16.dp),
            ) {
                NeteaseSessionExpiredBanner(
                    hazeState = if (isFullScreenPlayerVisible || uiState.reduceTransparency) null else hazeState,
                    darkOverlay = isFullScreenPlayerVisible,
                    reduceTransparency = uiState.reduceTransparency,
                    onRelogin = {
                        closeFullScreenPlayerThen {
                            onIntent(AppIntent.OpenAccount)
                        }
                    },
                    onDismiss = { sessionExpiredBannerDismissed = true },
                )
            }
            trackContextSheet?.let { request ->
                TrackContextBottomSheet(
                    request = request,
                    onDismiss = {
                        trackContextSheet = null
                        trackContextSheetFromPlayer = false
                    },
                    onArtistSelected = { artist ->
                        val fromPlayer = trackContextSheetFromPlayer
                        trackContextSheet = null
                        trackContextSheetFromPlayer = false
                        val neteaseId = artist.neteaseArtistId
                        if (neteaseId != null && neteaseId > 0L) {
                            if (fromPlayer) {
                                closeFullScreenPlayerThen {
                                    onIntent(AppIntent.OpenNeteaseArtist(neteaseId, artist.name, returnToPlayer = true))
                                }
                            } else {
                                onIntent(AppIntent.OpenNeteaseArtist(neteaseId, artist.name))
                            }
                        } else {
                            if (fromPlayer) {
                                closeFullScreenPlayerThen {
                                    onIntent(AppIntent.OpenArtistDetails(artist.id, returnToPlayer = true))
                                }
                            } else {
                                onIntent(AppIntent.OpenArtistDetails(artist.id))
                            }
                        }
                    },
                    onSearchLyrics = playback.onSearchLyrics,
                    onLyricsSelected = playback.onLyricsSelected,
                    playlists = library.playlists.availablePlaylists,
                    onPlaylistMembershipChange = library.playlists.onMembershipChange,
                    onCreatePlaylistRequested = { trackIds ->
                        trackContextSheet = null
                        createPlaylistForTracks = trackIds
                        showCreatePlaylistSheet = true
                    },
                )
            }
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

@Composable
private fun NeteaseSessionExpiredBanner(
    hazeState: HazeState?,
    darkOverlay: Boolean,
    reduceTransparency: Boolean,
    onRelogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalTuneColors.current
    val shape = RoundedCornerShape(999.dp)
    val textColor = if (darkOverlay) Color.White else colors.textMain
    val mutedColor = if (darkOverlay) Color.White.copy(alpha = 0.72f) else colors.textMuted
    val borderColor = if (darkOverlay) Color.White.copy(alpha = 0.18f) else colors.borderGlass
    val surfaceModifier = if (darkOverlay) {
        Modifier
            .clip(shape)
            .background(Color(0xE81E1E22))
            .border(0.5.dp, borderColor, shape)
    } else {
        Modifier
            .clip(shape)
            .then(
                if (reduceTransparency) {
                    Modifier.background(colors.glassOpaque)
                } else {
                    Modifier.tuneLiquidGlassBackground(
                        hazeState = hazeState,
                        colors = colors,
                        shape = shape,
                        enableLens = false,
                    )
                },
            )
            .border(0.5.dp, borderColor, shape)
    }
    Row(
        modifier = surfaceModifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MaterialSymbol(
            symbol = MaterialSymbols.Info,
            contentDescription = null,
            size = 18.dp,
            tint = colors.primary,
        )
        Text(
            text = stringResource(R.string.netease_session_expired_banner),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(shape)
                .background(colors.primary)
                .clickable(role = Role.Button, onClick = onRelogin)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.netease_relogin_action),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onPrimary,
                maxLines = 1,
            )
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.netease_session_expired_later),
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            MaterialSymbol(
                symbol = MaterialSymbols.Close,
                contentDescription = stringResource(R.string.netease_session_expired_later),
                size = 16.dp,
                tint = mutedColor,
            )
        }
    }
}
