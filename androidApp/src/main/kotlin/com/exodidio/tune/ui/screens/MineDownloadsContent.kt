package com.exodidio.tune.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.R
import com.exodidio.tune.netease.DownloadTaskState
import com.exodidio.tune.netease.DownloadTaskStatus
import com.exodidio.tune.netease.NeteaseDownloadManager
import com.exodidio.tune.netease.NeteaseMediaHelper
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.components.HeroCard
import com.exodidio.tune.ui.components.LibraryTextFilter
import com.exodidio.tune.ui.components.LibraryTextFilterSlot
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalNeteaseEntityMenuActions
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.MultiSelectActionBar
import com.exodidio.tune.ui.components.MultiSelectCheckBadge
import com.exodidio.tune.ui.components.PageTopBarOverride
import com.exodidio.tune.ui.components.ProvidePageTopBar
import com.exodidio.tune.ui.components.buildBatchPageTopBarOverride
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackContextMenu
import com.exodidio.tune.ui.components.TrackContextMenuActions
import com.exodidio.tune.ui.components.TrackRow
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneRemoteImage
import com.exodidio.tune.ui.components.TuneScrollablePageTitle
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.rememberPullDownFilterState
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneRadii
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch

internal fun filterDownloadedTracks(tracks: List<LibraryTrack>, query: String): List<LibraryTrack> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return tracks
    return tracks.filter { track ->
        track.title.contains(trimmed, ignoreCase = true) ||
            track.artists.contains(trimmed, ignoreCase = true) ||
            track.album.contains(trimmed, ignoreCase = true)
    }
}

/** 用户明确点过下载的网易云歌曲（导入曲库、有本地文件或 SAF URI，不含流缓存；磁盘校验在 IO 线程执行）。 */
@Composable
internal fun rememberNeteaseDownloadedTracks(): List<LibraryTrack> {
    val context = LocalContext.current
    val tracks by AndroidSyncRuntime.syncStore.tracks.collectAsStateWithLifecycle(initialValue = emptyList())
    val candidates = remember(tracks) {
        tracks.asSequence()
            .filter(NeteaseRepository::isExplicitlyDownloaded)
            .sortedByDescending { it.updatedAt }
            .toList()
    }
    var verified by remember(candidates) { mutableStateOf(candidates) }
    LaunchedEffect(candidates, context) {
        verified = NeteaseMediaHelper.filterAvailableDownloadedTracks(context, candidates)
    }
    return verified
}

/** 专属下载管理页：展示正在下载/排队/失败任务与已下载曲目。 */
@Composable
internal fun MineDownloadsContent(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    hazeState: HazeState? = null,
    listState: LazyListState = rememberLazyListState(),
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    onPlayTracks: (List<String>, Int) -> Unit = { _, _ -> },
    onTrackPlayNext: (LibraryTrack) -> Unit = {},
    onTrackAddToQueue: (LibraryTrack) -> Unit = {},
    onTrackFavoriteToggle: (LibraryTrack, Boolean) -> Unit = { _, _ -> },
    onTrackContextBottomSheet: (TrackContextBottomSheetRequest) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalTuneColors.current
    val neteaseEntityActions = LocalNeteaseEntityMenuActions.current
    val loggedIn by NeteaseRepository.loggedIn.collectAsStateWithLifecycle()
    val tasksMap by NeteaseDownloadManager.tasks.collectAsStateWithLifecycle()
    val localPlaylists by AndroidSyncRuntime.syncStore.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadedTracks = rememberNeteaseDownloadedTracks()
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val trimmedQuery = filterQuery.trim()
    val visibleDownloadedTracks = remember(downloadedTracks, trimmedQuery) {
        filterDownloadedTracks(downloadedTracks, trimmedQuery)
    }
    val visibleDownloadedIds = remember(visibleDownloadedTracks) { visibleDownloadedTracks.map { it.id } }
    var contextTrackId by remember { mutableStateOf<String?>(null) }
    val pageStateViewModel: DownloadsPageStateViewModel = viewModel(key = "downloads-page-state")
    var activeMultiSelectMode by pageStateViewModel.multiSelectMode
    var selectedTrackIds by pageStateViewModel.selectedTrackIds
    LaunchedEffect(activeMultiSelectMode) {
        if (!activeMultiSelectMode && selectedTrackIds.isNotEmpty()) {
            selectedTrackIds = emptySet()
        }
    }
    LaunchedEffect(downloadedTracks) {
        val validIds = downloadedTracks.mapTo(HashSet()) { it.id }
        val filtered = selectedTrackIds.intersect(validIds)
        if (filtered != selectedTrackIds) {
            selectedTrackIds = filtered
        }
        if (downloadedTracks.isEmpty() && activeMultiSelectMode) {
            activeMultiSelectMode = false
        }
    }
    BackHandler(enabled = activeMultiSelectMode) {
        activeMultiSelectMode = false
        selectedTrackIds = emptySet()
    }
    val pullDownFilterState = rememberPullDownFilterState(
        listState = listState,
        filterKey = "mine_downloads",
        filterActive = trimmedQuery.isNotEmpty(),
        enabled = !activeMultiSelectMode,
    )
    var titleHeightPx by remember { mutableIntStateOf(0) }
    ReportLazyListHeaderScroll(
        listState = listState,
        titleHeightPx = { titleHeightPx },
        hasTitle = true,
    )

    val orderedTasks = remember(tasksMap) {
        tasksMap.values.sortedWith(
            compareBy<DownloadTaskState> {
                when (it.status) {
                    DownloadTaskStatus.Downloading -> 0
                    DownloadTaskStatus.Queued -> 1
                    DownloadTaskStatus.Failed -> 2
                }
            }.thenBy { it.entry.title },
        )
    }
    val hasFailed = remember(orderedTasks) {
        orderedTasks.any { it.status == DownloadTaskStatus.Failed }
    }

    val appleTitleStyle = MaterialTheme.typography.bodyLarge.copy(
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 21.sp,
    )
    val appleArtistStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 19.sp)
    val appleRowPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 0.dp, bottom = 4.dp)
    val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
    val likedDoneTemplate = stringResource(R.string.batch_liked_done, 987654)
    val removedDoneTemplate = stringResource(R.string.batch_removed_done, 987654)
    val addedToQueueTemplate = stringResource(R.string.batch_added_to_queue, 987654)

    fun batchLikeSelected(selectedTracks: List<LibraryTrack>) {
        if (selectedTracks.isEmpty()) return
        activeMultiSelectMode = false
        selectedTrackIds = emptySet()
        scope.launch {
            var likedCount = 0
            var lastError: Throwable? = null
            selectedTracks.forEach { track ->
                val songId = NeteaseRepository.songIdForTrack(track.id) ?: return@forEach
                NeteaseRepository.setTrackLiked(context, track, songId, true)
                    .onSuccess { likedCount++ }
                    .onFailure { lastError = it }
            }
            if (likedCount > 0) {
                Toast.makeText(
                    context,
                    likedDoneTemplate.replace("987654", likedCount.toString()),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                lastError?.let { err ->
                    Toast.makeText(
                        context,
                        failedTemplate.replace("{err}", err.message.orEmpty()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    fun batchDeleteSelected(selectedTracks: List<LibraryTrack>) {
        if (selectedTracks.isEmpty()) return
        val ids = selectedTracks.map { it.id }
        activeMultiSelectMode = false
        selectedTrackIds = emptySet()
        scope.launch {
            var deletedCount = 0
            var lastError: Throwable? = null
            ids.forEach { trackId ->
                NeteaseRepository.deleteDownload(context, trackId)
                    .onSuccess {
                        deletedCount++
                        AndroidPlaybackRuntime.controller().removeFromQueue(trackId)
                    }
                    .onFailure { lastError = it }
            }
            if (deletedCount > 0) {
                Toast.makeText(
                    context,
                    removedDoneTemplate.replace("987654", deletedCount.toString()),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                lastError?.let { err ->
                    Toast.makeText(
                        context,
                        failedTemplate.replace("{err}", err.message.orEmpty()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val batchHost = LocalBatchChromeHost.current
    val batchId = remember { Any() }
    val listHazeState = if (batchHost == null && hazeState != null) rememberHazeState() else null
    val latestVisibleTracks by rememberUpdatedState(visibleDownloadedTracks)
    val latestLoggedIn by rememberUpdatedState(loggedIn)
    val latestOnBottomSheet by rememberUpdatedState(onTrackContextBottomSheet)
    val batchEnterLabel = stringResource(R.string.batch_select_enter)
    val batchTitle = stringResource(R.string.batch_select_count, selectedTrackIds.size)
    val allIds = visibleDownloadedIds
    val allDownloadsSelected = allIds.isNotEmpty() && allIds.all { it in selectedTrackIds }
    val batchSelectAllLabel = stringResource(
        if (allDownloadsSelected) R.string.batch_select_none else R.string.batch_select_all,
    )
    val batchDoneLabel = stringResource(R.string.batch_select_exit)
    ProvidePageTopBar(
        enabled = activeMultiSelectMode || downloadedTracks.isNotEmpty(),
        signature = if (activeMultiSelectMode) {
            listOf("batch", batchTitle, allDownloadsSelected, colors.primary.value)
        } else {
            listOf("normal", downloadedTracks.isNotEmpty(), batchEnterLabel)
        },
    ) {
        if (activeMultiSelectMode) {
            buildBatchPageTopBarOverride(
                title = batchTitle,
                allSelected = allDownloadsSelected,
                selectAllLabel = batchSelectAllLabel,
                doneLabel = batchDoneLabel,
                primaryColor = colors.primary,
                onToggleSelectAll = {
                    val ids = latestVisibleTracks.map { it.id }
                    selectedTrackIds = if (ids.isNotEmpty() && ids.all { it in selectedTrackIds }) {
                        emptySet()
                    } else {
                        ids.toSet()
                    }
                },
                onExit = {
                    activeMultiSelectMode = false
                    selectedTrackIds = emptySet()
                },
            )
        } else {
            PageTopBarOverride(
                actionsSpec = TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "downloads-batch-manage",
                        symbol = MaterialSymbols.Checklist,
                        label = batchEnterLabel,
                        onClick = { activeMultiSelectMode = true },
                    ),
                ),
            )
        }
    }
    if (batchHost != null) {
        DisposableEffect(batchHost, batchId) {
            onDispose { batchHost.dismiss(batchId) }
        }
        SideEffect {
            if (activeMultiSelectMode) {
                batchHost.show(
                    id = batchId,
                    topContent = null,
                    bottomContent = {
                        val currentSelected = selectedTrackIds
                        val selectedTracks = latestVisibleTracks.filter { it.id in currentSelected }
                        val selectedIds = selectedTracks.map { it.id }
                        val addedToast = addedToQueueTemplate.replace("987654", selectedIds.size.toString())
                        MultiSelectActionBar(
                            selectedCount = selectedIds.size,
                            onPlayNext = {
                                if (selectedIds.isNotEmpty()) {
                                    AndroidPlaybackRuntime.controller().playNext(selectedIds)
                                    Toast.makeText(context, addedToast, Toast.LENGTH_SHORT).show()
                                    activeMultiSelectMode = false
                                    selectedTrackIds = emptySet()
                                }
                            },
                            onAddToPlaylist = {
                                if (selectedIds.isNotEmpty()) {
                                    latestOnBottomSheet(
                                        TrackContextBottomSheetRequest.Playlist(
                                            trackIds = selectedIds,
                                            addOnly = true,
                                            allowNeteasePlaylists = true,
                                        ),
                                    )
                                }
                            },
                            onNeteaseLike = if (latestLoggedIn) {
                                { batchLikeSelected(selectedTracks) }
                            } else {
                                null
                            },
                            onRemove = { batchDeleteSelected(selectedTracks) },
                        )
                    },
                )
            } else {
                batchHost.dismiss(batchId)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().nestedScroll(pullDownFilterState.scrollConnection)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (listHazeState == null) Modifier
                    else Modifier.background(colors.background).hazeSource(listHazeState),
                ),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + if (batchHost == null && activeMultiSelectMode) 84.dp else 0.dp,
                ),
            ) {
                item(key = "downloads_title", contentType = "page_title") {
                    TuneScrollablePageTitle(
                        title = stringResource(R.string.mine_downloads_title),
                        scrollOffsetPx = {
                            if (listState.firstVisibleItemIndex == 0) {
                                listState.firstVisibleItemScrollOffset.toFloat()
                            } else {
                                Float.MAX_VALUE
                            }
                        },
                        onHeightPxChanged = { titleHeightPx = it },
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 10.dp),
                    )
                }
                item(key = "downloads_text_filter", contentType = "downloads_text_filter") {
                    LibraryTextFilterSlot(state = pullDownFilterState) { showPlaceholder ->
                        LibraryTextFilter(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            placeholder = stringResource(R.string.filter_placeholder_search),
                            showPlaceholderAndLeadingSymbol = showPlaceholder,
                        )
                    }
                }
                if (!activeMultiSelectMode && trimmedQuery.isEmpty() && orderedTasks.isNotEmpty()) {
                    item(key = "downloads_active_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.downloads_section_active),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textMain,
                            )
                            if (hasFailed) {
                                Text(
                                    text = stringResource(R.string.downloads_clear_completed_failed),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { NeteaseDownloadManager.clearFailed() }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                    items(
                        items = orderedTasks,
                        key = { task -> "dl_task_${task.songId}" },
                    ) { task ->
                        DownloadTaskRow(
                            task = task,
                            onCancel = { NeteaseDownloadManager.cancel(task.songId) },
                            onRetry = { NeteaseDownloadManager.retry(context, task.songId) },
                        )
                    }
                }

                if (visibleDownloadedTracks.isNotEmpty()) {
                    item(key = "downloads_completed_header") {
                        Text(
                            text = stringResource(R.string.downloads_section_completed, visibleDownloadedTracks.size),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textMain,
                            modifier = Modifier.padding(
                                start = 20.dp,
                                end = 20.dp,
                                top = if (!activeMultiSelectMode && trimmedQuery.isEmpty() && orderedTasks.isNotEmpty()) 20.dp else 12.dp,
                                bottom = 6.dp,
                            ),
                        )
                    }
                    itemsIndexed(
                        items = visibleDownloadedTracks,
                        key = { _, track -> "dl_done_${track.id}" },
                    ) { index, track ->
                        val subtitle = track.artists.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.common_unknown_artist)
                        if (activeMultiSelectMode) {
                            val isSelected = track.id in selectedTrackIds
                            val rowTint by animateColorAsState(
                                targetValue = if (isSelected) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                                animationSpec = if (LocalReduceMotion.current) snap() else tween(180, easing = FastOutSlowInEasing),
                                label = "downloads-batch-row-tint",
                            )
                            TrackRow(
                                title = track.title,
                                artist = subtitle,
                                artworkPath = track.artworkPath,
                                artworkUrl = NeteaseRepository.coverUrlForTrack(track),
                                contentPadding = appleRowPadding,
                                artworkCornerRadius = 4.dp,
                                titleStyle = appleTitleStyle,
                                artistStyle = appleArtistStyle,
                                moreButtonWidth = 38.dp,
                                modifier = Modifier.background(rowTint),
                                onClick = {
                                    selectedTrackIds = if (isSelected) {
                                        selectedTrackIds - track.id
                                    } else {
                                        selectedTrackIds + track.id
                                    }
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
                                expanded = contextTrackId == track.id,
                                onDismiss = { if (contextTrackId == track.id) contextTrackId = null },
                                actions = TrackContextMenuActions(
                                    removeFromQueue = false,
                                    removeFromPlaylist = false,
                                    neteaseLike = true,
                                    allowNeteasePlaylists = true,
                                    hide = false,
                                ),
                                playbackQueue = playbackQueue,
                                onPlayNext = onTrackPlayNext,
                                onAddToQueue = onTrackAddToQueue,
                                onFavoriteChange = onTrackFavoriteToggle,
                                onBottomSheetRequested = onTrackContextBottomSheet,
                                onGoToAlbum = { item ->
                                    val aid = NeteaseRepository.neteaseAlbumIdForTrack(item)
                                    if (aid != null && aid > 0L) {
                                        neteaseEntityActions.onOpenAlbum(
                                            aid,
                                            item.album,
                                            NeteaseRepository.coverUrlForTrack(item),
                                        )
                                    }
                                },
                                onGoToArtist = { artist ->
                                    val aid = artist.id.toLongOrNull()
                                    if (aid != null && aid > 0L) {
                                        neteaseEntityActions.onOpenArtist(aid, artist.name)
                                    }
                                },
                                playlists = localPlaylists.filter { it.id != FavoritesPlaylistId },
                                anchor = {
                                    TrackRow(
                                        title = track.title,
                                        artist = subtitle,
                                        artworkPath = track.artworkPath,
                                        artworkUrl = NeteaseRepository.coverUrlForTrack(track),
                                        contentPadding = appleRowPadding,
                                        artworkCornerRadius = 4.dp,
                                        titleStyle = appleTitleStyle,
                                        artistStyle = appleArtistStyle,
                                        moreButtonWidth = 38.dp,
                                        onClick = { onPlayTracks(visibleDownloadedIds, index) },
                                        onMoreClick = { contextTrackId = track.id },
                                        onLongClick = { contextTrackId = track.id },
                                    )
                                },
                            )
                        }
                        if (index < visibleDownloadedTracks.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 76.dp, end = 20.dp),
                                thickness = 0.5.dp,
                                color = colors.borderGlass.copy(alpha = 0.35f),
                            )
                        }
                    }
                }

                if (trimmedQuery.isNotEmpty() && visibleDownloadedTracks.isEmpty()) {
                    item(key = "downloads_filter_empty") {
                        Box(modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
                            HeroCard(
                                symbol = MaterialSymbols.Search,
                                title = stringResource(R.string.tracks_no_match_title),
                                description = stringResource(R.string.filter_no_match_description),
                            )
                        }
                    }
                } else if (orderedTasks.isEmpty() && downloadedTracks.isEmpty()) {
                    item(key = "downloads_empty") {
                        Box(modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp)) {
                            HeroCard(
                                symbol = MaterialSymbols.ArrowDownward,
                                title = stringResource(R.string.downloads_empty_title),
                                description = stringResource(R.string.downloads_empty_description),
                            )
                        }
                    }
                }
            }
        }
        if (batchHost == null && activeMultiSelectMode) {
            val selectedTracks = remember(selectedTrackIds, visibleDownloadedTracks) {
                visibleDownloadedTracks.filter { it.id in selectedTrackIds }
            }
            val selectedIds = remember(selectedTracks) { selectedTracks.map { it.id } }
            val addedToast = stringResource(R.string.batch_added_to_queue, selectedIds.size)
            MultiSelectActionBar(
                selectedCount = selectedIds.size,
                onPlayNext = {
                    if (selectedIds.isNotEmpty()) {
                        AndroidPlaybackRuntime.controller().playNext(selectedIds)
                        Toast.makeText(context, addedToast, Toast.LENGTH_SHORT).show()
                        activeMultiSelectMode = false
                        selectedTrackIds = emptySet()
                    }
                },
                onAddToPlaylist = {
                    if (selectedIds.isNotEmpty()) {
                        onTrackContextBottomSheet(
                            TrackContextBottomSheetRequest.Playlist(
                                trackIds = selectedIds,
                                addOnly = true,
                                allowNeteasePlaylists = true,
                            ),
                        )
                    }
                },
                onNeteaseLike = if (loggedIn) {
                    { batchLikeSelected(selectedTracks) }
                } else {
                    null
                },
                onRemove = { batchDeleteSelected(selectedTracks) },
                hazeState = listHazeState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = contentPadding.calculateBottomPadding()),
            )
        }
    }
}

@Composable
private fun DownloadTaskRow(
    task: DownloadTaskState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = LocalTuneColors.current
    val statusText = when (task.status) {
        DownloadTaskStatus.Queued -> stringResource(R.string.downloads_status_queued)
        DownloadTaskStatus.Downloading -> {
            val pct = task.progress?.let { (it * 100f).toInt().coerceIn(0, 100) }
            if (pct != null) {
                "${stringResource(R.string.downloads_status_downloading)} · $pct%"
            } else {
                stringResource(R.string.downloads_status_downloading)
            }
        }
        DownloadTaskStatus.Failed -> stringResource(
            R.string.downloads_status_failed,
            task.error.orEmpty().ifBlank { "Error" },
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(TuneRadii.ListArtwork))
                    .background(colors.glassElevated)
                    .border(0.5.dp, colors.borderGlass, RoundedCornerShape(TuneRadii.ListArtwork)),
                contentAlignment = Alignment.Center,
            ) {
                if (task.entry.coverUrl.isNotBlank()) {
                    TuneRemoteImage(
                        url = task.entry.coverUrl,
                        sizePx = 200,
                        modifier = Modifier.matchParentSize(),
                        fallback = {
                            MaterialSymbol(
                                symbol = MaterialSymbols.MusicNote,
                                contentDescription = null,
                                size = 22.dp,
                                tint = colors.textMuted,
                            )
                        },
                    )
                } else {
                    MaterialSymbol(
                        symbol = MaterialSymbols.MusicNote,
                        contentDescription = null,
                        size = 22.dp,
                        tint = colors.textMuted,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = task.entry.title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${task.entry.artists.ifBlank { stringResource(R.string.common_unknown_artist) }} · $statusText",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == DownloadTaskStatus.Failed) colors.primary else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (task.status == DownloadTaskStatus.Failed) {
                IconButton(onClick = onRetry) {
                    MaterialSymbol(
                        symbol = MaterialSymbols.Refresh,
                        contentDescription = stringResource(R.string.downloads_retry),
                        size = 20.dp,
                        tint = colors.primary,
                    )
                }
            }
            IconButton(onClick = onCancel) {
                MaterialSymbol(
                    symbol = MaterialSymbols.Close,
                    contentDescription = stringResource(R.string.downloads_cancel),
                    size = 20.dp,
                    tint = colors.textMuted,
                )
            }
        }
        if (task.status == DownloadTaskStatus.Downloading) {
            val fraction = task.progress
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 60.dp, end = 12.dp, top = 4.dp)
                        .height(3.dp),
                    color = colors.primary,
                    trackColor = colors.buttonSecondary,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 60.dp, end = 12.dp, top = 4.dp)
                        .height(3.dp),
                    color = colors.primary,
                    trackColor = colors.buttonSecondary,
                )
            }
        }
    }
}
