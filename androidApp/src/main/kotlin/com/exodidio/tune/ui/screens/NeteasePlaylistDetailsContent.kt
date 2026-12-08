package com.exodidio.tune.ui.screens

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.exodidio.tune.R
import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteasePlaylistPermission
import com.exodidio.tune.netease.NeteasePlaylistRecord
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.player.PlaybackRequest
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.ui.components.ArtworkHeroBackdrop
import com.exodidio.tune.ui.components.DetailHero
import com.exodidio.tune.ui.components.HeroCard
import com.exodidio.tune.ui.components.LibraryTextFilter
import com.exodidio.tune.ui.components.LibraryTextFilterSlot
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.LocalTrackRowMenuOrigin
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.MultiSelectCheckBadge
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.SolidThemeHeroBackdrop
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackMenuAnchorCoordinates
import com.exodidio.tune.ui.components.TrackRow
import com.exodidio.tune.ui.components.TrackRowMenuOrigin
import com.exodidio.tune.ui.components.rememberArtworkDominantColor
import com.exodidio.tune.ui.components.rememberPullDownFilterState
import com.exodidio.tune.ui.components.trackMenuAnchor
import com.exodidio.tune.ui.navigation.rememberDetailsBodyFadeAlpha
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.PlaylistTintedContainer
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** 雷达页强制刷新的延后：等缩放转场走完再发请求，避免刷新结果撞在转场收尾。 */
private const val RadarRefreshDeferMs = 600L

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NeteasePlaylistDetailsContent(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    hazeState: HazeState? = null,
    reduceTransparency: Boolean = false,
    /** 栈条目参数：该页面自己的选中 id；为空时才回退到仓库的“当前选择”。 */
    selectedIdOverride: String? = null,
    onOpenAlbum: (Long, String, String) -> Unit = { _, _, _ -> },
    onOpenArtist: (Long, String) -> Unit = { _, _ -> },
    onOpenAccount: () -> Unit = {},
    onTrackContextBottomSheet: ((TrackContextBottomSheetRequest) -> Unit)? = null,
    onNavigateBack: () -> Unit = {},
    onHeroColorChanged: (Color) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by NeteaseRepository.activePlaylists.collectAsStateWithLifecycle()
    val repoSelectedPlaylistId by NeteaseRepository.selectedPlaylistId.collectAsStateWithLifecycle()
    val selectedId = selectedIdOverride ?: repoSelectedPlaylistId
    val loggedIn by NeteaseRepository.loggedIn.collectAsStateWithLifecycle()
    val sessionExpired by NeteaseRepository.sessionExpired.collectAsStateWithLifecycle()
    val loginGeneration by NeteaseRepository.loginGeneration.collectAsStateWithLifecycle()
    val mine by NeteaseRepository.mine.collectAsStateWithLifecycle()
    val albumSubscribedMap by NeteaseRepository.albumSubscribedMap.collectAsStateWithLifecycle()
    val libraryTracks by AndroidSyncRuntime.syncStore.tracks.collectAsStateWithLifecycle(initialValue = emptyList())
    val playlist = remember(playlists, selectedId) { playlists.firstOrNull { it.id == selectedId } }
    val trackMaps by produceState(
        initialValue = NeteasePlaylistTrackMaps(),
        playlist?.entries,
        libraryTracks,
    ) {
        val entries = playlist?.entries.orEmpty()
        value = withContext(Dispatchers.Default) {
            buildNeteasePlaylistTrackMaps(entries, libraryTracks, emptyList())
        }
    }
    val libraryById = trackMaps.libraryById
    var contextEntryId by remember { mutableStateOf<Long?>(null) }
    var activeMenuEntry by remember(selectedId) { mutableStateOf<NeteaseEntryRecord?>(null) }
    var contextAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var createTracks by remember { mutableStateOf<List<String>?>(null) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("") }
    var showDownloadConfirmCount by remember(selectedId) { mutableStateOf<Int?>(null) }
    var countingDownloadPending by remember(selectedId) { mutableStateOf(false) }
    var showEditSheet by remember { mutableStateOf(false) }
    var editBusy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val pageStateViewModel: NeteasePlaylistStateViewModel = viewModel()
    LaunchedEffect(selectedId) { pageStateViewModel.bindPlaylist(selectedId) }
    var isReordering by pageStateViewModel.isReordering
    var reorderBusy by remember(selectedId) { mutableStateOf(false) }
    var reorderedEntries by remember(selectedId) { mutableStateOf<List<NeteaseEntryRecord>>(emptyList()) }
    var multiSelectMode by pageStateViewModel.multiSelectMode
    var selectedSongIds by pageStateViewModel.selectedSongIds
    var filterQuery by rememberSaveable(selectedId) { mutableStateOf("") }

    val updatedToast = stringResource(R.string.netease_playlist_updated)
    val deletedToast = stringResource(R.string.netease_playlist_deleted)
    val wifiAutoCacheIds by NeteaseRepository.wifiAutoCacheIds.collectAsStateWithLifecycle()
    val downloadProgress by NeteaseRepository.downloadProgress.collectAsStateWithLifecycle()
    val removedTrackToast = stringResource(R.string.netease_track_removed_from_playlist)
    val reorderSavedToast = stringResource(R.string.netease_playlist_reorder_saved)
    val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
    val loadingLabel = stringResource(R.string.netease_loading)
    val radarRefreshFailedLabel = stringResource(R.string.netease_radar_refresh_failed)
    val downloadFailedLabel = stringResource(R.string.netease_download_failed)
    val refreshingLabel = stringResource(R.string.netease_refreshing)
    val downloadInProgressLabel = stringResource(R.string.netease_download_in_progress)
    val downloadNoneLabel = stringResource(R.string.netease_download_none)
    val downloadCancelledLabel = stringResource(R.string.netease_download_cancelled)

    fun playQueue(current: NeteasePlaylistRecord, trackId: String, shuffle: Boolean = false) {
        val entries = current.entries
        if (entries.isEmpty()) return
        scope.launch {
            val ids = withContext(Dispatchers.IO) {
                NeteaseRepository.ensureEntriesMaterialized(entries, ensureCover = false).distinct()
            }
            if (ids.isEmpty()) return@launch
            val index = ids.indexOf(trackId).coerceAtLeast(0)
            val request = PlaybackRequest(ids, index)
            if (shuffle) AndroidPlaybackRuntime.controller().shuffle(request)
            else AndroidPlaybackRuntime.controller().play(request)
        }
    }

    fun downloadOnly(entry: NeteaseEntryRecord) {
        val id = playlist?.id ?: return
        busyId = entry.songId
        scope.launch {
            val result = NeteaseRepository.ensureDownloaded(context, id, entry.songId)
            status = result.fold(onSuccess = { "" }, onFailure = { it.message ?: downloadFailedLabel })
            busyId = null
        }
    }

    fun playEntry(entry: NeteaseEntryRecord) {
        val current = playlist ?: return
        val trackId = NeteaseRepository.entryTrackId(entry.songId)
        Log.d("NeteasePlaylist", "play entry song=${entry.songId} title=${entry.title} -> id=$trackId")
        playQueue(current, trackId)
    }

    fun playAll(shuffle: Boolean) {
        val current = playlist ?: return
        val entries = current.entries
        if (entries.isEmpty()) return
        scope.launch {
            val ids = withContext(Dispatchers.IO) {
                NeteaseRepository.ensureEntriesMaterialized(entries, ensureCover = false).distinct()
            }
            if (ids.isEmpty()) return@launch
            val request = PlaybackRequest(ids, 0)
            if (shuffle) AndroidPlaybackRuntime.controller().shuffle(request)
            else AndroidPlaybackRuntime.controller().play(request)
        }
    }

    val current = playlist
    var verifiedEntryFiles by remember(current?.entries, libraryById) {
        mutableStateOf<DetailEntryFiles?>(null)
    }
    LaunchedEffect(current?.entries, trackMaps) {
        val entries = current?.entries ?: return@LaunchedEffect
        if (trackMaps.entries !== entries) return@LaunchedEffect
        verifiedEntryFiles = withContext(Dispatchers.IO) {
            verifyEntryFiles(context, entries, libraryById, context.filesDir)
        }
    }
    LaunchedEffect(current?.id, loginGeneration) {
        val loaded = current ?: return@LaunchedEffect
        val needsHydration = NeteaseRepository.needsPlaylistHydration(loaded)
        val forceRefreshOnRelogin = loginGeneration > 0 && (needsHydration || status.isNotBlank())
        if (needsHydration || forceRefreshOnRelogin) {
            status = if (loaded.entries.isEmpty()) loadingLabel else refreshingLabel
            val started = System.currentTimeMillis()
            val result = if (forceRefreshOnRelogin) {
                NeteaseRepository.refresh(context, loaded.id)
            } else {
                NeteaseRepository.ensureDynamicLoaded(context, loaded.id)
            }
            Log.d(
                "NeteasePlaylist",
                "open id=${loaded.id} load=${System.currentTimeMillis() - started}ms " +
                    "error=${result.exceptionOrNull()?.message.orEmpty()}",
            )
            status = result.exceptionOrNull()?.message ?: ""
        } else if (
            loaded.id.all(Char::isDigit) ||
            loaded.id.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX)
        ) {
            NeteaseRepository.refresh(context, loaded.id)
                .onFailure { status = it.message.orEmpty() }
        } else if (NeteaseRepository.isRadarPlaylist(loaded)) {
            delay(RadarRefreshDeferMs)
            NeteaseRepository.refresh(context, loaded.id)
                .onFailure {
                    Log.w("NeteasePlaylist", "radar refresh failed id=${loaded.id} err=${it.message}")
                    status = it.message ?: radarRefreshFailedLabel
                }
        }
    }
    if (current == null) {
        Text(
            text = stringResource(R.string.netease_playlists_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalTuneColors.current.textMuted,
            modifier = modifier.padding(horizontal = 16.dp),
        )
        return
    }
    val artistId = remember(current.id) {
        if (current.id.startsWith(NeteaseRepository.ARTIST_PAGE_PREFIX)) {
            current.id.removePrefix(NeteaseRepository.ARTIST_PAGE_PREFIX).takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    val isArtistPage = artistId != null
    var storedCover by remember(current.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(current.coverPath) {
        val validated = withContext(Dispatchers.IO) {
            current.coverPath?.let { candidate -> File(candidate).takeIf { it.isFile }?.absolutePath }
        }
        if (validated != null) storedCover = validated
    }
    val remoteCover = rememberNeteaseImagePath(
        current.coverUrl,
        enabled = storedCover == null,
        sizePx = 800,
        upgradeDelayMs = 900L,
    )
    val heroCoverPath = storedCover ?: remoteCover
    val heroColor = rememberArtworkDominantColor(
        artworkPath = heroCoverPath,
        artworkUrl = current.coverUrl,
    )
    var lastHeroColor by remember(current.id) { mutableStateOf<Color?>(null) }
    val stableHeroColor = heroColor ?: lastHeroColor
    LaunchedEffect(heroColor) {
        heroColor?.let {
            lastHeroColor = it
            onHeroColorChanged(it)
        }
    }
    PlaylistTintedContainer(heroColor = if (isArtistPage) null else stableHeroColor) {
        val colors = LocalTuneColors.current
        val permission = remember(current.id, current.dynamicKind, mine.created, loggedIn) {
            NeteaseRepository.playlistPermission(current.id)
        }
        val canRemoveTrack = loggedIn &&
            (permission == NeteasePlaylistPermission.Liked || permission == NeteasePlaylistPermission.OwnedEditable)
        val isOwnedPlaylist = loggedIn && permission == NeteasePlaylistPermission.OwnedEditable
        val isForeignPlaylist = loggedIn && permission == NeteasePlaylistPermission.ForeignSubscribable
        val isSubscribed = remember(current.id, mine.saved) { mine.saved.any { it.id == current.id } }
        val albumId = remember(current.id) {
            if (current.id.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX)) {
                current.id.removePrefix(NeteaseRepository.ALBUM_PAGE_PREFIX).takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
        LaunchedEffect(albumId, loggedIn) {
            if (loggedIn && albumId != null) NeteaseRepository.checkAlbumSubscribed(albumId)
        }
        val isAlbumSubscribed = remember(albumId, albumSubscribedMap, mine.albums) {
            albumId != null && (albumSubscribedMap[albumId] ?: mine.albums.any { it.id == albumId })
        }
        val isArtistFollowed = remember(artistId, mine.artists) {
            artistId != null && mine.artists.any { it.id == artistId }
        }

        val appleTitleStyle = MaterialTheme.typography.bodyLarge.copy(
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 21.sp,
        )
        val appleArtistStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 19.sp)
        val appleRowPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 0.dp, bottom = 4.dp)
        LaunchedEffect(current.id, current.entries, isReordering) {
            if (isReordering && filterQuery.isNotEmpty()) {
                filterQuery = ""
            } else if (isReordering && reorderedEntries.isEmpty() && current.entries.isNotEmpty()) {
                reorderedEntries = current.entries
            }
        }
        val headerCount = 1 + (if (status.isNotBlank()) 1 else 0)
        val latestHeaderCount = rememberUpdatedState(headerCount)
        val latestReorderedEntries = rememberUpdatedState(reorderedEntries)
        val haptics = LocalHapticFeedback.current
        val listState = rememberLazyListState()
        ReportLazyListHeaderScroll(listState = listState, hasTitle = false)
        val pullDownFilterState = rememberPullDownFilterState(
            listState = listState,
            filterKey = "netease-playlist:${current.id}",
            filterActive = filterQuery.isNotBlank(),
            enabled = !isReordering,
        )
        val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
            val list = latestReorderedEntries.value
            val offset = latestHeaderCount.value
            val fromIndex = from.index - offset
            val toIndex = to.index - offset
            if (fromIndex in list.indices && toIndex in list.indices && fromIndex != toIndex) {
                reorderedEntries = list.toMutableList().apply {
                    add(toIndex, removeAt(fromIndex))
                }
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
        }
        fun saveReorderedTracks() {
            if (reorderBusy) return
            val orderedIds = reorderedEntries.map { it.songId }
            if (orderedIds == current.entries.map { it.songId }) {
                isReordering = false
                return
            }
            reorderBusy = true
            scope.launch {
                NeteaseRepository.reorderNeteasePlaylistTracks(
                    context = context,
                    playlistId = current.id,
                    orderedSongIds = orderedIds,
                ).onSuccess {
                    reorderBusy = false
                    isReordering = false
                    Toast.makeText(context, reorderSavedToast, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    reorderBusy = false
                    Toast.makeText(
                        context,
                        failedTemplate.replace("{err}", err.message.orEmpty()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        val displayEntries = if (isReordering) reorderedEntries else current.entries
        val trimmedQuery = filterQuery.trim()
        val visibleEntries = remember(displayEntries, trimmedQuery, isReordering) {
            if (isReordering || trimmedQuery.isEmpty()) {
                displayEntries
            } else {
                displayEntries.filter { entry ->
                    entry.title.contains(trimmedQuery, ignoreCase = true) ||
                        entry.artists.contains(trimmedQuery, ignoreCase = true) ||
                        entry.album.contains(trimmedQuery, ignoreCase = true)
                }
            }
        }
        val countText = stringResource(
            R.string.netease_playlist_entry_count,
            maxOf(current.entries.size, current.remoteTrackCount),
        )
        val privateBadge = stringResource(R.string.netease_playlist_private_badge)
        val heroMetadata = if (isOwnedPlaylist && current.privacy == 10) {
            "$countText · $privateBadge"
        } else {
            countText
        }
        val isDownloading = current.id in downloadProgress
        LaunchedEffect(isDownloading) {
            if (!isDownloading && status == downloadInProgressLabel) status = ""
        }
        BackHandler(enabled = multiSelectMode) {
            multiSelectMode = false
            selectedSongIds = emptySet()
        }
        val batchHost = LocalBatchChromeHost.current
        val batchId = remember(current.id) { Any() }
        val listHazeState = if (hazeState != null && (isReordering || batchHost == null)) rememberHazeState() else null
        val isDownloadsPage = NeteaseRepository.isDownloadsPage(current.id)

        NeteasePlaylistTopBarHost(
            current = current,
            loggedIn = loggedIn,
            permission = permission,
            albumId = albumId,
            artistId = artistId,
            isOwnedPlaylist = isOwnedPlaylist,
            isForeignPlaylist = isForeignPlaylist,
            isSubscribed = isSubscribed,
            isAlbumSubscribed = isAlbumSubscribed,
            isArtistFollowed = isArtistFollowed,
            wifiAutoCacheIds = wifiAutoCacheIds,
            multiSelectMode = multiSelectMode,
            selectedSongIds = selectedSongIds,
            isReordering = isReordering,
            reorderBusy = reorderBusy,
            onStatusChanged = { status = it },
            onToggleSelectAll = {
                val allSongIds = current.entries.map { it.songId }.toSet()
                selectedSongIds = if (selectedSongIds.size == allSongIds.size) emptySet() else allSongIds
            },
            onExitBatch = {
                multiSelectMode = false
                selectedSongIds = emptySet()
            },
            onEnterBatch = {
                isReordering = false
                multiSelectMode = true
                selectedSongIds = emptySet()
            },
            onCancelReorder = {
                reorderedEntries = current.entries
                isReordering = false
            },
            onSaveReorder = ::saveReorderedTracks,
            onStartReorder = {
                multiSelectMode = false
                selectedSongIds = emptySet()
                reorderedEntries = current.entries
                isReordering = true
            },
            onOpenEditSheet = {
                editError = null
                showEditSheet = true
            },
            onOpenDeleteConfirm = { showDeleteConfirm = true },
        )

        NeteasePlaylistBatchHostEffect(
            batchHost = batchHost,
            batchId = batchId,
            multiSelectMode = multiSelectMode,
            current = current,
            selectedSongIds = selectedSongIds,
            libraryById = libraryById,
            loggedIn = loggedIn,
            canRemoveTrack = canRemoveTrack,
            failedTemplate = failedTemplate,
            onTrackContextBottomSheet = onTrackContextBottomSheet,
            onClearSelection = {
                multiSelectMode = false
                selectedSongIds = emptySet()
            },
        )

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
                val bodyFadeAlpha = rememberDetailsBodyFadeAlpha()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(
                        bottom = contentPadding.calculateBottomPadding() + if ((batchHost == null && multiSelectMode) || isReordering) 84.dp else 0.dp,
                    ),
                    overscrollEffect = heroOverscroll,
                ) {
                    item(key = "netease-hero", contentType = "netease-hero") {
                        val heroContent: @Composable () -> Unit = {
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
                                    title = current.name,
                                    metadata = heroMetadata,
                                    playLabel = stringResource(R.string.player_play),
                                    shuffleLabel = stringResource(R.string.player_shuffle),
                                    moreLabel = stringResource(
                                        if (isDownloading) R.string.netease_download_all_cancel_label else R.string.netease_download_all,
                                    ),
                                    moreSymbol = MaterialSymbols.ArrowDownward,
                                    showMoreAction = !isDownloadsPage && !isReordering,
                                    moreBusy = isDownloading,
                                    zoomKey = "playlist-cover:${current.id}",
                                    identity = current.id,
                                    artworkPath = heroCoverPath,
                                    artworkUrl = current.coverUrl,
                                    fallbackSymbol = MaterialSymbols.QueueMusic,
                                    enableCardInspect = artistId == null,
                                    reduceTransparency = reduceTransparency,
                                    modifier = Modifier.fillMaxWidth().padding(
                                        start = 24.dp,
                                        top = 0.dp,
                                        end = 24.dp,
                                        bottom = 20.dp,
                                    ),
                                    onPlayClick = { playAll(false) },
                                    onShuffleClick = { playAll(true) },
                                    onMoreClick = {
                                        if (isDownloading) {
                                            NeteaseRepository.cancelDownloadAll(current.id)
                                            status = downloadCancelledLabel
                                            Toast.makeText(context, downloadCancelledLabel, Toast.LENGTH_SHORT).show()
                                        } else if (!countingDownloadPending) {
                                            countingDownloadPending = true
                                            scope.launch {
                                                try {
                                                    val pendingCount = NeteaseRepository.countPendingDownloads(context, current.id)
                                                    if (pendingCount <= 0) {
                                                        status = downloadNoneLabel
                                                        Toast.makeText(context, downloadNoneLabel, Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        showDownloadConfirmCount = pendingCount
                                                    }
                                                } finally {
                                                    countingDownloadPending = false
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                        }
                        if (isArtistPage) {
                            ArtworkHeroBackdrop(
                                heroCoverPath,
                                Modifier.fillMaxWidth(),
                                onDominantColorChanged = onHeroColorChanged,
                                reduceTransparency = reduceTransparency,
                                overscrollEffect = heroOverscroll,
                                artworkUrl = current.coverUrl,
                                content = heroContent,
                            )
                        } else {
                            SolidThemeHeroBackdrop(
                                Modifier.fillMaxWidth(),
                                overscrollEffect = heroOverscroll,
                                content = heroContent,
                            )
                        }
                    }
                    if (status.isNotBlank()) {
                        item(key = "netease-status") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                    modifier = Modifier.weight(1f),
                                )
                                if (sessionExpired) {
                                    Text(
                                        text = stringResource(R.string.netease_relogin_action),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(onClick = onOpenAccount)
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (visibleEntries.isEmpty() && trimmedQuery.isNotEmpty()) {
                        item(key = "netease-playlist-filter-empty", contentType = "netease-playlist-filter-empty") {
                            HeroCard(
                                symbol = MaterialSymbols.Search,
                                title = stringResource(R.string.tracks_no_match_title),
                                description = stringResource(R.string.filter_no_match_description),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                            )
                        }
                    }
                    itemsIndexed(
                        visibleEntries,
                        key = { _, entry -> entry.songId },
                        contentType = { _, _ -> "netease_playlist_track" },
                    ) { index, entry ->
                        val songId = entry.songId
                        Box(Modifier.fillMaxWidth().graphicsLayer { alpha = bodyFadeAlpha.value }) {
                            val trackId = NeteaseRepository.entryTrackId(songId)
                            val verified = verifiedEntryFiles
                            val downloaded = if (verified != null) {
                                songId in verified.downloaded
                            } else {
                                entry.downloadedFile != null || libraryById[trackId]?.audioPath != null
                            }
                            val rowArtworkPath = if (verified != null) verified.artwork[songId] else entry.coverPath
                            if (isReordering) {
                                ReorderableItem(reorderableState, key = songId) { isDragging ->
                                    TrackRow(
                                        title = entry.title,
                                        artist = entry.artists.ifBlank { stringResource(R.string.common_unknown_artist) },
                                        artworkPath = rowArtworkPath,
                                        artworkUrl = entry.coverUrl,
                                        contentPadding = appleRowPadding,
                                        artworkCornerRadius = 4.dp,
                                        titleStyle = appleTitleStyle,
                                        artistStyle = appleArtistStyle,
                                        moreButtonWidth = 38.dp,
                                        modifier = Modifier.fillMaxWidth().then(
                                            if (isDragging) {
                                                Modifier.background(if (reduceTransparency) colors.glassOpaque else colors.glassElevated)
                                                    .border(0.5.dp, colors.borderGlass)
                                            } else {
                                                Modifier
                                            },
                                        ),
                                        trailingContent = {
                                            IconButton(
                                                onClick = {
                                                    if (index > 0 && !reorderBusy) {
                                                        reorderedEntries = reorderedEntries.toMutableList().apply {
                                                            add(index - 1, removeAt(index))
                                                        }
                                                    }
                                                },
                                                enabled = index > 0 && !reorderBusy,
                                                modifier = Modifier.width(34.dp).height(48.dp),
                                            ) {
                                                MaterialSymbol(
                                                    symbol = MaterialSymbols.ArrowUpward,
                                                    contentDescription = stringResource(R.string.netease_playlist_move_up),
                                                    size = 18.dp,
                                                    tint = if (index > 0 && !reorderBusy) colors.textMain else colors.textMuted.copy(alpha = 0.35f),
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    if (index < displayEntries.lastIndex && !reorderBusy) {
                                                        reorderedEntries = reorderedEntries.toMutableList().apply {
                                                            add(index + 1, removeAt(index))
                                                        }
                                                    }
                                                },
                                                enabled = index < displayEntries.lastIndex && !reorderBusy,
                                                modifier = Modifier.width(34.dp).height(48.dp),
                                            ) {
                                                MaterialSymbol(
                                                    symbol = MaterialSymbols.ArrowDownward,
                                                    contentDescription = stringResource(R.string.netease_playlist_move_down),
                                                    size = 18.dp,
                                                    tint = if (index < displayEntries.lastIndex && !reorderBusy) colors.textMain else colors.textMuted.copy(alpha = 0.35f),
                                                )
                                            }
                                            Box(
                                                modifier = Modifier.size(44.dp).longPressDraggableHandle(),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                MaterialSymbol(
                                                    symbol = MaterialSymbols.Menu,
                                                    contentDescription = stringResource(R.string.playlist_reorder_drag_handle),
                                                    size = 20.dp,
                                                    tint = if (isDragging) colors.textMain else colors.textMuted,
                                                )
                                            }
                                        },
                                    )
                                }
                            } else if (multiSelectMode) {
                                val isSelected = songId in selectedSongIds
                                val rowTint by animateColorAsState(
                                    targetValue = if (isSelected) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                                    animationSpec = if (LocalReduceMotion.current) snap() else tween(180, easing = FastOutSlowInEasing),
                                    label = "netease-playlist-batch-row-tint",
                                )
                                TrackRow(
                                    title = entry.title,
                                    artist = entry.artists.ifBlank { stringResource(R.string.common_unknown_artist) },
                                    artworkPath = rowArtworkPath,
                                    artworkUrl = entry.coverUrl,
                                    contentPadding = appleRowPadding,
                                    artworkCornerRadius = 4.dp,
                                    titleStyle = appleTitleStyle,
                                    artistStyle = appleArtistStyle,
                                    moreButtonWidth = 38.dp,
                                    modifier = Modifier.background(rowTint),
                                    onClick = {
                                        selectedSongIds = if (isSelected) selectedSongIds - songId else selectedSongIds + songId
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
                                val anchorHolder = remember(songId) { TrackMenuAnchorCoordinates() }
                                val rowMenuOrigin = remember(songId) { TrackRowMenuOrigin() }
                                val openMenu = remember(entry, anchorHolder, rowMenuOrigin) {
                                    {
                                        contextAnchorBounds = if (rowMenuOrigin.openedFromMore) {
                                            rowMenuOrigin.moreButtonBounds ?: anchorHolder.boundsInRoot()
                                        } else {
                                            anchorHolder.boundsInRoot()
                                        }
                                        activeMenuEntry = entry
                                        contextEntryId = songId
                                    }
                                }
                                CompositionLocalProvider(LocalTrackRowMenuOrigin provides rowMenuOrigin) {
                                    TrackRow(
                                        title = entry.title,
                                        artist = entry.artists.ifBlank { stringResource(R.string.common_unknown_artist) },
                                        artworkPath = rowArtworkPath,
                                        artworkUrl = entry.coverUrl,
                                        contentPadding = appleRowPadding,
                                        artworkCornerRadius = 4.dp,
                                        titleStyle = appleTitleStyle,
                                        artistStyle = appleArtistStyle,
                                        moreButtonWidth = 38.dp,
                                        modifier = Modifier.trackMenuAnchor(anchorHolder),
                                        onClick = { playEntry(entry) },
                                        onMoreClick = openMenu,
                                        onLongClick = openMenu,
                                        trailingContent = {
                                            if (busyId == songId) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                MaterialSymbol(
                                                    symbol = if (downloaded) MaterialSymbols.MusicNote else MaterialSymbols.ArrowDownward,
                                                    contentDescription = stringResource(
                                                        if (downloaded) R.string.netease_state_downloaded else R.string.netease_state_missing,
                                                    ),
                                                    size = 18.dp,
                                                    tint = if (downloaded) colors.primary else colors.textMuted,
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    rowMenuOrigin.openedFromMore = true
                                                    openMenu()
                                                },
                                                modifier = Modifier
                                                    .width(38.dp)
                                                    .height(48.dp)
                                                    .onGloballyPositioned { coords ->
                                                        if (coords.isAttached) rowMenuOrigin.moreButtonBounds = coords.boundsInRoot()
                                                    },
                                            ) {
                                                MaterialSymbol(
                                                    symbol = MaterialSymbols.MoreVert,
                                                    contentDescription = stringResource(R.string.album_row_more_options),
                                                    size = 20.dp,
                                                    tint = colors.textMuted,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                            if (index < visibleEntries.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 76.dp, end = 16.dp),
                                    color = colors.borderGlass,
                                )
                            }
                        }
                    }
                }
            }

            if (isReordering) {
                NeteasePlaylistReorderBar(
                    reorderBusy = reorderBusy,
                    listHazeState = listHazeState,
                    contentPadding = contentPadding,
                    onCancel = {
                        reorderedEntries = current.entries
                        isReordering = false
                    },
                    onSave = ::saveReorderedTracks,
                )
            }

            if (batchHost == null && multiSelectMode) {
                val selectedEntries = remember(selectedSongIds, current.entries) {
                    current.entries.filter { it.songId in selectedSongIds }
                }
                NeteasePlaylistBatchActionBarContent(
                    playlistId = current.id,
                    selectedEntries = selectedEntries,
                    loggedIn = loggedIn,
                    canRemoveTrack = canRemoveTrack,
                    libraryById = libraryById,
                    failedTemplate = failedTemplate,
                    onTrackContextBottomSheet = onTrackContextBottomSheet,
                    onClearSelection = {
                        multiSelectMode = false
                        selectedSongIds = emptySet()
                    },
                    hazeState = listHazeState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 20.dp, end = 20.dp, bottom = contentPadding.calculateBottomPadding()),
                )
            }
        }

        NeteasePlaylistDialogs(
            current = current,
            createTracks = createTracks,
            onDismissCreateTracks = { createTracks = null },
            showEditSheet = showEditSheet,
            editBusy = editBusy,
            editError = editError,
            onDismissEditSheet = {
                showEditSheet = false
                editError = null
            },
            onEditBusyChanged = { editBusy = it },
            onEditErrorChanged = { editError = it },
            showDeleteConfirm = showDeleteConfirm,
            onDismissDeleteConfirm = { showDeleteConfirm = false },
            showDownloadConfirmCount = showDownloadConfirmCount,
            onDismissDownloadConfirm = { showDownloadConfirmCount = null },
            onStartDownloadAll = { targetId ->
                status = downloadInProgressLabel
                NeteaseRepository.startDownloadAll(context, targetId)
            },
            onNavigateBack = onNavigateBack,
            updatedToast = updatedToast,
            deletedToast = deletedToast,
            failedTemplate = failedTemplate,
            scope = scope,
        )

        activeMenuEntry?.let { menuEntry ->
            NeteasePlaylistTrackContextMenu(
                entry = menuEntry,
                playlistId = current.id,
                expanded = contextEntryId == menuEntry.songId,
                anchorBoundsInRoot = contextAnchorBounds,
                canRemoveTrack = canRemoveTrack,
                hazeState = hazeState,
                libraryById = libraryById,
                removedTrackToast = removedTrackToast,
                failedTemplate = failedTemplate,
                onDismiss = { if (contextEntryId == menuEntry.songId) contextEntryId = null },
                onDownload = { downloadOnly(menuEntry) },
                onOpenAlbum = onOpenAlbum,
                onOpenArtist = onOpenArtist,
                onTrackContextBottomSheet = onTrackContextBottomSheet,
                onCreatePlaylistRequested = { trackIds -> createTracks = trackIds },
            )
        }
    }
}
