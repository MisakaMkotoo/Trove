package com.exodidio.tune.netease

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal object NeteaseCloudDiskLoader {
    private val _cloudDisk = MutableStateFlow(NeteaseCloudDiskState())
    val cloudDisk: StateFlow<NeteaseCloudDiskState> = _cloudDisk.asStateFlow()
    private var cloudDiskJob: Job? = null
    private var cloudDiskMoreJob: Job? = null

    fun resetOnLogout() {
        cloudDiskJob?.cancel()
        cloudDiskMoreJob?.cancel()
        _cloudDisk.value = NeteaseCloudDiskState()
    }

    fun loadCloudDisk(@Suppress("UNUSED_PARAMETER") force: Boolean = false) {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app)
        if (cookie.isNullOrBlank()) {
            _cloudDisk.value = NeteaseCloudDiskState(error = "请先登录网易云账号")
            return
        }
        if (cloudDiskJob?.isActive == true) return
        cloudDiskMoreJob?.cancel()
        cloudDiskJob = NeteaseRepository.ioScope.launch {
            if (_cloudDisk.value.items.isEmpty()) {
                val cached = NeteaseCloudDiskCache.read(app, NeteaseCloudDiskCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(app)))
                if (cached != null) _cloudDisk.value = cached.toCloudDiskState()
            }
            _cloudDisk.update { it.copy(loading = true, error = null) }
            val res = NeteaseClient.fetchCloudDiskTracks(offset = 0, limit = 100, cookie = cookie)
            res.fold(
                onSuccess = { page ->
                    val tracksById = NeteaseFeedLoader.materializeEntries(page.tracks.map { it.song }).associateBy { it.id }
                    val items = page.tracks.mapNotNull { entry ->
                        val track = tracksById["netease:${entry.song.songId}"] ?: return@mapNotNull null
                        NeteaseCloudDiskItem(
                            songId = entry.song.songId,
                            track = track,
                            fileName = entry.fileName,
                            fileSizeBytes = entry.fileSizeBytes,
                            addTimeMs = entry.addTimeMs,
                        )
                    }
                    _cloudDisk.value = NeteaseCloudDiskState(
                        loading = false,
                        loaded = true,
                        items = items,
                        totalCount = page.count,
                        sizeBytes = page.sizeBytes,
                        maxSizeBytes = page.maxSizeBytes,
                        hasMore = page.hasMore,
                        error = null,
                    )
                    NeteaseCloudDiskCache.write(app, NeteaseCloudDiskCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(app)), _cloudDisk.value.toCloudDiskCache())
                },
                onFailure = { err ->
                    NeteaseRepository.handleSessionResultError(err)
                    _cloudDisk.update {
                        it.copy(loading = false, loaded = true, error = err.message ?: "加载云盘失败")
                    }
                },
            )
        }
    }

    fun loadMoreCloudDisk() {
        val app = NeteaseRepository.appContext ?: return
        val cookie = NeteaseRepository.cookie(app) ?: return
        val cur = _cloudDisk.value
        if (cur.loading || cur.loadingMore || !cur.hasMore || cloudDiskMoreJob?.isActive == true) return
        val offset = cur.items.size
        cloudDiskMoreJob = NeteaseRepository.ioScope.launch {
            _cloudDisk.update { it.copy(loadingMore = true) }
            NeteaseClient.fetchCloudDiskTracks(offset = offset, limit = 100, cookie = cookie).fold(
                onSuccess = { page ->
                    val tracksById = NeteaseFeedLoader.materializeEntries(page.tracks.map { it.song }).associateBy { it.id }
                    val appended = page.tracks.mapNotNull { entry ->
                        val track = tracksById["netease:${entry.song.songId}"] ?: return@mapNotNull null
                        NeteaseCloudDiskItem(
                            songId = entry.song.songId,
                            track = track,
                            fileName = entry.fileName,
                            fileSizeBytes = entry.fileSizeBytes,
                            addTimeMs = entry.addTimeMs,
                        )
                    }
                    _cloudDisk.update { state ->
                        val existingIds = state.items.mapTo(HashSet()) { it.songId }
                        val merged = state.items + appended.filterNot { it.songId in existingIds }
                        state.copy(
                            loadingMore = false,
                            items = merged,
                            totalCount = maxOf(page.count, merged.size),
                            sizeBytes = page.sizeBytes.takeIf { it > 0 } ?: state.sizeBytes,
                            maxSizeBytes = page.maxSizeBytes.takeIf { it > 0 } ?: state.maxSizeBytes,
                            hasMore = page.hasMore && appended.isNotEmpty(),
                        )
                    }
                    NeteaseCloudDiskCache.write(app, NeteaseCloudDiskCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(app)), _cloudDisk.value.toCloudDiskCache())
                },
                onFailure = {
                    _cloudDisk.update { it.copy(loadingMore = false) }
                },
            )
        }
    }

    suspend fun deleteCloudDiskTracks(context: Context, songIds: List<Long>): Result<Unit> {
        val cookie = NeteaseRepository.cookie(context)
        val cleanIds = songIds.distinct()
        if (cleanIds.isEmpty()) return Result.success(Unit)
        return NeteaseClient.deleteCloudTracks(cleanIds, cookie).onSuccess {
            val idSet = cleanIds.toSet()
            _cloudDisk.update { state ->
                val remaining = state.items.filterNot { it.songId in idSet }
                val removedSize = state.items.filter { it.songId in idSet }.sumOf { it.fileSizeBytes }
                state.copy(
                    items = remaining,
                    totalCount = (state.totalCount - cleanIds.size).coerceAtLeast(remaining.size),
                    sizeBytes = (state.sizeBytes - removedSize).coerceAtLeast(0L),
                )
            }
            NeteaseCloudDiskCache.write(context, NeteaseCloudDiskCache.ownerKey(NeteaseCacheIdentity.resolveAccountUid(context)), _cloudDisk.value.toCloudDiskCache())
        }
    }

    private fun CachedCloudDisk.toCloudDiskState(): NeteaseCloudDiskState =
        NeteaseCloudDiskState(
            loading = true,
            loaded = true,
            items = items.map {
                NeteaseCloudDiskItem(
                    songId = it.songId,
                    track = it.track,
                    fileName = it.fileName,
                    fileSizeBytes = it.fileSizeBytes,
                    addTimeMs = it.addTimeMs,
                )
            },
            totalCount = maxOf(totalCount, items.size),
            sizeBytes = sizeBytes,
            maxSizeBytes = maxSizeBytes,
            hasMore = hasMore,
            error = null,
        )

    private fun NeteaseCloudDiskState.toCloudDiskCache(): CachedCloudDisk =
        CachedCloudDisk(
            fetchedAt = System.currentTimeMillis(),
            items = items.map {
                CachedCloudDiskItem(
                    songId = it.songId,
                    track = it.track,
                    fileName = it.fileName,
                    fileSizeBytes = it.fileSizeBytes,
                    addTimeMs = it.addTimeMs,
                )
            },
            totalCount = totalCount,
            sizeBytes = sizeBytes,
            maxSizeBytes = maxSizeBytes,
            hasMore = hasMore,
        )
}
