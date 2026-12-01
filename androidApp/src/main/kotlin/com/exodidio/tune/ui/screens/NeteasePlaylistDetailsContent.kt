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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.exodidio.tune.R
import com.exodidio.tune.library.stagePlaylistArtwork
import com.exodidio.tune.netease.DiscoverPlaylist
import com.exodidio.tune.netease.MineAlbum
import com.exodidio.tune.netease.MineArtist
import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteaseFeedLoader
import com.exodidio.tune.netease.NeteasePlaylistPermission
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.player.PlaybackRequest
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.PlaylistMutation
import com.exodidio.tune.sync.PlaylistMutationOperation
import com.exodidio.tune.sync.PlaylistMutationPayload
import com.exodidio.tune.ui.components.ArtworkHeroBackdrop
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.ContextActionMenuEntry
import com.exodidio.tune.ui.components.DetailHero
import com.exodidio.tune.ui.navigation.rememberDetailsBodyFadeAlpha
import com.exodidio.tune.ui.components.HeroCard
import com.exodidio.tune.ui.components.LibraryTextFilter
import com.exodidio.tune.ui.components.LibraryTextFilterSlot
import com.exodidio.tune.ui.components.LocalBatchChromeHost
import com.exodidio.tune.ui.components.LocalControlStyle
import com.exodidio.tune.ui.components.LocalLiquidGlassBlurDp
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.MultiSelectActionBar
import com.exodidio.tune.ui.components.MultiSelectCheckBadge
import com.exodidio.tune.ui.components.PageTopBarOverride
import com.exodidio.tune.ui.components.ProvidePageTopBar
import com.exodidio.tune.ui.components.buildBatchPageTopBarOverride
import com.exodidio.tune.ui.components.ReportLazyListHeaderScroll
import com.exodidio.tune.ui.components.SolidThemeHeroBackdrop
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackContextMenu
import com.exodidio.tune.ui.components.TrackContextMenuActions
import com.exodidio.tune.ui.components.TrackMenuAnchorCoordinates
import com.exodidio.tune.ui.components.TrackRowMenuOrigin
import com.exodidio.tune.ui.components.TrackRow
import com.exodidio.tune.ui.components.TuneDialog
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TunePillButtonVariant
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.rememberArtworkDominantColor
import com.exodidio.tune.ui.components.rememberAnimatedGlassTint
import com.exodidio.tune.ui.components.rememberPullDownFilterState
import com.exodidio.tune.ui.components.trackMenuAnchor
import com.exodidio.tune.ui.components.tuneLiquidGlassBackground
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.PlaylistTintedContainer
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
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
    onOpenAlbum: (String) -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onOpenAccount: () -> Unit = {},
    onTrackContextBottomSheet: ((TrackContextBottomSheetRequest) -> Unit)? = null,
    onNavigateBack: () -> Unit = {},
    onHeroColorChanged: (androidx.compose.ui.graphics.Color) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by NeteaseRepository.activePlaylists.collectAsStateWithLifecycle()
    val selectedId by NeteaseRepository.selectedPlaylistId.collectAsStateWithLifecycle()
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
    var contextAnchorBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var createTracks by remember { mutableStateOf<List<String>?>(null) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("") }
    var showDownloadConfirmCount by remember(selectedId) { mutableStateOf<Int?>(null) }
    var countingDownloadPending by remember(selectedId) { mutableStateOf(false) }
    var showEditSheet by remember { mutableStateOf(false) }
    var editBusy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val pageStateViewModel: NeteasePlaylistStateViewModel =
        viewModel(key = "netease-playlist-state:$selectedId")
    var isReordering by pageStateViewModel.isReordering
    var reorderBusy by remember(selectedId) { mutableStateOf(false) }
    var reorderedEntries by remember(selectedId) { mutableStateOf<List<NeteaseEntryRecord>>(emptyList()) }
    var multiSelectMode by pageStateViewModel.multiSelectMode
    var selectedSongIds by pageStateViewModel.selectedSongIds
    var filterQuery by rememberSaveable(selectedId) { mutableStateOf("") }

    val updatedToast = stringResource(R.string.netease_playlist_updated)
    val deletedToast = stringResource(R.string.netease_playlist_deleted)
    val subscribedToast = stringResource(R.string.netease_playlist_subscribed)
    val unsubscribedToast = stringResource(R.string.netease_playlist_unsubscribed)
    val albumSubscribedToast = stringResource(R.string.netease_album_subscribed)
    val albumUnsubscribedToast = stringResource(R.string.netease_album_unsubscribed)
    val artistFollowedToast = stringResource(R.string.netease_artist_followed)
    val artistUnfollowedToast = stringResource(R.string.netease_artist_unfollowed)
    val wifiAutoCacheIds by NeteaseRepository.wifiAutoCacheIds.collectAsStateWithLifecycle()
    val downloadProgress by NeteaseRepository.downloadProgress.collectAsStateWithLifecycle()
    val wifiCacheEnabledToast = stringResource(R.string.netease_wifi_auto_cache_enabled)
    val wifiCacheDisabledToast = stringResource(R.string.netease_wifi_auto_cache_disabled)
    val dailyRefreshedToast = stringResource(R.string.netease_daily_refreshed)
    val removedTrackToast = stringResource(R.string.netease_track_removed_from_playlist)
    val reorderSavedToast = stringResource(R.string.netease_playlist_reorder_saved)
    val privacyPublicDoneToast = stringResource(R.string.netease_playlist_privacy_public_done)
    val privacyPrivateDoneToast = stringResource(R.string.netease_playlist_privacy_private_done)
    val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
    val loadingLabel = stringResource(R.string.netease_loading)
    val radarRefreshFailedLabel = stringResource(R.string.netease_radar_refresh_failed)
    val downloadFailedLabel = stringResource(R.string.netease_download_failed)
    val refreshingLabel = stringResource(R.string.netease_refreshing)
    val refreshFailedLabel = stringResource(R.string.netease_refresh_failed)
    val downloadInProgressLabel = stringResource(R.string.netease_download_in_progress)
    val downloadNoneLabel = stringResource(R.string.netease_download_none)
    val downloadCancelledLabel = stringResource(R.string.netease_download_cancelled)
    val saveFailedLabel = stringResource(R.string.netease_save_failed)

    fun playableId(entry: NeteaseEntryRecord): String = NeteaseRepository.entryTrackId(entry.songId)

    fun playQueue(current: com.exodidio.tune.netease.NeteasePlaylistRecord, trackId: String, shuffle: Boolean = false) {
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
        val trackId = playableId(entry)
        Log.d(
            "NeteasePlaylist",
            "play entry song=${entry.songId} title=${entry.title} -> id=$trackId",
        )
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
    // 逐行判断下载态/封面要 stat 文件：不在组合首帧做全量 O(N) 同步循环；
    // 仅在 trackMaps 就绪后在 IO 校验一次，校验前按行就地乐观判断可见行。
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
    LaunchedEffect(loggedIn, loginGeneration) {
        if (loggedIn) NeteaseRepository.loadMine(force = loginGeneration > 0)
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
        } else if (NeteaseRepository.isRadarPlaylist(loaded)) {
            // 雷达每日更新：每次打开都用云端最新内容覆盖，旧条目先展示、后台替换。
            // 先等缩放转场走完再发请求：刷新结果（条目替换+封面解码）落在转场收尾会掉一帧。
            kotlinx.coroutines.delay(RadarRefreshDeferMs)
            NeteaseRepository.refresh(context, loaded.id)
                .onFailure {
                    Log.w("NeteasePlaylist", "radar refresh failed id=${loaded.id} err=${it.message}")
                    // 后台刷新失败要在页面内说清楚：旧条目继续可用，但不能假装刷新成功。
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
    // 封面路径会从占位路径切到最终路径：只有新文件真实验证通过才替换，旧封面继续顶住，避免中途空白。
    var storedCover by remember(current.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(current.coverPath) {
        val validated = withContext(Dispatchers.IO) {
            current.coverPath?.let { candidate -> File(candidate).takeIf { it.isFile }?.absolutePath }
        }
        if (validated != null) storedCover = validated
    }
    // 已有低清封面时，800px 升级延后到缩放转场结束，避免"替换那一帧"掉帧。
    val remoteCover = rememberNeteaseImagePath(
        current.coverUrl,
        enabled = storedCover == null,
        sizePx = 800,
        upgradeDelayMs = 900L,
    )
    // 搜索来源的封面与详情载荷封面本就是两张图：允许替换，但交给 DetailHero 做交叉淡化。
    val heroCoverPath = storedCover ?: remoteCover
    val heroColor = rememberArtworkDominantColor(
        artworkPath = heroCoverPath,
        artworkUrl = current.coverUrl,
    )
    // 封面路径切换（占位封面 → 下载封面）会让取色短暂变 null；沿用上一次颜色，避免整页闪白。
    var lastHeroColor by remember(current.id) { mutableStateOf<androidx.compose.ui.graphics.Color?>(null) }
    val stableHeroColor = heroColor ?: lastHeroColor
    // 只上报已取到的颜色：null 会清掉上一轮染色，造成“底色先有再闪掉再恢复”。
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
    val isSubscribed = remember(current.id, mine.saved) {
        mine.saved.any { it.id == current.id }
    }
    val albumId = remember(current.id) {
        if (current.id.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX)) {
            current.id.removePrefix(NeteaseRepository.ALBUM_PAGE_PREFIX).takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    LaunchedEffect(albumId, loggedIn) {
        if (loggedIn && albumId != null) {
            NeteaseRepository.checkAlbumSubscribed(albumId)
        }
    }
    val isAlbumSubscribed = remember(albumId, albumSubscribedMap, mine.albums) {
        albumId != null && (albumSubscribedMap[albumId] ?: mine.albums.any { it.id == albumId })
    }
    val isArtistFollowed = remember(artistId, mine.artists) {
        artistId != null && mine.artists.any { it.id == artistId }
    }

    // Apple Music 播放列表行：高 56dp、封面 48dp/圆角 4dp、标题 17sp、歌手 15sp、右侧菜单贴边 38dp。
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
        if (!isDownloading && status == downloadInProgressLabel) {
            status = ""
        }
    }
    BackHandler(enabled = multiSelectMode) {
        multiSelectMode = false
        selectedSongIds = emptySet()
    }
    val batchHost = LocalBatchChromeHost.current
    val batchId = remember(current.id) { Any() }
    val listHazeState = if (hazeState != null && (isReordering || batchHost == null)) rememberHazeState() else null
    val latestCurrent = rememberUpdatedState(current)
    val latestCurrentEntries by rememberUpdatedState(current.entries)
    val latestLibraryById by rememberUpdatedState(libraryById)
    val latestLoggedIn by rememberUpdatedState(loggedIn)
    val latestCanRemoveTrack by rememberUpdatedState(canRemoveTrack)
    val latestOnTrackContextBottomSheet by rememberUpdatedState(onTrackContextBottomSheet)
    val latestAlbumId = rememberUpdatedState(albumId)
    val latestArtistId = rememberUpdatedState(artistId)
    val latestIsOwnedPlaylist = rememberUpdatedState(isOwnedPlaylist)
    val latestIsForeignPlaylist = rememberUpdatedState(isForeignPlaylist)
    val latestIsSubscribed = rememberUpdatedState(isSubscribed)
    val latestIsAlbumSubscribed = rememberUpdatedState(isAlbumSubscribed)
    val latestIsArtistFollowed = rememberUpdatedState(isArtistFollowed)
    val latestWifiAutoCacheIds = rememberUpdatedState(wifiAutoCacheIds)
    val latestReorderBusy = rememberUpdatedState(reorderBusy)
    val latestSaveReorderedTracks = rememberUpdatedState(::saveReorderedTracks)

    val isDownloadsPage = NeteaseRepository.isDownloadsPage(current.id)
    val batchEnterLabel = stringResource(R.string.batch_select_enter)
    val moreLabel = stringResource(R.string.album_row_more_options)
    val reorderTitleLabel = stringResource(R.string.netease_playlist_reorder)
    val reorderCancelLabel = stringResource(R.string.cancel)
    val reorderSaveLabel = stringResource(R.string.netease_playlist_reorder_save)
    val refreshMenuLabel = stringResource(R.string.netease_refresh)
    val dailyRefreshMenuLabel = stringResource(R.string.netease_daily_refresh)
    val albumSubLabel = stringResource(R.string.netease_album_subscribe)
    val albumUnsubLabel = stringResource(R.string.netease_album_unsubscribe)
    val artistFollowLabel = stringResource(R.string.netease_artist_follow)
    val artistUnfollowLabel = stringResource(R.string.netease_artist_unfollow)
    val makePublicLabel = stringResource(R.string.netease_playlist_privacy_make_public)
    val makePrivateLabel = stringResource(R.string.netease_playlist_privacy_make_private)
    val editLabel = stringResource(R.string.netease_playlist_edit)
    val deleteLabel = stringResource(R.string.netease_playlist_delete)
    val subscribeLabel = stringResource(R.string.netease_playlist_subscribe)
    val unsubscribeLabel = stringResource(R.string.netease_playlist_unsubscribe)
    val wifiOnLabel = stringResource(R.string.netease_wifi_auto_cache_on)
    val wifiOffLabel = stringResource(R.string.netease_wifi_auto_cache_off)
    val dynamicSnapshotLabel = stringResource(R.string.netease_save_snapshot_dynamic)
    val staticSnapshotLabel = stringResource(R.string.netease_save_snapshot)
    val savedSnapshotDoneLabel = stringResource(R.string.netease_saved_snapshot)
    val savedToPlaylistsDoneLabel = stringResource(R.string.netease_saved_to_playlists)

    val batchTitle = stringResource(R.string.batch_select_count, selectedSongIds.size)
    val allSongsSelected = current.entries.isNotEmpty() && selectedSongIds.size == current.entries.size
    val batchSelectAllLabel = stringResource(
        if (allSongsSelected) R.string.batch_select_none else R.string.batch_select_all,
    )
    val batchDoneLabel = stringResource(R.string.batch_select_exit)
    val topBarEnabled = multiSelectMode || isReordering || !isDownloadsPage || current.entries.isNotEmpty()
    val topBarSignature = when {
        multiSelectMode -> listOf("batch", batchTitle, allSongsSelected, colors.primary.value)
        isReordering -> listOf("reorder", current.id, reorderBusy)
        isDownloadsPage -> listOf("downloads", current.id, current.entries.isNotEmpty(), batchEnterLabel)
        else -> listOf("normal", current.id, current.entries.isNotEmpty(), moreLabel, batchEnterLabel)
    }
    ProvidePageTopBar(
        enabled = topBarEnabled,
        signature = topBarSignature,
    ) {
        when {
            multiSelectMode -> buildBatchPageTopBarOverride(
                title = batchTitle,
                allSelected = allSongsSelected,
                selectAllLabel = batchSelectAllLabel,
                doneLabel = batchDoneLabel,
                primaryColor = colors.primary,
                onToggleSelectAll = {
                    val allSongIds = latestCurrentEntries.map { it.songId }.toSet()
                    selectedSongIds = if (selectedSongIds.size == allSongIds.size) emptySet() else allSongIds
                },
                onExit = {
                    multiSelectMode = false
                    selectedSongIds = emptySet()
                },
            )
            isReordering -> PageTopBarOverride(
                title = reorderTitleLabel,
                actionsSpec = TuneTopBarActionsSpec(
                    capsuleActions = listOf(
                        TuneHeaderActionItem(
                            id = "netease-reorder-cancel",
                            symbol = MaterialSymbols.Close,
                            label = reorderCancelLabel,
                            onClick = {
                                if (!latestReorderBusy.value) {
                                    reorderedEntries = latestCurrent.value.entries
                                    isReordering = false
                                }
                            },
                        ),
                        TuneHeaderActionItem(
                            id = "netease-reorder-save",
                            symbol = MaterialSymbols.Check,
                            label = reorderSaveLabel,
                            onClick = { latestSaveReorderedTracks.value() },
                        ),
                    ),
                ),
            )
            isDownloadsPage -> PageTopBarOverride(
                actionsSpec = TuneTopBarActionsSpec(
                    primaryAction = TuneHeaderActionItem(
                        id = "netease-downloads-batch",
                        symbol = MaterialSymbols.Checklist,
                        label = batchEnterLabel,
                        onClick = {
                            isReordering = false
                            multiSelectMode = true
                            selectedSongIds = emptySet()
                        },
                    ),
                ),
            )
            else -> {
                val moreMenu = TuneHeaderPrimaryMenuSpec(
                    key = "netease-playlist-menu:${latestCurrent.value.id}",
                    width = 220.dp,
                    offset = DpOffset(x = (-8).dp, y = 8.dp),
                    shape = RoundedCornerShape(28.dp),
                ) { dismiss ->
                            val cur = latestCurrent.value
                            val curLoggedIn = latestLoggedIn
                            val curAlbumId = latestAlbumId.value
                            val curArtistId = latestArtistId.value
                            val curOwned = latestIsOwnedPlaylist.value
                            val curForeign = latestIsForeignPlaylist.value
                            val curSubscribed = latestIsSubscribed.value
                            val curAlbumSub = latestIsAlbumSubscribed.value
                            val curArtistFollowed = latestIsArtistFollowed.value
                            val curWifiAutoIds = latestWifiAutoCacheIds.value
                            ContextActionMenu(
                                entries = buildList {
                                    add(
                                        ContextActionMenuEntry.Action(
                                            label = refreshMenuLabel,
                                            symbol = MaterialSymbols.Refresh,
                                        ) {
                                            dismiss()
                                            status = refreshingLabel
                                            scope.launch {
                                                status = NeteaseRepository.refresh(context, cur.id)
                                                    .fold(onSuccess = { "" }, onFailure = { it.message ?: refreshFailedLabel })
                                            }
                                        },
                                    )
                                    if (cur.id == NeteaseRepository.DAILY_ID && curLoggedIn) {
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = dailyRefreshMenuLabel,
                                                symbol = MaterialSymbols.Sync,
                                            ) {
                                                dismiss()
                                                status = refreshingLabel
                                                scope.launch {
                                                    NeteaseRepository.refreshDailyRecommend(context)
                                                        .onSuccess {
                                                            status = ""
                                                            Toast.makeText(context, dailyRefreshedToast, Toast.LENGTH_SHORT).show()
                                                        }
                                                        .onFailure { err ->
                                                            val msg = err.message ?: refreshFailedLabel
                                                            status = msg
                                                            Toast.makeText(
                                                                context,
                                                                failedTemplate.replace("{err}", msg),
                                                                Toast.LENGTH_SHORT,
                                                            ).show()
                                                        }
                                                }
                                            },
                                        )
                                    }
                                    if (curAlbumId != null && curLoggedIn) {
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (curAlbumSub) albumUnsubLabel else albumSubLabel,
                                                symbol = if (curAlbumSub) MaterialSymbols.PlaylistRemove else MaterialSymbols.PlaylistAdd,
                                            ) {
                                                val nextSubscribed = !curAlbumSub
                                                dismiss()
                                                scope.launch {
                                                    val albumCard = MineAlbum(
                                                        id = curAlbumId,
                                                        name = cur.name,
                                                        artistName = cur.entries.firstOrNull()?.artists.orEmpty(),
                                                        coverUrl = cur.coverUrl,
                                                        trackCount = cur.entries.size.takeIf { it > 0 } ?: cur.remoteTrackCount,
                                                        subTimeMs = System.currentTimeMillis(),
                                                    )
                                                    NeteaseRepository.setAlbumSubscribed(
                                                        context = context,
                                                        album = albumCard,
                                                        albumId = curAlbumId,
                                                        subscribe = nextSubscribed,
                                                    ).onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            if (nextSubscribed) albumSubscribedToast else albumUnsubscribedToast,
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }.onFailure { err ->
                                                        Toast.makeText(
                                                            context,
                                                            failedTemplate.replace("{err}", err.message.orEmpty()),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (curArtistId != null && curLoggedIn) {
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (curArtistFollowed) artistUnfollowLabel else artistFollowLabel,
                                                symbol = if (curArtistFollowed) MaterialSymbols.HeartMinus else MaterialSymbols.HeartPlus,
                                            ) {
                                                val nextFollowed = !curArtistFollowed
                                                dismiss()
                                                scope.launch {
                                                    val artistCard = MineArtist(
                                                        id = curArtistId,
                                                        name = cur.name,
                                                        coverUrl = cur.coverUrl,
                                                    )
                                                    NeteaseRepository.setArtistFollowed(
                                                        context = context,
                                                        artist = artistCard,
                                                        artistId = curArtistId,
                                                        follow = nextFollowed,
                                                    ).onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            if (nextFollowed) artistFollowedToast else artistUnfollowedToast,
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }.onFailure { err ->
                                                        Toast.makeText(
                                                            context,
                                                            failedTemplate.replace("{err}", err.message.orEmpty()),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (curOwned) {
                                        add(ContextActionMenuEntry.Divider)
                                        if (cur.entries.size > 1) {
                                            add(
                                                ContextActionMenuEntry.Action(
                                                    label = reorderTitleLabel,
                                                    symbol = MaterialSymbols.Menu,
                                                ) {
                                                    dismiss()
                                                    multiSelectMode = false
                                                    selectedSongIds = emptySet()
                                                    reorderedEntries = cur.entries
                                                    isReordering = true
                                                },
                                            )
                                        }
                                        val currentlyPrivate = cur.privacy == 10
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (currentlyPrivate) makePublicLabel else makePrivateLabel,
                                                symbol = MaterialSymbols.Info,
                                            ) {
                                                val makePrivate = !currentlyPrivate
                                                dismiss()
                                                scope.launch {
                                                    NeteaseRepository.updateNeteasePlaylistPrivacy(
                                                        context = context,
                                                        playlistId = cur.id,
                                                        privacyPrivate = makePrivate,
                                                    ).onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            if (makePrivate) privacyPrivateDoneToast else privacyPublicDoneToast,
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }.onFailure { err ->
                                                        Toast.makeText(
                                                            context,
                                                            failedTemplate.replace("{err}", err.message.orEmpty()),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            },
                                        )
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = editLabel,
                                                symbol = MaterialSymbols.Edit,
                                            ) {
                                                dismiss()
                                                editError = null
                                                showEditSheet = true
                                            },
                                        )
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = deleteLabel,
                                                symbol = MaterialSymbols.Delete,
                                                destructive = true,
                                            ) {
                                                dismiss()
                                                showDeleteConfirm = true
                                            },
                                        )
                                    }
                                    if (curForeign) {
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (curSubscribed) unsubscribeLabel else subscribeLabel,
                                                symbol = if (curSubscribed) MaterialSymbols.PlaylistRemove else MaterialSymbols.PlaylistAdd,
                                            ) {
                                                val nextSubscribed = !curSubscribed
                                                dismiss()
                                                scope.launch {
                                                    val card = DiscoverPlaylist(
                                                        id = cur.id,
                                                        name = cur.name,
                                                        subtitle = cur.description,
                                                        coverUrl = cur.coverUrl,
                                                        coverPath = cur.coverPath,
                                                        trackCount = cur.entries.size.takeIf { it > 0 } ?: cur.remoteTrackCount,
                                                    )
                                                    NeteaseRepository.setNeteasePlaylistSubscribed(
                                                        context = context,
                                                        playlist = card,
                                                        playlistId = cur.id,
                                                        subscribe = nextSubscribed,
                                                    ).onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            if (nextSubscribed) subscribedToast else unsubscribedToast,
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }.onFailure { err ->
                                                        Toast.makeText(
                                                            context,
                                                            failedTemplate.replace("{err}", err.message.orEmpty()),
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (curArtistId == null) {
                                        val wifiAutoEnabled = cur.id in curWifiAutoIds
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (wifiAutoEnabled) wifiOffLabel else wifiOnLabel,
                                                symbol = MaterialSymbols.Sync,
                                            ) {
                                                val nextEnabled = !wifiAutoEnabled
                                                dismiss()
                                                NeteaseRepository.setWifiAutoCacheEnabled(context, cur.id, nextEnabled)
                                                Toast.makeText(
                                                    context,
                                                    if (nextEnabled) wifiCacheEnabledToast else wifiCacheDisabledToast,
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            },
                                        )
                                    }
                                    if (!curOwned && (NeteaseRepository.isDynamic(cur.id) || !cur.addedToPlaylists)) {
                                        val isDynamicSnapshot = NeteaseRepository.isDynamicSnapshotPlaylist(
                                            playlistId = cur.id,
                                            dynamicKind = cur.dynamicKind,
                                            name = cur.name,
                                            sourceUrl = cur.sourceUrl,
                                        )
                                        val savedLabel = if (isDynamicSnapshot) savedSnapshotDoneLabel else savedToPlaylistsDoneLabel
                                        add(
                                            ContextActionMenuEntry.Action(
                                                label = if (isDynamicSnapshot) dynamicSnapshotLabel else staticSnapshotLabel,
                                                symbol = MaterialSymbols.Library,
                                            ) {
                                                dismiss()
                                                scope.launch {
                                                    val savedId = NeteaseRepository.saveSnapshot(cur.id)
                                                    status = if (savedId != null) {
                                                        Toast.makeText(context, savedLabel, Toast.LENGTH_SHORT).show()
                                                        savedLabel
                                                    } else {
                                                        saveFailedLabel
                                                    }
                                                }
                                            },
                                        )
                                    }
                                },
                            )
                }
                PageTopBarOverride(
                    actionsSpec = TuneTopBarActionsSpec(
                        capsuleActions = buildList {
                            // 批量管理按钮常驻：不随曲目加载状态出现/消失。
                            add(
                                TuneHeaderActionItem(
                                    id = "netease-playlist-batch",
                                    symbol = MaterialSymbols.Checklist,
                                    label = batchEnterLabel,
                                    onClick = {
                                        isReordering = false
                                        multiSelectMode = true
                                        selectedSongIds = emptySet()
                                    },
                                ),
                            )
                            add(
                                TuneHeaderActionItem(
                                    id = "netease-playlist-more",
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
                        val entries = latestCurrentEntries
                        val currentSelected = selectedSongIds
                        val selectedEntries = entries.filter { it.songId in currentSelected }
                        val selectedTrackIds = selectedEntries.map(::playableId)
                        val addedToast = context.getString(R.string.batch_added_to_queue, selectedEntries.size)
                        val downloadToast = context.getString(R.string.batch_download_started, selectedEntries.size)
                        val removedToast = context.getString(R.string.batch_removed_done, selectedEntries.size)
                        val bottomSheetCallback = latestOnTrackContextBottomSheet
                        val mapLibrary = latestLibraryById
                        MultiSelectActionBar(
                            selectedCount = selectedEntries.size,
                            onPlayNext = {
                                if (selectedTrackIds.isNotEmpty()) {
                                    AndroidPlaybackRuntime.controller().playNext(selectedTrackIds)
                                    Toast.makeText(context, addedToast, Toast.LENGTH_SHORT).show()
                                    multiSelectMode = false
                                    selectedSongIds = emptySet()
                                }
                            },
                            onAddToPlaylist = if (bottomSheetCallback != null) {
                                {
                                    if (selectedTrackIds.isNotEmpty()) {
                                        bottomSheetCallback(
                                            TrackContextBottomSheetRequest.Playlist(
                                                trackIds = selectedTrackIds,
                                                addOnly = true,
                                                allowNeteasePlaylists = true,
                                            ),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            onNeteaseLike = if (latestLoggedIn) {
                                {
                                    if (selectedEntries.isNotEmpty()) {
                                        val snapshot = selectedEntries
                                        multiSelectMode = false
                                        selectedSongIds = emptySet()
                                            scope.launch {
                                                var likedCount = 0
                                                var lastError: Throwable? = null
                                                withContext(Dispatchers.IO) {
                                                    NeteaseRepository.ensureEntriesMaterialized(snapshot, ensureCover = false)
                                                }
                                                snapshot.forEach { entry ->
                                                    val baseTrack = withContext(Dispatchers.IO) {
                                                        NeteaseRepository.entryTrack(entry, ensureCover = false)
                                                    }
                                                    NeteaseRepository.setTrackLiked(context, baseTrack, entry.songId, true)
                                                        .onSuccess { likedCount++ }
                                                        .onFailure { lastError = it }
                                                }
                                                if (likedCount > 0) {
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.batch_liked_done, likedCount),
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
                                    }
                                } else {
                                    null
                                },
                                onDownload = {
                                    if (selectedEntries.isNotEmpty()) {
                                        val snapshot = selectedEntries
                                        Toast.makeText(context, downloadToast, Toast.LENGTH_SHORT).show()
                                        multiSelectMode = false
                                        selectedSongIds = emptySet()
                                        scope.launch {
                                            snapshot.forEach { entry ->
                                                NeteaseRepository.ensureDownloaded(context, current.id, entry.songId)
                                            }
                                        }
                                    }
                                },
                                onRemove = if (latestCanRemoveTrack) {
                                    {
                                        if (selectedEntries.isNotEmpty()) {
                                            val snapshot = selectedEntries
                                            scope.launch {
                                                val pairs = withContext(Dispatchers.IO) {
                                                    NeteaseRepository.ensureEntriesMaterialized(snapshot, ensureCover = false)
                                                    snapshot.map { entry ->
                                                        val trackId = NeteaseRepository.entryTrackId(entry.songId)
                                                        val resolved = mapLibrary[trackId]
                                                            ?: AndroidSyncRuntime.syncStore.trackForPlayback(trackId)
                                                            ?: NeteaseRepository.entryTrack(entry, ensureCover = false)
                                                        entry.songId to resolved
                                                    }
                                                }
                                                NeteaseRepository.manipulateNeteasePlaylistTracks(
                                                    context = context,
                                                    playlistId = current.id,
                                                    tracks = pairs,
                                                    add = false,
                                                ).onSuccess {
                                                    Toast.makeText(context, removedToast, Toast.LENGTH_SHORT).show()
                                                    multiSelectMode = false
                                                    selectedSongIds = emptySet()
                                                }.onFailure { err ->
                                                    Toast.makeText(
                                                        context,
                                                        failedTemplate.replace("{err}", err.message.orEmpty()),
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            }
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
                                    // 拖拽行不能用 backdrop 玻璃：行本身在被捕获的页面图层里，
                                    // 绘制祖先层会构成 RenderNode 自引用（RenderThread 栈溢出崩溃）。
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
                                    modifier = Modifier
                                        .size(44.dp)
                                        .longPressDraggableHandle(),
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
                        targetValue = if (isSelected) colors.primary.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent,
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
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.exodidio.tune.ui.components.LocalTrackRowMenuOrigin provides rowMenuOrigin,
                    ) {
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
                                // 网易云歌单只看自己的下载状态：已下载=音符，未下载=下载标志。
                                // 本地/电脑曲库的匹配与这里无关，不再显示打勾。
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
            val barShape = RoundedCornerShape(28.dp)
            val isReorderLiquidGlass = LocalControlStyle.current == ControlStyle.LiquidGlass
            val reorderBlurDp = LocalLiquidGlassBlurDp.current.dp
            val animatedReorderGlassTint = rememberAnimatedGlassTint(colors, animate = !LocalReduceMotion.current)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = contentPadding.calculateBottomPadding() + 8.dp,
                    )
                    .clip(barShape)
                    .border(0.5.dp, colors.borderGlass, barShape),
            ) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .tuneLiquidGlassBackground(
                            hazeState = listHazeState,
                            colors = colors,
                            shape = barShape,
                            hazeBlurRadius = 30.dp,
                            glassBlurRadius = reorderBlurDp,
                            glassTint = if (isReorderLiquidGlass) null else animatedReorderGlassTint,
                            enableLens = true,
                            lensRadius = 20.dp,
                            refractionHeight = 12.dp,
                            chromaticAberration = isReorderLiquidGlass && !LocalReduceMotion.current,
                        ),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.cancel),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !reorderBusy) {
                                reorderedEntries = current.entries
                                isReordering = false
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    if (reorderBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            text = stringResource(R.string.netease_playlist_reorder_save),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = ::saveReorderedTracks)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (batchHost == null && multiSelectMode) {
            val selectedEntries = remember(selectedSongIds, current.entries) {
                current.entries.filter { it.songId in selectedSongIds }
            }
            val selectedTrackIds = remember(selectedEntries) {
                selectedEntries.map(::playableId)
            }
            val batchAddedToast = stringResource(R.string.batch_added_to_queue, selectedEntries.size)
            val batchDownloadToast = stringResource(R.string.batch_download_started, selectedEntries.size)
            val batchRemovedToast = stringResource(R.string.batch_removed_done, selectedEntries.size)
            MultiSelectActionBar(
                selectedCount = selectedEntries.size,
                onPlayNext = {
                    if (selectedTrackIds.isNotEmpty()) {
                        AndroidPlaybackRuntime.controller().playNext(selectedTrackIds)
                        Toast.makeText(context, batchAddedToast, Toast.LENGTH_SHORT).show()
                        multiSelectMode = false
                        selectedSongIds = emptySet()
                    }
                },
                onAddToPlaylist = if (onTrackContextBottomSheet != null) {
                    {
                        if (selectedTrackIds.isNotEmpty()) {
                            onTrackContextBottomSheet(
                                TrackContextBottomSheetRequest.Playlist(
                                    trackIds = selectedTrackIds,
                                    addOnly = true,
                                    allowNeteasePlaylists = true,
                                ),
                            )
                        }
                    }
                } else {
                    null
                },
                onNeteaseLike = if (loggedIn) {
                    {
                        if (selectedEntries.isNotEmpty()) {
                            val snapshot = selectedEntries
                            multiSelectMode = false
                            selectedSongIds = emptySet()
                                scope.launch {
                                    var likedCount = 0
                                    var lastError: Throwable? = null
                                    withContext(Dispatchers.IO) {
                                        NeteaseRepository.ensureEntriesMaterialized(snapshot, ensureCover = false)
                                    }
                                    snapshot.forEach { entry ->
                                        val baseTrack = withContext(Dispatchers.IO) {
                                            NeteaseRepository.entryTrack(entry, ensureCover = false)
                                        }
                                        NeteaseRepository.setTrackLiked(context, baseTrack, entry.songId, true)
                                            .onSuccess { likedCount++ }
                                            .onFailure { lastError = it }
                                    }
                                    if (likedCount > 0) {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.batch_liked_done, likedCount),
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
                        }
                    } else {
                        null
                    },
                    onDownload = {
                        if (selectedEntries.isNotEmpty()) {
                            val snapshot = selectedEntries
                            Toast.makeText(context, batchDownloadToast, Toast.LENGTH_SHORT).show()
                            multiSelectMode = false
                            selectedSongIds = emptySet()
                            scope.launch {
                                snapshot.forEach { entry ->
                                    NeteaseRepository.ensureDownloaded(context, current.id, entry.songId)
                                }
                            }
                        }
                    },
                    onRemove = if (canRemoveTrack) {
                        {
                            if (selectedEntries.isNotEmpty()) {
                                val snapshot = selectedEntries
                                scope.launch {
                                    val pairs = withContext(Dispatchers.IO) {
                                        NeteaseRepository.ensureEntriesMaterialized(snapshot, ensureCover = false)
                                        snapshot.map { entry ->
                                            val trackId = NeteaseRepository.entryTrackId(entry.songId)
                                            val resolved = libraryById[trackId]
                                                ?: AndroidSyncRuntime.syncStore.trackForPlayback(trackId)
                                                ?: NeteaseRepository.entryTrack(entry, ensureCover = false)
                                            entry.songId to resolved
                                        }
                                    }
                                    NeteaseRepository.manipulateNeteasePlaylistTracks(
                                        context = context,
                                        playlistId = current.id,
                                        tracks = pairs,
                                        add = false,
                                    ).onSuccess {
                                        Toast.makeText(context, batchRemovedToast, Toast.LENGTH_SHORT).show()
                                        multiSelectMode = false
                                        selectedSongIds = emptySet()
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            failedTemplate.replace("{err}", err.message.orEmpty()),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        }
                    } else {
                        null
                    },
                hazeState = listHazeState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 20.dp, end = 20.dp, bottom = contentPadding.calculateBottomPadding()),
            )
        }
    }

    createTracks?.let { trackIds ->
        CreatePlaylistBottomSheet(
            onDismiss = { createTracks = null },
            onCreate = { name, artworkUri ->
                createTracks = null
                scope.launch {
                    val staged = artworkUri?.let { uri ->
                        withContext(Dispatchers.IO) {
                            runCatching { stagePlaylistArtwork(context.contentResolver, context.filesDir, uri) }.getOrNull()
                        }
                    }
                    val now = System.currentTimeMillis()
                    val playlistId = UUID.randomUUID().toString()
                    AndroidSyncRuntime.syncStore.createLocalPlaylist(
                        PlaylistMutation(
                            mutationId = UUID.randomUUID().toString(),
                            playlistId = playlistId,
                            operation = PlaylistMutationOperation.CREATE,
                            updatedAt = now,
                            payload = PlaylistMutationPayload(name = name),
                        ),
                        artwork = staged,
                        artworkMutationId = staged?.let { UUID.randomUUID().toString() },
                        initialTrackIds = trackIds,
                    )
                }
            },
        )
    }

    if (showEditSheet) {
        NeteasePlaylistEditorBottomSheet(
            isCreate = false,
            initialName = current.name,
            initialDescription = current.description,
            busy = editBusy,
            errorMessage = editError,
            onDismiss = {
                if (!editBusy) {
                    showEditSheet = false
                    editError = null
                }
            },
            onSubmit = { name, description, _ ->
                if (editBusy) return@NeteasePlaylistEditorBottomSheet
                editBusy = true
                editError = null
                scope.launch {
                    NeteaseRepository.updateNeteasePlaylist(
                        context = context,
                        playlistId = current.id,
                        name = name,
                        description = description,
                    ).onSuccess {
                        editBusy = false
                        showEditSheet = false
                        Toast.makeText(context, updatedToast, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        editBusy = false
                        val msg = err.message.orEmpty()
                        editError = msg
                        Toast.makeText(context, failedTemplate.replace("{err}", msg), Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    if (showDeleteConfirm) {
        TuneDialog(
            title = stringResource(R.string.netease_playlist_delete_confirm_title),
            description = stringResource(R.string.netease_playlist_delete_confirm_desc, current.name),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showDeleteConfirm = false },
            confirmLabel = stringResource(R.string.netease_playlist_delete),
            confirmVariant = TunePillButtonVariant.Destructive,
            onConfirm = {
                val targetId = current.id
                showDeleteConfirm = false
                scope.launch {
                    NeteaseRepository.deleteNeteasePlaylist(context, targetId)
                        .onSuccess {
                            Toast.makeText(context, deletedToast, Toast.LENGTH_SHORT).show()
                            onNavigateBack()
                        }
                        .onFailure { err ->
                            Toast.makeText(
                                context,
                                failedTemplate.replace("{err}", err.message.orEmpty()),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                }
            },
        )
    }

    showDownloadConfirmCount?.let { pendingCount ->
        TuneDialog(
            title = stringResource(R.string.netease_download_all_confirm_title),
            description = stringResource(R.string.netease_download_all_confirm_desc, current.name, pendingCount),
            dismissLabel = stringResource(R.string.cancel),
            onDismiss = { showDownloadConfirmCount = null },
            confirmLabel = stringResource(R.string.netease_download_all),
            confirmVariant = TunePillButtonVariant.Primary,
            onConfirm = {
                val targetId = current.id
                showDownloadConfirmCount = null
                status = downloadInProgressLabel
                NeteaseRepository.startDownloadAll(context, targetId)
            },
        )
    }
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

@Composable
private fun NeteasePlaylistTrackContextMenu(
    entry: NeteaseEntryRecord,
    playlistId: String,
    expanded: Boolean,
    anchorBoundsInRoot: androidx.compose.ui.geometry.Rect?,
    canRemoveTrack: Boolean,
    hazeState: HazeState?,
    libraryById: Map<String, LibraryTrack>,
    removedTrackToast: String,
    failedTemplate: String,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onTrackContextBottomSheet: ((TrackContextBottomSheetRequest) -> Unit)?,
    onCreatePlaylistRequested: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localPlaylists by AndroidSyncRuntime.syncStore.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val playbackQueue by AndroidPlaybackRuntime.controller().queue.collectAsStateWithLifecycle()
    val trackId = NeteaseRepository.entryTrackId(entry.songId)
    var materializedTrack by remember(entry.songId) {
        mutableStateOf(
            libraryById[trackId]
                ?: AndroidSyncRuntime.syncStore.trackForPlayback(trackId)
                ?: NeteaseFeedLoader.buildStreamingTrack(entry, entry.coverPath?.let(::File)),
        )
    }
    LaunchedEffect(entry.songId, libraryById) {
        val updated = libraryById[trackId] ?: withContext(Dispatchers.IO) {
            NeteaseRepository.entryTrack(entry, ensureCover = false)
        }
        materializedTrack = updated
    }
    val track = libraryById[trackId] ?: materializedTrack
    val editablePlaylists = remember(localPlaylists) {
        localPlaylists.filter { it.id != FavoritesPlaylistId }
    }
    TrackContextMenu(
        track = track,
        expanded = expanded,
        onDismiss = onDismiss,
        actions = TrackContextMenuActions(
            removeFromQueue = false,
            removeFromPlaylist = canRemoveTrack,
            neteaseLike = true,
            allowNeteasePlaylists = true,
        ),
        hazeState = hazeState,
        playbackQueue = playbackQueue,
        onPlayNext = {
            scope.launch {
                withContext(Dispatchers.IO) { NeteaseRepository.entryTrack(entry, ensureCover = false) }
                AndroidPlaybackRuntime.controller().playNext(trackId)
            }
        },
        onAddToQueue = {
            scope.launch {
                withContext(Dispatchers.IO) { NeteaseRepository.entryTrack(entry, ensureCover = false) }
                AndroidPlaybackRuntime.controller().append(listOf(trackId))
            }
        },
        onFavoriteChange = { item, favorite ->
            scope.launch { AndroidSyncRuntime.syncStore.setFavorite(item.id, favorite) }
        },
        onRemoveFromPlaylist = { item ->
            scope.launch {
                NeteaseRepository.manipulateNeteasePlaylistTracks(
                    context = context,
                    playlistId = playlistId,
                    tracks = listOf(entry.songId to item),
                    add = false,
                ).onSuccess {
                    Toast.makeText(context, removedTrackToast, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        failedTemplate.replace("{err}", err.message.orEmpty()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        },
        onDownload = { onDownload() },
        onGoToAlbum = { item -> if (item.albumId.isNotBlank()) onOpenAlbum(item.albumId) },
        onGoToArtist = { artist -> onOpenArtist(artist.id) },
        onBottomSheetRequested = onTrackContextBottomSheet,
        playlists = editablePlaylists,
        onPlaylistMembershipChange = { targetPlaylistId, trackIds, add ->
            scope.launch {
                trackIds.distinct().filter(String::isNotBlank).forEach { targetTrackId ->
                    AndroidSyncRuntime.syncStore.queuePlaylistMutation(
                        PlaylistMutation(
                            mutationId = UUID.randomUUID().toString(),
                            playlistId = targetPlaylistId,
                            operation = if (add) PlaylistMutationOperation.ADD_TRACK else PlaylistMutationOperation.REMOVE_TRACK,
                            updatedAt = System.currentTimeMillis(),
                            payload = PlaylistMutationPayload(trackId = targetTrackId),
                        ),
                    )
                }
            }
        },
        onCreatePlaylistRequested = onCreatePlaylistRequested,
        anchorBoundsInRoot = anchorBoundsInRoot,
    )
}

internal data class NeteasePlaylistTrackMaps(
    val entries: List<NeteaseEntryRecord> = emptyList(),
    val libraryById: Map<String, LibraryTrack> = emptyMap(),
    val playableById: Map<String, LibraryTrack> = emptyMap(),
)

internal fun buildNeteasePlaylistTrackMaps(
    entries: List<NeteaseEntryRecord>,
    libraryTracks: List<LibraryTrack>,
    playbackOnlyTracks: List<LibraryTrack>,
): NeteasePlaylistTrackMaps {
    if (entries.isEmpty()) return NeteasePlaylistTrackMaps(entries = entries)
    val neededIds = HashSet<String>(entries.size * 2)
    for (entry in entries) {
        neededIds.add(NeteaseRepository.entryTrackId(entry.songId))
    }
    val libraryById = HashMap<String, LibraryTrack>(neededIds.size)
    for (track in libraryTracks) {
        if (track.id in neededIds) libraryById[track.id] = track
    }
    val playableById = if (playbackOnlyTracks.isEmpty()) {
        libraryById
    } else {
        HashMap<String, LibraryTrack>(neededIds.size).apply {
            for (track in playbackOnlyTracks) {
                if (track.id in neededIds) put(track.id, track)
            }
            // 曲库（含刚下载导入的曲目）优先于仅播放的流式副本，菜单才能立刻变成“删除下载”。
            putAll(libraryById)
        }
    }
    return NeteasePlaylistTrackMaps(entries = entries, libraryById = libraryById, playableById = playableById)
}

private data class DetailEntryFiles(
    val downloaded: Set<Long> = emptySet(),
    val artwork: Map<Long, String> = emptyMap(),
)

/** 一次性校验真实文件（支持私有文件与 SAF content:// URI）；之后行内只查集合，不再逐行 stat。 */
private fun verifyEntryFiles(
    context: android.content.Context,
    entries: List<NeteaseEntryRecord>,
    libraryById: Map<String, LibraryTrack>,
    filesDir: File,
): DetailEntryFiles {
    val downloaded = HashSet<Long>()
    val artwork = HashMap<Long, String>()
    entries.forEach { entry ->
        val imported = libraryById["netease:${entry.songId}"]
        val entryFile = existingAbsolutePath(context, entry.downloadedFile, filesDir)
        val importedFile = existingAbsolutePath(
            context,
            imported?.audioPath?.takeIf { !it.startsWith("netease://") },
            filesDir,
        )
        if (entryFile != null || importedFile != null) downloaded += entry.songId
        val downloadedCover = entry.downloadedFile
            ?.takeIf { !it.startsWith("content://", ignoreCase = true) }
            ?.let { audio -> File(audio).parentFile?.let { dir -> File(dir, "${entry.songId}.cover.jpg").path } }
        val cover = existingAbsolutePath(context, entry.coverPath, filesDir)
            ?: existingAbsolutePath(context, downloadedCover, filesDir)
        if (cover != null) artwork[entry.songId] = cover
    }
    return DetailEntryFiles(downloaded, artwork)
}

private fun existingAbsolutePath(
    context: android.content.Context,
    path: String?,
    filesDir: File,
): String? {
    if (path.isNullOrBlank()) return null
    if (path.startsWith("content://", ignoreCase = true)) {
        return path.takeIf { com.exodidio.tune.netease.NeteaseMediaHelper.isAudioPathAvailable(context, it) }
    }
    val file = File(path)
    val absolute = if (file.isAbsolute) file else File(filesDir, path)
    return absolute.takeIf { it.isFile }?.absolutePath
}
