package com.exodidio.tune.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.exodidio.tune.netease.NeteaseEntryRecord
import com.exodidio.tune.netease.NeteaseFeedLoader
import com.exodidio.tune.netease.NeteaseMediaHelper
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.PlaylistMutation
import com.exodidio.tune.sync.PlaylistMutationOperation
import com.exodidio.tune.sync.PlaylistMutationPayload
import com.exodidio.tune.ui.components.TrackContextBottomSheetRequest
import com.exodidio.tune.ui.components.TrackContextMenu
import com.exodidio.tune.ui.components.TrackContextMenuActions
import dev.chrisbanes.haze.HazeState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NeteasePlaylistTrackContextMenu(
    entry: NeteaseEntryRecord,
    playlistId: String,
    expanded: Boolean,
    anchorBoundsInRoot: Rect?,
    canRemoveTrack: Boolean,
    hazeState: HazeState?,
    libraryById: Map<String, LibraryTrack>,
    removedTrackToast: String,
    failedTemplate: String,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onOpenAlbum: (Long, String, String) -> Unit,
    onOpenArtist: (Long, String) -> Unit,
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
        onGoToAlbum = { item ->
            val neteaseAlbumId = NeteaseRepository.neteaseAlbumIdForTrack(item)
            if (neteaseAlbumId != null && neteaseAlbumId > 0L) {
                onOpenAlbum(neteaseAlbumId, item.album, NeteaseRepository.coverUrlForTrack(item).orEmpty())
            }
        },
        onGoToArtist = { artist ->
            val neteaseArtistId = artist.neteaseArtistId
            if (neteaseArtistId != null && neteaseArtistId > 0L) onOpenArtist(neteaseArtistId, artist.name)
        },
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

internal data class DetailEntryFiles(
    val downloaded: Set<Long> = emptySet(),
    val artwork: Map<Long, String> = emptyMap(),
)

/** 一次性校验真实文件（支持私有文件与 SAF content:// URI）；之后行内只查集合，不再逐行 stat。 */
internal fun verifyEntryFiles(
    context: Context,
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

internal fun existingAbsolutePath(
    context: Context,
    path: String?,
    filesDir: File,
): String? {
    if (path.isNullOrBlank()) return null
    if (path.startsWith("content://", ignoreCase = true)) {
        return path.takeIf { NeteaseMediaHelper.isAudioPathAvailable(context, it) }
    }
    val file = File(path)
    val absolute = if (file.isAbsolute) file else File(filesDir, path)
    return absolute.takeIf { it.isFile }?.absolutePath
}
