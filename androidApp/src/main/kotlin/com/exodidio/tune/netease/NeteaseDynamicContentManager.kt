package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object NeteaseDynamicContentManager {
    private val _homeStatus = MutableStateFlow("")
    val homeStatus: StateFlow<String> = _homeStatus.asStateFlow()

    fun clearStatus() {
        _homeStatus.value = ""
    }

    suspend fun loadDaily(
        context: Context,
        @Suppress("UNUSED_PARAMETER") force: Boolean = false,
        afresh: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = NeteaseClient.fetchDailyRecommend(NeteaseRepository.cookie(context), afresh = afresh).getOrThrow()
            NeteasePlaylistStore.applyPayload(
                context,
                NeteaseRepository.DAILY_ID,
                payload,
                dynamicKind = "daily",
                addedToPlaylists = false,
            )
            if (afresh) {
                NeteasePlaylistStore.playlistById(NeteaseRepository.DAILY_ID)?.entries?.let { entries ->
                    NeteaseFeedLoader.updateFavoriteRecFromDaily(entries)
                }
            }
            NeteaseRepository.DAILY_ID
        }.onFailure(NeteaseRepository::handleSessionResultError)
    }

    suspend fun refreshDailyRecommend(context: Context): Result<Unit> =
        loadDaily(context, force = true, afresh = true).map { }

    suspend fun loadRadar(
        context: Context,
        @Suppress("UNUSED_PARAMETER") force: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = NeteaseClient.fetchRadar(NeteaseRepository.cookie(context)).getOrThrow()
            NeteasePlaylistStore.applyPayload(
                context,
                NeteaseRepository.RADAR_ID,
                payload.copy(name = "私人雷达"),
                dynamicKind = "radar",
                addedToPlaylists = false,
            )
            NeteaseRepository.RADAR_ID
        }.onFailure(NeteaseRepository::handleSessionResultError)
    }

    suspend fun loadLiked(
        context: Context,
        @Suppress("UNUSED_PARAMETER") force: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val expectedRevision = NeteaseWriteCoordinator.currentRevision()
            val token = NeteaseRepository.cookie(context) ?: error("需要登录网易云")
            val knownId = NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID)
                ?.sourceUrl?.let { NeteaseClient.playlistIdFrom(it) }
            val likedPlaylistId = knownId
                ?: NeteaseClient.fetchLikedPlaylistId(token).getOrThrow()
                ?: error("找不到“我喜欢的音乐”")
            NeteaseWriteCoordinator.updateLikedPlaylistRemoteId(likedPlaylistId)
            val payload = NeteaseClient.fetchPlaylist(likedPlaylistId, token).getOrThrow()
            NeteasePlaylistStore.applyPayload(
                context,
                NeteaseRepository.LIKED_ID,
                payload.copy(name = payload.name.ifBlank { "我喜欢的音乐" }),
                dynamicKind = "liked",
                addedToPlaylists = false,
                awaitCovers = false,
            )
            val loadedEntries = NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID)?.entries.orEmpty()
            if (!NeteaseWriteCoordinator.isLikeListLoaded() ||
                loadedEntries.size >= NeteaseWriteCoordinator.likedSongIds.value.size
            ) {
                NeteaseWriteCoordinator.syncFromLikedPlaylist(
                    loadedEntries,
                    expectedRevision = expectedRevision,
                )
            }
            val resolvedCount = NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID)
                ?.let { maxOf(it.entries.size, it.remoteTrackCount) }
                ?: payload.entries.size
            NeteaseFeedLoader.onPlaylistTrackCountChanged(context, NeteaseRepository.LIKED_ID, likedPlaylistId, resolvedCount)
            NeteasePlaylistStore.persistLiked(context)
            NeteaseRepository.ioScope.launch {
                NeteaseMediaHelper.ensureEntryCovers(context, NeteaseRepository.LIKED_ID)
                NeteasePlaylistStore.persistLiked(context)
            }
            NeteaseRepository.LIKED_ID
        }.onFailure(NeteaseRepository::handleSessionResultError)
    }

    suspend fun probeLiked(context: Context) = withContext(Dispatchers.IO) {
        val token = NeteaseRepository.cookie(context) ?: return@withContext
        val summary = NeteaseClient.fetchLikedPlaylistSummary(token).getOrNull() ?: return@withContext
        NeteaseWriteCoordinator.updateLikedPlaylistRemoteId(summary.id)
        val previous = NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID)
        val record = NeteasePlaylistRecord(
            id = NeteaseRepository.LIKED_ID,
            name = summary.name.ifBlank { "我喜欢的音乐" },
            coverUrl = summary.coverUrl,
            coverPath = NeteasePlaylistStore.downloadPlaylistCover(
                context,
                NeteaseRepository.LIKED_ID.replace(':', '_'),
                summary.coverUrl,
            ) ?: previous?.coverPath,
            importedAt = previous?.importedAt ?: Instant.now().toString(),
            addedToPlaylists = false,
            dynamicKind = "liked",
            sourceUrl = "https://music.163.com/playlist?id=${summary.id}",
            remoteTrackCount = summary.trackCount,
            description = summary.description.ifBlank { previous?.description.orEmpty() },
            fullyHydrated = false,
        )
        NeteasePlaylistStore.updatePlaylists { list -> list.filterNot { it.id == NeteaseRepository.LIKED_ID } + record }
        NeteasePlaylistStore.persistLiked(context)
    }

    suspend fun loadHome(context: Context) = withContext(Dispatchers.IO) {
        if (NeteaseRepository.cookie(context).isNullOrBlank()) {
            _homeStatus.value = ""
            NeteaseRepository.ioScope.launch { NeteaseRepository.loadHomeFeed() }
            return@withContext
        }
        if (NeteaseRepository.playlists.value.any { it.dynamicKind == "rec" }) {
            NeteasePlaylistStore.updatePlaylists { list -> list.filterNot { it.dynamicKind == "rec" } }
        }
        NeteaseRepository.ioScope.launch { NeteaseRepository.loadHomeFeed() }
        val errors = mutableListOf<String>()
        runCatching { loadDaily(context) }.onFailure { errors += "每日推荐: ${it.message}" }
        runCatching { loadRadar(context) }.onFailure { errors += "雷达: ${it.message}" }
        if (NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID) == null) {
            runCatching { probeLiked(context) }.onFailure { errors += "我喜欢的音乐: ${it.message}" }
        }
        _homeStatus.value = errors.joinToString("\n")
        NeteaseRepository.ioScope.launch { NeteaseModeEngine.prefetchHeartbeatPreview(context) }
        NeteaseRepository.ioScope.launch { NeteaseModeEngine.prefetchRoamPreview(context) }
        NeteaseRepository.ioScope.launch { NeteaseModeEngine.prefetchSimilarPreview(context) }
        NeteaseWriteCoordinator.refreshLikedIds(force = false)
        NeteaseRepository.ioScope.launch { NeteasePlaylistStore.refreshRadarSummaries(context) }
        Log.d(
            "NeteaseRepo",
            "home loaded daily=${NeteasePlaylistStore.playlistById(NeteaseRepository.DAILY_ID)?.entries?.size} " +
                "radar=${NeteasePlaylistStore.playlistById(NeteaseRepository.RADAR_ID)?.entries?.size} " +
                "liked=${NeteasePlaylistStore.playlistById(NeteaseRepository.LIKED_ID)?.entries?.size} errors=$errors",
        )
    }

    fun refreshHome() {
        val app = NeteaseRepository.appContext ?: return
        NeteaseRepository.loadHomeFeed(force = true)
        NeteaseRepository.ioScope.launch {
            runCatching { loadDaily(app) }
            runCatching { loadRadar(app) }
            NeteaseModeEngine.prefetchHeartbeatPreview(app, force = true)
            NeteaseModeEngine.prefetchRoamPreview(app, force = true)
            NeteaseModeEngine.prefetchSimilarPreview(app, force = true)
        }
    }
}
