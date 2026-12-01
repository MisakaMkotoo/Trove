package com.exodidio.tune.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.exodidio.tune.R
import com.exodidio.tune.ui.screens.FavoritesPlaylistId

@Composable
internal fun playlistContextMenuEntries(
    playlistId: String,
    trackIds: List<String>,
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onReorder: () -> Unit = {},
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    onExportM3u: () -> Unit = {},
    onDeduplicate: () -> Unit = {},
    showReorder: Boolean = true,
    showEdit: Boolean = true,
    showExport: Boolean = true,
    showDeduplicate: Boolean = false,
    onMultiSelect: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onDownloadAll: (() -> Unit)? = null,
    onRemoveFromPlaylists: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
): List<ContextActionMenuEntry> {
    val playableIds = remember(trackIds) { trackIds.distinct().filter(String::isNotBlank) }
    val canDelete = playlistId != FavoritesPlaylistId
    fun closeAfter(action: () -> Unit) {
        action()
        onDismiss()
    }
    return buildList {
        add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_play_next), MaterialSymbols.QueuePlayNext) {
            closeAfter { onPlayNext(playableIds) }
        })
        add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_queue), MaterialSymbols.AddToQueue) {
            closeAfter { onAddToQueue(playableIds) }
        })
        if (onMultiSelect != null && playableIds.isNotEmpty()) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.batch_select_enter), MaterialSymbols.Checklist) {
                closeAfter(onMultiSelect)
            })
        }
        add(ContextActionMenuEntry.Divider)
        if (canDelete && showReorder) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.playlist_reorder), MaterialSymbols.Menu) { closeAfter(onReorder) })
            add(ContextActionMenuEntry.Divider)
        }
        if (showEdit) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.playlist_edit), MaterialSymbols.Edit) { closeAfter(onEdit) })
        }
        if (canDelete && showDeduplicate) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.playlist_deduplicate), MaterialSymbols.FilterList) { closeAfter(onDeduplicate) })
        }
        if (showExport) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.playlist_export), MaterialSymbols.FileExport) { closeAfter(onExportM3u) })
        }
        if (onRefresh != null || onDownloadAll != null || onRemoveFromPlaylists != null) {
            add(ContextActionMenuEntry.Divider)
            if (onRefresh != null) add(ContextActionMenuEntry.Action(stringResource(R.string.netease_refresh), MaterialSymbols.Refresh) { closeAfter(onRefresh) })
            if (onDownloadAll != null) add(ContextActionMenuEntry.Action(stringResource(R.string.netease_download_all), MaterialSymbols.ArrowDownward) { closeAfter(onDownloadAll) })
            if (onRemoveFromPlaylists != null) add(ContextActionMenuEntry.Action(stringResource(R.string.netease_remove_from_playlists), MaterialSymbols.RemoveFromQueue) { closeAfter(onRemoveFromPlaylists) })
        }
        if (canDelete) {
            add(ContextActionMenuEntry.Action(stringResource(R.string.playlist_delete), MaterialSymbols.Delete, destructive = true) { closeAfter(onDelete) })
        }
    }
}

/** Playlist-specific actions shared by list-row long presses and the details hero. */
@Composable
internal fun PlaylistContextMenu(
    playlistId: String,
    trackIds: List<String>,
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onReorder: () -> Unit = {},
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    onExportM3u: () -> Unit = {},
    onDeduplicate: () -> Unit = {},
    showReorder: Boolean = true,
    showEdit: Boolean = true,
    showExport: Boolean = true,
    showDeduplicate: Boolean = false,
    onMultiSelect: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onDownloadAll: (() -> Unit)? = null,
    onRemoveFromPlaylists: (() -> Unit)? = null,
    anchor: @Composable () -> Unit,
) {
    val entries = playlistContextMenuEntries(
        playlistId = playlistId,
        trackIds = trackIds,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onReorder = onReorder,
        onEdit = onEdit,
        onDelete = onDelete,
        onExportM3u = onExportM3u,
        onDeduplicate = onDeduplicate,
        showReorder = showReorder,
        showEdit = showEdit,
        showExport = showExport,
        showDeduplicate = showDeduplicate,
        onMultiSelect = onMultiSelect,
        onRefresh = onRefresh,
        onDownloadAll = onDownloadAll,
        onRemoveFromPlaylists = onRemoveFromPlaylists,
        onDismiss = onDismiss,
    )
    AnchoredPopupMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        width = 220.dp,
        offset = DpOffset(x = (-8).dp, y = 8.dp),
        hazeState = hazeState,
        morphFromAnchor = true,
        morphAnchorCenter = true,
        morphBall = false,
        anchor = anchor,
    ) {
        ContextActionMenu(entries)
    }
}
