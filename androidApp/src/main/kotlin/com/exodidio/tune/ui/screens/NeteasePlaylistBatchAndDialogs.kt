package com.exodidio.tune.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.exodidio.tune.R
import com.exodidio.tune.library.stagePlaylistArtwork
import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteasePlaylistRecord
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.settings.ControlStyle
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.PlaylistMutation
import com.exodidio.tune.sync.PlaylistMutationOperation
import com.exodidio.tune.sync.PlaylistMutationPayload
import com.exodidio.tune.ui.components.BatchChromeHostState
import com.exodidio.tune.ui.components.LocalControlStyle
import com.exodidio.tune.ui.components.LocalLiquidGlassBlurDp
import com.exodidio.tune.ui.components.LocalReduceMotion
import com.exodidio.tune.ui.components.MultiSelectActionBar
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TuneDialog
import com.exodidio.tune.ui.components.TunePillButtonVariant
import com.exodidio.tune.ui.components.rememberAnimatedGlassTint
import com.exodidio.tune.ui.components.tuneLiquidGlassBackground
import com.exodidio.tune.ui.theme.LocalTuneColors
import dev.chrisbanes.haze.HazeState
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NeteasePlaylistBatchActionBarContent(
    playlistId: String,
    selectedEntries: List<NeteaseEntryRecord>,
    loggedIn: Boolean,
    canRemoveTrack: Boolean,
    libraryById: Map<String, LibraryTrack>,
    failedTemplate: String,
    onTrackContextBottomSheet: ((TrackContextBottomSheetRequest) -> Unit)?,
    onClearSelection: () -> Unit,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectedTrackIds = selectedEntries.map { NeteaseRepository.entryTrackId(it.songId) }
    val addedToast = stringResource(R.string.batch_added_to_queue, selectedEntries.size)
    val downloadToast = stringResource(R.string.batch_download_started, selectedEntries.size)
    val removedToast = stringResource(R.string.batch_removed_done, selectedEntries.size)

    MultiSelectActionBar(
        selectedCount = selectedEntries.size,
        onPlayNext = {
            if (selectedTrackIds.isNotEmpty()) {
                AndroidPlaybackRuntime.controller().playNext(selectedTrackIds)
                Toast.makeText(context, addedToast, Toast.LENGTH_SHORT).show()
                onClearSelection()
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
                    onClearSelection()
                    scope.launch {
                        executeBatchNeteaseLike(context, snapshot, failedTemplate)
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
                onClearSelection()
                scope.launch {
                    snapshot.forEach { entry ->
                        NeteaseRepository.ensureDownloaded(context, playlistId, entry.songId)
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
                            playlistId = playlistId,
                            tracks = pairs,
                            add = false,
                        ).onSuccess {
                            Toast.makeText(context, removedToast, Toast.LENGTH_SHORT).show()
                            onClearSelection()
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
        hazeState = hazeState,
        modifier = modifier,
    )
}

private suspend fun executeBatchNeteaseLike(
    context: Context,
    snapshot: List<NeteaseEntryRecord>,
    failedTemplate: String,
) {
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

@Composable
internal fun NeteasePlaylistBatchHostEffect(
    batchHost: BatchChromeHostState?,
    batchId: Any,
    multiSelectMode: Boolean,
    current: NeteasePlaylistRecord,
    selectedSongIds: Set<Long>,
    libraryById: Map<String, LibraryTrack>,
    loggedIn: Boolean,
    canRemoveTrack: Boolean,
    failedTemplate: String,
    onTrackContextBottomSheet: ((TrackContextBottomSheetRequest) -> Unit)?,
    onClearSelection: () -> Unit,
) {
    batchHost ?: return
    val latestCurrentEntries = rememberUpdatedState(current.entries)
    val latestLibraryById = rememberUpdatedState(libraryById)
    val latestLoggedIn = rememberUpdatedState(loggedIn)
    val latestCanRemoveTrack = rememberUpdatedState(canRemoveTrack)
    val latestOnTrackContextBottomSheet = rememberUpdatedState(onTrackContextBottomSheet)
    val latestSelectedSongIds = rememberUpdatedState(selectedSongIds)

    DisposableEffect(batchHost, batchId) {
        onDispose { batchHost.dismiss(batchId) }
    }
    SideEffect {
        if (multiSelectMode) {
            batchHost.show(
                id = batchId,
                topContent = null,
                bottomContent = {
                    val entries = latestCurrentEntries.value
                    val selected = latestSelectedSongIds.value
                    val selectedEntries = entries.filter { it.songId in selected }
                    NeteasePlaylistBatchActionBarContent(
                        playlistId = current.id,
                        selectedEntries = selectedEntries,
                        loggedIn = latestLoggedIn.value,
                        canRemoveTrack = latestCanRemoveTrack.value,
                        libraryById = latestLibraryById.value,
                        failedTemplate = failedTemplate,
                        onTrackContextBottomSheet = latestOnTrackContextBottomSheet.value,
                        onClearSelection = onClearSelection,
                    )
                },
            )
        } else {
            batchHost.dismiss(batchId)
        }
    }
}

@Composable
internal fun BoxScope.NeteasePlaylistReorderBar(
    reorderBusy: Boolean,
    listHazeState: HazeState?,
    contentPadding: PaddingValues,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = LocalTuneColors.current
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
                    .clickable(enabled = !reorderBusy, onClick = onCancel)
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
                        .clickable(onClick = onSave)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
internal fun NeteasePlaylistDialogs(
    current: NeteasePlaylistRecord,
    createTracks: List<String>?,
    onDismissCreateTracks: () -> Unit,
    showEditSheet: Boolean,
    editBusy: Boolean,
    editError: String?,
    onDismissEditSheet: () -> Unit,
    onEditBusyChanged: (Boolean) -> Unit,
    onEditErrorChanged: (String?) -> Unit,
    showDeleteConfirm: Boolean,
    onDismissDeleteConfirm: () -> Unit,
    showDownloadConfirmCount: Int?,
    onDismissDownloadConfirm: () -> Unit,
    onStartDownloadAll: (String) -> Unit,
    onNavigateBack: () -> Unit,
    updatedToast: String,
    deletedToast: String,
    failedTemplate: String,
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    createTracks?.let { trackIds ->
        CreatePlaylistBottomSheet(
            onDismiss = onDismissCreateTracks,
            onCreate = { name, artworkUri ->
                onDismissCreateTracks()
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
            onDismiss = { if (!editBusy) onDismissEditSheet() },
            onSubmit = { name, description, _ ->
                if (editBusy) return@NeteasePlaylistEditorBottomSheet
                onEditBusyChanged(true)
                onEditErrorChanged(null)
                scope.launch {
                    NeteaseRepository.updateNeteasePlaylist(
                        context = context,
                        playlistId = current.id,
                        name = name,
                        description = description,
                    ).onSuccess {
                        onEditBusyChanged(false)
                        onDismissEditSheet()
                        Toast.makeText(context, updatedToast, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        onEditBusyChanged(false)
                        val msg = err.message.orEmpty()
                        onEditErrorChanged(msg)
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
            onDismiss = onDismissDeleteConfirm,
            confirmLabel = stringResource(R.string.netease_playlist_delete),
            confirmVariant = TunePillButtonVariant.Destructive,
            onConfirm = {
                val targetId = current.id
                onDismissDeleteConfirm()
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
            onDismiss = onDismissDownloadConfirm,
            confirmLabel = stringResource(R.string.netease_download_all),
            confirmVariant = TunePillButtonVariant.Primary,
            onConfirm = {
                val targetId = current.id
                onDismissDownloadConfirm()
                onStartDownloadAll(targetId)
            },
        )
    }
}
