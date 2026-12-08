package com.exodidio.tune.netease

import android.content.Context
import com.exodidio.tune.player.AudioQualityRuntime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object NeteaseStreamManager {
    private data class StreamEntry(
        val url: String,
        val expiresAtMs: Long,
        val preview: Boolean,
        val previewDurationMs: Long,
        val durationMs: Long,
    )

    private val streamUrls = ConcurrentHashMap<Long, StreamEntry>()
    private val streamFailures = ConcurrentHashMap<Long, String>()
    private val lastProxyRefreshAt = ConcurrentHashMap<Long, Long>()

    suspend fun openStreamSource(songId: Long, allowCache: Boolean = true): NeteaseStreamByteSource {
        NeteaseStreamProxy.initialize(NeteaseRepository.appContext ?: error("repository not initialized"))
        NeteaseStreamProxy.awaitReady()
        return NeteaseStreamProxy.openByteSource(songId, allowCache)
    }

    fun hasCachedStream(songId: Long): Boolean = NeteaseStreamProxy.hasCache(songId)

    fun cachedStreamUrl(songId: Long): String? =
        streamUrls[songId]?.takeIf { it.expiresAtMs > System.currentTimeMillis() }?.url

    fun isPreviewStream(songId: Long): Boolean = streamUrls[songId]?.preview == true

    fun previewDurationMs(songId: Long): Long = streamUrls[songId]?.previewDurationMs ?: 0L

    fun streamDurationMs(songId: Long): Long = streamUrls[songId]?.durationMs ?: 0L

    fun streamFailureReason(songId: Long): String? = streamFailures[songId]

    fun invalidateStreamUrl(songId: Long) {
        streamUrls.remove(songId)
    }

    suspend fun streamUrl(context: Context, songId: Long): String? = withContext(Dispatchers.IO) {
        cachedStreamUrl(songId)?.let { return@withContext it }
        NeteaseClient.fetchSongStreamLevels(
            songId,
            NeteaseRepository.cookie(context),
            AudioQualityRuntime.streamLevels(context),
        ).getOrNull()?.let { applyStreamResolution(songId, it) }
    }

    suspend fun ensureStreamUrlForTrack(trackId: String): Boolean {
        val songId = NeteaseRepository.songIdForTrack(trackId) ?: return false
        val ctx = NeteaseRepository.appContext ?: return false
        return streamUrl(ctx, songId) != null
    }

    suspend fun ensureResumableStreamUrl(songId: Long): Boolean {
        val ctx = NeteaseRepository.appContext ?: return false
        val reusable = cachedStreamUrl(songId) != null &&
            !NeteaseStreamProxy.hasRecentUpstreamError(songId)
        if (reusable) {
            streamFailures.remove(songId)
            return true
        }
        return refreshStreamUrl(ctx, songId) != null
    }

    /** 代理专用（仅在代理后台线程调用）：限时刷新过期/失效直链，避免同步阻塞主线程或无超时等待；支持被新 seek/cancel 立即打断。 */
    fun refreshStreamUrlBlockingWithTimeout(
        context: Context,
        songId: Long,
        registerCancel: (() -> Unit) -> Unit = {},
    ): String? {
        val now = System.currentTimeMillis()
        val lastAt = lastProxyRefreshAt[songId] ?: 0L
        if (now - lastAt < 1_500L) return cachedStreamUrl(songId)
        val future = CompletableFuture<String?>()
        val cancelledByCaller = AtomicBoolean(false)
        val job = NeteaseRepository.ioScope.launch {
            try {
                future.complete(refreshStreamUrl(context, songId))
            } catch (error: Throwable) {
                future.completeExceptionally(error)
            }
        }
        registerCancel {
            cancelledByCaller.set(true)
            future.cancel(true)
            job.cancel()
        }
        return try {
            val refreshed = future.get(8L, TimeUnit.SECONDS)
            lastProxyRefreshAt[songId] = System.currentTimeMillis()
            refreshed
        } catch (_: Throwable) {
            if (!cancelledByCaller.get()) {
                lastProxyRefreshAt[songId] = System.currentTimeMillis()
            }
            future.cancel(true)
            job.cancel()
            null
        }
    }

    private suspend fun refreshStreamUrl(context: Context, songId: Long): String? =
        withContext(Dispatchers.IO) {
            NeteaseClient.fetchSongStreamLevels(
                songId,
                NeteaseRepository.cookie(context),
                AudioQualityRuntime.streamLevels(context),
            ).getOrNull()?.let { applyStreamResolution(songId, it) }
        }

    private fun applyStreamResolution(
        songId: Long,
        resolution: NeteaseClient.NeteaseStream,
    ): String? = when (resolution) {
        is NeteaseClient.NeteaseStream.Playable -> {
            streamFailures.remove(songId)
            streamUrls[songId] = StreamEntry(
                url = resolution.url,
                expiresAtMs = System.currentTimeMillis() + 10 * 60_000L,
                preview = false,
                previewDurationMs = 0L,
                durationMs = resolution.durationMs,
            )
            NeteaseStreamProxy.setUpstream(
                songId = songId,
                url = resolution.url,
                allowCache = true,
                expectedSizeBytes = resolution.sizeBytes,
                cacheVariant = "${resolution.type}-${resolution.sizeBytes}",
            )
            resolution.url
        }
        is NeteaseClient.NeteaseStream.Preview -> {
            streamFailures.remove(songId)
            streamUrls[songId] = StreamEntry(
                url = resolution.url,
                expiresAtMs = System.currentTimeMillis() + 10 * 60_000L,
                preview = true,
                previewDurationMs = resolution.durationMs,
                durationMs = resolution.durationMs,
            )
            NeteaseStreamProxy.removeSong(songId)
            NeteaseStreamProxy.setUpstream(songId, resolution.url, allowCache = false)
            if (NeteaseRepository.loggedIn.value && !NeteaseRepository.sessionExpired.value) {
                NeteaseRepository.probeSessionAfterSuspiciousFailure()
            }
            resolution.url
        }
        NeteaseClient.NeteaseStream.LoginRequired -> {
            NeteaseRepository.markSessionExpired()
            NeteaseRepository.requestReloginPrompt()
            streamFailures[songId] = "登录已失效，请重新登录"
            null
        }
        is NeteaseClient.NeteaseStream.Unavailable -> {
            streamFailures[songId] = resolution.reason
            if (NeteaseRepository.loggedIn.value) {
                NeteaseRepository.probeSessionAfterSuspiciousFailure()
            }
            null
        }
    }

    fun invalidateStreamState() {
        val songIds = streamUrls.keys.toList()
        streamUrls.clear()
        streamFailures.clear()
        songIds.forEach { NeteaseStreamProxy.removeSong(it) }
        NeteaseStreamProxy.invalidateUpstreams()
    }

    fun prefetchStreamUrl(trackId: String) {
        val songId = NeteaseRepository.songIdForTrack(trackId) ?: return
        val ctx = NeteaseRepository.appContext ?: return
        NeteaseRepository.ioScope.launch {
            runCatching {
                val url = streamUrl(ctx, songId)
                if (!url.isNullOrBlank() && !isPreviewStream(songId)) {
                    NeteaseStreamProxy.warmHeadBytes(songId)
                }
            }
        }
    }

    suspend fun warmStreamForPreload(songId: Long): Boolean {
        val ctx = NeteaseRepository.appContext ?: return false
        if (NeteaseStreamProxy.hasWarmedPrefix(songId)) return true
        val url = cachedStreamUrl(songId) ?: streamUrl(ctx, songId) ?: return false
        if (url.isBlank() || isPreviewStream(songId)) return false
        return NeteaseStreamProxy.warmHeadBytes(songId)
    }
}
