package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import com.exodidio.tune.sync.LibrarySyncProtocol
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.writeTextAtomically
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

internal object NeteasePlaylistStore {
    private const val PLAYLIST_FILE = "netease-playlists.json"
    const val CACHE_PLAYLIST_FILE = "netease-cached-playlists.json"
    private const val LIKED_FILE = "netease-liked.json"
    private const val RADAR_FILE = "netease-radars.json"
    private const val PLAYLIST_COVER_DIR = "netease-playlist-covers"

    private const val SNAPSHOT_PREFIX = "snapshot:"
    private const val RECO_PREFIX = "dynamic:rec:"

    private val _playlists = MutableStateFlow(emptyList<NeteasePlaylistRecord>())
    val playlists: StateFlow<List<NeteasePlaylistRecord>> = _playlists.asStateFlow()

    private val _activePlaylists = MutableStateFlow(emptyList<NeteasePlaylistRecord>())
    val activePlaylists: StateFlow<List<NeteasePlaylistRecord>> = _activePlaylists.asStateFlow()

    private val _radars = MutableStateFlow(emptyList<NeteaseRadarSummary>())
    val radars: StateFlow<List<NeteaseRadarSummary>> = _radars.asStateFlow()

    private val _selectedPlaylistId = MutableStateFlow<String?>(null)
    val selectedPlaylistId: StateFlow<String?> = _selectedPlaylistId.asStateFlow()

    private val _selectedNeteaseAlbumId = MutableStateFlow<String?>(null)
    val selectedNeteaseAlbumId: StateFlow<String?> = _selectedNeteaseAlbumId.asStateFlow()

    private val _selectedArtistId = MutableStateFlow<String?>(null)
    val selectedArtistId: StateFlow<String?> = _selectedArtistId.asStateFlow()

    private data class PersistSnapshot(
        val version: Long,
        val added: List<NeteasePlaylistRecord>,
        val cached: List<NeteasePlaylistRecord>,
    )

    private val persistRequests = Channel<Unit>(Channel.CONFLATED)
    private val persistMutex = Mutex()
    private val playlistsLock = Any()
    private val pendingPersist = AtomicReference<PersistSnapshot?>(null)
    private val persistVersion = AtomicLong(0L)
    private val persistedVersion = AtomicLong(0L)
    private val diskLoaded = CompletableDeferred<Unit>()

    private data class PlayableIdsCache(val entries: List<NeteaseEntryRecord>, val ids: List<String>)
    private val playableIdsCache = ConcurrentHashMap<String, PlayableIdsCache>()

    fun seedRadarPlaceholders() {
        _radars.value = RadarCatalog.map { (id, name) -> NeteaseRadarSummary(id = id, name = name) }
    }

    fun startPersistLoop(app: Context) {
        NeteaseRepository.ioScope.launch {
            diskLoaded.await()
            for (ignored in persistRequests) {
                val snapshot = pendingPersist.getAndSet(null) ?: continue
                persistMutex.withLock { writePersist(app, snapshot) }
            }
        }
    }

    fun markDiskLoaded() {
        diskLoaded.complete(Unit)
    }

    suspend fun awaitDiskLoaded() {
        diskLoaded.await()
    }

    fun loadFromDisk(app: Context) {
        val merged = linkedMapOf<String, NeteasePlaylistRecord>()
        runCatching {
            LibrarySyncProtocol.json.decodeFromString<List<NeteasePlaylistRecord>>(
                File(app.filesDir, PLAYLIST_FILE).readText(),
            )
        }.getOrDefault(emptyList()).map { it.copy(addedToPlaylists = true) }.forEach { merged[it.id] = it }
        runCatching {
            LibrarySyncProtocol.json.decodeFromString<NeteasePlaylistRecord>(
                File(app.filesDir, LIKED_FILE).readText(),
            )
        }.getOrNull()?.let { liked ->
            merged.remove(NeteaseRepository.LIKED_ID)
            merged.remove(liked.id)
            merged[liked.id] = liked.copy(addedToPlaylists = false)
        }
        runCatching {
            LibrarySyncProtocol.json.decodeFromString<List<NeteasePlaylistRecord>>(
                File(app.filesDir, CACHE_PLAYLIST_FILE).readText(),
            )
        }.getOrNull()?.forEach { cached ->
            if (!merged.containsKey(cached.id)) {
                merged[cached.id] = cached.copy(addedToPlaylists = false, persistCache = true)
            }
        }
        updatePlaylists { current ->
            current.forEach { merged[it.id] = it }
            merged.values.toList()
        }
        NeteaseWriteCoordinator.loadFromDisk(app, merged[NeteaseRepository.LIKED_ID])
        NeteaseAuthManager.restoreCachedAccountFromDisk(app)
        runCatching {
            LibrarySyncProtocol.json.decodeFromString<MineCache>(
                File(app.filesDir, NeteaseRepository.MINE_FILE).readText(),
            )
        }.getOrNull()?.let { cache ->
            NeteaseFeedLoader.applyCachedMine(cache)
        }
        val cachedRadars = runCatching {
            LibrarySyncProtocol.json.decodeFromString<List<NeteaseRadarSummary>>(
                File(app.filesDir, RADAR_FILE).readText(),
            )
        }.getOrNull().orEmpty()
        if (cachedRadars.isNotEmpty()) {
            val current = _radars.value
            val placeholderIds = RadarCatalog.map { it.first }.toSet()
            val stillPlaceholder = current.map { it.id }.toSet() == placeholderIds &&
                current.all { it.coverUrl.isBlank() && it.trackCount == 0 }
            if (stillPlaceholder) _radars.value = cachedRadars
        }
    }

    inline fun updatePlaylists(
        transform: (List<NeteasePlaylistRecord>) -> List<NeteasePlaylistRecord>,
    ): List<NeteasePlaylistRecord> = synchronized(playlistsLock) {
        val next = transform(_playlists.value)
        _playlists.value = next
        _activePlaylists.value = next
        next
    }

    fun updateRecord(record: NeteasePlaylistRecord) {
        updatePlaylists { list -> list.map { if (it.id == record.id) record else it } }
    }

    fun clearCachedPlaylists() {
        updatePlaylists { list -> list.filterNot { it.persistCache } }
    }

    fun select(playlistId: String?) {
        _selectedPlaylistId.value = playlistId
    }

    fun selectNeteaseAlbum(albumPageId: String?) {
        _selectedNeteaseAlbumId.value = albumPageId
    }

    fun setSelectedArtist(artistId: String?) {
        _selectedArtistId.value = artistId
    }

    fun playlistById(id: String): NeteasePlaylistRecord? =
        _playlists.value.firstOrNull { it.id == id }

    fun isDynamic(id: String): Boolean =
        id == NeteaseRepository.DAILY_ID || id == NeteaseRepository.RADAR_ID || id == NeteaseRepository.LIKED_ID

    fun isDynamicSnapshotPlaylist(
        playlistId: String,
        dynamicKind: String? = null,
        name: String = "",
        sourceUrl: String = "",
    ): Boolean {
        if (isDynamic(playlistId)) return true
        val record = playlistById(playlistId)
        val kind = dynamicKind ?: record?.dynamicKind
        val resolvedName = name.ifBlank { record?.name.orEmpty() }
        val resolvedSourceUrl = sourceUrl.ifBlank { record?.sourceUrl.orEmpty() }
        val sourceId = NeteaseClient.playlistIdFrom(resolvedSourceUrl)
        return kind == "radar" ||
            resolvedName.contains(RADAR_DISPLAY_NAME) ||
            playlistId == NeteaseClient.PrivateRadarPlaylistId ||
            sourceId == NeteaseClient.PrivateRadarPlaylistId ||
            RadarCatalog.any { it.first == playlistId || it.first == sourceId }
    }

    fun isDownloadsPage(id: String): Boolean = id == NeteaseRepository.DOWNLOADS_ID

    fun isRadarPlaylist(record: NeteasePlaylistRecord): Boolean {
        if (record.id.startsWith(SNAPSHOT_PREFIX)) return false
        if (record.name.contains("私人雷达")) return true
        if (record.id == NeteaseRepository.RADAR_ID) return true
        if (RadarCatalog.any { it.first == record.id }) return true
        val sourceId = NeteaseClient.playlistIdFrom(record.sourceUrl) ?: return false
        return RadarCatalog.any { it.first == sourceId }
    }

    fun playlistPermission(playlistId: String): NeteasePlaylistPermission {
        val record = playlistById(playlistId)
        val isDynamicOrVirtual = isDynamic(playlistId) ||
            isDownloadsPage(playlistId) ||
            playlistId.startsWith(SNAPSHOT_PREFIX) ||
            playlistId.startsWith(NeteaseRepository.ARTIST_PAGE_PREFIX) ||
            playlistId.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX) ||
            playlistId.startsWith(RECO_PREFIX) ||
            record?.dynamicKind in setOf("daily", "radar", "artist", "album", "rec") ||
            record?.dynamicKind?.startsWith("snapshot:") == true
        val isRadar = RadarCatalog.any { it.first == playlistId } || (record != null && isRadarPlaylist(record))
        val isOwned = NeteaseFeedLoader.isPlaylistCreated(playlistId)
        return resolveNeteasePlaylistPermission(
            playlistId = playlistId,
            likedRemoteId = NeteaseWriteCoordinator.likedPlaylistRemoteId(),
            isDynamicOrVirtual = isDynamicOrVirtual,
            isRadar = isRadar,
            isOwnedCreated = isOwned,
        )
    }

    fun stagePlaylist(
        playlistId: String,
        name: String,
        coverUrl: String,
        coverPath: String?,
        trackCount: Int,
        dynamicKind: String? = null,
        cacheToDisk: Boolean = false,
    ) {
        val existing = playlistById(playlistId)
        if (existing != null && existing.entries.isNotEmpty()) {
            val remoteChanged = trackCount > 0 && trackCount != existing.remoteTrackCount
            if (remoteChanged) {
                updateRecord(
                    existing.copy(
                        name = name.ifBlank { existing.name },
                        coverUrl = coverUrl.ifBlank { existing.coverUrl },
                        coverPath = coverPath ?: existing.coverPath,
                        remoteTrackCount = trackCount,
                        fullyHydrated = false,
                    ),
                )
                if (existing.persistCache && !existing.addedToPlaylists) persistSoon()
            }
            return
        }
        val record = NeteasePlaylistRecord(
            id = playlistId,
            name = name.ifBlank { existing?.name ?: "网易云歌单" },
            coverUrl = coverUrl.ifBlank { existing?.coverUrl.orEmpty() },
            importedAt = existing?.importedAt ?: Instant.now().toString(),
            coverPath = coverPath ?: existing?.coverPath,
            addedToPlaylists = existing?.addedToPlaylists ?: false,
            dynamicKind = dynamicKind ?: existing?.dynamicKind,
            sourceUrl = existing?.sourceUrl?.ifBlank { "https://music.163.com/playlist?id=$playlistId" }
                ?: "https://music.163.com/playlist?id=$playlistId",
            remoteTrackCount = trackCount.takeIf { it > 0 } ?: existing?.remoteTrackCount ?: 0,
            persistCache = existing?.persistCache ?: cacheToDisk,
            fullyHydrated = existing?.fullyHydrated ?: false,
            entries = existing?.entries.orEmpty(),
        )
        updatePlaylists { list -> list.filterNot { it.id == playlistId } + record }
        if (record.persistCache && !record.addedToPlaylists) {
            persistSoon()
        }
    }

    fun setAdded(playlistId: String, added: Boolean) {
        updatePlaylists { list ->
            list.map { playlist ->
                if (playlist.id == playlistId) playlist.copy(addedToPlaylists = added) else playlist
            }
        }
        persistSoon()
    }

    suspend fun import(
        context: Context,
        input: String,
        addToPlaylists: Boolean = true,
    ): Result<String> = withContext(Dispatchers.IO) {
        val id = NeteaseClient.playlistIdFrom(input)
            ?: return@withContext Result.failure(IllegalArgumentException("链接里找不到歌单 ID"))
        val started = System.currentTimeMillis()
        val payload = NeteaseClient.fetchPlaylist(id, NeteaseRepository.cookie(context)).getOrElse {
            return@withContext Result.failure(it)
        }
        val fetched = System.currentTimeMillis()
        val base = buildRecord(
            context,
            payload,
            existing = _playlists.value.firstOrNull { it.id == id },
            sourceUrl = "https://music.163.com/playlist?id=$id",
        )
        Log.d(
            "NeteaseRepo",
            "import id=$id entries=${payload.entries.size} " +
                "fetch=${fetched - started}ms build=${System.currentTimeMillis() - fetched}ms",
        )
        val record = if (addToPlaylists) base.copy(addedToPlaylists = true) else base
        updatePlaylists { list -> list.filterNot { it.id == id } + record }
        if (record.addedToPlaylists) persistNow(context)
        NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, id) }
        Result.success(id)
    }

    suspend fun refresh(context: Context, playlistId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (playlistId == NeteaseRepository.DAILY_ID) return@withContext NeteaseDynamicContentManager.loadDaily(context, force = true).map { }
        if (playlistId == NeteaseRepository.RADAR_ID) return@withContext NeteaseDynamicContentManager.loadRadar(context, force = true).map { }
        if (playlistId == NeteaseRepository.LIKED_ID) return@withContext NeteaseDynamicContentManager.loadLiked(context, force = true).map { }
        if (playlistId == NeteaseRepository.DOWNLOADS_ID) {
            return@withContext Result.failure(IllegalStateException("“已下载的音乐”来自本机文件，无需刷新"))
        }
        val existing = _playlists.value.firstOrNull { it.id == playlistId }
            ?: return@withContext Result.failure(IllegalStateException("歌单不存在"))
        val snapshotKind = existing.dynamicKind?.takeIf { it.startsWith("snapshot:") }?.removePrefix("snapshot:")
        if (snapshotKind != null) {
            val loaded = when (snapshotKind) {
                "daily" -> NeteaseDynamicContentManager.loadDaily(context, force = true)
                "radar" -> NeteaseDynamicContentManager.loadRadar(context, force = true)
                "liked" -> NeteaseDynamicContentManager.loadLiked(context, force = true)
                else -> return@withContext Result.failure(IllegalStateException("未知快照来源"))
            }
            if (loaded.isFailure) return@withContext Result.failure(loaded.exceptionOrNull()!!)
            val dynamicId = when (snapshotKind) {
                "daily" -> NeteaseRepository.DAILY_ID
                "liked" -> NeteaseRepository.LIKED_ID
                else -> NeteaseRepository.RADAR_ID
            }
            val source = _playlists.value.firstOrNull { it.id == dynamicId }
                ?: return@withContext Result.failure(IllegalStateException("动态歌单未加载"))
            updatePlaylists { list ->
                list.map {
                    if (it.id == playlistId) {
                        it.copy(entries = source.entries, coverUrl = source.coverUrl, coverPath = source.coverPath)
                    } else {
                        it
                    }
                }
            }
            persistNow(context)
            NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
            return@withContext Result.success(Unit)
        }
        if (existing.dynamicKind == "radar" && existing.id.startsWith(SNAPSHOT_PREFIX)) {
            val sourceId = NeteaseClient.playlistIdFrom(existing.sourceUrl)
                ?: return@withContext Result.failure(IllegalStateException("快照缺少来源雷达"))
            val payload = NeteaseClient.fetchPlaylist(sourceId, NeteaseRepository.cookie(context)).getOrElse {
                NeteaseRepository.handleSessionResultError(it)
                return@withContext Result.failure(it)
            }
            val rebuilt = buildRecord(context, payload, existing)
            val updated = rebuilt.copy(
                id = existing.id,
                name = existing.name,
                importedAt = existing.importedAt,
                dynamicKind = "radar",
                addedToPlaylists = true,
                sourceUrl = existing.sourceUrl,
            )
            updatePlaylists { list -> list.map { if (it.id == playlistId) updated else it } }
            persistNow(context)
            NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
            return@withContext Result.success(Unit)
        }
        if (playlistId.startsWith(NeteaseRepository.ARTIST_PAGE_PREFIX)) {
            val artistId = playlistId.removePrefix(NeteaseRepository.ARTIST_PAGE_PREFIX).toLongOrNull()
                ?: return@withContext Result.failure(IllegalStateException("歌手 ID 无效"))
            val entries = NeteaseClient.fetchArtistTopSongs(artistId.toString(), NeteaseRepository.cookie(context))
                .getOrElse {
                    NeteaseRepository.handleSessionResultError(it)
                    return@withContext Result.failure(it)
                }
            applyPayload(
                context,
                playlistId,
                NeteasePlaylistPayload(
                    id = playlistId,
                    name = existing.name,
                    coverUrl = entries.firstOrNull()?.coverUrl.orEmpty().ifBlank { existing.coverUrl },
                    entries = entries,
                ),
                dynamicKind = "artist",
                addedToPlaylists = existing.addedToPlaylists,
                awaitCovers = false,
            )
            NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
            return@withContext Result.success(Unit)
        }
        if (playlistId.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX)) {
            val albumId = playlistId.removePrefix(NeteaseRepository.ALBUM_PAGE_PREFIX).toLongOrNull()
                ?: return@withContext Result.failure(IllegalStateException("专辑 ID 无效"))
            val payload = NeteaseClient.fetchAlbumDetail(albumId, NeteaseRepository.cookie(context))
                .getOrElse {
                    NeteaseRepository.handleSessionResultError(it)
                    return@withContext Result.failure(it)
                }
            applyPayload(
                context,
                playlistId,
                payload.copy(name = existing.name.ifBlank { payload.name }),
                dynamicKind = "album",
                addedToPlaylists = existing.addedToPlaylists,
                awaitCovers = false,
            )
            NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
            return@withContext Result.success(Unit)
        }
        val payload = NeteaseClient.fetchPlaylist(playlistId, NeteaseRepository.cookie(context)).getOrElse {
            NeteaseRepository.handleSessionResultError(it)
            return@withContext Result.failure(it)
        }
        val record = buildRecord(context, payload, existing).copy(
            dynamicKind = existing.dynamicKind,
            persistCache = existing.persistCache,
        )
        updatePlaylists { list -> list.map { if (it.id == playlistId) record else it } }
        if (record.addedToPlaylists) persistNow(context)
        updateRadarSummary(context, record)
        NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
        Result.success(Unit)
    }

    suspend fun saveSnapshot(playlistId: String): String? {
        val source = playlistById(playlistId) ?: return null
        val sourceId = NeteaseClient.playlistIdFrom(source.sourceUrl)
        val isRadar = source.dynamicKind == "radar" ||
            source.name.contains(RADAR_DISPLAY_NAME) ||
            source.id == NeteaseClient.PrivateRadarPlaylistId ||
            sourceId == NeteaseClient.PrivateRadarPlaylistId ||
            RadarCatalog.any { it.first == playlistId || it.first == sourceId }
        val kind = when {
            playlistId == NeteaseRepository.DAILY_ID -> "daily"
            playlistId == NeteaseRepository.RADAR_ID -> "radar"
            playlistId == NeteaseRepository.LIKED_ID -> "liked"
            isRadar -> "radar"
            else -> {
                if (!source.addedToPlaylists) {
                    updatePlaylists { list ->
                        list.map {
                            if (it.id == playlistId) it.copy(addedToPlaylists = true) else it
                        }
                    }
                    NeteaseRepository.appContext?.let { persistNow(it) }
                }
                return playlistId
            }
        }
        val date = java.time.LocalDate.now().toString()
        val baseName = "${when {
            kind == "daily" -> "每日推荐"
            kind == "radar" && isRadar -> source.name.ifBlank { RADAR_DISPLAY_NAME }
            kind == "radar" -> RADAR_DISPLAY_NAME
            else -> "我喜欢的音乐"
        }} · $date"
        var createdSnapshotId = ""
        updatePlaylists { list ->
            val usedNames = list.mapTo(mutableSetOf()) { it.name }
            val name = generateSequence(1) { it + 1 }
                .map { if (it == 1) baseName else "$baseName ($it)" }
                .first { it !in usedNames }
            val snapshot = source.copy(
                id = "$SNAPSHOT_PREFIX$kind:${System.currentTimeMillis()}",
                name = name,
                importedAt = Instant.now().toString(),
                addedToPlaylists = true,
                dynamicKind = if (isRadar) "radar" else "snapshot:$kind",
                sourceUrl = if (isRadar) {
                    "https://music.163.com/playlist?id=$playlistId"
                } else {
                    source.sourceUrl
                },
            )
            createdSnapshotId = snapshot.id
            list + snapshot
        }
        NeteaseRepository.appContext?.let { persistNow(it) }
        return createdSnapshotId
    }

    suspend fun delete(playlistId: String) = withContext(Dispatchers.IO) {
        updatePlaylists { list -> list.filterNot { it.id == playlistId } }
        if (_selectedPlaylistId.value == playlistId) _selectedPlaylistId.value = null
        if (_selectedNeteaseAlbumId.value == playlistId) _selectedNeteaseAlbumId.value = null
        if (playlistId == NeteaseRepository.LIKED_ID) {
            NeteaseRepository.appContext?.let { context -> File(context.filesDir, LIKED_FILE).delete() }
        }
        NeteaseRepository.appContext?.let { persistNow(it) }
    }

    suspend fun applyPayload(
        context: Context,
        id: String,
        payload: NeteasePlaylistPayload,
        dynamicKind: String? = null,
        addedToPlaylists: Boolean = true,
        awaitCovers: Boolean = true,
        persistEntries: Boolean = true,
    ) {
        val existing = _playlists.value.firstOrNull { it.id == id }
        val base = buildRecord(
            context,
            payload,
            existing,
            fullyHydrated = payload.entries.isNotEmpty() || payload.remoteTrackCount == 0,
        )
        val record = base.copy(
            id = id,
            dynamicKind = dynamicKind,
            addedToPlaylists = addedToPlaylists,
            persistCache = existing?.persistCache ?: false,
        )
        updatePlaylists { list -> list.filterNot { it.id == id } + record }
        if (id == NeteaseRepository.DAILY_ID || id == NeteaseRepository.RADAR_ID) {
            FeaturedCardFaceCache.put(id, record.coverPath)
        }
        payload.subscribed?.let { subscribed ->
            NeteaseFeedLoader.onPlaylistSubscribed(
                context,
                DiscoverPlaylist(
                    id = id,
                    name = record.name,
                    coverUrl = record.coverUrl,
                    coverPath = record.coverPath,
                    trackCount = record.remoteTrackCount.takeIf { it > 0 } ?: record.entries.size,
                ),
                subscribed,
            )
        }
        if (awaitCovers) NeteaseMediaHelper.ensureEntryCovers(context, id)
        persistSoon()
        val detailKind = detailCacheKind(id)
        if (persistEntries && detailKind != null && record.entries.isNotEmpty()) {
            NeteaseDetailPayloadCache.write(
                context,
                NeteaseDetailPayloadCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(context)),
                detailKind,
                id,
                recordToPayload(record),
            )
        }
    }

    private suspend fun buildRecord(
        context: Context,
        payload: NeteasePlaylistPayload,
        existing: NeteasePlaylistRecord?,
        sourceUrl: String? = null,
        fullyHydrated: Boolean = true,
    ): NeteasePlaylistRecord {
        val existingBySongId = existing?.entries?.associateBy { it.songId }.orEmpty()
        val fresh = payload.entries.map { entry ->
            val previous = existingBySongId[entry.songId]
            NeteaseEntryRecord(
                songId = entry.songId,
                title = entry.title,
                artists = entry.artists,
                album = entry.album,
                durationMs = entry.durationMs,
                coverUrl = entry.coverUrl,
                coverPath = previous?.coverPath ?: NeteaseCoverStore.cached(context, entry.songId)?.absolutePath,
                matchedTrackId = null,
                downloadedFile = previous?.downloadedFile,
                downloadFormat = previous?.downloadFormat,
                albumId = entry.albumId,
                artistIds = entry.artistIds,
            )
        }
        return NeteasePlaylistRecord(
            id = payload.id,
            name = payload.name,
            coverUrl = payload.coverUrl,
            importedAt = existing?.importedAt ?: Instant.now().toString(),
            coverPath = downloadPlaylistCover(context, payload.id, payload.coverUrl, existing?.coverUrl)
                ?: existing?.coverPath,
            addedToPlaylists = existing?.addedToPlaylists ?: false,
            persistCache = existing?.persistCache ?: false,
            sourceUrl = sourceUrl ?: existing?.sourceUrl.orEmpty(),
            remoteTrackCount = maxOf(payload.remoteTrackCount, fresh.size),
            description = payload.description.ifBlank { existing?.description.orEmpty() },
            fullyHydrated = fullyHydrated,
            privacy = payload.privacy,
            entries = fresh,
        )
    }

    suspend fun downloadPlaylistCover(
        context: Context,
        playlistId: String,
        url: String,
        previousUrl: String? = null,
    ): String? {
        if (url.isBlank()) return null
        val dir = File(context.filesDir, PLAYLIST_COVER_DIR).apply { mkdirs() }
        val suffix = url.hashCode().toUInt().toString(16)
        val fileName = "${playlistId}_$suffix.img"
        val target = File(dir, fileName)
        if (previousUrl == url && target.isFile && target.length() > 0) return target.absolutePath
        val legacy = File(context.filesDir, "netease-covers/$fileName")
        if (legacy.isFile && legacy.length() > 0) {
            legacy.renameTo(target)
            if (target.isFile && target.length() > 0) return target.absolutePath
        }
        val saved = NeteaseClient.download(url, NeteaseRepository.cookie(context), target)
        val path = saved.getOrNull()?.let { target.takeIf(File::isFile)?.absolutePath }
        if (path == null) Log.w("NeteaseRepo", "playlist cover failed id=$playlistId")
        return path
    }

    fun updateLikedSummaryFromMine(context: Context, summary: NeteaseClient.UserPlaylistInfo) {
        val existing = playlistById(NeteaseRepository.LIKED_ID) ?: return
        val remoteCountChanged = summary.trackCount > 0 && summary.trackCount != existing.remoteTrackCount
        val coverChanged = summary.coverUrl.isNotBlank() && summary.coverUrl != existing.coverUrl
        val nameChanged = summary.name.isNotBlank() && summary.name != existing.name
        if (!remoteCountChanged && !coverChanged && !nameChanged) return
        val updated = existing.copy(
            name = summary.name.ifBlank { existing.name },
            coverUrl = summary.coverUrl.ifBlank { existing.coverUrl },
            remoteTrackCount = summary.trackCount.takeIf { it > 0 } ?: existing.remoteTrackCount,
            fullyHydrated = if (remoteCountChanged) false else existing.fullyHydrated,
        )
        updateRecord(updated)
        persistLiked(context)
    }

    fun persistLiked(context: Context) {
        val record = _playlists.value.firstOrNull { it.id == NeteaseRepository.LIKED_ID } ?: return
        runCatching {
            File(context.filesDir, LIKED_FILE).writeTextAtomically(
                LibrarySyncProtocol.json.encodeToString(record),
            )
        }
    }

    fun applyLikedPlaylistDelta(
        songId: Long,
        liked: Boolean,
        track: LibraryTrack?,
        persist: Boolean,
    ) {
        var updatedRecord: NeteasePlaylistRecord? = null
        updatePlaylists { list ->
            list.map { record ->
                if (record.id != NeteaseRepository.LIKED_ID) return@map record
                val nextEntries = if (liked) {
                    if (record.entries.isEmpty()) {
                        record.entries
                    } else if (record.entries.any { it.songId == songId }) {
                        record.entries
                    } else {
                        val entry = track?.let { NeteaseTrackBridge.buildEntryRecord(songId, it) }
                        if (entry != null) listOf(entry) + record.entries else record.entries
                    }
                } else {
                    record.entries.filterNot { it.songId == songId }
                }
                val baseCount = record.remoteTrackCount.takeIf { it > 0 } ?: record.entries.size
                val addedMissingTrack = liked && record.entries.isNotEmpty() &&
                    record.entries.none { it.songId == songId } && track == null
                val nextCount = if (record.fullyHydrated && !addedMissingTrack && nextEntries.isNotEmpty()) {
                    nextEntries.size
                } else if (liked) {
                    baseCount + 1
                } else {
                    (baseCount - 1).coerceAtLeast(0)
                }
                val updated = record.copy(
                    entries = nextEntries,
                    remoteTrackCount = nextCount,
                    fullyHydrated = record.fullyHydrated && !addedMissingTrack,
                )
                updatedRecord = updated
                updated
            }
        }
        if (persist && updatedRecord != null) {
            NeteaseRepository.appContext?.let { persistLiked(it) }
        }
    }

    fun applyLikedPlaylistBatchDelta(
        songIds: List<Long>,
        liked: Boolean,
        tracksById: Map<Long, LibraryTrack?>,
        persist: Boolean,
    ) {
        if (songIds.isEmpty()) return
        val idSet = songIds.toSet()
        var updatedRecord: NeteasePlaylistRecord? = null
        updatePlaylists { list ->
            list.map { record ->
                if (record.id != NeteaseRepository.LIKED_ID) return@map record
                val nextEntries = if (liked) {
                    if (record.entries.isEmpty()) {
                        record.entries
                    } else {
                        val existingIds = record.entries.mapTo(HashSet()) { it.songId }
                        val added = songIds.filterNot { it in existingIds }
                            .mapNotNull { id -> tracksById[id]?.let { NeteaseTrackBridge.buildEntryRecord(id, it) } }
                        added + record.entries
                    }
                } else {
                    record.entries.filterNot { it.songId in idSet }
                }
                val baseCount = record.remoteTrackCount.takeIf { it > 0 } ?: record.entries.size
                val nextCount = if (record.fullyHydrated && nextEntries.isNotEmpty()) {
                    nextEntries.size
                } else if (liked) {
                    baseCount + songIds.size
                } else {
                    (baseCount - songIds.size).coerceAtLeast(0)
                }
                record.copy(entries = nextEntries, remoteTrackCount = nextCount).also { updatedRecord = it }
            }
        }
        if (persist && updatedRecord != null) {
            NeteaseRepository.appContext?.let { persistLiked(it) }
        }
    }

    fun applyPlaylistTracksDelta(
        playlistId: String,
        songIds: List<Long>,
        add: Boolean,
        tracksById: Map<Long, LibraryTrack?>,
        persist: Boolean,
    ): Int? {
        if (songIds.isEmpty()) return null
        val idSet = songIds.toSet()
        var updatedRecord: NeteasePlaylistRecord? = null
        var nextCountResult: Int? = null
        updatePlaylists { list ->
            list.map { record ->
                if (record.id != playlistId) return@map record
                val nextEntries = if (add) {
                    if (record.entries.isEmpty() && record.remoteTrackCount > 0) {
                        record.entries
                    } else {
                        val existingIds = record.entries.mapTo(HashSet()) { it.songId }
                        val added = songIds.filterNot { it in existingIds }
                            .mapNotNull { id -> tracksById[id]?.let { NeteaseTrackBridge.buildEntryRecord(id, it) } }
                        added + record.entries
                    }
                } else {
                    record.entries.filterNot { it.songId in idSet }
                }
                val baseCount = record.remoteTrackCount.takeIf { it > 0 } ?: record.entries.size
                val nextCount = if (record.fullyHydrated && nextEntries.isNotEmpty()) {
                    nextEntries.size
                } else if (add) {
                    baseCount + songIds.size
                } else {
                    (baseCount - songIds.size).coerceAtLeast(0)
                }
                nextCountResult = nextCount
                record.copy(entries = nextEntries, remoteTrackCount = nextCount).also { updatedRecord = it }
            }
        }
        val rec = updatedRecord
        if (persist && rec != null && (rec.addedToPlaylists || rec.persistCache)) {
            persistSoon()
        }
        return nextCountResult
    }

    fun applyPlaylistOrderDelta(
        playlistId: String,
        orderedSongIds: List<Long>,
        persist: Boolean,
    ) {
        if (orderedSongIds.isEmpty()) return
        var updatedRecord: NeteasePlaylistRecord? = null
        updatePlaylists { list ->
            list.map { record ->
                if (record.id != playlistId) return@map record
                val byId = record.entries.associateBy { it.songId }
                val reordered = orderedSongIds.mapNotNull { byId[it] }
                val remainder = record.entries.filterNot { it.songId in orderedSongIds }
                record.copy(entries = reordered + remainder).also { updatedRecord = it }
            }
        }
        val rec = updatedRecord
        if (persist && rec != null && (rec.addedToPlaylists || rec.persistCache)) {
            persistSoon()
        }
    }

    fun applyPlaylistPrivacyDelta(
        playlistId: String,
        privacyPrivate: Boolean,
        persist: Boolean,
    ) {
        val nextPrivacy = if (privacyPrivate) 10 else 0
        var updatedRecord: NeteasePlaylistRecord? = null
        updatePlaylists { list ->
            list.map { record ->
                if (record.id != playlistId) record
                else record.copy(privacy = nextPrivacy).also { updatedRecord = it }
            }
        }
        val rec = updatedRecord
        if (persist && rec != null && (rec.addedToPlaylists || rec.persistCache)) {
            persistSoon()
        }
    }

    suspend fun refreshRadarSummaries(context: Context) = withContext(Dispatchers.IO) {
        if (NeteaseRepository.cookie(context) == null) return@withContext
        val previous = _radars.value.associateBy { it.id }
        val fetched = coroutineScope {
            RadarCatalog.map { (id, fallbackName) ->
                async {
                    val summary = NeteaseClient.fetchPlaylistSummary(id, NeteaseRepository.cookie(context)).getOrNull()
                    val coverUrl = summary?.coverUrl.orEmpty()
                    NeteaseRadarSummary(
                        id = id,
                        name = summary?.name?.takeIf { it.isNotBlank() } ?: previous[id]?.name ?: fallbackName,
                        coverUrl = coverUrl.ifBlank { previous[id]?.coverUrl.orEmpty() },
                        coverPath = if (coverUrl.isNotBlank()) {
                            downloadPlaylistCover(context, "radar_$id", coverUrl, previous[id]?.coverUrl)
                        } else {
                            previous[id]?.coverPath
                        },
                        trackCount = summary?.trackCount?.takeIf { it > 0 } ?: previous[id]?.trackCount ?: 0,
                        description = summary?.description?.takeIf { it.isNotBlank() }
                            ?: previous[id]?.description.orEmpty(),
                    )
                }
            }.map { it.await() }
        }
        _radars.value = fetched
        persistRadars(context)
        Log.d("NeteaseRepo", "radars updated=${fetched.size}")
    }

    private fun updateRadarSummary(context: Context, record: NeteasePlaylistRecord) {
        if (RadarCatalog.none { it.first == record.id }) return
        _radars.value = _radars.value.map { radar ->
            if (radar.id == record.id) {
                radar.copy(
                    name = record.name,
                    coverUrl = record.coverUrl,
                    coverPath = record.coverPath ?: radar.coverPath,
                    trackCount = record.entries.size.takeIf { it > 0 } ?: radar.trackCount,
                )
            } else {
                radar
            }
        }
        persistRadars(context)
    }

    private fun persistRadars(context: Context) {
        runCatching {
            File(context.filesDir, RADAR_FILE).writeTextAtomically(
                LibrarySyncProtocol.json.encodeToString(_radars.value),
            )
        }
    }

    fun detailCacheKind(playlistId: String): String? = when {
        playlistId.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX) -> NeteaseDetailPayloadCache.KindAlbum
        playlistId.all(Char::isDigit) -> NeteaseDetailPayloadCache.KindPlaylist
        else -> null
    }

    private fun recordToPayload(record: NeteasePlaylistRecord): NeteasePlaylistPayload =
        NeteasePlaylistPayload(
            id = record.id,
            name = record.name,
            coverUrl = record.coverUrl,
            entries = record.entries.map { entry ->
                NeteaseEntryPayload(
                    songId = entry.songId,
                    title = entry.title,
                    artists = entry.artists,
                    album = entry.album,
                    durationMs = entry.durationMs,
                    coverUrl = entry.coverUrl,
                    albumId = entry.albumId,
                    artistIds = entry.artistIds,
                )
            },
            description = record.description,
            remoteTrackCount = record.remoteTrackCount,
            privacy = record.privacy,
        )

    fun needsPlaylistHydration(record: NeteasePlaylistRecord): Boolean {
        if (record.entries.isEmpty()) return true
        val isHydratablePlaylist = record.id == NeteaseRepository.LIKED_ID || record.id.all(Char::isDigit)
        if (!isHydratablePlaylist) return false
        return !record.fullyHydrated
    }

    suspend fun ensureDynamicLoaded(context: Context, playlistId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val existing = playlistById(playlistId)
                ?: return@withContext Result.failure(IllegalStateException("歌单不存在"))
            val cacheKind = detailCacheKind(playlistId)
            if (cacheKind != null && existing.entries.isEmpty()) {
                val cached = NeteaseDetailPayloadCache.read(
                    context,
                    NeteaseDetailPayloadCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(context)),
                    cacheKind,
                    playlistId,
                )
                if (cached != null) {
                    applyPayload(
                        context,
                        playlistId,
                        cached,
                        dynamicKind = existing.dynamicKind,
                        addedToPlaylists = existing.addedToPlaylists,
                        awaitCovers = false,
                        persistEntries = false,
                    )
                }
            }
            if (cacheKind == null && !needsPlaylistHydration(playlistById(playlistId) ?: existing)) {
                return@withContext Result.success(Unit)
            }
            when {
                playlistId == NeteaseRepository.DAILY_ID -> NeteaseDynamicContentManager.loadDaily(context, force = true).map { }
                playlistId == NeteaseRepository.RADAR_ID -> NeteaseDynamicContentManager.loadRadar(context, force = true).map { }
                playlistId == NeteaseRepository.LIKED_ID -> NeteaseDynamicContentManager.loadLiked(context, force = true).map { }
                playlistId.startsWith(NeteaseRepository.ARTIST_PAGE_PREFIX) -> runCatching {
                    val artistId = playlistId.removePrefix(NeteaseRepository.ARTIST_PAGE_PREFIX).toLongOrNull()
                        ?: error("歌手 ID 无效")
                    val entries = NeteaseClient.fetchArtistTopSongs(artistId.toString(), NeteaseRepository.cookie(context)).getOrThrow()
                    val cover = entries.firstOrNull()?.coverUrl.orEmpty()
                    applyPayload(
                        context,
                        playlistId,
                        NeteasePlaylistPayload(
                            id = playlistId,
                            name = existing.name,
                            coverUrl = cover.ifBlank { existing.coverUrl },
                            entries = entries,
                        ),
                        dynamicKind = "artist",
                        addedToPlaylists = false,
                        awaitCovers = false,
                    )
                    NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
                    Unit
                }.onFailure(NeteaseRepository::handleSessionResultError)
                playlistId.startsWith(NeteaseRepository.ALBUM_PAGE_PREFIX) -> runCatching {
                    val albumId = playlistId.removePrefix(NeteaseRepository.ALBUM_PAGE_PREFIX).toLongOrNull()
                        ?: error("专辑 ID 无效")
                    val payload = NeteaseClient.fetchAlbumDetail(albumId, NeteaseRepository.cookie(context)).getOrThrow()
                    applyPayload(
                        context,
                        playlistId,
                        payload.copy(name = existing.name.ifBlank { payload.name }),
                        dynamicKind = "album",
                        addedToPlaylists = false,
                        awaitCovers = false,
                    )
                    NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
                    Unit
                }.onFailure(NeteaseRepository::handleSessionResultError)
                playlistId.startsWith(RECO_PREFIX) -> runCatching {
                    val sourceId = playlistId.removePrefix(RECO_PREFIX)
                    val payload = NeteaseClient.fetchPlaylist(sourceId, NeteaseRepository.cookie(context)).getOrThrow()
                    applyPayload(context, playlistId, payload.copy(name = existing.name), dynamicKind = "rec", addedToPlaylists = false)
                }.onFailure(NeteaseRepository::handleSessionResultError)
                playlistId.all(Char::isDigit) -> runCatching {
                    val started = System.currentTimeMillis()
                    val payload = NeteaseClient.fetchPlaylist(playlistId, NeteaseRepository.cookie(context)).getOrThrow()
                    val fetched = System.currentTimeMillis()
                    applyPayload(
                        context,
                        playlistId,
                        payload,
                        dynamicKind = existing.dynamicKind,
                        addedToPlaylists = existing.addedToPlaylists,
                        awaitCovers = false,
                    )
                    Log.d(
                        "NeteaseRepo",
                        "load id=$playlistId entries=${payload.entries.size} " +
                            "fetch=${fetched - started}ms build=${System.currentTimeMillis() - fetched}ms",
                    )
                    playlistById(playlistId)?.let { updateRadarSummary(context, it) }
                    NeteaseRepository.ioScope.launch { NeteaseMediaHelper.ensureEntryCovers(context, playlistId) }
                    Unit
                }.onFailure(NeteaseRepository::handleSessionResultError)
                else -> Result.success(Unit)
            }
        }

    fun playableTrackIds(playlistId: String): List<String> {
        val playlist = playlistById(playlistId) ?: return emptyList()
        playableIdsCache[playlistId]?.takeIf { it.entries === playlist.entries }?.let { return it.ids }
        val ids = NeteaseTrackBridge.ensureEntriesMaterialized(playlist.entries, ensureCover = false).distinct()
        playableIdsCache[playlistId] = PlayableIdsCache(playlist.entries, ids)
        return ids
    }

    private fun snapshotForPersist(): PersistSnapshot {
        val all = _playlists.value
        return PersistSnapshot(
            version = persistVersion.incrementAndGet(),
            added = all.filter { it.addedToPlaylists },
            cached = all.filter { it.persistCache && !it.addedToPlaylists },
        )
    }

    fun persistSoon() {
        pendingPersist.set(snapshotForPersist())
        persistRequests.trySend(Unit)
    }

    suspend fun persistNow(context: Context) {
        diskLoaded.await()
        val snapshot = snapshotForPersist()
        withContext(Dispatchers.IO) {
            persistMutex.withLock { writePersist(context.applicationContext, snapshot) }
        }
    }

    private fun writePersist(context: Context, snapshot: PersistSnapshot) {
        if (snapshot.version <= persistedVersion.get()) return
        persistedVersion.set(snapshot.version)
        runCatching {
            File(context.filesDir, PLAYLIST_FILE).writeTextAtomically(
                LibrarySyncProtocol.json.encodeToString(snapshot.added),
            )
        }
        runCatching {
            File(context.filesDir, CACHE_PLAYLIST_FILE).writeTextAtomically(
                LibrarySyncProtocol.json.encodeToString(snapshot.cached),
            )
        }
    }
}
