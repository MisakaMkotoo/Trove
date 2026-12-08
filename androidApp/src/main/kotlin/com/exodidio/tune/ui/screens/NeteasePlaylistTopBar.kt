package com.exodidio.tune.ui.screens

import android.widget.Toast
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.exodidio.tune.R
import com.exodidio.tune.netease.DiscoverPlaylist
import com.exodidio.tune.netease.MineAlbum
import com.exodidio.tune.netease.MineArtist
import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteasePlaylistPermission
import com.exodidio.tune.netease.NeteasePlaylistRecord
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.ui.components.ContextActionMenu
import com.exodidio.tune.ui.components.ContextActionMenuEntry
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.components.PageTopBarOverride
import com.exodidio.tune.ui.components.ProvidePageTopBar
import com.exodidio.tune.ui.components.TuneHeaderActionItem
import com.exodidio.tune.ui.components.TuneHeaderPrimaryMenuSpec
import com.exodidio.tune.ui.components.TuneTopBarActionsSpec
import com.exodidio.tune.ui.components.buildBatchPageTopBarOverride
import com.exodidio.tune.ui.theme.LocalTuneColors
import kotlinx.coroutines.launch

@Composable
internal fun NeteasePlaylistTopBarHost(
    current: NeteasePlaylistRecord,
    loggedIn: Boolean,
    permission: NeteasePlaylistPermission,
    albumId: String?,
    artistId: String?,
    isOwnedPlaylist: Boolean,
    isForeignPlaylist: Boolean,
    isSubscribed: Boolean,
    isAlbumSubscribed: Boolean,
    isArtistFollowed: Boolean,
    wifiAutoCacheIds: Set<String>,
    multiSelectMode: Boolean,
    selectedSongIds: Set<Long>,
    isReordering: Boolean,
    reorderBusy: Boolean,
    onStatusChanged: (String) -> Unit,
    onToggleSelectAll: () -> Unit,
    onExitBatch: () -> Unit,
    onEnterBatch: () -> Unit,
    onCancelReorder: () -> Unit,
    onSaveReorder: () -> Unit,
    onStartReorder: () -> Unit,
    onOpenEditSheet: () -> Unit,
    onOpenDeleteConfirm: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalTuneColors.current

    val latestCurrent = rememberUpdatedState(current)
    val latestLoggedIn = rememberUpdatedState(loggedIn)
    val latestAlbumId = rememberUpdatedState(albumId)
    val latestArtistId = rememberUpdatedState(artistId)
    val latestIsOwnedPlaylist = rememberUpdatedState(isOwnedPlaylist)
    val latestIsForeignPlaylist = rememberUpdatedState(isForeignPlaylist)
    val latestIsSubscribed = rememberUpdatedState(isSubscribed)
    val latestIsAlbumSubscribed = rememberUpdatedState(isAlbumSubscribed)
    val latestIsArtistFollowed = rememberUpdatedState(isArtistFollowed)
    val latestWifiAutoCacheIds = rememberUpdatedState(wifiAutoCacheIds)
    val latestReorderBusy = rememberUpdatedState(reorderBusy)
    val latestSaveReorder = rememberUpdatedState(onSaveReorder)
    val latestCancelReorder = rememberUpdatedState(onCancelReorder)
    val latestToggleSelectAll = rememberUpdatedState(onToggleSelectAll)
    val latestExitBatch = rememberUpdatedState(onExitBatch)
    val latestEnterBatch = rememberUpdatedState(onEnterBatch)
    val latestStartReorder = rememberUpdatedState(onStartReorder)
    val latestOpenEditSheet = rememberUpdatedState(onOpenEditSheet)
    val latestOpenDeleteConfirm = rememberUpdatedState(onOpenDeleteConfirm)

    val subscribedToast = stringResource(R.string.netease_playlist_subscribed)
    val unsubscribedToast = stringResource(R.string.netease_playlist_unsubscribed)
    val albumSubscribedToast = stringResource(R.string.netease_album_subscribed)
    val albumUnsubscribedToast = stringResource(R.string.netease_album_unsubscribe)
    val albumUnsubscribedDoneToast = stringResource(R.string.netease_album_unsubscribed)
    val artistFollowedToast = stringResource(R.string.netease_artist_followed)
    val artistUnfollowedDoneToast = stringResource(R.string.netease_artist_unfollowed)
    val wifiCacheEnabledToast = stringResource(R.string.netease_wifi_auto_cache_enabled)
    val wifiCacheDisabledToast = stringResource(R.string.netease_wifi_auto_cache_disabled)
    val dailyRefreshedToast = stringResource(R.string.netease_daily_refreshed)
    val privacyPublicDoneToast = stringResource(R.string.netease_playlist_privacy_public_done)
    val privacyPrivateDoneToast = stringResource(R.string.netease_playlist_privacy_private_done)
    val failedTemplate = stringResource(R.string.netease_operation_failed, "{err}")
    val refreshingLabel = stringResource(R.string.netease_refreshing)
    val refreshFailedLabel = stringResource(R.string.netease_refresh_failed)
    val saveFailedLabel = stringResource(R.string.netease_save_failed)

    val isDownloadsPage = NeteaseRepository.isDownloadsPage(current.id)
    val batchEnterLabel = stringResource(R.string.batch_select_enter)
    val moreLabel = stringResource(R.string.album_row_more_options)
    val reorderTitleLabel = stringResource(R.string.netease_playlist_reorder)
    val reorderCancelLabel = stringResource(R.string.cancel)
    val reorderSaveLabel = stringResource(R.string.netease_playlist_reorder_save)
    val refreshMenuLabel = stringResource(R.string.netease_refresh)
    val dailyRefreshMenuLabel = stringResource(R.string.netease_daily_refresh)
    val albumSubLabel = stringResource(R.string.netease_album_subscribe)
    val albumUnsubLabel = albumUnsubscribedToast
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
        else -> listOf(
            "normal",
            current.id,
            current.entries.isNotEmpty(),
            moreLabel,
            batchEnterLabel,
            loggedIn,
            permission,
            albumId.orEmpty(),
            artistId.orEmpty(),
            isSubscribed,
            isAlbumSubscribed,
            isArtistFollowed,
        )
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
                onToggleSelectAll = { latestToggleSelectAll.value() },
                onExit = { latestExitBatch.value() },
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
                                    latestCancelReorder.value()
                                }
                            },
                        ),
                        TuneHeaderActionItem(
                            id = "netease-reorder-save",
                            symbol = MaterialSymbols.Check,
                            label = reorderSaveLabel,
                            onClick = { latestSaveReorder.value() },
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
                        onClick = { latestEnterBatch.value() },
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
                    val curLoggedIn = latestLoggedIn.value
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
                                    onStatusChanged(refreshingLabel)
                                    scope.launch {
                                        onStatusChanged(
                                            NeteaseRepository.refresh(context, cur.id)
                                                .fold(onSuccess = { "" }, onFailure = { it.message ?: refreshFailedLabel }),
                                        )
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
                                        onStatusChanged(refreshingLabel)
                                        scope.launch {
                                            NeteaseRepository.refreshDailyRecommend(context)
                                                .onSuccess {
                                                    onStatusChanged("")
                                                    Toast.makeText(context, dailyRefreshedToast, Toast.LENGTH_SHORT).show()
                                                }
                                                .onFailure { err ->
                                                    val msg = err.message ?: refreshFailedLabel
                                                    onStatusChanged(msg)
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
                                                    if (nextSubscribed) albumSubscribedToast else albumUnsubscribedDoneToast,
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
                                                    if (nextFollowed) artistFollowedToast else artistUnfollowedDoneToast,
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
                                            latestStartReorder.value()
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
                                        latestOpenEditSheet.value()
                                    },
                                )
                                add(
                                    ContextActionMenuEntry.Action(
                                        label = deleteLabel,
                                        symbol = MaterialSymbols.Delete,
                                        destructive = true,
                                    ) {
                                        dismiss()
                                        latestOpenDeleteConfirm.value()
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
                                            onStatusChanged(
                                                if (savedId != null) {
                                                    Toast.makeText(context, savedLabel, Toast.LENGTH_SHORT).show()
                                                    savedLabel
                                                } else {
                                                    saveFailedLabel
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        },
                    )
                }
                val headerToggle = when {
                    albumId != null && loggedIn -> TuneHeaderActionItem(
                        id = "netease-album-subscribe",
                        symbol = if (isAlbumSubscribed) MaterialSymbols.HeartMinus else MaterialSymbols.HeartPlus,
                        label = if (isAlbumSubscribed) albumUnsubLabel else albumSubLabel,
                        onClick = {
                            val nextSubscribed = !isAlbumSubscribed
                            scope.launch {
                                val albumCard = MineAlbum(
                                    id = albumId,
                                    name = current.name,
                                    artistName = current.entries.firstOrNull()?.artists.orEmpty(),
                                    coverUrl = current.coverUrl,
                                    trackCount = current.entries.size.takeIf { it > 0 } ?: current.remoteTrackCount,
                                    subTimeMs = System.currentTimeMillis(),
                                )
                                NeteaseRepository.setAlbumSubscribed(
                                    context = context,
                                    album = albumCard,
                                    albumId = albumId,
                                    subscribe = nextSubscribed,
                                ).onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        failedTemplate.replace("{err}", err.message.orEmpty()),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                    artistId != null && loggedIn -> TuneHeaderActionItem(
                        id = "netease-artist-follow",
                        symbol = if (isArtistFollowed) MaterialSymbols.HeartMinus else MaterialSymbols.HeartPlus,
                        label = if (isArtistFollowed) artistUnfollowLabel else artistFollowLabel,
                        onClick = {
                            val nextFollowed = !isArtistFollowed
                            scope.launch {
                                NeteaseRepository.setArtistFollowed(
                                    context = context,
                                    artist = MineArtist(
                                        id = artistId,
                                        name = current.name,
                                        coverUrl = current.coverUrl,
                                    ),
                                    artistId = artistId,
                                    follow = nextFollowed,
                                ).onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        failedTemplate.replace("{err}", err.message.orEmpty()),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                    isForeignPlaylist -> TuneHeaderActionItem(
                        id = "netease-playlist-subscribe",
                        symbol = if (isSubscribed) MaterialSymbols.HeartMinus else MaterialSymbols.HeartPlus,
                        label = if (isSubscribed) unsubscribedToast else subscribedToast,
                        onClick = {
                            val nextSubscribed = !isSubscribed
                            scope.launch {
                                val card = DiscoverPlaylist(
                                    id = current.id,
                                    name = current.name,
                                    subtitle = current.description,
                                    coverUrl = current.coverUrl,
                                    coverPath = current.coverPath,
                                    trackCount = current.entries.size.takeIf { it > 0 } ?: current.remoteTrackCount,
                                )
                                NeteaseRepository.setNeteasePlaylistSubscribed(
                                    context = context,
                                    playlist = card,
                                    playlistId = current.id,
                                    subscribe = nextSubscribed,
                                ).onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        failedTemplate.replace("{err}", err.message.orEmpty()),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                    else -> null
                }
                PageTopBarOverride(
                    actionsSpec = TuneTopBarActionsSpec(
                        primaryAction = headerToggle,
                        capsuleActions = buildList {
                            add(
                                TuneHeaderActionItem(
                                    id = "netease-playlist-batch",
                                    symbol = MaterialSymbols.Checklist,
                                    label = batchEnterLabel,
                                    onClick = { latestEnterBatch.value() },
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
}
