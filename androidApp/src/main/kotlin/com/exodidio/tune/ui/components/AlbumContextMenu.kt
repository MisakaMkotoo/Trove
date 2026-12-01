package com.exodidio.tune.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.exodidio.tune.R
import com.exodidio.tune.player.PlaybackQueueSnapshot
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.ui.screens.isFavorite

@Composable
internal fun albumContextMenuEntries(
    tracks: List<LibraryTrack>,
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    onPlay: () -> Unit = {},
    onShuffle: () -> Unit = {},
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onAddToFavorites: (List<String>) -> Unit = {},
    onBottomSheetRequested: (TrackContextBottomSheetRequest) -> Unit = {},
    onDismiss: () -> Unit = {},
): List<ContextActionMenuEntry> {
    val trackIds = remember(tracks) { tracks.map(LibraryTrack::id) }
    val showAddToQueue = remember(trackIds, playbackQueue.activeTrackIds) { collectionContextShowsAddToQueue(trackIds, playbackQueue) }
    val closeAfter: ((() -> Unit) -> Unit) = { action -> action(); onDismiss() }
    return buildList {
        add(ContextActionMenuEntry.Action(stringResource(R.string.player_play), MaterialSymbols.PlayArrow) { closeAfter(onPlay) })
        add(ContextActionMenuEntry.Action(stringResource(R.string.player_shuffle), MaterialSymbols.Shuffle) { closeAfter(onShuffle) })
        add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_play_next), MaterialSymbols.QueuePlayNext) { closeAfter { onPlayNext(trackIds) } })
        if (showAddToQueue) add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_queue), MaterialSymbols.AddToQueue) { closeAfter { onAddToQueue(trackIds) } })
        add(ContextActionMenuEntry.Divider)
        add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_library), MaterialSymbols.Library) {
            closeAfter { onAddToFavorites(tracks.filterNot(LibraryTrack::isFavorite).map(LibraryTrack::id)) }
        })
        add(ContextActionMenuEntry.Action(stringResource(R.string.track_context_add_to_playlist), MaterialSymbols.PlaylistAdd) {
            onDismiss()
            onBottomSheetRequested(TrackContextBottomSheetRequest.Playlist(trackIds, addOnly = true))
        })
    }
}

/** Album-specific behavior built on the shared anchored popup and action-list presentation. */
@Composable
internal fun AlbumContextMenu(
    tracks: List<LibraryTrack>,
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    playbackQueue: PlaybackQueueSnapshot = PlaybackQueueSnapshot(),
    onPlay: () -> Unit = {},
    onShuffle: () -> Unit = {},
    onPlayNext: (List<String>) -> Unit = {},
    onAddToQueue: (List<String>) -> Unit = {},
    onAddToFavorites: (List<String>) -> Unit = {},
    onBottomSheetRequested: (TrackContextBottomSheetRequest) -> Unit = {},
    anchor: @Composable () -> Unit,
) {
    val entries = albumContextMenuEntries(
        tracks = tracks,
        playbackQueue = playbackQueue,
        onPlay = onPlay,
        onShuffle = onShuffle,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onAddToFavorites = onAddToFavorites,
        onBottomSheetRequested = onBottomSheetRequested,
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

internal fun collectionContextShowsAddToQueue(trackIds: List<String>, queue: PlaybackQueueSnapshot): Boolean =
    trackIds.isEmpty() || trackIds.any { it !in queue.activeTrackIds }
