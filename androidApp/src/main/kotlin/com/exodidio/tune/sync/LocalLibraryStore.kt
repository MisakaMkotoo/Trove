package com.exodidio.tune.sync

import android.content.Context
import com.exodidio.tune.library.LocalImport
import com.exodidio.tune.mood.MoodRadioTrack
import com.exodidio.tune.player.DailyPlaybackAttemptStat
import com.exodidio.tune.player.DailyTrackListeningStat
import com.exodidio.tune.player.ListeningWrite
import com.exodidio.tune.player.PlaybackEndReason
import com.exodidio.tune.player.TrackAnalysis
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * AndroidLibrarySyncStore — 本地曲库状态总协调器。
 * 曲目索引、听歌统计、响度分析与歌词缓存已拆分到独立模块，统一经由原子文件落盘。
 */
class AndroidLibrarySyncStore(
    private val context: Context,
    private val scope: CoroutineScope = AndroidSyncRuntime.backgroundScope,
) {

    /** 本地最近播放：合格播放开始时记录；快照足以在重启后恢复在线曲目与封面。 */
    @Serializable
    data class RecentPlayRecord(
        val trackId: String = "",
        val playedAt: Long = 0L,
        val title: String = "",
        val artists: String = "",
        val album: String = "",
        val coverUrl: String = "",
    )

    /** 本地听歌时序日记/足迹：每次有效播放结束时记录精确时间与曲目快照，100% 本地存储。 */
    @Serializable
    data class ListeningFootprintRecord(
        val id: String = "",
        val trackId: String = "",
        val title: String = "",
        val artists: String = "",
        val album: String = "",
        val artworkPath: String? = null,
        val coverUrl: String = "",
        val startedAt: Long = 0L,
        val endedAt: Long = 0L,
        val listenedSeconds: Int = 0,
        val endReason: PlaybackEndReason = PlaybackEndReason.COMPLETED,
    )

    data class BackupLibraryPayloads(
        val stateJson: String,
        val listeningJson: String,
    )

    private val stateFile = File(context.filesDir, "local-library-state.json")
    private val importedFile = File(context.filesDir, "imported-library.json")
    private val localScanFile = File(context.filesDir, "local-scanned-library.json")
    private val listeningFile = File(context.filesDir, "listening-stats.json")
    private val analysesFile = File(context.filesDir, "track-analyses.json")

    private val initialStateLoaded = AtomicBoolean(false)
    private val initialStateSignal = CompletableDeferred<Unit>()
    private val stateSnapshotLock = Any()
    private val publishStateLock = Any()
    private val playbackOnlyLock = Any()
    private val stateWriteMutex = Mutex()
    private val statePersistVersion = AtomicLong(0L)
    private val statePersistedVersion = AtomicLong(0L)
    @Volatile private var persistBeforeStateLoad = false

    private val _tracks = MutableStateFlow(emptyList<LibraryTrack>())
    val tracks: StateFlow<List<LibraryTrack>> = _tracks.asStateFlow()
    @Volatile private var tracksById: Map<String, LibraryTrack> = emptyMap()

    private val playbackOnlyTracks = MutableStateFlow(emptyList<LibraryTrack>())
    @Volatile private var playbackOnlyById: Map<String, LibraryTrack> = emptyMap()
    val playbackOnlyTracksFlow: StateFlow<List<LibraryTrack>> = playbackOnlyTracks.asStateFlow()

    private val onlineFavoriteTracks = MutableStateFlow(emptyList<LibraryTrack>())
    val onlineFavorites: StateFlow<List<LibraryTrack>> = onlineFavoriteTracks.asStateFlow()

    private val restoredQueueTracks = MutableStateFlow<Map<String, LibraryTrack>>(emptyMap())
    val restoredQueueTracksFlow: StateFlow<Map<String, LibraryTrack>> = restoredQueueTracks.asStateFlow()

    @Volatile private var localTracks: List<LibraryTrack> = emptyList()
    @Volatile private var importedTracks: List<LibraryTrack> = emptyList()
    @Volatile private var remoteTracks: List<LibraryTrack> = emptyList()

    private val _playlists = MutableStateFlow(emptyList<LibraryPlaylist>())
    val playlists: StateFlow<List<LibraryPlaylist>> = _playlists.asStateFlow()

    private val _albums = MutableStateFlow(emptyList<LibraryAlbum>())
    val albums: StateFlow<List<LibraryAlbum>> = _albums.asStateFlow()

    private val _artists = MutableStateFlow(emptyList<LibraryArtist>())
    val artists: StateFlow<List<LibraryArtist>> = _artists.asStateFlow()

    private val _genres = MutableStateFlow(emptyList<LibraryGenre>())
    val genres: StateFlow<List<LibraryGenre>> = _genres.asStateFlow()

    private val _composers = MutableStateFlow(emptyList<LibraryComposer>())
    val composers: StateFlow<List<LibraryComposer>> = _composers.asStateFlow()

    private val _moodRadioEligibleTrackIds = MutableStateFlow(emptySet<String>())
    val moodRadioEligibleTrackIds: StateFlow<Set<String>> = _moodRadioEligibleTrackIds.asStateFlow()

    private val _analysisAvailable = MutableStateFlow(true)
    val analysisAvailable: StateFlow<Boolean> = _analysisAvailable.asStateFlow()

    private val _libraryAnalysisEnabled = MutableStateFlow(false)
    val libraryAnalysisEnabled: StateFlow<Boolean> = _libraryAnalysisEnabled.asStateFlow()

    private val _lastListenedAt = MutableStateFlow(emptyMap<String, Long>())
    val lastListenedAt: StateFlow<Map<String, Long>> = _lastListenedAt.asStateFlow()

    private val _artistArtworkKeys = MutableStateFlow(emptyMap<String, String>())
    val artistArtworkKeys: StateFlow<Map<String, String>> = _artistArtworkKeys.asStateFlow()

    private val _artworkPaths = MutableStateFlow(emptyMap<String, String>())
    val artworkPaths: StateFlow<Map<String, String>> = _artworkPaths.asStateFlow()

    private val favorites: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _favoriteIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteIds: StateFlow<Set<String>> = _favoriteIds.asStateFlow()
    private val _favoriteOverrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val favoriteOverrides: StateFlow<Map<String, Boolean>> = _favoriteOverrides.asStateFlow()

    private val hidden: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _hiddenIds = MutableStateFlow<Set<String>>(emptySet())
    val hiddenIds: StateFlow<Set<String>> = _hiddenIds.asStateFlow()
    private val _hiddenTracks = MutableStateFlow(emptyList<LibraryTrack>())
    val hiddenTracks: StateFlow<List<LibraryTrack>> = _hiddenTracks.asStateFlow()

    private val providerLyricsCache = ProviderLyricsCache()
    private val analysisStore = TrackAnalysisStore(analysesFile, scope)
    private val listeningStore = ListeningStatsStore(
        listeningFile = listeningFile,
        isInitialStateLoaded = initialStateLoaded,
        trackLookup = ::trackForPlayback,
    )

    val recentlyPlayed: StateFlow<List<RecentPlayRecord>> get() = listeningStore.recentlyPlayed
    val listeningFootprints: StateFlow<List<ListeningFootprintRecord>> get() = listeningStore.listeningFootprints
    val dailyTrackListeningStats: StateFlow<List<DailyTrackListeningStat>> get() = listeningStore.dailyTrackListeningStats
    val dailyPlaybackAttemptStats: StateFlow<List<DailyPlaybackAttemptStat>> get() = listeningStore.dailyPlaybackAttemptStats
    val activeAnalyses: Map<String, TrackAnalysis> get() = analysisStore.snapshot()

    init {
        scope.launch { loadInitialState() }
    }

    suspend fun awaitLoaded() {
        initialStateSignal.await()
    }

    fun isFavorite(trackId: String): Boolean = favorites.contains(trackId)

    fun putPlaybackOnlyTrack(track: LibraryTrack) {
        val favorite = track.id in favorites
        val patched = if (favorite) {
            track.copy(metadataJson = LibraryEntityIndex.favoriteJson(track.metadataJson, true))
        } else {
            track
        }
        synchronized(playbackOnlyLock) {
            val next = playbackOnlyTracks.value.filterNot { it.id == track.id } + patched
            playbackOnlyById = next.associateBy { it.id }
            playbackOnlyTracks.value = next
        }
        if (favorite) {
            onlineFavoriteTracks.update { list ->
                if (list.any { it.id == track.id }) list.filterNot { it.id == track.id } + patched else list
            }
        }
    }

    fun putPlaybackOnlyTracks(tracks: List<LibraryTrack>) {
        if (tracks.isEmpty()) return
        val updates = tracks.associateBy { it.id }
        synchronized(playbackOnlyLock) {
            val existing = playbackOnlyTracks.value
            val existingIds = existing.mapTo(HashSet(existing.size)) { it.id }
            val next = existing.map { current ->
                val update = updates[current.id] ?: return@map current
                if (current.id in favorites) {
                    update.copy(metadataJson = LibraryEntityIndex.favoriteJson(update.metadataJson, true))
                } else {
                    update
                }
            } + tracks.filterNot { it.id in existingIds }
            playbackOnlyById = next.associateBy { it.id }
            playbackOnlyTracks.value = next
        }
        onlineFavoriteTracks.update { existing ->
            if (existing.isEmpty()) return@update existing
            existing.map { current ->
                val update = updates[current.id] ?: return@map current
                if (current.id in favorites) {
                    update.copy(metadataJson = LibraryEntityIndex.favoriteJson(update.metadataJson, true))
                } else {
                    update
                }
            }
        }
    }

    fun putRestoredQueueTracks(tracks: List<LibraryTrack>) {
        if (tracks.isEmpty()) return
        restoredQueueTracks.update { it + tracks.associateBy { track -> track.id } }
    }

    fun trackForPlayback(trackId: String): LibraryTrack? =
        tracksById[trackId]
            ?: playbackOnlyById[trackId]
            ?: restoredQueueTracks.value[trackId]

    fun providerLyrics(trackId: String): Flow<String?> = providerLyricsCache.providerLyrics(trackId)
    fun providerLyricsSource(trackId: String): Flow<String?> = providerLyricsCache.providerLyricsSource(trackId)
    fun currentProviderLyrics(trackId: String): String? = providerLyricsCache.currentProviderLyrics(trackId)
    fun currentProviderLyricsSource(trackId: String): String? = providerLyricsCache.currentProviderLyricsSource(trackId)
    fun currentProviderLyricsBaseSource(trackId: String): String? = providerLyricsCache.currentProviderLyricsBaseSource(trackId)
    fun restoreAlignedLyrics(trackId: String): Boolean = providerLyricsCache.restoreAligned(trackId)
    fun clearProviderLyrics(trackId: String) = providerLyricsCache.clearTrack(trackId)

    suspend fun saveProviderLyrics(
        trackId: String,
        content: String,
        source: String,
        manual: Boolean = false,
    ) {
        providerLyricsCache.save(trackId, content, source, manual)
    }

    fun restoreAllAlignedLyrics(): Int = providerLyricsCache.restoreAllAligned()
    fun clearNonManualProviderLyrics() = providerLyricsCache.clearNonManual()

    private suspend fun loadInitialState() {
        var flushPending = false
        try {
            val persisted = stateFile.readJsonOrBackup(PersistedState()) { raw ->
                LibrarySyncProtocol.json.decodeFromString<PersistedState>(raw)
            }
            applyPersistedState(persisted, replaceExisting = false)
            listeningStore.loadFromDisk()
            analysisStore.loadFromDisk()
            importedTracks = importedFile.readJsonOrBackup(emptyList<ImportedTrackData>()) { raw ->
                LibrarySyncProtocol.json.decodeFromString<List<ImportedTrackData>>(raw)
            }.mapNotNull { it.toLibraryTrackOrNull() }
                .filter { track -> track.audioPath?.let { File(it).isFile } == true }
            localTracks = localScanFile.readJsonOrBackup(emptyList<ImportedTrackData>()) { raw ->
                LibrarySyncProtocol.json.decodeFromString<List<ImportedTrackData>>(raw)
            }.mapNotNull { it.toScannedLibraryTrack() }
            publishTracksSync()
        } finally {
            synchronized(stateSnapshotLock) {
                initialStateLoaded.set(true)
                flushPending = persistBeforeStateLoad
                persistBeforeStateLoad = false
            }
            initialStateSignal.complete(Unit)
        }
        if (flushPending) runCatching { persistState() }
        listeningStore.flushIfDirty()
        analysisStore.flushIfDirty()
    }

    private fun applyPersistedState(persisted: PersistedState, replaceExisting: Boolean) {
        if (replaceExisting) {
            favorites.clear()
            hidden.clear()
            _favoriteOverrides.value = emptyMap()
        }
        favorites.addAll(persisted.favorites)
        _favoriteIds.value = favorites.toSet()
        hidden.addAll(persisted.hidden)
        _hiddenIds.value = hidden.toSet()

        val restoredOnlineFavorites = persisted.onlineFavorites.mapNotNull { it.toLibraryTrackOrNull() }
            .map { restored -> restored.copy(metadataJson = LibraryEntityIndex.favoriteJson(restored.metadataJson, true)) }
        val restoredOnlinePlaylistTracks = persisted.onlinePlaylistTracks.mapNotNull { it.toLibraryTrackOrNull() }
            .map { restored ->
                if (restored.id in favorites) {
                    restored.copy(metadataJson = LibraryEntityIndex.favoriteJson(restored.metadataJson, true))
                } else {
                    restored
                }
            }
        val combinedOnline = (restoredOnlinePlaylistTracks + restoredOnlineFavorites).associateBy { it.id }.values.toList()
        if (replaceExisting) {
            onlineFavoriteTracks.value = restoredOnlineFavorites
            synchronized(playbackOnlyLock) {
                playbackOnlyById = combinedOnline.associateBy { it.id }
                playbackOnlyTracks.value = combinedOnline
            }
        } else {
            if (restoredOnlineFavorites.isNotEmpty()) {
                val byId = restoredOnlineFavorites.associateBy { it.id }
                onlineFavoriteTracks.update { list -> list.filterNot { it.id in byId } + restoredOnlineFavorites }
            }
            if (combinedOnline.isNotEmpty()) {
                val byId = combinedOnline.associateBy { it.id }
                synchronized(playbackOnlyLock) {
                    val next = playbackOnlyTracks.value.filterNot { it.id in byId } + combinedOnline
                    playbackOnlyById = next.associateBy { it.id }
                    playbackOnlyTracks.value = next
                }
            }
        }

        if (replaceExisting) {
            _artworkPaths.value = persisted.artworkPaths
            _artistArtworkKeys.value = persisted.artistArtworkKeys
            _playlists.value = persisted.playlists.map { it.toLibraryPlaylist() }
        } else {
            _artworkPaths.update { persisted.artworkPaths + it }
            _artistArtworkKeys.update { persisted.artistArtworkKeys + it }
            if (_playlists.value.isEmpty() && persisted.playlists.isNotEmpty()) {
                _playlists.value = persisted.playlists.map { it.toLibraryPlaylist() }
            }
        }
    }

    private fun PersistedPlaylist.toLibraryPlaylist(): LibraryPlaylist =
        LibraryPlaylist(
            id = id,
            name = name,
            trackIds = trackIds,
            createdAt = createdAt,
            updatedAt = updatedAt,
            sortTitle = name,
            metadataJson = metadataJson,
        )

    fun importedTracksSnapshot(): List<LibraryTrack> = importedTracks

    suspend fun setImportedTracks(tracks: List<LibraryTrack>) {
        initialStateSignal.await()
        importedTracks = tracks
        withContext(Dispatchers.IO) {
            runCatching {
                importedFile.writeTextAtomically(
                    LibrarySyncProtocol.json.encodeToString(tracks.map { it.toImportedData() }),
                )
            }
        }
        publishTracks()
    }

    private fun buildPersistedStateSnapshot(): PersistedState {
        val playlistTrackIds = _playlists.value.flatMapTo(HashSet()) { it.trackIds }
        val persistedOnlinePlaylistTracks = playbackOnlyTracks.value
            .filter { it.id in playlistTrackIds && !isFavorite(it.id) }
            .map { it.toImportedData() }
        return PersistedState(
            favorites = favorites.toList(),
            hidden = hidden.toList(),
            onlineFavorites = onlineFavoriteTracks.value.map { it.toImportedData() },
            onlinePlaylistTracks = persistedOnlinePlaylistTracks,
            artworkPaths = _artworkPaths.value,
            artistArtworkKeys = _artistArtworkKeys.value,
            playlists = _playlists.value.map { playlist ->
                PersistedPlaylist(
                    id = playlist.id,
                    name = playlist.name,
                    trackIds = playlist.trackIds,
                    createdAt = playlist.createdAt,
                    updatedAt = playlist.updatedAt,
                    metadataJson = playlist.metadataJson,
                )
            },
        )
    }

    private suspend fun persistState() {
        val snapshot: Pair<Long, PersistedState> = synchronized(stateSnapshotLock) {
            if (!initialStateLoaded.get()) {
                persistBeforeStateLoad = true
                return
            }
            statePersistVersion.incrementAndGet() to buildPersistedStateSnapshot()
        }
        val (version, state) = snapshot
        withContext(Dispatchers.IO) {
            stateWriteMutex.withLock {
                if (version <= statePersistedVersion.get()) return@withLock
                statePersistedVersion.set(version)
                runCatching { stateFile.writeTextAtomically(LibrarySyncProtocol.json.encodeToString(state)) }
            }
        }
    }

    private suspend fun publishTracks(rebuildEntities: Boolean = true) {
        withContext(Dispatchers.Default) {
            publishTracksSync(rebuildEntities)
        }
    }

    private fun publishTracksSync(rebuildEntities: Boolean = true) {
        synchronized(publishStateLock) {
            val merged = localTracks + importedTracks + remoteTracks
            _hiddenTracks.value = merged.filter { it.id in hidden }
            val visible = merged.filterNot { it.id in hidden }
            val published = if (favorites.isEmpty()) {
                visible
            } else {
                visible.map { track ->
                    if (track.id in favorites) {
                        track.copy(metadataJson = LibraryEntityIndex.favoriteJson(track.metadataJson, true))
                    } else {
                        track
                    }
                }
            }
            tracksById = published.associateBy { it.id }
            _tracks.value = published
            _analysisAvailable.value = true
            _moodRadioEligibleTrackIds.value = (localTracks + importedTracks).map { it.id }.toSet() - hidden
            if (rebuildEntities) {
                val derived = LibraryEntityIndex.rebuild(published, _artworkPaths.value)
                _artists.value = derived.artists
                _albums.value = derived.albums
                _genres.value = derived.genres
                _composers.value = derived.composers
            }
        }
    }

    fun localTracksSnapshot(): List<LibraryTrack> = localTracks

    suspend fun setHidden(trackId: String, hide: Boolean) {
        setHiddenBatch(listOf(trackId), hide)
    }

    suspend fun setHiddenBatch(trackIds: Collection<String>, hide: Boolean) = withContext(Dispatchers.IO) {
        initialStateSignal.await()
        val idSet = trackIds.filterTo(HashSet()) { it.isNotBlank() }
        if (idSet.isEmpty()) return@withContext
        if (hide) {
            hidden.addAll(idSet)
        } else {
            hidden.removeAll(idSet)
        }
        _hiddenIds.value = hidden.toSet()
        if (hide) {
            _playlists.update { list ->
                list.map { playlist ->
                    if (playlist.trackIds.any { it in idSet }) {
                        playlist.copy(trackIds = playlist.trackIds.filterNot { it in idSet })
                    } else {
                        playlist
                    }
                }
            }
        }
        persistState()
        publishTracks()
    }

    suspend fun removeLocalTracks(trackIds: Collection<String>) = withContext(Dispatchers.IO) {
        initialStateSignal.await()
        val idSet = trackIds.filterTo(HashSet()) { it.isNotBlank() }
        if (idSet.isEmpty()) return@withContext
        val localChanged = localTracks.any { it.id in idSet }
        val importedChanged = importedTracks.any { it.id in idSet }
        if (localChanged) {
            localTracks = localTracks.filterNot { it.id in idSet }
            runCatching {
                localScanFile.writeTextAtomically(
                    LibrarySyncProtocol.json.encodeToString(localTracks.map { it.toImportedData() }),
                )
            }
        }
        if (importedChanged) {
            importedTracks = importedTracks.filterNot { it.id in idSet }
            runCatching {
                importedFile.writeTextAtomically(
                    LibrarySyncProtocol.json.encodeToString(importedTracks.map { it.toImportedData() }),
                )
            }
        }
        val favoriteChanged = favorites.removeAll(idSet)
        if (favoriteChanged) {
            _favoriteIds.value = favorites.toSet()
            _favoriteOverrides.update { it - idSet }
        }
        val hiddenChanged = hidden.removeAll(idSet)
        if (hiddenChanged) {
            _hiddenIds.value = hidden.toSet()
        }
        var playlistChanged = false
        _playlists.update { list ->
            list.map { playlist ->
                if (playlist.trackIds.any { it in idSet }) {
                    playlistChanged = true
                    playlist.copy(trackIds = playlist.trackIds.filterNot { it in idSet })
                } else {
                    playlist
                }
            }
        }
        if (favoriteChanged || hiddenChanged || playlistChanged) {
            persistState()
        }
        if (localChanged || importedChanged || hiddenChanged || favoriteChanged) {
            publishTracks()
        }
    }

    suspend fun commitLocalLibrary(import: LocalImport) {
        initialStateSignal.await()
        val artworkByKey = import.artworkAssets.associate { it.assetId to it.relativePath }
        if (artworkByKey.isNotEmpty()) {
            _artworkPaths.update { it + artworkByKey }
            persistState()
        }
        localTracks = import.toLibraryTracks(artworkByKey)
        withContext(Dispatchers.IO) {
            runCatching {
                localScanFile.writeTextAtomically(
                    LibrarySyncProtocol.json.encodeToString(localTracks.map { it.toImportedData() }),
                )
            }
        }
        publishTracks()
    }

    suspend fun commitIncrementalLocalLibrary(
        keptTracks: List<LibraryTrack>,
        newImport: LocalImport,
        orderedTrackIds: List<String>,
    ) {
        initialStateSignal.await()
        val artworkByKey = newImport.artworkAssets.associate { it.assetId to it.relativePath }
        if (artworkByKey.isNotEmpty()) {
            _artworkPaths.update { it + artworkByKey }
            persistState()
        }
        val newTracksById = newImport.toLibraryTracks(artworkByKey).associateBy { it.id }
        val keptById = keptTracks.associateBy { it.id }
        localTracks = orderedTrackIds.mapIndexedNotNull { index, trackId ->
            (newTracksById[trackId] ?: keptById[trackId])?.copy(syncOrder = index)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                localScanFile.writeTextAtomically(
                    LibrarySyncProtocol.json.encodeToString(localTracks.map { it.toImportedData() }),
                )
            }
        }
        publishTracks()
    }

    private fun LocalImport.toLibraryTracks(artworkByKey: Map<String, String>): List<LibraryTrack> {
        val audioPathByAsset = audioAssets.associate { it.assetId to it.relativePath }
        return tracks.map { entity ->
            LibraryTrack(
                id = entity.trackId,
                title = entity.title,
                artists = entity.artists,
                album = entity.album,
                albumId = entity.albumId,
                artworkKey = entity.artworkKey,
                playCount = entity.playCount,
                createdAt = entity.createdAt,
                updatedAt = entity.createdAt,
                discNumber = entity.discNumber,
                trackNumber = entity.trackNumber,
                syncOrder = entity.syncOrder,
                metadataJson = entity.rawJson,
                artworkPath = artworkByKey[entity.artworkKey],
                audioPath = audioPathByAsset["audio:${entity.trackId}"],
                sortTitle = entity.title,
                sortArtists = entity.artists,
            )
        }
    }

    suspend fun setRemoteTracks(tracks: List<LibraryTrack>) {
        remoteTracks = tracks
        publishTracks()
    }

    fun playlistEntities(planId: String): List<SyncPlaylistEntity> = _playlists.value.map { playlist ->
        SyncPlaylistEntity(
            planId = planId,
            playlistId = playlist.id,
            name = playlist.name,
            trackIds = playlist.trackIds,
            createdAt = playlist.createdAt,
            updatedAt = playlist.updatedAt,
        )
    }

    fun trackById(trackId: String): LibraryTrack? = tracksById[trackId]

    fun moodRadioTracks(): List<MoodRadioTrack> =
        tracks.value
            .filter { it.id in moodRadioEligibleTrackIds.value }
            .map {
                MoodRadioTrack(
                    id = it.id,
                    albumId = it.albumId,
                    primaryArtistId = it.artists,
                    energy = null,
                    danceability = null,
                    brightness = null,
                    tempo = null,
                )
            }

    suspend fun setFavorite(trackId: String, favorite: Boolean) {
        if (favorite) favorites.add(trackId) else favorites.remove(trackId)
        _favoriteIds.value = favorites.toSet()
        _favoriteOverrides.update { it + (trackId to favorite) }
        if (tracksById.containsKey(trackId)) {
            synchronized(publishStateLock) {
                var updatedTrack: LibraryTrack? = null
                val next = _tracks.value.map { track ->
                    if (track.id == trackId) {
                        track.copy(metadataJson = LibraryEntityIndex.favoriteJson(track.metadataJson, favorite))
                            .also { updatedTrack = it }
                    } else {
                        track
                    }
                }
                val patched = updatedTrack
                if (patched != null) {
                    tracksById = tracksById + (trackId to patched)
                    _tracks.value = next
                }
            }
        }
        val online = synchronized(playbackOnlyLock) {
            val existing = playbackOnlyById[trackId]
            if (existing != null) {
                val patched = existing.copy(metadataJson = LibraryEntityIndex.favoriteJson(existing.metadataJson, favorite))
                val next = playbackOnlyTracks.value.map { if (it.id == trackId) patched else it }
                playbackOnlyById = next.associateBy { it.id }
                playbackOnlyTracks.value = next
                patched
            } else {
                null
            }
        }
        if (online != null) {
            onlineFavoriteTracks.update { list ->
                if (favorite) list.filterNot { it.id == trackId } + online else list.filterNot { it.id == trackId }
            }
        } else if (!favorite) {
            onlineFavoriteTracks.update { list -> list.filterNot { it.id == trackId } }
        }
        persistState()
    }

    fun analysis(trackId: String): TrackAnalysis? = analysisStore.get(trackId)

    suspend fun saveTrackAnalysis(trackId: String, analysis: TrackAnalysis) =
        analysisStore.save(trackId, analysis)

    suspend fun recordListening(write: Any) {
        val event = write as? ListeningWrite ?: return
        listeningStore.recordListening(event)
    }

    suspend fun flushPendingPersistence() {
        listeningStore.flushIfDirty()
        analysisStore.flushIfDirty()
    }

    suspend fun recoverOpenPlaybackAttempts(nowMs: Long) {}
    suspend fun cleanupListening(cutoffMs: Long) {}

    suspend fun stageArtistArtwork(artwork: StagedArtistArtwork) {
        _artworkPaths.update { it + (artwork.sha256 to artwork.relativePath) }
        persistState()
    }

    suspend fun queueArtistArtworkMutation(mutation: ArtistMutation) {
        when (mutation.operation) {
            ArtistArtworkOperation.SET_ARTWORK -> {
                val sha = mutation.payload?.sha256?.takeIf { it.isNotBlank() } ?: return
                _artistArtworkKeys.update { it + (mutation.artistId to sha) }
            }
            ArtistArtworkOperation.REMOVE_ARTWORK -> {
                _artistArtworkKeys.update { it - mutation.artistId }
            }
        }
        persistState()
    }

    suspend fun createLocalPlaylist(
        mutation: PlaylistMutation,
        artwork: StagedPlaylistArtwork?,
        artworkMutationId: String?,
        initialTrackIds: List<String>,
    ) {
        val timestamp = Instant.ofEpochMilli(mutation.updatedAt).toString()
        val name = mutation.payload.name.orEmpty().trim()
        val artworkKey = artwork?.let { staged ->
            _artworkPaths.update { it + (staged.sha256 to staged.relativePath) }
            staged.sha256
        }
        val playlist = LibraryPlaylist(
            id = mutation.playlistId,
            name = name,
            artworkKey = artworkKey,
            trackIds = initialTrackIds.distinct(),
            createdAt = timestamp,
            updatedAt = timestamp,
            sortTitle = name,
            metadataJson = artworkKey?.let(::playlistArtworkJson) ?: "{}",
        )
        _playlists.update { it.filterNot { existing -> existing.id == playlist.id } + playlist }
        persistState()
    }

    suspend fun createSmartPlaylist(playlistId: String, name: String, metadataJson: String) {
        val now = Instant.ofEpochMilli(System.currentTimeMillis()).toString()
        val trimmed = name.trim()
        val playlist = LibraryPlaylist(
            id = playlistId,
            name = trimmed,
            artworkKey = null,
            trackIds = emptyList(),
            createdAt = now,
            updatedAt = now,
            sortTitle = trimmed,
            metadataJson = metadataJson,
        )
        _playlists.update { it.filterNot { existing -> existing.id == playlist.id } + playlist }
        persistState()
    }

    suspend fun updateSmartPlaylist(playlistId: String, name: String, metadataJson: String) {
        val now = Instant.ofEpochMilli(System.currentTimeMillis()).toString()
        val trimmed = name.trim()
        _playlists.update { list ->
            list.map { existing ->
                if (existing.id == playlistId) {
                    existing.copy(
                        name = trimmed.ifBlank { existing.name },
                        sortTitle = trimmed.ifBlank { existing.sortTitle },
                        metadataJson = metadataJson,
                        updatedAt = now,
                    )
                } else {
                    existing
                }
            }
        }
        persistState()
    }

    suspend fun replacePlaylistTracks(playlistId: String, trackIds: List<String>) {
        if (playlistId.isBlank()) return
        val now = Instant.ofEpochMilli(System.currentTimeMillis()).toString()
        val sanitized = trackIds.filter(String::isNotBlank)
        _playlists.update { list ->
            list.map { existing ->
                if (existing.id == playlistId) existing.copy(trackIds = sanitized, updatedAt = now) else existing
            }
        }
        persistState()
    }

    suspend fun exportBackupPayloads(): BackupLibraryPayloads {
        initialStateSignal.await()
        val state = synchronized(stateSnapshotLock) { buildPersistedStateSnapshot() }
        val listening = listeningStore.exportSnapshot()
        return withContext(Dispatchers.Default) {
            BackupLibraryPayloads(
                stateJson = LibrarySyncProtocol.json.encodeToString(state),
                listeningJson = LibrarySyncProtocol.json.encodeToString(listening),
            )
        }
    }

    suspend fun restoreFromBackup(stateJson: String?, listeningJson: String?): Pair<Int, Int> {
        initialStateSignal.await()
        val persistedState = stateJson?.takeIf { it.isNotBlank() }?.let { raw ->
            withContext(Dispatchers.Default) {
                LibrarySyncProtocol.json.decodeFromString<PersistedState>(raw)
            }
        }
        val persistedListening = listeningJson?.takeIf { it.isNotBlank() }?.let { raw ->
            withContext(Dispatchers.Default) {
                LibrarySyncProtocol.json.decodeFromString<PersistedListening>(raw)
            }
        }
        if (persistedState != null) {
            synchronized(stateSnapshotLock) {
                applyPersistedState(persistedState, replaceExisting = true)
            }
            persistState()
            publishTracks()
        }
        if (persistedListening != null) {
            listeningStore.restoreSnapshot(persistedListening)
        }
        return _playlists.value.size to favorites.size
    }

    suspend fun queuePlaylistMutation(mutation: PlaylistMutation) {
        _playlists.update { list ->
            val existing = list.firstOrNull { it.id == mutation.playlistId }
                ?: defaultFavoritesPlaylist(mutation)
                ?: return@update list
            val payload = mutation.payload
            val timestamp = Instant.ofEpochMilli(mutation.updatedAt).toString()
            val updated: LibraryPlaylist? = when (mutation.operation) {
                PlaylistMutationOperation.CREATE ->
                    existing.copy(name = payload.name?.trim().orEmpty().ifBlank { existing.name }, updatedAt = timestamp)
                PlaylistMutationOperation.ADD_TRACK ->
                    payload.trackId?.takeIf { it.isNotBlank() }?.let { id ->
                        if (id in existing.trackIds) existing else existing.copy(trackIds = existing.trackIds + id, updatedAt = timestamp)
                    } ?: existing
                PlaylistMutationOperation.REMOVE_TRACK ->
                    payload.trackId?.let { id -> existing.copy(trackIds = existing.trackIds - id, updatedAt = timestamp) } ?: existing
                PlaylistMutationOperation.MOVE_TRACK ->
                    payload.trackId?.let { id ->
                        existing.copy(
                            trackIds = movePlaylistTrack(existing.trackIds, id, payload.previousTrackId, payload.nextTrackId),
                            updatedAt = timestamp,
                        )
                    } ?: existing
                PlaylistMutationOperation.UPDATE ->
                    payload.name?.trim()?.takeIf { it.isNotBlank() }?.let { name ->
                        existing.copy(name = name, sortTitle = name, updatedAt = timestamp)
                    } ?: existing
                PlaylistMutationOperation.SET_ARTWORK ->
                    payload.artworkSha256?.takeIf { it.isNotBlank() }?.let { sha ->
                        existing.copy(artworkKey = sha, metadataJson = playlistArtworkJson(sha), updatedAt = timestamp)
                    } ?: existing
                PlaylistMutationOperation.REMOVE_ARTWORK ->
                    existing.copy(artworkKey = null, metadataJson = "{}", updatedAt = timestamp)
                PlaylistMutationOperation.DELETE -> null
            }
            if (updated == null) {
                list.filterNot { it.id == mutation.playlistId }
            } else {
                val found = list.any { it.id == updated.id }
                if (found) list.map { if (it.id == updated.id) updated else it } else list + updated
            }
        }
        persistState()
    }

    fun discardFailedLocalPlaylist(playlistId: String): Boolean = false

    suspend fun stagePlaylistArtwork(artwork: StagedPlaylistArtwork) {
        _artworkPaths.update { it + (artwork.sha256 to artwork.relativePath) }
        persistState()
    }

    suspend fun searchCandidates(text: String): List<LibrarySearchCandidate> = emptyList()

    private fun defaultFavoritesPlaylist(mutation: PlaylistMutation): LibraryPlaylist? {
        if (mutation.playlistId != FavoritesPlaylistId) return null
        if (mutation.operation != PlaylistMutationOperation.SET_ARTWORK &&
            mutation.operation != PlaylistMutationOperation.REMOVE_ARTWORK
        ) {
            return null
        }
        val timestamp = Instant.ofEpochMilli(mutation.updatedAt).toString()
        return LibraryPlaylist(
            id = FavoritesPlaylistId,
            name = "",
            createdAt = timestamp,
            updatedAt = timestamp,
            metadataJson = "{}",
        )
    }

    private fun playlistArtworkJson(sha256: String): String =
        "{\"playlist\":{\"artwork_key\":\"$sha256\"}}"

    private fun movePlaylistTrack(
        trackIds: List<String>,
        trackId: String,
        previousTrackId: String?,
        nextTrackId: String?,
    ): List<String> {
        val without = trackIds.filterNot { it == trackId }
        val index = when {
            previousTrackId != null && previousTrackId in without -> without.indexOf(previousTrackId) + 1
            nextTrackId != null && nextTrackId in without -> without.indexOf(nextTrackId)
            else -> without.size
        }
        return without.toMutableList().apply { add(index.coerceIn(0, size), trackId) }
    }
}

object AndroidSyncRuntime {
    @Volatile
    private var currentStore: AndroidLibrarySyncStore? = null

    @Volatile
    private var boundScope: CoroutineScope? = null

    private val fallbackScope: CoroutineScope by lazy {
        CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    internal fun bind(store: AndroidLibrarySyncStore, scope: CoroutineScope) {
        boundScope = scope
        currentStore = store
    }

    fun initialize(context: Context) {
        if (currentStore != null) return
        synchronized(this) {
            if (currentStore == null) {
                currentStore = AndroidLibrarySyncStore(context.applicationContext, backgroundScope)
            }
        }
    }

    /** 进程级后台任务：Service 销毁后仍要完成的落盘/收尾（听歌统计、会话保存、解码器释放）。 */
    val backgroundScope: CoroutineScope
        get() = boundScope ?: fallbackScope

    val syncStore: AndroidLibrarySyncStore
        get() = currentStore
            ?: error("AndroidLibrarySyncStore not initialized. Call AndroidSyncRuntime.initialize(context) first.")
}
