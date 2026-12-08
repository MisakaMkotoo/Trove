package com.exodidio.tune.netease

import android.content.Context
import com.exodidio.tune.player.ListeningWrite
import com.exodidio.tune.settings.DownloadPreferences
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 网易云音乐仓库门面：统一对外暴露状态流与操作入口，具体实现按职责拆分为
 * Auth / Stream / PlaylistStore / TrackBridge / DynamicContent / FeedLoader / ModeEngine 等模块。
 */
internal object NeteaseRepository {
    private const val PREFS = "netease"
    private const val KEY_HISTORY_REPORT = "netease_history_report_enabled"
    private const val KEY_WIFI_AUTO_CACHE_IDS = "netease_wifi_auto_cache_ids"
    internal const val MINE_FILE = "netease-mine.json"

    internal const val DAILY_ID = "dynamic:daily"
    internal const val RADAR_ID = "dynamic:radar"
    internal const val LIKED_ID = "dynamic:liked"
    internal const val DISCOVER_TTL_MS = 10 * 60 * 1000L
    internal const val ARTIST_PAGE_PREFIX = "artist:"
    internal const val ALBUM_PAGE_PREFIX = "album:"
    internal const val DOWNLOADS_ID = "dynamic:downloads"

    private var loaded = false
    internal var appContext: Context? = null
    private val fallbackScope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    @Volatile private var boundAppScope: CoroutineScope? = null
    @Volatile private var boundSessionScopeProvider: (() -> CoroutineScope)? = null

    internal val appScope: CoroutineScope
        get() = boundAppScope ?: fallbackScope

    internal val ioScope: CoroutineScope
        get() = boundSessionScopeProvider?.invoke() ?: boundAppScope ?: fallbackScope

    internal fun bindScopes(
        appScope: CoroutineScope,
        sessionScopeProvider: () -> CoroutineScope,
    ) {
        boundAppScope = appScope
        boundSessionScopeProvider = sessionScopeProvider
    }

    private val _downloadProgress = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Pair<Int, Int>>> = _downloadProgress.asStateFlow()
    internal val downloadProgressState: MutableStateFlow<Map<String, Pair<Int, Int>>>
        get() = _downloadProgress

    private val _historyReportEnabled = MutableStateFlow(true)
    val historyReportEnabled: StateFlow<Boolean> = _historyReportEnabled.asStateFlow()

    private val _wifiAutoCacheIds = MutableStateFlow<Set<String>>(emptySet())
    val wifiAutoCacheIds: StateFlow<Set<String>> = _wifiAutoCacheIds.asStateFlow()

    /** 播放页封面信息：URL 给 Coil 直接取图（与列表共用缓存），key 用于判断 600/1600 是否同一首。 */
    data class PlaybackCoverInfo(val url: String?, val key: String)

    data class TrackCommentsResult(
        val songId: Long,
        val matchedTitle: String,
        val matchedBySearch: Boolean,
        val page: NeteaseClient.NeteaseSongCommentsPage,
    )

    // ---- 状态流转发 ----
    val playlists: StateFlow<List<NeteasePlaylistRecord>> get() = NeteasePlaylistStore.playlists
    val activePlaylists: StateFlow<List<NeteasePlaylistRecord>> get() = NeteasePlaylistStore.activePlaylists
    val radars: StateFlow<List<NeteaseRadarSummary>> get() = NeteasePlaylistStore.radars
    val selectedPlaylistId: StateFlow<String?> get() = NeteasePlaylistStore.selectedPlaylistId
    val selectedNeteaseAlbumId: StateFlow<String?> get() = NeteasePlaylistStore.selectedNeteaseAlbumId
    val selectedArtistId: StateFlow<String?> get() = NeteasePlaylistStore.selectedArtistId

    val loggedIn: StateFlow<Boolean> get() = NeteaseAuthManager.loggedIn
    val sessionExpired: StateFlow<Boolean> get() = NeteaseAuthManager.sessionExpired
    val loginGeneration: StateFlow<Int> get() = NeteaseAuthManager.loginGeneration
    val reloginPromptNonce: StateFlow<Int> get() = NeteaseAuthManager.reloginPromptNonce
    val accountInfo: StateFlow<NeteaseClient.AccountInfo?> get() = NeteaseAuthManager.accountInfo
    val homeStatus: StateFlow<String> get() = NeteaseDynamicContentManager.homeStatus

    val discover: StateFlow<DiscoverData> get() = NeteaseFeedLoader.discover
    val homeFeed: StateFlow<HomeFeedData> get() = NeteaseFeedLoader.homeFeed
    val mine: StateFlow<MineData> get() = NeteaseFeedLoader.mine
    val artistDetail: StateFlow<NeteaseArtistDetailState> get() = NeteaseFeedLoader.artistDetail
    val albumSubscribedMap: StateFlow<Map<String, Boolean>> get() = NeteaseFeedLoader.albumSubscribedMap
    val playRecords: StateFlow<NeteasePlayRecordsState> get() = NeteaseFeedLoader.playRecords
    val recommendedPlaylists: StateFlow<RecommendedPlaylistsState> get() = NeteaseFeedLoader.recommendedPlaylists
    val cloudDisk: StateFlow<NeteaseCloudDiskState> get() = NeteaseFeedLoader.cloudDisk
    val discoverSquare: StateFlow<DiscoverSquareState> get() = NeteaseFeedLoader.discoverSquare
    val searchHot: StateFlow<List<NeteaseSearchHotItem>> get() = NeteaseFeedLoader.searchHot
    val searchHotLoading: StateFlow<Boolean> get() = NeteaseFeedLoader.searchHotLoading
    val searchGuess: StateFlow<List<String>> get() = NeteaseFeedLoader.searchGuess
    val searchGuessLoading: StateFlow<Boolean> get() = NeteaseFeedLoader.searchGuessLoading
    val searchSuggestions: StateFlow<List<String>> get() = NeteaseFeedLoader.searchSuggestions
    val searchHistory: StateFlow<List<String>> get() = NeteaseFeedLoader.searchHistory
    val recentTracks: StateFlow<List<LibraryTrack>> get() = NeteaseFeedLoader.recentTracks

    val heartbeatEnabled: StateFlow<Boolean> get() = NeteaseModeEngine.heartbeatEnabled
    val roamEnabled: StateFlow<Boolean> get() = NeteaseModeEngine.roamEnabled
    val similarEnabled: StateFlow<Boolean> get() = NeteaseModeEngine.similarEnabled
    val heartbeatPreview: StateFlow<NeteaseModePreview> get() = NeteaseModeEngine.heartbeatPreview
    val roamPreview: StateFlow<NeteaseModePreview> get() = NeteaseModeEngine.roamPreview
    val similarPreview: StateFlow<NeteaseModePreview> get() = NeteaseModeEngine.similarPreview
    val likedSongIds: StateFlow<Set<Long>> get() = NeteaseWriteCoordinator.likedSongIds

    // ---- 初始化与偏好 ----
    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        NeteaseWireTransport.onLoginRequiredResponse = { usedCookie ->
            if (loggedIn.value && !usedCookie.isNullOrBlank() && cookie(app) == usedCookie) {
                markSessionExpired()
            }
        }
        NeteaseStreamProxy.setUpstreamRefresher { songId, registerCancel ->
            refreshStreamUrlBlockingWithTimeout(app, songId, registerCancel)
        }
        NeteaseStreamProxy.initialize(app)
        appScope.launch { NeteaseWireConfig.initialize(app) }
        appScope.launch { DownloadPreferences.refreshAsync(app) }
        appScope.launch { NeteaseFeedLoader.loadSearchHistory(app) }
        if (loaded) return
        loaded = true
        ioScope.launch { NeteaseFeedLoader.restoreHomeFeedFromCache() }
        FeaturedCardFaceCache.initialize(app)
        NeteasePlaylistStore.seedRadarPlaceholders()
        ioScope.launch {
            try {
                runCatching { loadFromDisk(app) }
            } finally {
                NeteasePlaylistStore.markDiskLoaded()
            }
            runCatching { NeteaseCacheMigration.runIfNeeded(app, cookie(app)) }
            runCatching { AndroidSyncRuntime.syncStore.awaitLoaded() }
            NeteaseFeedLoader.subscribeRecentTracks()
            if (loggedIn.value) {
                verifySessionIfNeeded(force = true)
                NeteaseWriteCoordinator.refreshLikedIds(force = false)
            }
            playlists.value.forEach { playlist ->
                ioScope.launch {
                    NeteaseMediaHelper.ensureEntryCovers(app, playlist.id)
                    if (playlist.id == LIKED_ID) persistLiked(app)
                }
            }
            ioScope.launch { NeteaseMediaHelper.backfillPlaybackCovers() }
            ioScope.launch { NeteaseMediaHelper.backfillPlaylistCovers() }
            appScope.launch { NeteaseImageCache.trim(app) }
        }
        NeteasePlaylistStore.startPersistLoop(app)
    }

    suspend fun awaitDiskLoaded() {
        NeteasePlaylistStore.awaitDiskLoaded()
    }

    private fun loadFromDisk(app: Context) {
        NeteaseAuthManager.restoreCookieState(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _historyReportEnabled.value = prefs.getBoolean(KEY_HISTORY_REPORT, true)
        _wifiAutoCacheIds.value = decodeWifiAutoCacheIds(prefs.getString(KEY_WIFI_AUTO_CACHE_IDS, null))
        NeteasePlaylistStore.loadFromDisk(app)
    }

    fun isHistoryReportEnabled(context: Context? = appContext): Boolean {
        val ctx = context ?: return _historyReportEnabled.value
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HISTORY_REPORT, true)
            .also { _historyReportEnabled.value = it }
    }

    fun setHistoryReportEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HISTORY_REPORT, enabled).apply()
        _historyReportEnabled.value = enabled
    }

    fun isWifiAutoCacheEnabled(playlistId: String): Boolean =
        playlistId in _wifiAutoCacheIds.value

    fun setWifiAutoCacheEnabled(context: Context, playlistId: String, enabled: Boolean) {
        val next = if (enabled) _wifiAutoCacheIds.value + playlistId else _wifiAutoCacheIds.value - playlistId
        _wifiAutoCacheIds.value = next
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_WIFI_AUTO_CACHE_IDS, encodeWifiAutoCacheIds(next))
            .apply()
        NeteaseWifiAutoCacheManager.refreshNow(context.applicationContext)
    }

    fun clearWifiAutoCache(context: Context) {
        _wifiAutoCacheIds.value = emptySet()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_WIFI_AUTO_CACHE_IDS)
            .apply()
    }

    // ---- 会话与账号 ----
    internal fun setAccountInfo(info: NeteaseClient.AccountInfo) = NeteaseAuthManager.setAccountInfo(info)
    internal fun markSessionExpired() = NeteaseAuthManager.markSessionExpired()
    fun requestReloginPrompt() = NeteaseAuthManager.requestReloginPrompt()
    fun verifySessionIfNeeded(force: Boolean = false) = NeteaseAuthManager.verifySessionIfNeeded(force)
    fun probeSessionAfterSuspiciousFailure() = NeteaseAuthManager.probeSessionAfterSuspiciousFailure()
    fun onAppForeground() = NeteaseAuthManager.onAppForeground()
    internal fun handleSessionResultError(error: Throwable?) = NeteaseAuthManager.handleSessionResultError(error)
    fun cookie(context: Context? = appContext): String? = NeteaseAuthManager.cookie(context)
    fun clearLogin(context: Context) = NeteaseAuthManager.clearLogin(context)
    suspend fun createQrLogin(cookie: String? = null): Result<NeteaseLoginQr> = NeteaseClient.createQrLogin(cookie)
    suspend fun pollQrLogin(key: String, cookie: String?): Result<NeteaseQrStatus> = NeteaseClient.pollQrLogin(key, cookie)
    fun saveLogin(context: Context, cookie: String) = NeteaseAuthManager.saveLogin(context, cookie)
    suspend fun loginByCellphone(context: Context, phone: String, password: String): Result<Unit> =
        NeteaseAuthManager.loginByCellphone(context, phone, password)
    suspend fun sendSmsCode(phone: String, countryCode: String = "86"): Result<Unit> =
        NeteaseAuthManager.sendSmsCode(phone, countryCode)
    suspend fun loginBySmsCode(context: Context, phone: String, countryCode: String = "86", captcha: String): Result<Unit> =
        NeteaseAuthManager.loginBySmsCode(context, phone, countryCode, captcha)
    fun loadAccountInfo(force: Boolean = false) = NeteaseAuthManager.loadAccountInfo(force)
    fun cachedAccountUid(): String? = NeteaseAuthManager.cachedAccountUid()
    fun readPersistedAccountUid(context: Context): String? = NeteaseAuthManager.readPersistedAccountUid(context)

    // ---- 歌单存储与状态 ----
    internal inline fun updatePlaylists(
        transform: (List<NeteasePlaylistRecord>) -> List<NeteasePlaylistRecord>,
    ): List<NeteasePlaylistRecord> = NeteasePlaylistStore.updatePlaylists(transform)
    internal fun updateRecord(record: NeteasePlaylistRecord) = NeteasePlaylistStore.updateRecord(record)
    fun select(playlistId: String?) = NeteasePlaylistStore.select(playlistId)
    fun selectNeteaseAlbum(albumPageId: String?) = NeteasePlaylistStore.selectNeteaseAlbum(albumPageId)
    fun playlistById(id: String): NeteasePlaylistRecord? = NeteasePlaylistStore.playlistById(id)
    fun isDynamic(id: String): Boolean = NeteasePlaylistStore.isDynamic(id)
    fun isDynamicSnapshotPlaylist(
        playlistId: String,
        dynamicKind: String? = null,
        name: String = "",
        sourceUrl: String = "",
    ): Boolean = NeteasePlaylistStore.isDynamicSnapshotPlaylist(playlistId, dynamicKind, name, sourceUrl)
    fun isDownloadsPage(id: String): Boolean = NeteasePlaylistStore.isDownloadsPage(id)
    fun isRadarPlaylist(record: NeteasePlaylistRecord): Boolean = NeteasePlaylistStore.isRadarPlaylist(record)
    fun playlistPermission(playlistId: String): NeteasePlaylistPermission = NeteasePlaylistStore.playlistPermission(playlistId)
    fun stagePlaylist(
        playlistId: String,
        name: String,
        coverUrl: String,
        coverPath: String?,
        trackCount: Int,
        dynamicKind: String? = null,
        cacheToDisk: Boolean = false,
    ) = NeteasePlaylistStore.stagePlaylist(playlistId, name, coverUrl, coverPath, trackCount, dynamicKind, cacheToDisk)
    fun setAdded(playlistId: String, added: Boolean) = NeteasePlaylistStore.setAdded(playlistId, added)
    suspend fun import(context: Context, input: String, addToPlaylists: Boolean = true): Result<String> =
        NeteasePlaylistStore.import(context, input, addToPlaylists)
    suspend fun refresh(context: Context, playlistId: String): Result<Unit> =
        NeteasePlaylistStore.refresh(context, playlistId)
    suspend fun saveSnapshot(playlistId: String): String? = NeteasePlaylistStore.saveSnapshot(playlistId)
    suspend fun delete(playlistId: String) = NeteasePlaylistStore.delete(playlistId)
    internal suspend fun applyPayload(
        context: Context,
        id: String,
        payload: NeteasePlaylistPayload,
        dynamicKind: String? = null,
        addedToPlaylists: Boolean = true,
        awaitCovers: Boolean = true,
        persistEntries: Boolean = true,
    ) = NeteasePlaylistStore.applyPayload(context, id, payload, dynamicKind, addedToPlaylists, awaitCovers, persistEntries)
    internal fun updateLikedSummaryFromMine(context: Context, summary: NeteaseClient.UserPlaylistInfo) =
        NeteasePlaylistStore.updateLikedSummaryFromMine(context, summary)
    internal fun persistLiked(context: Context) = NeteasePlaylistStore.persistLiked(context)
    internal fun applyLikedPlaylistDelta(songId: Long, liked: Boolean, track: LibraryTrack?, persist: Boolean = true) =
        NeteasePlaylistStore.applyLikedPlaylistDelta(songId, liked, track, persist)
    internal fun applyLikedPlaylistBatchDelta(songIds: List<Long>, liked: Boolean, tracksById: Map<Long, LibraryTrack?>, persist: Boolean = true) =
        NeteasePlaylistStore.applyLikedPlaylistBatchDelta(songIds, liked, tracksById, persist)
    internal fun applyPlaylistTracksDelta(playlistId: String, songIds: List<Long>, add: Boolean, tracksById: Map<Long, LibraryTrack?>, persist: Boolean = true): Int? =
        NeteasePlaylistStore.applyPlaylistTracksDelta(playlistId, songIds, add, tracksById, persist)
    internal fun applyPlaylistOrderDelta(playlistId: String, orderedSongIds: List<Long>, persist: Boolean = true) =
        NeteasePlaylistStore.applyPlaylistOrderDelta(playlistId, orderedSongIds, persist)
    internal fun applyPlaylistPrivacyDelta(playlistId: String, privacyPrivate: Boolean, persist: Boolean = true) =
        NeteasePlaylistStore.applyPlaylistPrivacyDelta(playlistId, privacyPrivate, persist)
    internal suspend fun downloadPlaylistCover(
        context: Context,
        playlistId: String,
        url: String,
        previousUrl: String? = null,
    ): String? = NeteasePlaylistStore.downloadPlaylistCover(context, playlistId, url, previousUrl)
    internal fun needsPlaylistHydration(record: NeteasePlaylistRecord): Boolean =
        NeteasePlaylistStore.needsPlaylistHydration(record)
    suspend fun ensureDynamicLoaded(context: Context, playlistId: String): Result<Unit> =
        NeteasePlaylistStore.ensureDynamicLoaded(context, playlistId)
    fun playableTrackIds(playlistId: String): List<String> = NeteasePlaylistStore.playableTrackIds(playlistId)
    internal fun persistSoon() = NeteasePlaylistStore.persistSoon()
    internal suspend fun persistNow(context: Context) = NeteasePlaylistStore.persistNow(context)

    // ---- 动态首页 / 推荐 ----
    suspend fun loadDaily(context: Context, force: Boolean = false, afresh: Boolean = false): Result<String> =
        NeteaseDynamicContentManager.loadDaily(context, force, afresh)
    suspend fun refreshDailyRecommend(context: Context): Result<Unit> =
        NeteaseDynamicContentManager.refreshDailyRecommend(context)
    suspend fun loadRadar(context: Context, force: Boolean = false): Result<String> =
        NeteaseDynamicContentManager.loadRadar(context, force)
    suspend fun loadLiked(context: Context, force: Boolean = false): Result<String> =
        NeteaseDynamicContentManager.loadLiked(context, force)
    suspend fun loadHome(context: Context) = NeteaseDynamicContentManager.loadHome(context)
    fun refreshHome() = NeteaseDynamicContentManager.refreshHome()

    // ---- 音频流与代理 ----
    suspend fun openStreamSource(songId: Long, allowCache: Boolean = true): NeteaseStreamByteSource =
        NeteaseStreamManager.openStreamSource(songId, allowCache)
    fun hasCachedStream(songId: Long): Boolean = NeteaseStreamManager.hasCachedStream(songId)
    fun cachedStreamUrl(songId: Long): String? = NeteaseStreamManager.cachedStreamUrl(songId)
    fun isPreviewStream(songId: Long): Boolean = NeteaseStreamManager.isPreviewStream(songId)
    fun previewDurationMs(songId: Long): Long = NeteaseStreamManager.previewDurationMs(songId)
    fun streamDurationMs(songId: Long): Long = NeteaseStreamManager.streamDurationMs(songId)
    fun streamFailureReason(songId: Long): String? = NeteaseStreamManager.streamFailureReason(songId)
    fun invalidateStreamUrl(songId: Long) = NeteaseStreamManager.invalidateStreamUrl(songId)
    suspend fun streamUrl(context: Context, songId: Long): String? = NeteaseStreamManager.streamUrl(context, songId)
    suspend fun ensureStreamUrlForTrack(trackId: String): Boolean = NeteaseStreamManager.ensureStreamUrlForTrack(trackId)
    suspend fun ensureResumableStreamUrl(songId: Long): Boolean = NeteaseStreamManager.ensureResumableStreamUrl(songId)
    fun refreshStreamUrlBlockingWithTimeout(context: Context, songId: Long, registerCancel: (() -> Unit) -> Unit = {}): String? =
        NeteaseStreamManager.refreshStreamUrlBlockingWithTimeout(context, songId, registerCancel)
    fun invalidateStreamState() = NeteaseStreamManager.invalidateStreamState()
    fun prefetchStreamUrl(trackId: String) = NeteaseStreamManager.prefetchStreamUrl(trackId)
    suspend fun warmStreamForPreload(songId: Long): Boolean = NeteaseStreamManager.warmStreamForPreload(songId)

    // ---- 曲目桥接 / 评论 / 上报 ----
    fun songIdForTrack(trackId: String): Long? = NeteaseTrackBridge.songIdForTrack(trackId)
    internal fun playlistIdForSong(songId: Long): String? = NeteaseTrackBridge.playlistIdForSong(songId)
    internal fun entryTrackId(songId: Long): String = NeteaseTrackBridge.entryTrackId(songId)
    internal fun entryTrack(entry: NeteaseEntryRecord, ensureCover: Boolean = true): LibraryTrack =
        NeteaseTrackBridge.entryTrack(entry, ensureCover)
    internal fun ensureEntriesMaterialized(entries: List<NeteaseEntryRecord>, ensureCover: Boolean = false): List<String> =
        NeteaseTrackBridge.ensureEntriesMaterialized(entries, ensureCover)
    internal fun materializeStreamingTrack(entry: NeteaseEntryRecord, scheduleCover: Boolean = true): LibraryTrack =
        NeteaseTrackBridge.materializeStreamingTrack(entry, scheduleCover)
    internal fun scheduleCover(entry: NeteaseEntryRecord) = NeteaseTrackBridge.scheduleCover(entry)
    internal fun queueCoverUpdate(track: LibraryTrack) = NeteaseTrackBridge.queueCoverUpdate(track)
    fun stageArtistPage(artistId: Long, name: String, coverUrl: String = "") =
        NeteaseTrackBridge.stageArtistPage(artistId, name, coverUrl)
    fun stageAlbumPage(albumId: Long, name: String, coverUrl: String = "") =
        NeteaseTrackBridge.stageAlbumPage(albumId, name, coverUrl)
    fun reportListeningWrite(write: ListeningWrite) = NeteaseTrackBridge.reportListeningWrite(write)
    fun reportPlaybackStart(songId: Long, startLogTimeMs: Long = System.currentTimeMillis(), sourceId: String = "", source: String = "list") =
        NeteaseTrackBridge.reportPlaybackStart(songId, startLogTimeMs, sourceId, source)
    fun reportPlaybackEnd(songId: Long, startLogTimeMs: Long, playedSeconds: Long, endReason: String = "ui", sourceId: String = "", source: String = "list") =
        NeteaseTrackBridge.reportPlaybackEnd(songId, startLogTimeMs, playedSeconds, endReason, sourceId, source)
    suspend fun fetchTrackComments(
        context: Context,
        track: LibraryTrack,
        limit: Int = 20,
        offset: Int = 0,
        beforeTime: Long = 0L,
        knownSongId: Long? = null,
        knownMatchedTitle: String? = null,
    ): Result<TrackCommentsResult> =
        NeteaseTrackBridge.fetchTrackComments(context, track, limit, offset, beforeTime, knownSongId, knownMatchedTitle)

    // ---- 写操作与查询 ----
    fun isNeteaseLiked(songId: Long): Boolean = NeteaseWriteCoordinator.isLiked(songId)
    fun likedPlaylistRemoteId(): String? = NeteaseWriteCoordinator.likedPlaylistRemoteId()
    fun isNeteasePlaylistSaved(playlistId: String): Boolean = NeteaseFeedLoader.isPlaylistSaved(playlistId)
    fun isArtistFollowed(artistId: String): Boolean = NeteaseFeedLoader.isArtistFollowed(artistId)
    fun isAlbumSubscribed(albumId: String): Boolean = NeteaseFeedLoader.isAlbumSubscribed(albumId)
    fun checkAlbumSubscribed(albumId: String, force: Boolean = false) = NeteaseFeedLoader.checkAlbumSubscribed(albumId, force)
    fun refreshLikedIds(force: Boolean = false) = NeteaseWriteCoordinator.refreshLikedIds(force)
    suspend fun setTrackLiked(context: Context, track: LibraryTrack?, songId: Long, liked: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.setTrackLiked(context, track, songId, liked)
    suspend fun createNeteasePlaylist(context: Context, name: String, description: String = "", privacyPrivate: Boolean = false, initialSongs: List<Pair<Long, LibraryTrack?>> = emptyList()): Result<String> =
        NeteaseWriteCoordinator.createPlaylist(context, name, description, privacyPrivate, initialSongs)
    suspend fun updateNeteasePlaylist(context: Context, playlistId: String, name: String, description: String): Result<Unit> =
        NeteaseWriteCoordinator.updatePlaylist(context, playlistId, name, description)
    suspend fun deleteNeteasePlaylist(context: Context, playlistId: String): Result<Unit> =
        NeteaseWriteCoordinator.deletePlaylist(context, playlistId)
    suspend fun manipulateNeteasePlaylistTracks(context: Context, playlistId: String, tracks: List<Pair<Long, LibraryTrack?>>, add: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.manipulatePlaylistTracks(context, playlistId, tracks, add)
    suspend fun setNeteasePlaylistSubscribed(context: Context, playlist: DiscoverPlaylist?, playlistId: String, subscribe: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.setPlaylistSubscribed(context, playlist, playlistId, subscribe)
    suspend fun setArtistFollowed(context: Context, artist: MineArtist?, artistId: String, follow: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.setArtistFollowed(context, artist, artistId, follow)
    suspend fun setAlbumSubscribed(context: Context, album: MineAlbum?, albumId: String, subscribe: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.setAlbumSubscribed(context, album, albumId, subscribe)
    suspend fun reorderNeteasePlaylistTracks(context: Context, playlistId: String, orderedSongIds: List<Long>): Result<Unit> =
        NeteaseWriteCoordinator.reorderPlaylistTracks(context, playlistId, orderedSongIds)
    suspend fun updateNeteasePlaylistPrivacy(context: Context, playlistId: String, privacyPrivate: Boolean): Result<Unit> =
        NeteaseWriteCoordinator.updatePlaylistPrivacy(context, playlistId, privacyPrivate)
    suspend fun fmTrashTrack(context: Context, songId: Long, timeSeconds: Long = 0L): Result<Unit> =
        NeteaseClient.fmTrashTrack(songId, timeSeconds, cookie(context))

    // ---- Feed / 云盘 / 广场 / 搜索 ----
    suspend fun searchOnline(query: String): Result<OnlineSearchResult> = NeteaseFeedLoader.searchOnline(query)
    fun ensureOnlineArtwork(url: String, onReady: (String) -> Unit) = NeteaseFeedLoader.ensureOnlineArtwork(url, onReady)
    fun loadDiscover(force: Boolean = false) = NeteaseFeedLoader.loadDiscover(force)
    fun loadHomeFeed(force: Boolean = false) = NeteaseFeedLoader.loadHomeFeed(force)
    fun loadMine(force: Boolean = false) = NeteaseFeedLoader.loadMine(force)
    fun loadMoreSavedAlbums() = NeteaseFeedLoader.loadMoreSavedAlbums()
    fun loadArtistDetail(artistId: String, initialName: String = "", initialCoverUrl: String = "", force: Boolean = false) =
        NeteaseFeedLoader.loadArtistDetail(artistId, initialName, initialCoverUrl, force)
    fun switchArtistSongsOrder(order: String) = NeteaseFeedLoader.switchArtistSongsOrder(order)
    fun loadMoreArtistSongs() = NeteaseFeedLoader.loadMoreArtistSongs()
    fun loadMoreArtistAlbums() = NeteaseFeedLoader.loadMoreArtistAlbums()
    fun loadPlayRecords(force: Boolean = false) = NeteaseFeedLoader.loadPlayRecords(force)
    fun loadRecommendedPlaylistsPage(force: Boolean = false) = NeteaseFeedLoader.loadRecommendedPlaylistsPage(force)
    fun loadCloudDisk(force: Boolean = false) = NeteaseFeedLoader.loadCloudDisk(force)
    fun loadMoreCloudDisk() = NeteaseFeedLoader.loadMoreCloudDisk()
    suspend fun deleteCloudDiskTracks(context: Context, songIds: List<Long>): Result<Unit> =
        NeteaseFeedLoader.deleteCloudDiskTracks(context, songIds)
    fun openDiscoverSquare(tab: DiscoverSquareTab = DiscoverSquareTab.Playlists, category: String? = null) =
        NeteaseFeedLoader.openDiscoverSquare(tab, category)
    fun selectSquareTab(tab: DiscoverSquareTab) = NeteaseFeedLoader.selectSquareTab(tab)
    fun selectSquareCategory(category: String) = NeteaseFeedLoader.selectSquareCategory(category)
    fun loadMoreSquareTopPlaylists() = NeteaseFeedLoader.loadMoreSquareTopPlaylists()
    fun loadMoreSquareHighQualityPlaylists() = NeteaseFeedLoader.loadMoreSquareHighQualityPlaylists()
    fun loadSquareRankings() = NeteaseFeedLoader.loadSquareRankings()
    fun selectNewAlbumsArea(area: String) = NeteaseFeedLoader.selectNewAlbumsArea(area)
    fun loadMoreSquareNewAlbums() = NeteaseFeedLoader.loadMoreSquareNewAlbums()
    fun loadMoreSquareTopArtists() = NeteaseFeedLoader.loadMoreSquareTopArtists()
    fun loadSearchHot(force: Boolean = false) = NeteaseFeedLoader.loadSearchHot(force)
    fun loadSearchGuess(force: Boolean = false) = NeteaseFeedLoader.loadSearchGuess(force)
    suspend fun fetchSearchSuggestions(keyword: String): List<String> = NeteaseFeedLoader.fetchSearchSuggestions(keyword)
    fun recordSearchHistory(context: Context, keyword: String) = NeteaseFeedLoader.recordSearchHistory(context, keyword)
    fun removeSearchHistory(context: Context, keyword: String) = NeteaseFeedLoader.removeSearchHistory(context, keyword)
    fun clearSearchHistory(context: Context) = NeteaseFeedLoader.clearSearchHistory(context)

    // ---- 模式引擎 ----
    fun setHeartbeatEnabled(enabled: Boolean) = NeteaseModeEngine.setHeartbeatEnabled(enabled)
    fun setRoamEnabled(enabled: Boolean) = NeteaseModeEngine.setRoamEnabled(enabled)
    fun setSimilarEnabled(enabled: Boolean) = NeteaseModeEngine.setSimilarEnabled(enabled)
    suspend fun startRoam(context: Context): Result<List<String>> = NeteaseModeEngine.startRoam(context)
    suspend fun appendRoamNext(context: Context): List<String>? = NeteaseModeEngine.appendRoamNext(context)
    suspend fun prefetchSimilarPreview(context: Context, seedSongId: Long? = null) =
        NeteaseModeEngine.prefetchSimilarPreview(context, seedSongId)
    suspend fun startSimilar(context: Context, seedSongId: Long? = null): Result<List<String>> =
        NeteaseModeEngine.startSimilar(context, seedSongId)
    suspend fun appendSimilarNext(context: Context, currentTrackId: String): List<String>? =
        NeteaseModeEngine.appendSimilarNext(context, currentTrackId)
    suspend fun similarSongs(context: Context, trackId: String): Result<List<LibraryTrack>> =
        NeteaseModeEngine.similarSongs(context, trackId)
    suspend fun prefetchHeartbeatPreview(context: Context, seedSongId: Long? = null) =
        NeteaseModeEngine.prefetchHeartbeatPreview(context, seedSongId)
    suspend fun startHeartbeat(context: Context, seedSongId: Long? = null): Result<String> =
        NeteaseModeEngine.startHeartbeat(context, seedSongId)
    suspend fun appendHeartbeatNext(context: Context, currentTrackId: String, queueHeadTrackId: String?): String? =
        NeteaseModeEngine.appendHeartbeatNext(context, currentTrackId, queueHeadTrackId)

    // ---- 媒体与下载 ----
    fun ensurePlaybackCover(trackId: String) = NeteaseMediaHelper.ensurePlaybackCover(trackId)
    suspend fun playbackCoverInfo(trackId: String): PlaybackCoverInfo = NeteaseMediaHelper.playbackCoverInfo(trackId)
    fun isExplicitlyDownloaded(track: LibraryTrack): Boolean = NeteaseMediaHelper.isExplicitlyDownloaded(track)
    fun downloadedTracks(): List<LibraryTrack> = NeteaseMediaHelper.downloadedTracks()
    fun stageDownloadsPage(name: String) = NeteaseMediaHelper.stageDownloadsPage(name)
    suspend fun deleteDownload(context: Context, trackId: String): Result<Unit> = NeteaseMediaHelper.deleteDownload(context, trackId)
    fun coverUrlForTrack(track: LibraryTrack): String? = NeteaseMediaHelper.coverUrlForTrack(track)
    fun cachedHiResCover(trackId: String): String? = NeteaseMediaHelper.cachedHiResCover(trackId)
    suspend fun ensureHiResCover(trackId: String): String? = NeteaseMediaHelper.ensureHiResCover(trackId)
    fun neteaseAlbumIdForTrack(track: LibraryTrack): Long? = NeteaseMediaHelper.neteaseAlbumIdForTrack(track)
    fun neteaseArtistIdForTrack(track: LibraryTrack): Long? = NeteaseMediaHelper.neteaseArtistIdForTrack(track)
    fun neteaseArtistIdsForTrack(track: LibraryTrack): List<Long> = NeteaseMediaHelper.neteaseArtistIdsForTrack(track)
    suspend fun ensureDownloaded(context: Context, playlistId: String, songId: Long, requireForegroundService: Boolean = true): Result<String> =
        NeteaseMediaHelper.ensureDownloaded(context, playlistId, songId, requireForegroundService)
    suspend fun countPendingDownloads(context: Context, playlistId: String): Int =
        NeteaseMediaHelper.countPendingDownloads(context, playlistId)
    fun startDownloadAll(context: Context, playlistId: String) = NeteaseMediaHelper.startDownloadAll(context, playlistId)
    suspend fun downloadAll(context: Context, playlistId: String): DownloadAllResult = NeteaseMediaHelper.downloadAll(context, playlistId)
    fun cancelDownloadAll(playlistId: String) = NeteaseMediaHelper.cancelDownloadAll(playlistId)
}
