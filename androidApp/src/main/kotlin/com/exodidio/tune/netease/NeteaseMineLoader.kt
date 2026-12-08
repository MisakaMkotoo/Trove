package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import com.exodidio.tune.sync.LibrarySyncProtocol
import com.exodidio.tune.sync.writeTextAtomically
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

internal object NeteaseMineLoader {
    private val minePersistRequests = Channel<Unit>(Channel.CONFLATED)
    private val pendingMinePersist = AtomicReference<Pair<Context, MineCache>?>(null)
    private val minePersistStarted = AtomicBoolean(false)
    private val minePersistMutex = Mutex()

    private val _mine = MutableStateFlow(MineData())
    val mine: StateFlow<MineData> = _mine.asStateFlow()
    private var mineJob: Job? = null
    private var loadMoreAlbumsJob: Job? = null

    private val _albumSubscribedMap = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val albumSubscribedMap: StateFlow<Map<String, Boolean>> = _albumSubscribedMap.asStateFlow()

    fun resetOnLogout() {
        mineJob?.cancel()
        loadMoreAlbumsJob?.cancel()
        _mine.value = MineData()
        _albumSubscribedMap.value = emptyMap()
    }

    fun applyCachedMine(cache: MineCache) {
        val hasData = cache.created.isNotEmpty() ||
            cache.saved.isNotEmpty() ||
            cache.albums.isNotEmpty() ||
            cache.artists.isNotEmpty()
        val current = _mine.value
        val untouched = !current.loaded &&
            current.created.isEmpty() &&
            current.saved.isEmpty() &&
            current.albums.isEmpty() &&
            current.artists.isEmpty()
        if (hasData && untouched) {
            _mine.value = MineData(
                loaded = true,
                created = cache.created,
                saved = cache.saved,
                albums = cache.albums,
                artists = cache.artists,
                albumsTotal = cache.albums.size,
            )
            _albumSubscribedMap.update { map ->
                map + cache.albums.associate { it.id to true }
            }
        }
    }

    fun loadMine(force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val session = NeteaseRepository.cookie(app)
        if (session.isNullOrBlank()) {
            _mine.value = MineData()
            return
        }
        if (mineJob?.isActive == true) return
        mineJob = NeteaseRepository.ioScope.launch {
            _mine.update { it.copy(loading = true) }
            NeteaseRepository.refreshLikedIds(force = force)
            val accountResult = NeteaseClient.fetchAccountInfo(session)
            accountResult.getOrNull()?.let { NeteaseRepository.setAccountInfo(it) }
            val (playlistsResult, artistsResult, albumsResult) = coroutineScope {
                val pJob = async {
                    accountResult.getOrNull()?.let { info ->
                        NeteaseClient.fetchUserPlaylists(info.uid, session)
                    }
                }
                val arJob = async { NeteaseClient.fetchSubscribedArtists(session) }
                val alJob = async { NeteaseClient.fetchSubscribedAlbums(session, offset = 0, limit = 50) }
                Triple(pJob.await(), arJob.await(), alJob.await())
            }
            val uid = accountResult.getOrNull()?.uid.orEmpty()
            val playlists = playlistsResult?.getOrNull().orEmpty()
            accountResult.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
            playlistsResult?.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
            artistsResult.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }
            albumsResult.exceptionOrNull()?.let { NeteaseRepository.handleSessionResultError(it) }

            fun convert(payload: NeteaseClient.UserPlaylistInfo) = DiscoverPlaylist(
                id = payload.id,
                name = payload.name,
                coverUrl = payload.coverUrl,
                trackCount = payload.trackCount,
            )

            val likedPayload = playlists.firstOrNull { it.specialType == 5 }
            likedPayload?.id?.let { NeteaseWriteCoordinator.updateLikedPlaylistRemoteId(it) }
            likedPayload?.let { NeteaseRepository.updateLikedSummaryFromMine(app, it) }
            val likedCard = NeteaseRepository.playlistById(NeteaseRepository.LIKED_ID)?.let { record ->
                NeteaseClient.playlistIdFrom(record.sourceUrl)?.let { NeteaseWriteCoordinator.updateLikedPlaylistRemoteId(it) }
                val resolvedCount = likedPayload?.trackCount?.takeIf { it > 0 }
                    ?: record.remoteTrackCount.takeIf { it > 0 }
                    ?: record.entries.size
                DiscoverPlaylist(
                    id = record.id,
                    name = record.name.ifBlank { "我喜欢的音乐" },
                    coverUrl = record.coverUrl,
                    coverPath = record.coverPath,
                    trackCount = resolvedCount,
                )
            } ?: likedPayload?.let { payload ->
                DiscoverPlaylist(
                    id = payload.id,
                    name = payload.name,
                    coverUrl = payload.coverUrl,
                    trackCount = payload.trackCount,
                )
            }
            val created = playlists
                .filter { it.specialType == 0 && !it.subscribed && it.creatorId == uid }
                .sortedByDescending { it.updateTimeMillis }
                .map(::convert)
            val saved = playlists
                .filter { it.specialType == 0 && (it.subscribed || it.creatorId != uid) }
                .sortedByDescending { it.updateTimeMillis }
                .map(::convert)
            val artists = artistsResult.getOrNull().orEmpty().map { MineArtist(it.id, it.name, it.coverUrl) }
            val albumsPage = albumsResult.getOrNull()
            val albums = albumsPage?.albums?.map {
                MineAlbum(
                    id = it.id,
                    name = it.name,
                    artistName = it.artistName,
                    coverUrl = it.coverUrl,
                    trackCount = it.trackCount,
                    subTimeMs = it.subTimeMs,
                )
            } ?: _mine.value.albums

            _mine.value = MineData(
                loading = false,
                loaded = true,
                created = listOfNotNull(likedCard) + created,
                saved = saved,
                albums = albums,
                artists = artists,
                albumsHasMore = albumsPage?.hasMore ?: _mine.value.albumsHasMore,
                albumsTotal = albumsPage?.total ?: albums.size,
                loadingMoreAlbums = false,
                error = accountResult.exceptionOrNull()?.message
                    ?: playlistsResult?.exceptionOrNull()?.message
                    ?: artistsResult.exceptionOrNull()?.message
                    ?: albumsResult.exceptionOrNull()?.message,
            )
            if (albumsPage != null) {
                _albumSubscribedMap.update { map ->
                    map + albums.associate { it.id to true }
                }
            }
            persistMine(app, _mine.value)
            Log.d(
                "NeteaseRepo",
                "mine created=${_mine.value.created.size} saved=${saved.size} albums=${albums.size} artists=${artists.size} " +
                    "err=${_mine.value.error}",
            )
        }
    }

    fun loadMoreSavedAlbums() {
        val app = NeteaseRepository.appContext ?: return
        val session = NeteaseRepository.cookie(app) ?: return
        val snapshot = _mine.value
        if (snapshot.loadingMoreAlbums || !snapshot.albumsHasMore || loadMoreAlbumsJob?.isActive == true) return
        loadMoreAlbumsJob = NeteaseRepository.ioScope.launch {
            _mine.update { it.copy(loadingMoreAlbums = true) }
            val offset = _mine.value.albums.size
            val res = NeteaseClient.fetchSubscribedAlbums(session, offset = offset, limit = 50)
            res.fold(
                onSuccess = { page ->
                    val appended = page.albums.map {
                        MineAlbum(
                            id = it.id,
                            name = it.name,
                            artistName = it.artistName,
                            coverUrl = it.coverUrl,
                            trackCount = it.trackCount,
                            subTimeMs = it.subTimeMs,
                        )
                    }
                    _mine.update { cur ->
                        val existingIds = cur.albums.mapTo(HashSet()) { it.id }
                        val merged = cur.albums + appended.filterNot { it.id in existingIds }
                        cur.copy(
                            albums = merged,
                            albumsHasMore = page.hasMore && appended.isNotEmpty(),
                            albumsTotal = maxOf(page.total, merged.size),
                            loadingMoreAlbums = false,
                        )
                    }
                    _albumSubscribedMap.update { map -> map + appended.associate { it.id to true } }
                    persistMine(app, _mine.value)
                },
                onFailure = {
                    _mine.update { it.copy(loadingMoreAlbums = false) }
                },
            )
        }
    }

    fun isPlaylistSaved(playlistId: String): Boolean =
        _mine.value.saved.any { it.id == playlistId }

    fun isPlaylistCreated(playlistId: String): Boolean =
        _mine.value.created.any { it.id == playlistId }

    fun onPlaylistCreated(context: Context, playlist: DiscoverPlaylist, likedRemoteId: String?) {
        _mine.update { data ->
            val current = data.created.filterNot { it.id == playlist.id }
            val hasLikedFirst = current.firstOrNull()?.let {
                it.id == NeteaseRepository.LIKED_ID || (likedRemoteId != null && it.id == likedRemoteId)
            } == true
            val nextCreated = if (hasLikedFirst) {
                listOf(current.first(), playlist) + current.drop(1)
            } else {
                listOf(playlist) + current
            }
            data.copy(created = nextCreated)
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun onPlaylistUpdated(context: Context, playlistId: String, name: String, description: String) {
        _mine.update { data ->
            data.copy(
                created = data.created.map {
                    if (it.id == playlistId) it.copy(name = name, subtitle = description.ifBlank { it.subtitle }) else it
                },
                saved = data.saved.map {
                    if (it.id == playlistId) it.copy(name = name, subtitle = description.ifBlank { it.subtitle }) else it
                },
            )
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun onPlaylistDeleted(context: Context, playlistId: String) {
        _mine.update { data ->
            data.copy(
                created = data.created.filterNot { it.id == playlistId },
                saved = data.saved.filterNot { it.id == playlistId },
            )
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun onPlaylistTrackCountChanged(
        context: Context,
        playlistId: String,
        likedRemoteId: String?,
        nextCount: Int,
    ) {
        val isLikedTarget = playlistId == NeteaseRepository.LIKED_ID ||
            (likedRemoteId != null && playlistId == likedRemoteId)
        _mine.update { data ->
            data.copy(
                created = data.created.map { item ->
                    val matches = item.id == playlistId ||
                        (isLikedTarget && (item.id == NeteaseRepository.LIKED_ID || (likedRemoteId != null && item.id == likedRemoteId)))
                    if (matches) item.copy(trackCount = nextCount) else item
                },
                saved = data.saved.map { item ->
                    if (item.id == playlistId) item.copy(trackCount = nextCount) else item
                },
            )
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun onPlaylistSubscribed(context: Context, playlist: DiscoverPlaylist, subscribe: Boolean) {
        _mine.update { data ->
            val nextSaved = if (subscribe) {
                listOf(playlist) + data.saved.filterNot { it.id == playlist.id }
            } else {
                data.saved.filterNot { it.id == playlist.id }
            }
            data.copy(saved = nextSaved)
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun isArtistFollowed(artistId: String): Boolean =
        _mine.value.artists.any { it.id == artistId } ||
            NeteaseArtistAndRecordsLoader.isCurrentArtistFollowed(artistId)

    fun artistCardFallback(artistId: String): MineArtist {
        val detail = NeteaseArtistAndRecordsLoader.currentArtistDetail(artistId)
        val existing = _mine.value.artists.firstOrNull { it.id == artistId }
        return existing ?: MineArtist(
            id = artistId,
            name = detail?.name?.ifBlank { artistId } ?: artistId,
            coverUrl = detail?.coverUrl.orEmpty(),
        )
    }

    fun onArtistFollowed(context: Context, artist: MineArtist, follow: Boolean) {
        _mine.update { data ->
            val nextArtists = if (follow) {
                listOf(artist) + data.artists.filterNot { it.id == artist.id }
            } else {
                data.artists.filterNot { it.id == artist.id }
            }
            data.copy(artists = nextArtists)
        }
        NeteaseArtistAndRecordsLoader.updateArtistFollowed(artist.id, follow)
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    fun isAlbumSubscribed(albumId: String): Boolean =
        _albumSubscribedMap.value[albumId] ?: _mine.value.albums.any { it.id == albumId }

    fun albumCardFallback(albumId: String): MineAlbum {
        val existing = _mine.value.albums.firstOrNull { it.id == albumId }
        if (existing != null) return existing
        val record = NeteaseRepository.playlistById("album:$albumId")
        val firstTrack = record?.entries?.firstOrNull()
        return MineAlbum(
            id = albumId,
            name = record?.name?.ifBlank { albumId } ?: albumId,
            artistName = firstTrack?.artists.orEmpty(),
            coverUrl = record?.coverUrl.orEmpty(),
            trackCount = record?.entries?.size?.takeIf { it > 0 } ?: record?.remoteTrackCount ?: 0,
            subTimeMs = System.currentTimeMillis(),
        )
    }

    fun checkAlbumSubscribed(albumId: String, force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val session = NeteaseRepository.cookie(app) ?: return
        if (!force && _albumSubscribedMap.value.containsKey(albumId)) return
        NeteaseRepository.ioScope.launch {
            NeteaseClient.fetchAlbumSubscribed(albumId, session).onSuccess { sub ->
                _albumSubscribedMap.update { it + (albumId to sub) }
            }
        }
    }

    fun onAlbumSubscribed(context: Context, album: MineAlbum, subscribe: Boolean) {
        _albumSubscribedMap.update { it + (album.id to subscribe) }
        _mine.update { data ->
            val hadBefore = data.albums.any { it.id == album.id }
            val nextAlbums = if (subscribe) {
                listOf(album.copy(subTimeMs = album.subTimeMs.takeIf { it > 0 } ?: System.currentTimeMillis())) +
                    data.albums.filterNot { it.id == album.id }
            } else {
                data.albums.filterNot { it.id == album.id }
            }
            val nextTotal = when {
                subscribe && !hadBefore -> (data.albumsTotal + 1).coerceAtLeast(nextAlbums.size)
                !subscribe && hadBefore -> (data.albumsTotal - 1).coerceAtLeast(nextAlbums.size)
                else -> maxOf(data.albumsTotal, nextAlbums.size)
            }
            data.copy(albums = nextAlbums, albumsTotal = nextTotal)
        }
        if (_mine.value.loaded) persistMine(context, _mine.value)
    }

    private fun persistMine(context: Context, data: MineData) {
        val cache = MineCache(
            created = data.created,
            saved = data.saved,
            albums = data.albums,
            artists = data.artists,
        )
        pendingMinePersist.set(context.applicationContext to cache)
        if (minePersistStarted.compareAndSet(false, true)) {
            NeteaseRepository.ioScope.launch {
                for (ignored in minePersistRequests) {
                    val snapshot = pendingMinePersist.getAndSet(null) ?: continue
                    minePersistMutex.withLock {
                        runCatching {
                            File(snapshot.first.filesDir, NeteaseRepository.MINE_FILE).writeTextAtomically(
                                LibrarySyncProtocol.json.encodeToString(snapshot.second),
                            )
                        }
                    }
                }
            }
        }
        minePersistRequests.trySend(Unit)
    }
}
