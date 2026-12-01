package com.exodidio.tune.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.exodidio.tune.R
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.components.AlbumTrackRow
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.DetailHero
import com.exodidio.tune.ui.components.HeroCard
import com.exodidio.tune.ui.components.LibraryTextFilter
import com.exodidio.tune.ui.components.LibraryTextFilterSlot
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.MultiSelectActionBar
import com.exodidio.tune.ui.components.MultiSelectCheckBadge
import com.exodidio.tune.ui.components.PageTopBarOverride
import com.exodidio.tune.ui.components.ProvidePageTopBar
import com.exodidio.tune.ui.components.buildBatchPageTopBarOverride
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.SolidThemeHeroBackdrop
import com.exodidio.tune.ui.components.TrackContextArtist
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackContextMenu
import com.exodidio.tune.ui.components.TrackContextMenuActions
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.albumContextMenuEntries
import com.exodidio.tune.ui.components.rememberArtworkDominantColor
import com.exodidio.tune.ui.components.rememberPullDownFilterState
import com.exodidio.tune.ui.components.trackInfoArtworkSize
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.PlaylistTintedContainer

private const val AlbumTrackDividerTag = "album-detail-track-divider"

internal fun filterAlbumDetailTracks(tracks: List<LibraryTrack>, query: String): List<LibraryTrack> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return tracks
    return tracks.filter { track ->
        track.title.contains(trimmed, ignoreCase = true) ||
            track.artists.contains(trimmed, ignoreCase = true)
    }
}

@Composable
internal fun AlbumDetailsContent(
    uiState: AlbumDetailsUiState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    hazeState: HazeState? = null,
    reduceTransparency: Boolean = false,
    onHeroColorChanged: (Color) -> Unit = {},
    onPlay: () -> Unit = {},
    onShuffle: () -> Unit = {},
    onTrackClick: (String) -> Unit = {},
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    onTrackPlayNext: (String) -> Unit = {},
    onTrackAddToQueue: (String) -> Unit = {},
    onTrackFavoriteToggle: (String, Boolean) -> Unit = { _, _ -> },
    onTrackArtistClick: (TrackContextArtist) -> Unit = {},
    onAlbumPlayNext: (List<String>) -> Unit = {},
    onAlbumAddToQueue: (List<String>) -> Unit = {},
    onAlbumAddToFavorites: (List<String>) -> Unit = {},
    onTrackContextBottomSheet: (TrackContextBottomSheetRequest) -> Unit = {},
) {
    val listState = rememberLazyListState()
    ReportLazyListHeaderScroll(listState = listState, hasTitle = false)
    val album = uiState.album
    if (album == null) {
        HeroCard(symbol = MaterialSymbols.Album, title = stringResource(R.string.album_details_empty_title), description = stringResource(R.string.album_details_empty_description), modifier = modifier.fillMaxSize().padding(contentPadding))
        return
    }
    val heroColor = rememberArtworkDominantColor(artworkPath = album.artworkPath)
    LaunchedEffect(heroColor) {
        heroColor?.let(onHeroColorChanged)
    }
    PlaylistTintedContainer(heroColor = heroColor) {
    val colors = LocalTuneColors.current
    val context = LocalContext.current
    var contextTrack by remember { mutableStateOf<String?>(null) }
    val pageStateViewModel: AlbumPageStateViewModel =
        viewModel(key = "album-page-state:${album.id}")
    var multiSelectMode by pageStateViewModel.multiSelectMode
    var selectedTrackIds by pageStateViewModel.selectedTrackIds
    var filterQuery by rememberSaveable(album.id) { mutableStateOf("") }
    val trimmedQuery = filterQuery.trim()
    val visibleTracks = remember(uiState.tracks, trimmedQuery) {
        filterAlbumDetailTracks(uiState.tracks, trimmedQuery)
    }
    val trackIds = remember(uiState.tracks) { uiState.tracks.map { it.id } }
    val pullDownFilterState = rememberPullDownFilterState(
        listState = listState,
        filterKey = "album-details:${album.id}",
        filterActive = trimmedQuery.isNotEmpty(),
        enabled = !multiSelectMode,
    )
    BackHandler(enabled = multiSelectMode) {
        multiSelectMode = false
        selectedTrackIds = emptySet()
    }
    val batchHost = LocalBatchChromeHost.current
    val batchId = remember(album.id) { Any() }
    val listHazeState = if (batchHost == null && hazeState != null) rememberHazeState() else null
    val latestTrackIds = rememberUpdatedState(trackIds)
    val latestTracks = rememberUpdatedState(uiState.tracks)
    val latestPlaybackQueue = rememberUpdatedState(playbackQueue)
    val latestOnPlay = rememberUpdatedState(onPlay)
    val latestOnShuffle = rememberUpdatedState(onShuffle)
    val latestOnAlbumPlayNext = rememberUpdatedState(onAlbumPlayNext)
    val latestOnAlbumAddToQueue = rememberUpdatedState(onAlbumAddToQueue)
    val latestOnAlbumAddToFavorites = rememberUpdatedState(onAlbumAddToFavorites)
    val latestOnBottomSheet = rememberUpdatedState(onTrackContextBottomSheet)
    val moreLabel = stringResource(R.string.album_row_more_options)
    val batchEnterLabel = stringResource(R.string.batch_select_enter)
    val batchTitle = stringResource(R.string.batch_select_count, selectedTrackIds.size)
    val allTracksSelected = trackIds.isNotEmpty() && selectedTrackIds.size == trackIds.size
    val batchSelectAllLabel = stringResource(
        if (allTracksSelected) R.string.batch_select_none else R.string.batch_select_all,
    )
    val batchDoneLabel = stringResource(R.string.batch_select_exit)
    val topBarSignature = if (multiSelectMode) {
        listOf("batch", batchTitle, allTracksSelected, colors.primary.value)
    } else {
        listOf("normal", album.id, uiState.tracks.isNotEmpty(), moreLabel, batchEnterLabel)
    }
    ProvidePageTopBar(
        enabled = true,
        signature = topBarSignature,
    ) {
        if (multiSelectMode) {
            buildBatchPageTopBarOverride(
                title = batchTitle,
                allSelected = allTracksSelected,
                selectAllLabel = batchSelectAllLabel,
                doneLabel = batchDoneLabel,
                primaryColor = colors.primary,
                onToggleSelectAll = {
                    val allIds = latestTrackIds.value
                    selectedTrackIds = if (selectedTrackIds.size == allIds.size) emptySet() else allIds.toSet()
                },
                onExit = {
                    multiSelectMode = false
                    selectedTrackIds = emptySet()
                },
            )
        } else {
            val moreMenu = TuneHeaderPrimaryMenuSpec(
                key = "album-menu:${album.id}",
                width = 220.dp,
                offset = DpOffset(x = (-8).dp, y = 8.dp),
                shape = RoundedCornerShape(28.dp),
            ) { dismiss ->
                ContextActionMenu(
                    entries = albumContextMenuEntries(
                        tracks = latestTracks.value,
                        playbackQueue = latestPlaybackQueue.value,
                        onPlay = latestOnPlay.value,
                        onShuffle = latestOnShuffle.value,
                        onPlayNext = latestOnAlbumPlayNext.value,
                        onAddToQueue = latestOnAlbumAddToQueue.value,
                        onAddToFavorites = latestOnAlbumAddToFavorites.value,
                        onBottomSheetRequested = latestOnBottomSheet.value,
                        onDismiss = dismiss,
                    ),
                )
            }
            PageTopBarOverride(
                actionsSpec = TuneTopBarActionsSpec(
                    capsuleActions = buildList {
                        if (latestTracks.value.isNotEmpty()) {
                            add(
                                TuneHeaderActionItem(
                                    id = "album-batch",
                                    symbol = MaterialSymbols.Checklist,
                                    label = batchEnterLabel,
                                    onClick = {
                                        multiSelectMode = true
                                        selectedTrackIds = emptySet()
                                    },
                                ),
                            )
                        }
                        add(
                            TuneHeaderActionItem(
                                id = "album-more",
                                symbol = MaterialSymbols.MoreVert,
                                label = moreLabel,
                                menu = moreMenu,
                                onClick = {},
                            ),
                        )
                    },
                ),
            )
        }
    }
    if (batchHost != null) {
        DisposableEffect(batchHost, batchId) {
            onDispose { batchHost.dismiss(batchId) }
        }
        SideEffect {
            if (multiSelectMode) {
                batchHost.show(
                    id = batchId,
                    topContent = null,
                    bottomContent = {
                        val currentSelected = selectedTrackIds
                        val selectedIds = latestTrackIds.value.filter { it in currentSelected }
                        val addedToastFormat = stringResource(R.string.batch_added_to_queue, 987654)
                        val addedToast = addedToastFormat.replace("987654", selectedIds.size.toString())
                        MultiSelectActionBar(
                            selectedCount = selectedIds.size,
                            onPlayNext = {
                                if (selectedIds.isNotEmpty()) {
                                    latestOnAlbumPlayNext.value(selectedIds)
                                    Toast.makeText(context, addedToast, Toast.LENGTH_SHORT).show()
                                    multiSelectMode = false
                                    selectedTrackIds = emptySet()
                                }
                            },
                            onAddToPlaylist = {
                                if (selectedIds.isNotEmpty()) {
                                    latestOnBottomSheet.value(
                                        TrackContextBottomSheetRequest.Playlist(
                                            trackIds = selectedIds,
                                            addOnly = true,
                                        ),
                                    )
                                }
                            },
                        )
                    },
                )
            } else {
                batchHost.dismiss(batchId)
            }
        }
    }
    val trackCount = pluralStringResource(R.plurals.album_details_track_count, uiState.tracks.size, uiState.tracks.size)
    val totalDurationSeconds = remember(uiState.tracks) { albumTotalDurationSeconds(uiState.tracks) }
    val dayFormat = stringResource(R.string.playlist_duration_day, 987654)
    val hourFormat = stringResource(R.string.playlist_duration_hour, 987654)
    val minuteFormat = stringResource(R.string.playlist_duration_minute, 987654)
    val secondFormat = stringResource(R.string.playlist_duration_second, 987654)
    val duration = formatAlbumTotalDuration(
        totalDurationSeconds,
        day = { dayFormat.replace("987654", it.toString()) },
        hour = { hourFormat.replace("987654", it.toString()) },
        minute = { minuteFormat.replace("987654", it.toString()) },
        second = { secondFormat.replace("987654", it.toString()) },
    )
    val metadata = if (album.year > 0) {
        stringResource(R.string.album_details_metadata_with_year, album.year, trackCount, duration)
    } else {
        stringResource(R.string.album_details_metadata, trackCount, duration)
    }
    val listPadding = PaddingValues(
        top = 0.dp,
        bottom = contentPadding.calculateBottomPadding() + if (batchHost == null && multiSelectMode) 84.dp else 0.dp,
        start = 0.dp,
        end = 0.dp,
    )
    val heroOverscroll = rememberOverscrollEffect()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .nestedScroll(pullDownFilterState.scrollConnection),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (listHazeState == null) Modifier
                    else Modifier.background(colors.background).hazeSource(listHazeState),
                ),
        ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = listPadding,
            overscrollEffect = heroOverscroll,
        ) {
            item("hero") {
                SolidThemeHeroBackdrop(
                    Modifier.fillMaxWidth(),
                    overscrollEffect = heroOverscroll,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
                        LibraryTextFilterSlot(state = pullDownFilterState) { showPlaceholder ->
                            LibraryTextFilter(
                                value = filterQuery,
                                onValueChange = { filterQuery = it },
                                placeholder = stringResource(R.string.filter_placeholder_search),
                                showPlaceholderAndLeadingSymbol = showPlaceholder,
                            )
                        }
                        DetailHero(
                            album.title,
                            album.artist.ifBlank { stringResource(R.string.album_unknown_artist) },
                            metadata,
                            stringResource(R.string.player_play),
                            stringResource(R.string.player_shuffle),
                            moreLabel,
                            Modifier.fillMaxWidth().padding(
                                start = 24.dp,
                                top = 0.dp,
                                end = 24.dp,
                                bottom = 20.dp,
                            ),
                            album.artworkPath,
                            artworkSize = trackInfoArtworkSize,
                            enableCardInspect = true,
                            showMoreAction = false,
                            reduceTransparency = reduceTransparency,
                            onPlayClick = onPlay,
                            onShuffleClick = onShuffle,
                            zoomKey = "album-cover:${album.id}",
                            identity = album.id,
                        )
                    }
                }
            }
            if (visibleTracks.isEmpty() && trimmedQuery.isNotEmpty()) {
                item(key = "album-filter-empty", contentType = "album-filter-empty") {
                    HeroCard(
                        symbol = MaterialSymbols.Search,
                        title = stringResource(R.string.tracks_no_match_title),
                        description = stringResource(R.string.filter_no_match_description),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            } else {
                itemsIndexed(visibleTracks, key = { _, track -> track.id }, contentType = { _, _ -> "album_track" }) { index, track ->
                    val fallbackIndex = remember(uiState.tracks, track.id) {
                        uiState.tracks.indexOfFirst { it.id == track.id }.takeIf { it >= 0 } ?: index
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp)
                            .height(1.dp)
                            .background(colors.borderGlass)
                            .testTag(AlbumTrackDividerTag),
                    )
                    if (multiSelectMode) {
                        val isSelected = track.id in selectedTrackIds
                        val reduceMotion = LocalReduceMotion.current
                        val rowTint by animateColorAsState(
                            targetValue = if (isSelected) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                            animationSpec = if (reduceMotion) snap() else tween(180, easing = FastOutSlowInEasing),
                            label = "album-batch-row-tint",
                        )
                        AlbumTrackRow(
                            track.trackNumber.takeIf { it > 0 } ?: (fallbackIndex + 1),
                            track.title,
                            track.artists,
                            modifier = Modifier.fillMaxWidth().background(rowTint),
                            onClick = {
                                selectedTrackIds = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                            },
                            trailingContent = {
                                Box(
                                    modifier = Modifier.padding(end = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MultiSelectCheckBadge(selected = isSelected)
                                }
                            },
                        )
                    } else {
                        TrackContextMenu(
                            track = track,
                            expanded = contextTrack == track.id,
                            onDismiss = { if (contextTrack == track.id) contextTrack = null },
                            actions = TrackContextMenuActions(goToAlbum = false),
                            playbackQueue = playbackQueue,
                            onPlayNext = { onTrackPlayNext(it.id) },
                            onAddToQueue = { onTrackAddToQueue(it.id) },
                            onFavoriteChange = { item, favorite -> onTrackFavoriteToggle(item.id, favorite) },
                            onGoToArtist = onTrackArtistClick,
                            onBottomSheetRequested = onTrackContextBottomSheet,
                        ) {
                            AlbumTrackRow(
                                track.trackNumber.takeIf { it > 0 } ?: (fallbackIndex + 1),
                                track.title,
                                track.artists,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { onTrackClick(track.id) },
                                onMoreClick = { contextTrack = track.id },
                                onLongClick = { contextTrack = track.id },
                            )
                        }
                    }
                    if (index == visibleTracks.lastIndex) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp)
                                .height(1.dp)
                                .background(colors.borderGlass)
                                .testTag(AlbumTrackDividerTag),
                        )
                    }
                }
            }
            album.copyright.takeIf(String::isNotBlank)?.let { copyright ->
                item("copyright") {
                    Text(
                        text = copyright,
                        color = colors.textMuted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 24.dp, bottom = 12.dp),
                    )
                }
            }
        }
        }
        if (batchHost == null && multiSelectMode) {
            val selectedIds = remember(selectedTrackIds, trackIds) {
                trackIds.filter { it in selectedTrackIds }
            }
            val batchAddedToast = stringResource(R.string.batch_added_to_queue, selectedIds.size)
            MultiSelectActionBar(
                selectedCount = selectedIds.size,
                onPlayNext = {
                    if (selectedIds.isNotEmpty()) {
                        onAlbumPlayNext(selectedIds)
                        Toast.makeText(context, batchAddedToast, Toast.LENGTH_SHORT).show()
                        multiSelectMode = false
                        selectedTrackIds = emptySet()
                    }
                },
                onAddToPlaylist = {
                    if (selectedIds.isNotEmpty()) {
                        onTrackContextBottomSheet(
                            TrackContextBottomSheetRequest.Playlist(
                                trackIds = selectedIds,
                                addOnly = true,
                            ),
                        )
                    }
                },
                hazeState = listHazeState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = contentPadding.calculateBottomPadding()),
            )
        }
    }
    }
}

