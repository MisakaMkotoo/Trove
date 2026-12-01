package com.exodidio.tune.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.exodidio.tune.R
import com.exodidio.tune.library.SmartPlaylistSpec
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.DetailHero
import com.exodidio.tune.ui.navigation.rememberDetailsBodyFadeAlpha
import com.exodidio.tune.ui.components.HeroCard
import com.exodidio.tune.ui.components.LibraryTextFilter
import com.exodidio.tune.ui.components.LibraryTextFilterSlot
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MultiSelectActionBar
import com.exodidio.tune.ui.components.MultiSelectCheckBadge
import com.exodidio.tune.ui.components.PageTopBarOverride
import com.exodidio.tune.ui.components.PlaylistArtwork
import com.exodidio.tune.ui.components.ProvidePageTopBar
import com.exodidio.tune.ui.components.buildBatchPageTopBarOverride
import com.exodidio.tune.ui.components.SolidThemeHeroBackdrop
import com.exodidio.tune.ui.components.TrackRow
import com.exodidio.tune.ui.components.TrackContextMenu
import com.exodidio.tune.ui.components.TrackContextMenuActions
import com.exodidio.tune.ui.components.TrackContextArtist
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackMenuAnchorCoordinates
import com.exodidio.tune.ui.components.TrackRowMenuOrigin
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.TuneDialog
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TunePillButtonVariant
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.playlistContextMenuEntries
import com.exodidio.tune.ui.components.rememberArtworkDominantColor
import com.exodidio.tune.ui.components.rememberPullDownFilterState
import com.exodidio.tune.ui.components.trackInfoArtworkSize
import com.exodidio.tune.ui.components.trackMenuAnchor
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.PlaylistTintedContainer
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.rememberReorderableLazyListState

private const val PlaylistTrackDividerTag = "playlist-detail-track-divider"

@Composable
internal fun PlaylistDetailsContent(
    uiState: PlaylistDetailsUiState,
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
    onTrackRemoveFromPlaylist: (String) -> Unit = {},
    onTrackMove: (String, String?, String?) -> Unit = { _, _, _ -> },
    onTrackContextBottomSheet: (TrackContextBottomSheetRequest) -> Unit = {},
    onPlaylistPlayNext: (List<String>) -> Unit = {},
    onPlaylistAddToQueue: (List<String>) -> Unit = {},
    onPlaylistUpdate: (String, String, android.net.Uri?, Boolean) -> Unit = { _, _, _, _ -> },
    onSmartPlaylistUpdate: (String, String, SmartPlaylistSpec) -> Unit = { _, _, _ -> },
    onPlaylistDelete: (String) -> Unit = {},
    onExportM3u: () -> Unit = {},
    onPlaylistDeduplicate: (String) -> Int = { 0 },
) {
    val playlist = uiState.playlist
    if (playlist == null) {
        HeroCard(
            symbol = MaterialSymbols.QueueMusic,
            title = stringResource(R.string.playlist_details_empty_title),
            description = stringResource(R.string.playlist_details_empty_description),
            modifier = modifier.fillMaxSize().padding(contentPadding),
        )
        return
    }
    val heroColor = rememberArtworkDominantColor(artworkPaths = uiState.artworkPaths)
    // 只上报已取到的颜色：null 会清掉上一轮染色，造成“底色先有再闪掉再恢复”。
    LaunchedEffect(heroColor) {
        heroColor?.let(onHeroColorChanged)
    }
    PlaylistTintedContainer(heroColor = heroColor) {
    val colors = LocalTuneColors.current
    val isSmart = uiState.smartSpec != null
    var contextTrack by remember(playlist.id) { mutableStateOf<String?>(null) }
    var activeMenuTrack by remember(playlist.id) { mutableStateOf<LibraryTrack?>(null) }
    var contextAnchorBounds by remember(playlist.id) { mutableStateOf<Rect?>(null) }
    var showPlaylistEditor by remember(playlist.id) { mutableStateOf(false) }
    var showDeleteConfirmation by remember(playlist.id) { mutableStateOf(false) }
    val pageStateViewModel: LocalPlaylistStateViewModel =
        viewModel(key = "local-playlist-state:${playlist.id}")
    var isReordering by pageStateViewModel.isReordering
    var multiSelectMode by pageStateViewModel.multiSelectMode
    var selectedTrackIds by pageStateViewModel.selectedTrackIds
    var filterQuery by rememberSaveable(playlist.id) { mutableStateOf("") }
    var orderedTrackIds by remember(playlist.id) { mutableStateOf(uiState.tracks.map { it.id }) }
    var draggedTrackId by remember { mutableStateOf<String?>(null) }
    var draggedTrackInitialIndex by remember { mutableStateOf(-1) }
    val latestOrderedTrackIds = rememberUpdatedState(orderedTrackIds)
    val latestOnTrackMove = rememberUpdatedState(onTrackMove)
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    ReportLazyListHeaderScroll(listState = listState, hasTitle = false)
    val pullDownFilterState = rememberPullDownFilterState(
        listState = listState,
        filterKey = "playlist-details:${playlist.id}",
        filterActive = filterQuery.isNotBlank(),
        enabled = !isReordering,
    )
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        if (from.index != to.index) {
            orderedTrackIds = movePlaylistTrack(orderedTrackIds, playlistTrackIndex(from.index), playlistTrackIndex(to.index))
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
    val context = LocalContext.current
    val count = pluralStringResource(R.plurals.playlist_details_track_count, uiState.tracks.size, uiState.tracks.size)
    val totalDurationSeconds = uiState.totalDurationSeconds ?: remember(uiState.tracks) { playlistTotalDurationSeconds(uiState.tracks) }
    val dayFormat = stringResource(R.string.playlist_duration_day, 987654)
    val hourFormat = stringResource(R.string.playlist_duration_hour, 987654)
    val minuteFormat = stringResource(R.string.playlist_duration_minute, 987654)
    val secondFormat = stringResource(R.string.playlist_duration_second, 987654)
    val duration = formatPlaylistTotalDuration(
        totalDurationSeconds,
        day = { dayFormat.replace("987654", it.toString()) },
        hour = { hourFormat.replace("987654", it.toString()) },
        minute = { minuteFormat.replace("987654", it.toString()) },
        second = { secondFormat.replace("987654", it.toString()) },
    )
    val name = if (playlist.id == FavoritesPlaylistId) stringResource(R.string.library_favorites) else playlist.name
    val trackIds = remember(uiState.tracks) { uiState.tracks.map { it.id } }
    val tracksById = remember(uiState.tracks) { uiState.tracks.associateBy { it.id } }
    val trimmedQuery = filterQuery.trim()
    val visibleTrackIds = remember(orderedTrackIds, tracksById, trimmedQuery, isReordering) {
        if (isReordering || trimmedQuery.isEmpty()) {
            orderedTrackIds
        } else {
            orderedTrackIds.filter { id ->
                val track = tracksById[id] ?: return@filter false
                track.title.contains(trimmedQuery, ignoreCase = true) ||
                    track.artists.contains(trimmedQuery, ignoreCase = true) ||
                    track.album.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    // Apple Music 播放列表行：高 56dp、封面 48dp/圆角 4dp、标题 17sp、歌手 15sp、右侧菜单贴边 38dp。
    val appleTitleStyle = MaterialTheme.typography.bodyLarge.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 21.sp,
    )
    val appleArtistStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 19.sp)
    val appleRowPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 0.dp, bottom = 4.dp)
    androidx.compose.runtime.LaunchedEffect(uiState.tracks, isReordering) {
        if (!isReordering) orderedTrackIds = uiState.tracks.map { it.id }
        if (isReordering && filterQuery.isNotEmpty()) filterQuery = ""
    }
    BackHandler(enabled = multiSelectMode) {
        multiSelectMode = false
        selectedTrackIds = emptySet()
    }
    val batchHost = LocalBatchChromeHost.current
    val batchId = remember(playlist.id) { Any() }
    val listHazeState = if (batchHost == null && hazeState != null) rememberHazeState() else null
    val latestTrackIds = rememberUpdatedState(trackIds)
    val latestOnPlaylistPlayNext = rememberUpdatedState(onPlaylistPlayNext)
    val latestOnPlaylistAddToQueue = rememberUpdatedState(onPlaylistAddToQueue)
    val latestOnTrackRemoveFromPlaylist = rememberUpdatedState(onTrackRemoveFromPlaylist)
    val latestOnTrackContextBottomSheet = rememberUpdatedState(onTrackContextBottomSheet)
    val latestOnExportM3u = rememberUpdatedState(onExportM3u)
    val latestOnPlaylistDeduplicate = rememberUpdatedState(onPlaylistDeduplicate)
    val moreLabel = stringResource(R.string.album_row_more_options)
    val reorderDoneLabel = stringResource(R.string.playlist_reorder_done)
    val batchEnterLabel = stringResource(R.string.batch_select_enter)
    val dedupDoneTemplate = stringResource(R.string.playlist_deduplicate_done, 987654)
    val dedupNoneMsg = stringResource(R.string.playlist_deduplicate_none)
    val batchTitle = stringResource(R.string.batch_select_count, selectedTrackIds.size)
    val allTracksSelected = trackIds.isNotEmpty() && selectedTrackIds.size == trackIds.size
    val batchSelectAllLabel = stringResource(
        if (allTracksSelected) R.string.batch_select_none else R.string.batch_select_all,
    )
    val batchDoneLabel = stringResource(R.string.batch_select_exit)
    val topBarSignature = when {
        multiSelectMode -> listOf("batch", batchTitle, allTracksSelected, colors.primary.value)
        isReordering -> listOf("reorder", playlist.id, reorderDoneLabel)
        else -> listOf("normal", playlist.id, trackIds.isNotEmpty(), isSmart, moreLabel, batchEnterLabel)
    }
    ProvidePageTopBar(
        enabled = true,
        signature = topBarSignature,
    ) {
        when {
            multiSelectMode -> buildBatchPageTopBarOverride(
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
            isReordering -> PageTopBarOverride(
                actionsSpec = TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "playlist-reorder-done",
                        symbol = MaterialSymbols.Check,
                        label = reorderDoneLabel,
                        onClick = { isReordering = false },
                    ),
                ),
            )
            else -> {
                val moreMenu = TuneHeaderPrimaryMenuSpec(
                    key = "playlist-menu:${playlist.id}",
                    width = 220.dp,
                    offset = DpOffset(x = (-8).dp, y = 8.dp),
                    shape = RoundedCornerShape(28.dp),
                ) { dismiss ->
                    val currentIds = latestTrackIds.value
                    ContextActionMenu(
                        entries = playlistContextMenuEntries(
                            playlistId = playlist.id,
                            trackIds = currentIds,
                            onPlayNext = latestOnPlaylistPlayNext.value,
                            onAddToQueue = latestOnPlaylistAddToQueue.value,
                            onReorder = { isReordering = true },
                            onEdit = { showPlaylistEditor = true },
                            onDelete = { showDeleteConfirmation = true },
                            onExportM3u = latestOnExportM3u.value,
                            onDeduplicate = {
                                val removed = latestOnPlaylistDeduplicate.value(playlist.id)
                                val msg = if (removed > 0) {
                                    dedupDoneTemplate.replace("987654", removed.toString())
                                } else {
                                    dedupNoneMsg
                                }
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            },
                            showReorder = !isSmart,
                            showDeduplicate = !isSmart && playlist.id != FavoritesPlaylistId && currentIds.size > 1,
                            onMultiSelect = null,
                            onDismiss = dismiss,
                        ),
                    )
                }
                PageTopBarOverride(
                    actionsSpec = TuneTopBarActionsSpec(
                        capsuleActions = buildList {
                            // 批量管理按钮常驻：不随曲目加载状态出现/消失。
                            add(
                                TuneHeaderActionItem(
                                    id = "playlist-batch",
                                    symbol = MaterialSymbols.Checklist,
                                    label = batchEnterLabel,
                                    onClick = {
                                        isReordering = false
                                        multiSelectMode = true
                                        selectedTrackIds = emptySet()
                                    },
                                ),
                            )
                            add(
                                TuneHeaderActionItem(
                                    id = "playlist-more",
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
                        val selectedIds = latestOrderedTrackIds.value.filter { it in currentSelected }
                        val addedToastFormat = stringResource(R.string.batch_added_to_queue, 987654)
                        val removedToastFormat = stringResource(R.string.batch_removed_done, 987654)
                        val addedToast = addedToastFormat.replace("987654", selectedIds.size.toString())
                        val removedToast = removedToastFormat.replace("987654", selectedIds.size.toString())
                        MultiSelectActionBar(
                            selectedCount = selectedIds.size,
                            onPlayNext = {
                                if (selectedIds.isNotEmpty()) {
                                    latestOnPlaylistPlayNext.value(selectedIds)
                                    android.widget.Toast.makeText(context, addedToast, android.widget.Toast.LENGTH_SHORT).show()
                                    multiSelectMode = false
                                    selectedTrackIds = emptySet()
                                }
                            },
                            onAddToPlaylist = {
                                if (selectedIds.isNotEmpty()) {
                                    latestOnTrackContextBottomSheet.value(
                                        TrackContextBottomSheetRequest.Playlist(
                                            trackIds = selectedIds,
                                            addOnly = true,
                                        ),
                                    )
                                }
                            },
                            onRemove = if (!isSmart && playlist.id != FavoritesPlaylistId) {
                                {
                                    if (selectedIds.isNotEmpty()) {
                                        selectedIds.forEach(latestOnTrackRemoveFromPlaylist.value)
                                        android.widget.Toast.makeText(context, removedToast, android.widget.Toast.LENGTH_SHORT).show()
                                        multiSelectMode = false
                                        selectedTrackIds = emptySet()
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    },
                )
            } else {
                batchHost.dismiss(batchId)
            }
        }
    }
    Box(modifier.fillMaxSize().background(colors.background).nestedScroll(pullDownFilterState.scrollConnection)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (listHazeState == null) Modifier
                    else Modifier.background(colors.background).hazeSource(listHazeState),
                ),
        ) {
        val heroOverscroll = rememberOverscrollEffect()
        // Hero 由共享元素缩放进场；列表主体不参与共享，进入页面时自己淡入。
        val bodyFadeAlpha = rememberDetailsBodyFadeAlpha()
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(
                bottom = contentPadding.calculateBottomPadding() + if (batchHost == null && multiSelectMode) 84.dp else 0.dp,
            ),
            overscrollEffect = heroOverscroll,
        ) {
            item("hero", contentType = "playlist-hero") {
                SolidThemeHeroBackdrop(
                    Modifier.fillMaxWidth(),
                    overscrollEffect = heroOverscroll,
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
                        if (!isReordering) {
                            LibraryTextFilterSlot(state = pullDownFilterState) { showPlaceholder ->
                                LibraryTextFilter(
                                    value = filterQuery,
                                    onValueChange = { filterQuery = it },
                                    placeholder = stringResource(R.string.filter_placeholder_search),
                                    showPlaceholderAndLeadingSymbol = showPlaceholder,
                                )
                            }
                        }
                        DetailHero(
                            title = name,
                            metadata = stringResource(R.string.playlist_details_metadata, count, duration),
                            playLabel = stringResource(R.string.player_play),
                            shuffleLabel = stringResource(R.string.player_shuffle),
                            moreLabel = moreLabel,
                            modifier = Modifier.fillMaxWidth().padding(
                                start = 24.dp,
                                top = 0.dp,
                                end = 24.dp,
                                bottom = 20.dp,
                            ),
                            artworkSize = trackInfoArtworkSize,
                            reduceTransparency = reduceTransparency,
                            fallbackSymbol = if (playlist.id == FavoritesPlaylistId) MaterialSymbols.Library else MaterialSymbols.QueueMusic,
                            artworkContent = {
                                PlaylistArtwork(playlist.id, uiState.artworkPaths, size = trackInfoArtworkSize)
                            },
                            enableCardInspect = true,
                            inspectArtworkContent = {
                                PlaylistArtwork(
                                    playlistId = playlist.id,
                                    artworkPaths = uiState.artworkPaths,
                                    size = trackInfoArtworkSize,
                                    fillSize = true,
                                    minTargetPx = 960,
                                    showChrome = false,
                                )
                            },
                            showMoreAction = false,
                            onPlayClick = onPlay,
                            onShuffleClick = onShuffle,
                            zoomKey = "playlist-cover:${playlist.id}",
                            identity = playlist.id,
                        )
                    }
                }
            }
            if (visibleTrackIds.isEmpty() && trimmedQuery.isNotEmpty()) {
                item(key = "playlist-filter-empty", contentType = "playlist-filter-empty") {
                    HeroCard(
                        symbol = MaterialSymbols.Search,
                        title = stringResource(R.string.tracks_no_match_title),
                        description = stringResource(R.string.filter_no_match_description),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
            items(visibleTrackIds, key = { it }, contentType = { "playlist_track" }) { trackId ->
                val track = tracksById[trackId] ?: return@items
                Box(Modifier.fillMaxWidth().graphicsLayer { alpha = bodyFadeAlpha.value }) {
                Box(Modifier.fillMaxWidth().padding(start = 76.dp, end = 16.dp).height(1.dp).background(colors.borderGlass).testTag(PlaylistTrackDividerTag))
                if (isReordering) {
                    ReorderableItem(reorderableState, key = trackId) { isDragging ->
                        TrackRow(
                            title = track.title,
                            artist = track.artists,
                            artworkPath = track.artworkPath,
                            contentPadding = appleRowPadding,
                            artworkCornerRadius = 4.dp,
                            titleStyle = appleTitleStyle,
                            artistStyle = appleArtistStyle,
                            moreButtonWidth = 38.dp,
                            modifier = Modifier.fillMaxWidth().then(
                                if (isDragging) {
                                    // 拖拽行不能用 backdrop 玻璃：行本身在被捕获的页面图层里，
                                    // 绘制祖先层会构成 RenderNode 自引用（RenderThread 栈溢出崩溃）。
                                    Modifier.background(if (reduceTransparency) colors.glassOpaque else colors.glassElevated)
                                        .border(0.5.dp, colors.borderGlass)
                                } else Modifier,
                            ),
                            trailingContent = {
                                PlaylistDragHandle(
                                    isDragged = isDragging,
                                    modifier = playlistDragHandleModifier(
                                        onStart = {
                                            draggedTrackId = trackId
                                            draggedTrackInitialIndex = orderedTrackIds.indexOf(trackId)
                                        },
                                        onStop = {
                                            draggedTrackId?.let { movedTrackId ->
                                                if (latestOrderedTrackIds.value.indexOf(movedTrackId) != draggedTrackInitialIndex) {
                                                    val (previous, next) = playlistMoveAnchors(latestOrderedTrackIds.value, movedTrackId)
                                                    latestOnTrackMove.value(movedTrackId, previous, next)
                                                }
                                            }
                                            draggedTrackId = null
                                            draggedTrackInitialIndex = -1
                                        },
                                    ),
                                )
                            },
                        )
                    }
                } else if (multiSelectMode) {
                    val isSelected = track.id in selectedTrackIds
                    val reduceMotion = LocalReduceMotion.current
                    val rowTint by animateColorAsState(
                        targetValue = if (isSelected) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                        animationSpec = if (reduceMotion) snap() else tween(180, easing = FastOutSlowInEasing),
                        label = "playlist-batch-row-tint",
                    )
                    TrackRow(
                        title = track.title,
                        artist = track.artists,
                        artworkPath = track.artworkPath,
                        contentPadding = appleRowPadding,
                        artworkCornerRadius = 4.dp,
                        titleStyle = appleTitleStyle,
                        artistStyle = appleArtistStyle,
                        moreButtonWidth = 38.dp,
                        modifier = Modifier.fillMaxWidth().background(rowTint),
                        onClick = {
                            selectedTrackIds = if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id
                        },
                        trailingContent = {
                            Box(
                                modifier = Modifier.padding(end = 16.dp),
                                contentAlignment = androidx.compose.ui.Alignment.Center,
                            ) {
                                MultiSelectCheckBadge(selected = isSelected)
                            }
                        },
                    )
                } else {
                    val anchorHolder = remember(track.id) { TrackMenuAnchorCoordinates() }
                    // 每行独立的来源记录，避免多行共享导致锚点串行。
                    val rowMenuOrigin = remember(track.id) { TrackRowMenuOrigin() }
                    val openMenu = remember(track, anchorHolder, rowMenuOrigin) {
                        {
                            contextAnchorBounds = if (rowMenuOrigin.openedFromMore) {
                                rowMenuOrigin.moreButtonBounds ?: anchorHolder.boundsInRoot()
                            } else {
                                anchorHolder.boundsInRoot()
                            }
                            activeMenuTrack = track
                            contextTrack = track.id
                        }
                    }
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.exodidio.tune.ui.components.LocalTrackRowMenuOrigin provides rowMenuOrigin,
                    ) {
                        TrackRow(
                            title = track.title,
                            artist = track.artists,
                            artworkPath = track.artworkPath,
                            contentPadding = appleRowPadding,
                            artworkCornerRadius = 4.dp,
                            titleStyle = appleTitleStyle,
                            artistStyle = appleArtistStyle,
                            moreButtonWidth = 38.dp,
                            modifier = Modifier.fillMaxWidth().trackMenuAnchor(anchorHolder),
                            onClick = { onTrackClick(track.id) },
                            onMoreClick = openMenu,
                            onLongClick = openMenu,
                        )
                    }
                }
                if (trackId == visibleTrackIds.lastOrNull()) {
                    Box(Modifier.fillMaxWidth().padding(start = 76.dp, end = 16.dp).height(1.dp).background(colors.borderGlass).testTag(PlaylistTrackDividerTag))
                }
                }
            }
        }
        }
        if (batchHost == null && multiSelectMode) {
            val selectedIds = remember(selectedTrackIds, orderedTrackIds) {
                orderedTrackIds.filter { it in selectedTrackIds }
            }
            val batchAddedToast = stringResource(R.string.batch_added_to_queue, selectedTrackIds.size)
            val batchRemovedToast = stringResource(R.string.batch_removed_done, selectedTrackIds.size)
            MultiSelectActionBar(
                selectedCount = selectedIds.size,
                onPlayNext = {
                    if (selectedIds.isNotEmpty()) {
                        onPlaylistPlayNext(selectedIds)
                        android.widget.Toast.makeText(context, batchAddedToast, android.widget.Toast.LENGTH_SHORT).show()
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
                onRemove = if (!isSmart && playlist.id != FavoritesPlaylistId) {
                    {
                        if (selectedIds.isNotEmpty()) {
                            selectedIds.forEach(onTrackRemoveFromPlaylist)
                            android.widget.Toast.makeText(context, batchRemovedToast, android.widget.Toast.LENGTH_SHORT).show()
                            multiSelectMode = false
                            selectedTrackIds = emptySet()
                        }
                    }
                } else {
                    null
                },
                hazeState = listHazeState,
                modifier = Modifier
                    .align(androidx.compose.ui.Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = contentPadding.calculateBottomPadding()),
            )
        }
    }
    if (showPlaylistEditor) {
        val smartSpec = uiState.smartSpec
        if (smartSpec != null) {
            SmartPlaylistEditorBottomSheet(
                isEdit = true,
                initialName = playlist.name,
                initialSpec = smartSpec,
                onDismiss = { showPlaylistEditor = false },
                onSave = { newName, newSpec ->
                    onSmartPlaylistUpdate(playlist.id, newName, newSpec)
                    showPlaylistEditor = false
                },
            )
        } else {
            EditPlaylistBottomSheet(
                initialName = playlist.name,
                artworkPath = uiState.customArtworkPath,
                showNameInput = playlist.id != FavoritesPlaylistId,
                onDismiss = { showPlaylistEditor = false },
                onSave = { name, artwork, clearArtwork -> onPlaylistUpdate(playlist.id, name, artwork, clearArtwork); showPlaylistEditor = false },
            )
        }
    }
    if (showDeleteConfirmation) {
        TuneDialog(
            title = stringResource(R.string.playlist_delete_confirm_title),
            description = stringResource(R.string.playlist_delete_confirm_description),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showDeleteConfirmation = false },
            confirmLabel = stringResource(R.string.playlist_delete),
            onConfirm = { onPlaylistDelete(playlist.id); showDeleteConfirmation = false },
            confirmVariant = TunePillButtonVariant.Destructive,
        )
    }
    activeMenuTrack?.let { menuTrack ->
        val resolvedMenuTrack = tracksById[menuTrack.id] ?: menuTrack
        TrackContextMenu(
            track = resolvedMenuTrack,
            expanded = contextTrack == resolvedMenuTrack.id,
            onDismiss = { if (contextTrack == resolvedMenuTrack.id) contextTrack = null },
            actions = TrackContextMenuActions(removeFromPlaylist = !isSmart && playlist.id != FavoritesPlaylistId),
            hazeState = hazeState,
            playbackQueue = playbackQueue,
            onPlayNext = { onTrackPlayNext(it.id) },
            onAddToQueue = { onTrackAddToQueue(it.id) },
            onFavoriteChange = { item, favorite -> onTrackFavoriteToggle(item.id, favorite) },
            onGoToArtist = onTrackArtistClick,
            onRemoveFromPlaylist = { onTrackRemoveFromPlaylist(it.id) },
            onBottomSheetRequested = onTrackContextBottomSheet,
            anchorBoundsInRoot = contextAnchorBounds,
        )
    }
    }
}

@Composable
private fun PlaylistDragHandle(isDragged: Boolean, modifier: Modifier) {
    val colors = LocalTuneColors.current
    androidx.compose.foundation.layout.Box(
        Modifier.size(48.dp).then(modifier),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        MaterialSymbol(MaterialSymbols.Menu, stringResource(R.string.playlist_reorder_drag_handle), size = 24.dp, tint = if (isDragged) colors.textMain else colors.textMuted)
    }
}

private fun ReorderableCollectionItemScope.playlistDragHandleModifier(onStart: () -> Unit, onStop: () -> Unit) =
    Modifier.longPressDraggableHandle(onDragStarted = { onStart() }, onDragStopped = onStop)

internal fun movePlaylistTrack(trackIds: List<String>, fromIndex: Int, toIndex: Int): List<String> =
    trackIds.toMutableList().apply { if (fromIndex in indices && toIndex in indices && fromIndex != toIndex) add(toIndex, removeAt(fromIndex)) }

// The playlist hero occupies LazyColumn index 0; track rows begin immediately after it.
internal fun playlistTrackIndex(lazyListIndex: Int): Int = lazyListIndex - 1

