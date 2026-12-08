package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import com.exodidio.tune.player.ListeningWrite
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object NeteaseTrackBridge {
    private val coverFlushLock = Any()
    private val pendingCoverUpdates = ConcurrentHashMap<String, LibraryTrack>()
    private var coverFlushJob: Job? = null

    fun songIdForTrack(trackId: String): Long? =
        if (trackId.startsWith("netease:")) trackId.removePrefix("netease:").toLongOrNull() else null

    fun entryTrackId(songId: Long): String = "netease:$songId"

    fun playlistIdForSong(songId: Long): String? =
        NeteaseRepository.activePlaylists.value.firstOrNull { playlist ->
            playlist.entries.any { it.songId == songId }
        }?.id

    fun entryTrack(entry: NeteaseEntryRecord, ensureCover: Boolean = true): LibraryTrack {
        val existing = AndroidSyncRuntime.syncStore.trackForPlayback(entryTrackId(entry.songId))
        if (existing != null) {
            val cachedCover = NeteaseRepository.appContext?.let { NeteaseCoverStore.cached(it, entry.songId) }?.absolutePath
            if (cachedCover != null && existing.artworkPath != cachedCover) {
                val updated = existing.copy(artworkPath = cachedCover)
                AndroidSyncRuntime.syncStore.putPlaybackOnlyTrack(updated)
                return updated
            }
            return existing
        }
        return materializeStreamingTrack(entry, scheduleCover = ensureCover)
    }

    fun ensureEntriesMaterialized(
        entries: List<NeteaseEntryRecord>,
        ensureCover: Boolean = false,
    ): List<String> {
        if (entries.isEmpty()) return emptyList()
        val store = AndroidSyncRuntime.syncStore
        val app = NeteaseRepository.appContext
        val ids = ArrayList<String>(entries.size)
        val missing = ArrayList<LibraryTrack>()
        val seenMissingIds = HashSet<String>()
        for (entry in entries) {
            val id = entryTrackId(entry.songId)
            ids.add(id)
            if (store.trackForPlayback(id) == null && seenMissingIds.add(id)) {
                val cover = app?.let { NeteaseCoverStore.cached(it, entry.songId) }
                    ?: entry.coverPath?.let(::File)?.takeIf { it.isFile }
                    ?: entry.downloadedFile?.let { File(it).parentFile }
                        ?.let { File(it, "${entry.songId}.cover.jpg") }
                        ?.takeIf { it.isFile }
                missing.add(NeteaseFeedLoader.buildStreamingTrack(entry, cover))
                if (ensureCover) scheduleCover(entry)
            }
        }
        if (missing.isNotEmpty()) {
            store.putPlaybackOnlyTracks(missing)
        }
        return ids
    }

    fun materializeStreamingTrack(entry: NeteaseEntryRecord, scheduleCover: Boolean = true): LibraryTrack {
        val cover = NeteaseRepository.appContext?.let { NeteaseCoverStore.cached(it, entry.songId) }
            ?: entry.coverPath?.let(::File)?.takeIf { it.isFile }
            ?: entry.downloadedFile?.let { File(it).parentFile }
                ?.let { File(it, "${entry.songId}.cover.jpg") }
                ?.takeIf { it.isFile }
        val track = NeteaseFeedLoader.buildStreamingTrack(entry, cover)
        AndroidSyncRuntime.syncStore.putPlaybackOnlyTrack(track)
        if (scheduleCover) scheduleCover(entry)
        return track
    }

    fun scheduleCover(entry: NeteaseEntryRecord) {
        if (entry.coverUrl.isBlank()) {
            Log.d("NeteaseRepo", "cover missing url song=${entry.songId}")
            return
        }
        val app = NeteaseRepository.appContext ?: return
        if (NeteaseCoverStore.cached(app, entry.songId) != null) return
        NeteaseRepository.ioScope.launch {
            val file = NeteaseCoverStore.ensure(app, entry.songId, entry.coverUrl, NeteaseRepository.cookie(app)).await()
                ?: return@launch
            val store = AndroidSyncRuntime.syncStore
            val current = store.trackForPlayback("netease:${entry.songId}") ?: return@launch
            if (current.artworkPath != file.absolutePath) {
                queueCoverUpdate(current.copy(artworkPath = file.absolutePath))
            }
        }
    }

    fun queueCoverUpdate(track: LibraryTrack) {
        pendingCoverUpdates[track.id] = track
        synchronized(coverFlushLock) {
            if (coverFlushJob?.isActive == true) return
            coverFlushJob = NeteaseRepository.ioScope.launch {
                delay(150)
                val keys = pendingCoverUpdates.keys.toList()
                val batch = keys.mapNotNull { pendingCoverUpdates.remove(it) }
                if (batch.isEmpty()) return@launch
                AndroidSyncRuntime.syncStore.putPlaybackOnlyTracks(batch)
                Log.d("NeteaseRepo", "cover batch=${batch.size}")
            }
        }
    }

    fun buildEntryRecord(songId: Long, track: LibraryTrack): NeteaseEntryRecord =
        NeteaseEntryRecord(
            songId = songId,
            title = track.title,
            artists = track.artists,
            album = track.album,
            durationMs = 0L,
            coverUrl = NeteaseMediaHelper.coverUrlForTrack(track).orEmpty(),
            coverPath = track.artworkPath,
            albumId = NeteaseMediaHelper.neteaseAlbumIdForTrack(track) ?: 0L,
            artistIds = NeteaseMediaHelper.neteaseArtistIdsForTrack(track),
        )

    fun stageArtistPage(artistId: Long, name: String, coverUrl: String = "") {
        if (artistId <= 0) return
        Log.d("NeteaseRepo", "entity artist=$artistId name=$name")
        val idStr = artistId.toString()
        NeteasePlaylistStore.setSelectedArtist(idStr)
        NeteaseFeedLoader.loadArtistDetail(
            artistId = idStr,
            initialName = name.ifBlank { "歌手" },
            initialCoverUrl = coverUrl,
        )
    }

    fun stageAlbumPage(albumId: Long, name: String, coverUrl: String = "") {
        if (albumId <= 0) return
        Log.d("NeteaseRepo", "entity album=$albumId name=$name")
        val id = "${NeteaseRepository.ALBUM_PAGE_PREFIX}$albumId"
        NeteasePlaylistStore.stagePlaylist(id, name.ifBlank { "专辑" }, coverUrl, null, 0, dynamicKind = "album")
        NeteasePlaylistStore.selectNeteaseAlbum(id)
    }

    fun reportListeningWrite(write: ListeningWrite) {
        when (write) {
            is ListeningWrite.AttemptStarted -> {
                val songId = songIdForTrack(write.value.trackId) ?: return
                val (source, sourceId) = resolveWeblogSource(
                    playlistId = playlistIdForSong(songId),
                    likedRemoteId = NeteaseRepository.likedPlaylistRemoteId(),
                )
                reportPlaybackStart(
                    songId = songId,
                    startLogTimeMs = write.value.startedAt,
                    sourceId = sourceId,
                    source = source,
                )
            }
            is ListeningWrite.AttemptFinished -> {
                val songId = songIdForTrack(write.value.trackId) ?: return
                val playedSeconds = write.value.listenedSeconds.toLong()
                if (playedSeconds <= 0L) return
                val (source, sourceId) = resolveWeblogSource(
                    playlistId = playlistIdForSong(songId),
                    likedRemoteId = NeteaseRepository.likedPlaylistRemoteId(),
                )
                reportPlaybackEnd(
                    songId = songId,
                    startLogTimeMs = write.value.startedAt,
                    playedSeconds = playedSeconds,
                    endReason = mapPlaybackEndReasonToWeblog(write.value.endReason),
                    sourceId = sourceId,
                    source = source,
                )
            }
            else -> Unit
        }
    }

    fun reportPlaybackStart(
        songId: Long,
        startLogTimeMs: Long = System.currentTimeMillis(),
        sourceId: String = "",
        source: String = "list",
    ) {
        val ctx = NeteaseRepository.appContext ?: return
        if (!NeteaseRepository.isHistoryReportEnabled(ctx)) return
        val session = NeteaseRepository.cookie(ctx) ?: return
        NeteaseRepository.ioScope.launch {
            try {
                NeteaseWriteApi.reportPlaybackWeblog(
                    songId = songId,
                    start = true,
                    startLogTimeMs = startLogTimeMs,
                    logTimeMs = startLogTimeMs,
                    cookie = session,
                    sourceId = sourceId,
                    source = source,
                )
            } catch (err: CancellationException) {
                throw err
            } catch (_: Throwable) {
            }
        }
    }

    fun reportPlaybackEnd(
        songId: Long,
        startLogTimeMs: Long,
        playedSeconds: Long,
        endReason: String = "ui",
        sourceId: String = "",
        source: String = "list",
    ) {
        val ctx = NeteaseRepository.appContext ?: return
        if (!NeteaseRepository.isHistoryReportEnabled(ctx)) return
        val session = NeteaseRepository.cookie(ctx) ?: return
        val now = System.currentTimeMillis()
        NeteaseRepository.ioScope.launch {
            try {
                NeteaseWriteApi.reportPlaybackWeblog(
                    songId = songId,
                    start = false,
                    startLogTimeMs = startLogTimeMs,
                    logTimeMs = now,
                    cookie = session,
                    playedSeconds = playedSeconds,
                    endReason = endReason,
                    sourceId = sourceId,
                    source = source,
                )
            } catch (err: CancellationException) {
                throw err
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun fetchTrackComments(
        context: Context,
        track: LibraryTrack,
        limit: Int = 20,
        offset: Int = 0,
        beforeTime: Long = 0L,
        knownSongId: Long? = null,
        knownMatchedTitle: String? = null,
    ): Result<NeteaseRepository.TrackCommentsResult> = withContext(Dispatchers.IO) {
        val cookie = NeteaseRepository.cookie(context)
        val directId = knownSongId ?: songIdForTrack(track.id)
        var resolvedTitle = knownMatchedTitle ?: track.title
        var matchedBySearch = knownSongId != null && songIdForTrack(track.id) == null
        val songId = if (directId != null) {
            directId
        } else {
            val candidates = NeteaseClient.searchSong(track.title, track.artists, cookie)
                .getOrElse { return@withContext Result.failure(it) }
            val best = candidates.firstOrNull {
                it.title.equals(track.title, ignoreCase = true)
            } ?: candidates.firstOrNull()
                ?: return@withContext Result.failure(IllegalStateException("未在网易云找到匹配曲目"))
            resolvedTitle = if (best.artists.isNotBlank()) "${best.title} · ${best.artists}" else best.title
            matchedBySearch = true
            best.songId
        }
        NeteaseClient.fetchSongComments(
            songId = songId,
            limit = limit,
            offset = offset,
            beforeTime = beforeTime,
            cookie = cookie,
        ).map { page ->
            NeteaseRepository.TrackCommentsResult(
                songId = songId,
                matchedTitle = resolvedTitle,
                matchedBySearch = matchedBySearch,
                page = page,
            )
        }
    }
}
