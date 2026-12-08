package com.exodidio.tune.netease

import com.exodidio.tune.sync.AndroidLibrarySyncStore
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal object NeteaseArtistAndRecordsLoader {
    private val _artistDetail = MutableStateFlow(NeteaseArtistDetailState())
    val artistDetail: StateFlow<NeteaseArtistDetailState> = _artistDetail.asStateFlow()
    private var artistDetailJob: Job? = null
    private var artistMoreSongsJob: Job? = null
    private var artistMoreAlbumsJob: Job? = null

    private val _playRecords = MutableStateFlow(NeteasePlayRecordsState())
    val playRecords: StateFlow<NeteasePlayRecordsState> = _playRecords.asStateFlow()
    private var playRecordsJob: Job? = null
    @Volatile private var playRecordsLoadedAt = 0L

    private val _recentTracks = MutableStateFlow(emptyList<LibraryTrack>())
    val recentTracks: StateFlow<List<LibraryTrack>> = _recentTracks.asStateFlow()
    @Volatile private var recentSubscribed = false

    fun resetOnLogout() {
        artistDetailJob?.cancel()
        artistMoreSongsJob?.cancel()
        artistMoreAlbumsJob?.cancel()
        playRecordsJob?.cancel()
        playRecordsLoadedAt = 0L
        _artistDetail.value = NeteaseArtistDetailState()
        _playRecords.value = NeteasePlayRecordsState()
    }

    fun isCurrentArtistFollowed(artistId: String): Boolean =
        _artistDetail.value.artistId == artistId && _artistDetail.value.followed

    fun currentArtistDetail(artistId: String): NeteaseArtistDetailState? =
        _artistDetail.value.takeIf { it.artistId == artistId }

    fun updateArtistFollowed(artistId: String, follow: Boolean) {
        _artistDetail.update { detail ->
            if (detail.artistId == artistId) detail.copy(followed = follow) else detail
        }
    }

    fun subscribeRecentTracks() {
        if (recentSubscribed) return
        recentSubscribed = true
        val store = AndroidSyncRuntime.syncStore
        NeteaseRepository.ioScope.launch {
            combine(
                store.recentlyPlayed,
                store.playbackOnlyTracksFlow,
                store.tracks,
            ) { records, _, _ -> records }
                .collect { records ->
                    restoreRecentTracks(records)
                    publishRecentTracks()
                }
        }
    }

    private fun restoreRecentTracks(records: List<AndroidLibrarySyncStore.RecentPlayRecord>) {
        val store = AndroidSyncRuntime.syncStore
        records.forEach { record ->
            if (store.trackForPlayback(record.trackId) != null) return@forEach
            if (!record.trackId.startsWith("netease:")) return@forEach
            val songId = record.trackId.removePrefix("netease:").toLongOrNull() ?: return@forEach
            if (record.title.isBlank()) return@forEach
            runCatching {
                NeteaseRepository.materializeStreamingTrack(
                    NeteaseEntryRecord(
                        songId = songId,
                        title = record.title,
                        artists = record.artists,
                        album = record.album,
                        coverUrl = record.coverUrl,
                    ),
                )
            }
        }
    }

    private fun publishRecentTracks() {
        val app = NeteaseRepository.appContext
        val store = AndroidSyncRuntime.syncStore
        _recentTracks.value = store.recentlyPlayed.value.mapNotNull { record ->
            val track = store.trackForPlayback(record.trackId) ?: return@mapNotNull null
            val cover = track.artworkPath ?: NeteaseRepository.songIdForTrack(track.id)?.let { songId ->
                app?.let { NeteaseCoverStore.cached(it, songId)?.absolutePath }
            }
            if (cover != null && cover != track.artworkPath) track.copy(artworkPath = cover) else track
        }.take(30)
    }

    fun loadArtistDetail(
        artistId: String,
        initialName: String = "",
        initialCoverUrl: String = "",
        force: Boolean = false,
        order: String? = null,
    ) {
        val app = NeteaseRepository.appContext ?: return
        val cleanId = artistId.trim()
        if (cleanId.isEmpty()) return
        val current = _artistDetail.value
        val targetOrder = order ?: if (current.artistId == cleanId) current.order else "hot"
        if (!force &&
            current.artistId == cleanId &&
            current.order == targetOrder &&
            (current.songs.isNotEmpty() || current.albums.isNotEmpty()) &&
            current.error == null
        ) {
            return
        }
        artistDetailJob?.cancel()
        artistMoreSongsJob?.cancel()
        artistMoreAlbumsJob?.cancel()
        val cookie = NeteaseRepository.cookie(app)
        val cachedFollowed = NeteaseMineLoader.mine.value.artists.any { it.id == cleanId }
        _artistDetail.value = NeteaseArtistDetailState(
            artistId = cleanId,
            name = initialName.ifBlank { if (current.artistId == cleanId) current.name else "歌手" },
            coverUrl = initialCoverUrl.ifBlank { if (current.artistId == cleanId) current.coverUrl else "" },
            description = if (current.artistId == cleanId) current.description else "",
            alias = if (current.artistId == cleanId) current.alias else emptyList(),
            followed = if (current.artistId == cleanId) current.followed else cachedFollowed,
            order = targetOrder,
            loading = true,
        )
        artistDetailJob = NeteaseRepository.ioScope.launch {
            val diskCached = if (force) null else NeteaseArtistCache.read(app, cleanId)
            if (diskCached != null && _artistDetail.value.artistId == cleanId) {
                _artistDetail.value = diskCached.state.copy(loading = false)
                AndroidSyncRuntime.syncStore.putPlaybackOnlyTracks(diskCached.state.songs)
                if (NeteaseArtistCache.isFresh(diskCached) &&
                    (order == null || order == diskCached.state.order)
                ) {
                    return@launch
                }
                _artistDetail.update { it.copy(loading = true) }
            }
            val (detailRes, songsRes, albumsRes) = coroutineScope {
                val dJob = async { NeteaseClient.fetchArtistDetail(cleanId, cookie) }
                val sJob = async { NeteaseClient.fetchArtistSongsPage(cleanId, offset = 0, limit = 50, order = targetOrder, cookie = cookie) }
                val aJob = async { NeteaseClient.fetchArtistAlbumsPage(cleanId, offset = 0, limit = 30, cookie = cookie) }
                Triple(dJob.await(), sJob.await(), aJob.await())
            }
            if (_artistDetail.value.artistId != cleanId) return@launch
            val detail = detailRes.getOrNull()
            val songsPage = songsRes.getOrNull()
            val albumsPage = albumsRes.getOrNull()
            val songs = NeteaseFeedLoader.materializeEntries(songsPage?.songs.orEmpty())
            val albums = albumsPage?.albums.orEmpty().map {
                NeteaseArtistAlbumItem(
                    id = it.id,
                    name = it.name,
                    artistName = it.artistName,
                    coverUrl = it.coverUrl,
                    trackCount = it.trackCount,
                    publishTimeMs = it.publishTimeMs,
                )
            }
            val firstError = songsRes.exceptionOrNull()?.message
                ?: detailRes.exceptionOrNull()?.message
                ?: albumsRes.exceptionOrNull()?.message
            _artistDetail.value = NeteaseArtistDetailState(
                artistId = cleanId,
                name = detail?.name?.ifBlank { initialName } ?: initialName.ifBlank { "歌手" },
                coverUrl = detail?.coverUrl?.ifBlank { initialCoverUrl } ?: initialCoverUrl,
                description = detail?.description.orEmpty(),
                alias = detail?.alias.orEmpty(),
                musicCount = detail?.musicCount ?: songsPage?.total ?: songs.size,
                albumCount = detail?.albumCount ?: albums.size,
                mvCount = detail?.mvCount ?: 0,
                followed = detail?.followed ?: NeteaseMineLoader.mine.value.artists.any { it.id == cleanId },
                order = targetOrder,
                loading = false,
                songs = songs,
                songsTotal = songsPage?.total ?: songs.size,
                songsHasMore = songsPage?.hasMore ?: false,
                albums = albums,
                albumsHasMore = albumsPage?.hasMore ?: false,
                error = if (songs.isEmpty() && albums.isEmpty()) firstError else null,
            )
            if (songs.isNotEmpty() || albums.isNotEmpty()) {
                NeteaseArtistCache.write(app, _artistDetail.value)
            }
        }
    }

    fun switchArtistSongsOrder(order: String) {
        val current = _artistDetail.value
        if (current.artistId.isBlank() || current.order == order) return
        loadArtistDetail(
            artistId = current.artistId,
            initialName = current.name,
            initialCoverUrl = current.coverUrl,
            force = true,
            order = order,
        )
    }

    fun loadMoreArtistSongs() {
        val app = NeteaseRepository.appContext ?: return
        val cur = _artistDetail.value
        if (cur.artistId.isBlank() || cur.loading || cur.loadingMoreSongs || !cur.songsHasMore || artistMoreSongsJob?.isActive == true) {
            return
        }
        val targetId = cur.artistId
        val targetOrder = cur.order
        val offset = cur.songs.size
        val cookie = NeteaseRepository.cookie(app)
        artistMoreSongsJob = NeteaseRepository.ioScope.launch {
            _artistDetail.update { if (it.artistId == targetId) it.copy(loadingMoreSongs = true) else it }
            val res = NeteaseClient.fetchArtistSongsPage(targetId, offset = offset, limit = 50, order = targetOrder, cookie = cookie)
            res.fold(
                onSuccess = { page ->
                    val appended = NeteaseFeedLoader.materializeEntries(page.songs)
                    _artistDetail.update { state ->
                        if (state.artistId != targetId || state.order != targetOrder) return@update state
                        val existingIds = state.songs.mapTo(HashSet()) { it.id }
                        val nextSongs = state.songs + appended.filterNot { it.id in existingIds }
                        state.copy(
                            loadingMoreSongs = false,
                            songs = nextSongs,
                            songsTotal = maxOf(page.total, nextSongs.size),
                            songsHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                },
                onFailure = {
                    _artistDetail.update { state ->
                        if (state.artistId == targetId) state.copy(loadingMoreSongs = false) else state
                    }
                },
            )
        }
    }

    fun loadMoreArtistAlbums() {
        val app = NeteaseRepository.appContext ?: return
        val cur = _artistDetail.value
        if (cur.artistId.isBlank() || cur.loading || cur.loadingMoreAlbums || !cur.albumsHasMore || artistMoreAlbumsJob?.isActive == true) {
            return
        }
        val targetId = cur.artistId
        val offset = cur.albums.size
        val cookie = NeteaseRepository.cookie(app)
        artistMoreAlbumsJob = NeteaseRepository.ioScope.launch {
            _artistDetail.update { if (it.artistId == targetId) it.copy(loadingMoreAlbums = true) else it }
            val res = NeteaseClient.fetchArtistAlbumsPage(targetId, offset = offset, limit = 30, cookie = cookie)
            res.fold(
                onSuccess = { page ->
                    val appended = page.albums.map {
                        NeteaseArtistAlbumItem(
                            id = it.id,
                            name = it.name,
                            artistName = it.artistName,
                            coverUrl = it.coverUrl,
                            trackCount = it.trackCount,
                            publishTimeMs = it.publishTimeMs,
                        )
                    }
                    _artistDetail.update { state ->
                        if (state.artistId != targetId) return@update state
                        val existingIds = state.albums.mapTo(HashSet()) { it.id }
                        state.copy(
                            loadingMoreAlbums = false,
                            albums = state.albums + appended.filterNot { it.id in existingIds },
                            albumsHasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                },
                onFailure = {
                    _artistDetail.update { state ->
                        if (state.artistId == targetId) state.copy(loadingMoreAlbums = false) else state
                    }
                },
            )
        }
    }

    fun loadPlayRecords(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (cookie.isNullOrBlank()) {
            _playRecords.value = NeteasePlayRecordsState()
            return
        }
        if (playRecordsJob?.isActive == true) return
        if (!force && _playRecords.value.loaded &&
            System.currentTimeMillis() - playRecordsLoadedAt < NeteaseRepository.DISCOVER_TTL_MS
        ) {
            return
        }
        playRecordsJob = NeteaseRepository.ioScope.launch {
            _playRecords.update { it.copy(loading = true) }
            val existingUid = NeteaseRepository.accountInfo.value?.uid?.takeIf(String::isNotBlank)
            val accountRes = if (existingUid == null) {
                NeteaseClient.fetchAccountInfo(cookie).also { res ->
                    res.getOrNull()?.let { NeteaseRepository.setAccountInfo(it) }
                    res.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
                }
            } else {
                null
            }
            val uid = existingUid ?: accountRes?.getOrNull()?.uid ?: ""
            val (recentRes, weekRes, allRes) = coroutineScope {
                val rJob = async { NeteaseClient.fetchRecentPlayedSongs(cookie, limit = 100) }
                val wJob = async {
                    if (uid.isBlank()) Result.failure(NeteaseWriteException.LoginRequired("无法获取网易云账号"))
                    else NeteaseClient.fetchUserPlayRecords(uid, allTime = false, cookie = cookie)
                }
                val aJob = async {
                    if (uid.isBlank()) Result.failure(NeteaseWriteException.LoginRequired("无法获取网易云账号"))
                    else NeteaseClient.fetchUserPlayRecords(uid, allTime = true, cookie = cookie)
                }
                Triple(rJob.await(), wJob.await(), aJob.await())
            }
            listOf(recentRes, weekRes, allRes).forEach { res ->
                res.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
            }
            fun convertRecords(items: List<NeteasePlayRecordPayload>): List<NeteasePlayRecordEntry> {
                if (items.isEmpty()) return emptyList()
                val materialized = NeteaseFeedLoader.materializeEntries(items.map { it.song }).associateBy { it.id }
                return items.mapNotNull { item ->
                    val track = materialized["netease:${item.song.songId}"] ?: return@mapNotNull null
                    NeteasePlayRecordEntry(
                        track = track,
                        playCount = item.playCount,
                        score = item.score,
                        playedAtMs = item.playedAtMs,
                    )
                }
            }
            _playRecords.value = NeteasePlayRecordsState(
                loading = false,
                loaded = true,
                recent = convertRecords(recentRes.getOrNull().orEmpty()),
                weekRank = convertRecords(weekRes.getOrNull().orEmpty()),
                allRank = convertRecords(allRes.getOrNull().orEmpty()),
                recentError = recentRes.exceptionOrNull()?.message,
                weekRankError = weekRes.exceptionOrNull()?.message,
                allRankError = allRes.exceptionOrNull()?.message,
            )
            playRecordsLoadedAt = System.currentTimeMillis()
        }
    }
}
