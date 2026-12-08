package com.exodidio.tune.player

import android.media.session.PlaybackState as AndroidMediaPlaybackState
import android.net.Uri
import android.util.Log
import com.exodidio.tune.library.AudioTarget
import com.exodidio.tune.library.resolveAudioTarget
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.netease.NeteaseStreamProxy
import com.exodidio.tune.sync.ensureRemoteAudioFile
import com.exodidio.tune.sync.remoteAudioCached
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** 锁外下载远程文件；下载完成且这一首仍是当前曲目时，回到锁内继续准备。 */
internal fun PlaybackService.scheduleDeferredRemotePlay(url: String) {
    val token = loadToken.get()
    scope.launch {
        val file = ensureRemoteAudioFile(applicationContext, url) {
            loadToken.get() != token
        }
        if (loadToken.get() != token) return@launch
        if (file == null) {
            val currentId = queue.snapshot().currentTrackId ?: return@launch
            val item = playbackRuntime.resolve(currentId) ?: return@launch
            if (resolveAudioTarget(filesDir, item.audioPath) !is AudioTarget.RemoteTarget) return@launch
            settlePausedAfterRemoteFailure(item, "remote library unavailable")
            return@launch
        }
        commandMutex.withLock {
            if (loadToken.get() != token) return@withLock
            val currentId = queue.snapshot().currentTrackId ?: return@withLock
            val item = playbackRuntime.resolve(currentId) ?: return@withLock
            if (resolveAudioTarget(filesDir, item.audioPath) !is AudioTarget.RemoteTarget) return@withLock
            playCurrent()
        }
    }
}

/** 资源库曲目准备失败/被取消：回暂停态，播放键可再次重试。 */
internal fun PlaybackService.settlePausedAfterRemoteFailure(item: PlaybackItem, reason: String) {
    if (queue.snapshot().currentTrackId != item.trackId) return
    Log.w(PlaybackLogTag, "PLAYREMOTEFAIL id=${item.trackId} path=${item.audioPath} reason=$reason")
    preparingStartedAt = null
    closeCurrentDecoderSafely()
    stateStore.state.value = PlaybackState.Paused(item, 0L, 0L)
    publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, 0L, 0L)
    updateNotification()
}

internal suspend fun PlaybackService.prepareDecoderPath(
    decoder: FfmpegDecoder,
    path: String,
    gain: Float,
    hasStaticAnalysis: Boolean = false,
) {
    when (val target = resolveAudioTarget(filesDir, path)) {
        is AudioTarget.FileTarget -> decoder.prepare(target.file, gain, hasStaticAnalysis)
        is AudioTarget.ContentTarget -> {
            val fd = contentResolver.openFileDescriptor(Uri.parse(target.uri), "r")?.detachFd()
                ?: error("Unable to open audio uri")
            decoder.prepareFd(fd, gain, hasStaticAnalysis)
        }
        is AudioTarget.RemoteTarget -> {
            if (!remoteAudioCached(this, target.url)) {
                throw RemoteAudioNotReady(path, target.url)
            }
            val file = ensureRemoteAudioFile(this, target.url) { false }
                ?: error("Unable to read cached remote audio")
            decoder.prepare(File(file), gain, hasStaticAnalysis)
        }
        is AudioTarget.StreamTarget -> {
            val songId = target.url.removePrefix("netease://").toLongOrNull()
                ?: error("Bad streaming target")
            val hasCachedUrl = NeteaseRepository.cachedStreamUrl(songId) != null
            val hasCache = NeteaseRepository.hasCachedStream(songId)
            if (!hasCachedUrl && !hasCache) {
                throw StreamUrlNotReady(songId)
            }
            if (!hasCachedUrl && !NeteaseStreamProxy.isFullyCached(songId)) {
                NeteaseRepository.prefetchStreamUrl("netease:$songId")
            }
            try {
                decoder.prepareStream(NeteaseRepository.openStreamSource(songId), gain, hasStaticAnalysis)
                streamRecovery.notePreviewPlayback(songId)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                Log.w(PlaybackLogTag, "NETSTREAM prepare failed song=$songId: ${error.message}")
                NeteaseStreamProxy.removeSong(songId)
                NeteaseRepository.invalidateStreamUrl(songId)
                Log.d(PlaybackLogTag, "NETSTREAM prepare failed after cleanup, deferring song=$songId")
                throw StreamUrlNotReady(songId)
            }
        }
        null -> error("Empty audio path")
    }
}

internal suspend fun PlaybackService.preloadDecoderPath(
    decoder: FfmpegDecoder,
    path: String,
    gain: Float,
    hasStaticAnalysis: Boolean = false,
    allowStreamCache: Boolean = true,
): Boolean {
    return when (val target = resolveAudioTarget(filesDir, path)) {
        is AudioTarget.FileTarget -> decoder.preload(target.file, gain, hasStaticAnalysis)
        is AudioTarget.ContentTarget -> {
            val fd = contentResolver.openFileDescriptor(Uri.parse(target.uri), "r")?.detachFd()
                ?: error("Unable to open audio uri")
            decoder.preloadFd(fd, gain, hasStaticAnalysis)
        }
        is AudioTarget.RemoteTarget -> {
            val token = loadToken.get()
            val file = ensureRemoteAudioFile(this, target.url) { loadToken.get() != token }
            if (file == null) {
                if (loadToken.get() != token) throw CancellationException("Superseded preload")
                error("Unable to download remote audio")
            }
            decoder.preload(File(file), gain, hasStaticAnalysis)
        }
        is AudioTarget.StreamTarget -> {
            val songId = target.url.removePrefix("netease://").toLongOrNull() ?: return false
            if (NeteaseRepository.isPreviewStream(songId) || !NeteaseStreamProxy.hasWarmedPrefix(songId)) {
                return false
            }
            decoder.preloadStream(
                NeteaseRepository.openStreamSource(songId, allowCache = allowStreamCache),
                gain,
                hasStaticAnalysis,
            )
        }
        null -> error("Empty audio path")
    }
}

/** 后台把下一首远程文件拉到本地缓存；不占命令锁，随时可被新的预取取代。 */
internal fun PlaybackService.prefetchRemoteAudio(item: PlaybackItem) {
    val target = resolveAudioTarget(filesDir, item.audioPath) as? AudioTarget.RemoteTarget ?: return
    prefetchJob?.cancel()
    val token = loadToken.get()
    prefetchJob = scope.launch {
        runCatching {
            val file = ensureRemoteAudioFile(applicationContext, target.url) {
                !isActive || loadToken.get() != token
            }
            if (!file.isNullOrBlank() &&
                isActive &&
                loadToken.get() == token &&
                queue.peekNext() == item.trackId &&
                (stateStore.gaplessPlayback.value || stateStore.crossfadeSeconds.value > 0)
            ) {
                commandMutex.withLock {
                    if (decoder?.isCrossfading() != true &&
                        loadToken.get() == token &&
                        queue.peekNext() == item.trackId
                    ) {
                        preloadNext()
                    }
                }
            }
        }
    }
}

/** 锁外预取在线歌曲直链并预热头部字节，完成后回到锁内触发解码器预加载。 */
internal fun PlaybackService.prefetchStreamAudio(item: PlaybackItem) {
    val target = resolveAudioTarget(filesDir, item.audioPath) as? AudioTarget.StreamTarget ?: return
    val songId = target.url.removePrefix("netease://").toLongOrNull() ?: return
    prefetchJob?.cancel()
    val token = loadToken.get()
    prefetchJob = scope.launch {
        runCatching {
            val warmed = NeteaseRepository.warmStreamForPreload(songId)
            if (warmed &&
                isActive &&
                loadToken.get() == token &&
                queue.peekNext() == item.trackId &&
                (stateStore.gaplessPlayback.value || stateStore.crossfadeSeconds.value > 0)
            ) {
                commandMutex.withLock {
                    if (decoder?.isCrossfading() != true &&
                        loadToken.get() == token &&
                        queue.peekNext() == item.trackId
                    ) {
                        preloadNext()
                    }
                }
            }
        }
    }
}

internal data class ResolvedNormalizationGain(
    val gainDb: Float,
    val hasStaticAnalysis: Boolean,
)

internal suspend fun PlaybackService.normalizationGain(
    item: PlaybackItem,
    nextId: String?,
): ResolvedNormalizationGain {
    val store = syncStore
    val analyses = store.activeAnalyses
    val analysis = store.analysis(item.trackId) ?: item.analysis
    if (analysis == null || !normalizationSettings.enabled) {
        return ResolvedNormalizationGain(0f, analysis != null)
    }
    val next = nextId?.let { playbackRuntime.resolve(it) }
    val continuousAlbum = normalizationSettings.mode == NormalizationMode.Album &&
        item.albumId.isNotEmpty() && item.albumId == next?.albumId
    val albumAnalyses = if (continuousAlbum) {
        store.tracks.first().filter { it.albumId == item.albumId }.mapNotNull { analyses[it.id] }
    } else emptyList()
    val gainDb = normalizationGainDb(normalizationSettings, analysis, albumAnalyses, continuousAlbum)
    return ResolvedNormalizationGain(gainDb, true)
}

internal suspend fun PlaybackService.refreshNormalizationGains() {
    val activeDecoder = decoder ?: return
    activeDecoder.setNormalizationConfig(normalizationSettings)
    val current = when (val value = stateStore.state.value) {
        is PlaybackState.Playing -> value.item
        is PlaybackState.Paused -> value.item
        is PlaybackState.Preparing -> value.item
        else -> null
    } ?: return
    val nextId = queue.peekNext()
    val activeResolved = normalizationGain(current, nextId)
    val preloadedResolved = preloadedItem?.let { normalizationGain(it, queue.peekNext()) }
        ?: ResolvedNormalizationGain(0f, false)
    activeDecoder.setNormalizationGains(
        activeResolved.gainDb,
        activeResolved.hasStaticAnalysis,
        preloadedResolved.gainDb,
        preloadedResolved.hasStaticAnalysis,
    )
}

internal fun PlaybackService.maybeStartCrossfade(): Boolean {
    if (stateStore.sleepTimerState.value.afterCurrentTrack) return false
    val current = stateStore.state.value as? PlaybackState.Playing ?: return false
    val ab = stateStore.abLoopState.value
    if (ab.isActive && ab.trackId == current.item.trackId) return false
    val currentDecoder = decoder ?: return false
    val incoming = preloadedItem ?: return false
    if (currentDecoder.isCrossfading()) return false
    if (shouldPreferGaplessForAlbum(
            gaplessEnabled = stateStore.gaplessPlayback.value,
            current = current.item,
            next = incoming,
            isShuffled = queue.snapshot().shuffle,
        )
    ) return false
    if (!shouldStartCrossfade(
            crossfadeSeconds = stateStore.crossfadeSeconds.value,
            positionMs = currentDecoder.positionMs(),
            durationMs = current.durationMs,
            hasPreloadedNext = preloadedItem != null && currentDecoder.hasPreloaded(),
        )
    ) return false
    val effectiveDurationMs = crossfadeDurationMs(
        crossfadeSeconds = stateStore.crossfadeSeconds.value,
        positionMs = currentDecoder.positionMs(),
        durationMs = current.durationMs,
    )
    currentDecoder.beginCrossfade(effectiveDurationMs)
    if (currentDecoder.isCrossfading()) {
        val nextId = stateStore.nextArtworkCrossfadeId()
        stateStore.artworkCrossfade.value = ArtworkCrossfadeTransition(
            id = nextId,
            fromArtworkPath = current.item.artworkPath,
            toArtworkPath = incoming.artworkPath,
            durationMs = effectiveDurationMs.coerceAtLeast(1L),
        )
    }
    return true
}
