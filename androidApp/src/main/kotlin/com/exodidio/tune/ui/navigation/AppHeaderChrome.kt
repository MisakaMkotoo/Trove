package com.exodidio.tune.ui.navigation

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.exodidio.tune.AppDestination
import com.exodidio.tune.AppIntent
import com.exodidio.tune.AppStackPage
import com.exodidio.tune.LibraryDestinationModel
import com.exodidio.tune.R
import com.exodidio.tune.StackPageEntry
import com.exodidio.tune.shouldShowHeaderBlur
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.ContextActionMenuEntry
import com.exodidio.tune.ui.components.HeaderActionEndPaddingDp
import com.exodidio.tune.ui.components.HeaderActionTopPaddingDp
import com.exodidio.tune.ui.components.HeaderScrollMetrics
import com.exodidio.tune.ui.components.LibrarySortMenu
import com.exodidio.tune.ui.components.LibrarySortOption
import com.exodidio.tune.ui.components.LocalTuneBackdrop
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.PageTopBarHostState
import com.exodidio.tune.ui.components.StackPageHeader
import com.exodidio.tune.ui.components.TuneGlassBackButton
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TuneTopBarActionCluster
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.headerClusterReservedWidthDp
import com.exodidio.tune.ui.components.hasNoActions
import com.exodidio.tune.ui.screens.AlbumSortOption
import com.exodidio.tune.ui.screens.ArtistSortOption
import com.exodidio.tune.ui.screens.ComposerSortOption
import com.exodidio.tune.ui.screens.FolderSortOption
import com.exodidio.tune.ui.screens.GenreSortOption
import com.exodidio.tune.ui.screens.TrackSortOption
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneColors
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.chrisbanes.haze.HazeState

/**
 * 顶栏 chrome 的独立组合边界：读取 pageTopBarHost / headerMetrics 时只失效自身，不波及页面主体。
 */
@Composable
internal fun BoxScope.AppHeaderChrome(
    currentStackPage: StackPageEntry,
    selectedDestination: AppDestination,
    currentPage: AppStackPage,
    previousStackPage: StackPageEntry,
    destinationChanged: Boolean,
    animateHeaderChanges: Boolean,
    isForwardHeaderTransition: Boolean,
    isHeroDetailPage: Boolean,
    isRootTabWithoutHeaderTitle: Boolean,
    isSearchPage: Boolean,
    hideRootHeader: Boolean,
    showBack: Boolean,
    showSettingsButton: Boolean,
    showCreatePlaylistAction: Boolean,
    showPlaylistAddAction: Boolean,
    showMinePlaylistAddAction: Boolean,
    mergeMineAndLibrary: Boolean,
    mergedArtistsTab: Int,
    library: LibraryDestinationModel,
    pageTopBarHost: PageTopBarHostState,
    headerMetrics: HeaderScrollMetrics,
    previousHeaderWasBlurred: Boolean,
    onPreviousHeaderWasBlurredChanged: (Boolean) -> Unit,
    hazeState: HazeState?,
    headerControlsBackdrop: LayerBackdrop?,
    headerTuneColors: TuneColors,
    onIntent: (AppIntent) -> Unit,
    onShowCreatePlaylistSheet: () -> Unit,
    onShowCreateNeteasePlaylistSheet: () -> Unit,
    onOpenEqualizerMenu: () -> Unit,
    onShowLyricsInfoSheet: () -> Unit,
) {
    val tracksUiState = library.tracks.state
    val artistsUiState = library.artists.state
    val albumsUiState = library.albums.state
    val foldersUiState = library.folders.state
    val genresUiState = library.genres.state
    val composersUiState = library.composers.state
    val topBarOverride = pageTopBarHost.overrideFor(currentStackPage)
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
        stringResource(currentPage.titleRes(selectedDestination))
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
    SideEffect { onPreviousHeaderWasBlurredChanged(isContentScrolled) }
    val fallbackTopBarActionsSpec = when {
        hideRootHeader -> {
            val auxActions = buildList {
                when (selectedDestination) {
                    AppDestination.Library -> {
                        if (mergeMineAndLibrary) {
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
                                onClick = onShowCreatePlaylistSheet,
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
                        onClick = onShowCreatePlaylistSheet,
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
                    onClick = onShowCreatePlaylistSheet,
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
                onClick = onShowCreateNeteasePlaylistSheet,
            ),
        )
        currentPage == AppStackPage.SettingsEqualizer -> TuneTopBarActionsSpec(
            primaryAction = TuneHeaderActionItem(
                id = "equalizer-profile-menu",
                symbol = MaterialSymbols.MoreVert,
                label = stringResource(R.string.equalizer_profile_menu),
                onClick = onOpenEqualizerMenu,
            ),
        )
        currentPage == AppStackPage.SettingsLyrics -> TuneTopBarActionsSpec(
            primaryAction = TuneHeaderActionItem(
                id = "lyrics-info",
                symbol = MaterialSymbols.Info,
                label = stringResource(R.string.lyrics_info_action),
                onClick = onShowLyricsInfoSheet,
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
        currentPage == AppStackPage.LibraryArtists && (!mergeMineAndLibrary || mergedArtistsTab == 1) -> TuneTopBarActionsSpec(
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
    val reservedActionWidth = headerClusterReservedWidthDp(topBarActionsSpec).dp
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
            titleStackKey = "${selectedDestination.name}:${currentPage.name}",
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
                spec = topBarActionsSpec,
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
