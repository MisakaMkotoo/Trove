package com.exodidio.tune.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.exodidio.tune.R
import com.exodidio.tune.player.PlaybackQueueSnapshot

@Composable
internal fun artistContextMenuEntries(
    trackIds: List<String>,
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onEdit: () -> Unit = {},
    onBottomSheetRequested: (TrackContextBottomSheetRequest) -> Unit = {},
    addToPlaylistOnly: Boolean = false,
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    onDismiss: () -> Unit = {},
): List<ContextActionMenuEntry> {
    val orderedTrackIds = remember(trackIds) { trackIds.toList() }
    val showAddToQueue = remember(orderedTrackIds, playbackQueue.activeTrackIds) { collectionContextShowsAddToQueue(orderedTrackIds, playbackQueue) }
    val closeAfter: ((() -> Unit) -> Unit) = { action -> action(); onDismiss() }
    return buildList {
        add(
            ContextActionMenuEntry.Action(stringResource(R.string.track_context_play_next), MaterialSymbols.QueuePlayNext) {
                closeAfter { onPlayNext(orderedTrackIds) }
            },
        )
        if (showAddToQueue) add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_queue), MaterialSymbols.AddToQueue) {
            closeAfter { onAddToQueue(orderedTrackIds) }
        })
        add(
            ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_playlist), MaterialSymbols.PlaylistAdd) {
                onDismiss()
                onBottomSheetRequested(TrackContextBottomSheetRequest.Playlist(orderedTrackIds, addOnly = addToPlaylistOnly))
            },
        )
        add(
            ContextActionMenuEntry.Action(stringResource(R.string.artist_edit), MaterialSymbols.Edit) {
                closeAfter(onEdit)
            },
        )
    }
}

/** Context actions for the complete, ordered track scope of an artist. */
@Composable
internal fun ArtistContextMenu(
    trackIds: List<String>,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onEdit: () -> Unit = {},
    onBottomSheetRequested: (TrackContextBottomSheetRequest) -> Unit = {},
    addToPlaylistOnly: Boolean = false,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    anchor: @Composable () -> Unit,
) {
    val entries = artistContextMenuEntries(
        trackIds = trackIds,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onEdit = onEdit,
        onBottomSheetRequested = onBottomSheetRequested,
        addToPlaylistOnly = addToPlaylistOnly,
        playbackQueue = playbackQueue,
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
