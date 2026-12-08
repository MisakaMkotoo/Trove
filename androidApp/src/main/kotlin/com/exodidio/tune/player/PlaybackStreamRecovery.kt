package com.exodidio.tune.player

import android.media.session.PlaybackState as AndroidMediaPlaybackState
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.exodidio.tune.R
import com.exodidio.tune.library.AudioTarget
import com.exodidio.tune.library.resolveAudioTarget
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.netease.NeteaseStreamProxy
import com.exodidio.tune.sync.metadataObject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

/** 远程音频还没缓存：准备流程要交还给命令锁之外去下载。 */
internal class RemoteAudioNotReady(val path: String, val url: String) : Exception("Remote audio not cached")

/** 流播直链还没取到：准备流程交还给命令锁之外去请求。 */
internal class StreamUrlNotReady(val songId: Long) : Exception("Streaming url not ready")

/** 用户点播放后等直链取回的托管状态；被新指令取代或取回失败时清空。 */
internal class PendingStreamResume(
    val songId: Long,
    val item: PlaybackItem,
    val positionMs: Long,
    val durationMs: Long,
    val token: Int,
)

internal fun resolveSettledStreamFailurePosition(
    positionMs: Long,
    durationMs: Long,
): Long = if (durationMs > 0L) clampSeekPosition(positionMs, durationMs) else positionMs.coerceAtLeast(0L)

internal data class StreamClampSample(val songId: Long, val positionMs: Long)

internal enum class StreamCompletionAction {
    NormalCompletion,
    RecoverFromError,
    RecoverFromCleanPrematureEof,
}

internal fun classifyStreamCompletion(
    isPreview: Boolean,
    positionMs: Long,
    durationMs: Long,
    elapsedSinceStartMs: Long,
    hasUpstreamError: Boolean,
    wasStreamIncomplete: Boolean,
    alreadyRetriedCleanEofAtSamePos: Boolean,
): StreamCompletionAction {
    val endedImmediately = elapsedSinceStartMs < 3_000L
    val atEnd = durationMs > 0L && positionMs >= durationMs - 1_000L
    val networkOrProxyFailed = hasUpstreamError || wasStreamIncomplete
    if (endedImmediately && !atEnd) {
        return if (networkOrProxyFailed || !alreadyRetriedCleanEofAtSamePos) {
            if (networkOrProxyFailed) StreamCompletionAction.RecoverFromError
            else StreamCompletionAction.RecoverFromCleanPrematureEof
        } else {
            StreamCompletionAction.NormalCompletion
        }
    }
    if (networkOrProxyFailed && (durationMs <= 0L || positionMs < durationMs - 500L)) {
        return StreamCompletionAction.RecoverFromError
    }
    val farBeforeEnd = !isPreview && durationMs > 15_000L && positionMs < durationMs - 8_000L
    if (farBeforeEnd && !alreadyRetriedCleanEofAtSamePos) {
        return StreamCompletionAction.RecoverFromCleanPrematureEof
    }
    return StreamCompletionAction.NormalCompletion
}

internal const val SeekBufferingGraceMs = 200L
internal const val BufferingStallTimeoutMs = 14_000L
internal const val BufferingErrorStallTimeoutMs = 2_000L

internal data class BufferingStallAnchor(
    val trackId: String,
    val positionMs: Long,
    val bufferedAheadMs: Long,
    val sinceElapsedMs: Long,
)

internal fun effectiveStreamBufferingState(
    nativeBuffering: Boolean,
    nowElapsedMs: Long,
    seekGraceUntilElapsedMs: Long,
): Boolean {
    if (!nativeBuffering) return false
    return nowElapsedMs >= seekGraceUntilElapsedMs
}

internal fun nextBufferingStallAnchor(
    previous: BufferingStallAnchor?,
    trackId: String,
    positionMs: Long,
    bufferedAheadMs: Long,
    nowElapsedMs: Long,
): BufferingStallAnchor {
    if (previous == null ||
        previous.trackId != trackId ||
        positionMs > previous.positionMs + 50L ||
        bufferedAheadMs >= previous.bufferedAheadMs + 100L
    ) {
        return BufferingStallAnchor(trackId, positionMs, bufferedAheadMs, nowElapsedMs)
    }
    return previous
}

internal fun shouldRecoverStalledBuffering(
    anchor: BufferingStallAnchor,
    nowElapsedMs: Long,
    hasUpstreamError: Boolean,
    wasIncomplete: Boolean,
): Boolean {
    val stalledMs = (nowElapsedMs - anchor.sinceElapsedMs).coerceAtLeast(0L)
    if ((hasUpstreamError || wasIncomplete) && anchor.bufferedAheadMs < 250L && stalledMs >= BufferingErrorStallTimeoutMs) {
        return true
    }
    return stalledMs >= BufferingStallTimeoutMs
}

internal fun streamSongIdOf(item: PlaybackItem): Long? = item.audioPath
    ?.takeIf { it.startsWith("netease://") }
    ?.removePrefix("netease://")
    ?.toLongOrNull()

/**
 * Owns stream completion classification, buffering stall detection, premature-EOF
 * recovery, deferred stream URL resolution, and preview toast notifications.
 */
internal class PlaybackStreamRecovery(
    private val service: PlaybackService,
) {
    // 位置 ticker 在锁外读写这几个字段：用 @Volatile 保证跨线程可见性。
    @Volatile var currentStreamSongId: Long? = null
    var currentStreamStartedAt = 0L
    @Volatile var lastStreamPositionMs = 0L
    @Volatile var lastStreamSongId: Long? = null
    @Volatile var pendingRecoverySeek: Pair<String, Long>? = null
    @Volatile var lastSeekAtMs = 0L
    @Volatile var lastSeekTrackId: String? = null
    @Volatile var seekBufferingGraceUntilMs = 0L
    var bufferingStallAnchor: BufferingStallAnchor? = null
    var pendingStreamResume: PendingStreamResume? = null

    private var lastPreviewToastTrackId: String? = null
    private var recoveryTrackId: String? = null
    private var temporaryRecoveryAttempts = 0
    private var lastRecoveryPositionMs = -1L
    private var cleanEofRetriedTrackId: String? = null
    private var cleanEofRetriedPositionMs = -1L
    private var recoveryJob: Job? = null

    fun onHealthyTick(playing: PlaybackState.Playing) {
        if (!playing.isBuffering && playing.positionMs >= PlaybackService.HealthyPlaybackMs &&
            playing.item.trackId == recoveryTrackId
        ) {
            temporaryRecoveryAttempts = 0
        }
    }

    fun onCommitPrepared(item: PlaybackItem, startPaused: Boolean, positionMs: Long, startTracking: Boolean) {
        pendingRecoverySeek = null
        lastSeekAtMs = 0L
        lastSeekTrackId = null
        seekBufferingGraceUntilMs = 0L
        bufferingStallAnchor = null
        if (!startPaused) {
            currentStreamSongId = streamSongIdOf(item)
            currentStreamStartedAt = SystemClock.elapsedRealtime()
            lastStreamSongId = currentStreamSongId
            lastStreamPositionMs = positionMs
            if (startTracking) {
                if (recoveryTrackId != item.trackId) {
                    recoveryTrackId = item.trackId
                    temporaryRecoveryAttempts = 0
                }
                lastRecoveryPositionMs = -1L
                cleanEofRetriedTrackId = null
                cleanEofRetriedPositionMs = -1L
            }
        }
    }

    fun onNativeTransition(incoming: PlaybackItem, positionMs: Long) {
        currentStreamSongId = streamSongIdOf(incoming)
        currentStreamStartedAt = SystemClock.elapsedRealtime()
        lastStreamSongId = currentStreamSongId
        lastStreamPositionMs = positionMs
        pendingRecoverySeek = null
        lastSeekAtMs = 0L
        lastSeekTrackId = null
        if (recoveryTrackId != incoming.trackId) {
            recoveryTrackId = incoming.trackId
            temporaryRecoveryAttempts = 0
        }
        lastRecoveryPositionMs = -1L
        cleanEofRetriedTrackId = null
        cleanEofRetriedPositionMs = -1L
        currentStreamSongId?.let(::notePreviewPlayback)
    }

    fun onPause() {
        pendingStreamResume = null
        pendingRecoverySeek = null
        seekBufferingGraceUntilMs = 0L
        bufferingStallAnchor = null
    }

    fun onStopOrFail() {
        pendingRecoverySeek = null
        lastSeekAtMs = 0L
        lastSeekTrackId = null
        bufferingStallAnchor = null
        pendingStreamResume = null
        currentStreamSongId = null
    }

    fun onSeekPreparing(item: PlaybackItem, targetPositionMs: Long, resolvedDurationMs: Long) {
        pendingRecoverySeek = item.trackId to targetPositionMs
        lastSeekTrackId = item.trackId
        lastSeekAtMs = SystemClock.elapsedRealtime()
        pendingStreamResume?.takeIf { it.item.trackId == item.trackId }?.let { pending ->
            pendingStreamResume = PendingStreamResume(
                pending.songId,
                pending.item,
                targetPositionMs,
                maxOf(pending.durationMs, resolvedDurationMs),
                pending.token,
            )
        }
    }

    fun onSeekAttempt(item: PlaybackItem, streamId: Long?) {
        lastSeekTrackId = item.trackId
        lastSeekAtMs = SystemClock.elapsedRealtime()
        if (streamId != null) {
            temporaryRecoveryAttempts = 0
            lastRecoveryPositionMs = -1L
            cleanEofRetriedTrackId = null
            cleanEofRetriedPositionMs = -1L
        }
    }

    fun streamAwareDuration(item: PlaybackItem, decoderDurationMs: Long): Long {
        val songId = streamSongIdOf(item)
        val streamDuration = songId?.let { NeteaseRepository.streamDurationMs(it) }?.takeIf { it > 0L }
        if (streamDuration != null) return streamDuration
        if (decoderDurationMs > 0L) return decoderDurationMs
        val metaDurationMs = service.syncStore.trackForPlayback(item.trackId)
            ?.metadataObject()
            ?.get("duration")
            ?.jsonPrimitive
            ?.contentOrNull
            ?.toDoubleOrNull()
            ?.takeIf { it > 0.0 }
            ?.let { (it * 1_000.0).toLong() }
        return metaDurationMs ?: 0L
    }

    /** 歌曲刚结束时在命令锁外机会式读取解码器真实位置；避免被陈旧缓存前缀拉回或误判到结尾。 */
    fun sampleStreamClampIfFinished(): StreamClampSample? {
        if (!service.commandMutex.tryLock()) return null
        return try {
            val current = service.stateStore.state.value as? PlaybackState.Playing ?: return null
            if (service.decoder?.isFinished() != true) return null
            val songId = currentStreamSongId ?: return null
            val duration = current.durationMs.takeIf { it > 0L } ?: service.decoder?.durationMs() ?: 0L
            val pos = maxOf(current.positionMs, service.decoder?.positionMs() ?: 0L)
            StreamClampSample(songId, clampSeekPosition(pos, duration))
        } finally {
            service.commandMutex.unlock()
        }
    }

    /**
     * Handles stream completion classification when decoder reaches EOF.
     * @return true if premature stop/recovery took over; false for normal completion.
     */
    fun handleStreamFinishedLocked(
        current: PlaybackState.Playing,
        clampSample: StreamClampSample?,
    ): Boolean {
        val streamId = currentStreamSongId ?: return false
        val proxy = NeteaseStreamProxy
        val duration = current.durationMs.takeIf { it > 0L } ?: service.decoder?.durationMs() ?: 0L
        val elapsedMs = SystemClock.elapsedRealtime() - maxOf(
            currentStreamStartedAt,
            if (lastSeekTrackId == current.item.trackId) lastSeekAtMs else 0L,
        )
        val raw = clampSample?.takeIf { it.songId == streamId }?.positionMs
            ?: maxOf(
                current.positionMs,
                service.decoder?.positionMs() ?: 0L,
                if (lastStreamSongId == streamId) lastStreamPositionMs else 0L,
            )
        val actualPosMs = clampSeekPosition(raw, duration)
        val hasUpstreamError = proxy.hasRecentUpstreamError(streamId)
        val wasIncomplete = proxy.wasStreamIncomplete(streamId)
        val isPreview = NeteaseRepository.isPreviewStream(streamId)
        val alreadyRetriedCleanEof = cleanEofRetriedTrackId == current.item.trackId &&
            cleanEofRetriedPositionMs >= 0L &&
            abs(actualPosMs - cleanEofRetriedPositionMs) < 3_000L
        val completionAction = classifyStreamCompletion(
            isPreview = isPreview,
            positionMs = actualPosMs,
            durationMs = duration,
            elapsedSinceStartMs = elapsedMs,
            hasUpstreamError = hasUpstreamError,
            wasStreamIncomplete = wasIncomplete,
            alreadyRetriedCleanEofAtSamePos = alreadyRetriedCleanEof,
        )
        if (completionAction == StreamCompletionAction.NormalCompletion) {
            if (elapsedMs < 3_000L) {
                Log.w(PlaybackLogTag, "NETSTREAM ended immediately song=$streamId")
            }
            currentStreamSongId = null
            return false
        }
        Log.w(
            PlaybackLogTag,
            "NETSTREAM premature stop song=$streamId action=$completionAction " +
                "posMs=$actualPosMs duration=$duration err=$hasUpstreamError incomplete=$wasIncomplete",
        )
        if (completionAction == StreamCompletionAction.RecoverFromCleanPrematureEof) {
            cleanEofRetriedTrackId = current.item.trackId
            cleanEofRetriedPositionMs = actualPosMs
            proxy.removeSong(streamId)
            NeteaseRepository.invalidateStreamUrl(streamId)
        } else if (
            temporaryRecoveryAttempts >= 1 ||
            (recoveryTrackId == current.item.trackId &&
                lastRecoveryPositionMs >= 0L &&
                abs(actualPosMs - lastRecoveryPositionMs) < 3_000L)
        ) {
            proxy.removeSong(streamId)
            NeteaseRepository.invalidateStreamUrl(streamId)
        }
        lastRecoveryPositionMs = actualPosMs
        lastStreamPositionMs = actualPosMs
        lastStreamSongId = streamId
        service.decoder?.seekTo(actualPosMs)
        service.decoder?.pause()
        service.stateStore.state.value = PlaybackState.Paused(current.item, actualPosMs, duration)
        service.publishNowPlaying(current.item, AndroidMediaPlaybackState.STATE_PAUSED, actualPosMs, duration)
        service.systemBridge.requestNotificationUpdate()
        currentStreamSongId = null
        val atEnd = duration > 0L && actualPosMs >= duration - 1_000L
        if (!atEnd) scheduleTemporaryStreamRecovery(current.item, actualPosMs, duration)
        return true
    }

    fun handleBufferingTickLocked(playing: PlaybackState.Playing?) {
        val streamId = currentStreamSongId
        if (playing == null || !playing.isBuffering || streamId == null) {
            bufferingStallAnchor = null
            return
        }
        val now = SystemClock.elapsedRealtime()
        val aheadMs = service.decoder?.bufferedAheadMs() ?: 0L
        val anchor = nextBufferingStallAnchor(
            previous = bufferingStallAnchor,
            trackId = playing.item.trackId,
            positionMs = playing.positionMs,
            bufferedAheadMs = aheadMs,
            nowElapsedMs = now,
        )
        bufferingStallAnchor = anchor
        val proxy = NeteaseStreamProxy
        val hasUpstreamError = proxy.hasRecentUpstreamError(streamId)
        val wasIncomplete = proxy.wasStreamIncomplete(streamId)
        if (shouldRecoverStalledBuffering(anchor, now, hasUpstreamError, wasIncomplete)) {
            Log.w(
                PlaybackLogTag,
                "NETSTREAM buffering stall song=$streamId posMs=${playing.positionMs} " +
                    "aheadMs=$aheadMs err=$hasUpstreamError incomplete=$wasIncomplete",
            )
            bufferingStallAnchor = null
            if (hasUpstreamError || wasIncomplete || temporaryRecoveryAttempts >= 1) {
                proxy.removeSong(streamId)
                NeteaseRepository.invalidateStreamUrl(streamId)
            }
            val actualPosMs = clampSeekPosition(playing.positionMs, playing.durationMs)
            lastRecoveryPositionMs = actualPosMs
            lastStreamPositionMs = actualPosMs
            lastStreamSongId = streamId
            service.decoder?.seekTo(actualPosMs)
            service.decoder?.pause()
            service.stateStore.state.value = PlaybackState.Paused(playing.item, actualPosMs, playing.durationMs)
            service.publishNowPlaying(playing.item, AndroidMediaPlaybackState.STATE_PAUSED, actualPosMs, playing.durationMs)
            service.systemBridge.requestNotificationUpdate()
            currentStreamSongId = null
            val atEnd = playing.durationMs > 0L && actualPosMs >= playing.durationMs - 1_000L
            if (!atEnd) scheduleTemporaryStreamRecovery(playing.item, actualPosMs, playing.durationMs)
        }
    }

    /**
     * 在线歌曲的“按播放”：先立刻把按钮切成正在播放，再在锁外重新取直链（过期或被断网
     * 打回过的直链会刷新）。取不到就退回暂停态，用户随时可以再点一次重连。
     */
    fun beginStreamResume(songId: Long, paused: PlaybackState.Paused) {
        val token = service.loadToken.get()
        val item = paused.item
        val effectiveDurationMs = streamAwareDuration(item, paused.durationMs)
        val positionMs = if (effectiveDurationMs > 0L && paused.positionMs >= effectiveDurationMs - 500L) 0L
        else paused.positionMs
        service.closeCurrentDecoderSafely()
        currentStreamSongId = null
        pendingRecoverySeek = null
        if (service.preparingStartedAt?.first != item.trackId) {
            service.preparingStartedAt = item.trackId to SystemClock.elapsedRealtime()
        }
        pendingStreamResume = PendingStreamResume(songId, item, positionMs, effectiveDurationMs, token)
        service.stateStore.state.value = PlaybackState.Preparing(item, resumeIntent = true)
        service.publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, positionMs, effectiveDurationMs)
        val cachedCover = NeteaseStreamProxy.hasCache(songId) &&
            !NeteaseStreamProxy.hasRecentUpstreamError(songId) &&
            !NeteaseStreamProxy.wasStreamIncomplete(songId) &&
            NeteaseStreamProxy.cachedPrefixMs(songId, effectiveDurationMs) > positionMs + 1_000L
        service.scope.launch {
            var ready = cachedCover || (withTimeoutOrNull(PlaybackService.StreamUrlTimeoutMs) {
                NeteaseRepository.ensureResumableStreamUrl(songId)
            } ?: false)
            val latestPending = pendingStreamResume
            if (latestPending?.token != token || service.loadToken.get() != token) return@launch
            val latestTargetPos = latestPending.positionMs
            val latestDurationMs = latestPending.durationMs
            if (!ready &&
                NeteaseRepository.streamFailureReason(songId) == null &&
                NeteaseStreamProxy.hasCache(songId) &&
                NeteaseStreamProxy.cachedPrefixMs(songId, latestDurationMs) > latestTargetPos + 1_000L
            ) {
                ready = true
            }
            service.commandMutex.withLock {
                val activePending = pendingStreamResume
                if (activePending?.token != token || service.loadToken.get() != token) return@withLock
                val resumePos = activePending.positionMs
                val resumeDuration = activePending.durationMs
                pendingStreamResume = null
                if (!ready || service.queue.snapshot().currentTrackId != item.trackId) {
                    settlePausedAfterStreamFailure(item, resumePos, resumeDuration, "reconnect failed")
                    return@withLock
                }
                service.playCurrent(resumePos, prepareIntent = true)
            }
        }
    }

    /** 重连途中再点一次：取消这次尝试，回到暂停态。 */
    fun cancelPendingStreamResume() {
        val pending = pendingStreamResume ?: return
        pendingStreamResume = null
        service.stateStore.state.value = PlaybackState.Paused(pending.item, pending.positionMs, pending.durationMs)
        service.publishNowPlaying(pending.item, AndroidMediaPlaybackState.STATE_PAUSED, pending.positionMs, pending.durationMs)
        service.updateNotification()
    }

    /**
     * 参考 MeiloX 的临时失败恢复：延迟后失效直链、重新取流，再在原位置续播。
     * 只对同一首歌生效，连续失败有上限；切歌后自动作废。
     */
    fun scheduleTemporaryStreamRecovery(
        item: PlaybackItem,
        positionMs: Long,
        durationMsHint: Long = 0L,
    ): Boolean {
        val songId = streamSongIdOf(item) ?: return false
        if (recoveryTrackId != item.trackId) {
            recoveryTrackId = item.trackId
            temporaryRecoveryAttempts = 0
        }
        if (temporaryRecoveryAttempts >= PlaybackService.MaxTemporaryRecoveryAttempts) return false
        temporaryRecoveryAttempts += 1
        val attempt = temporaryRecoveryAttempts
        val token = service.loadToken.get()
        val fallbackDurationMs = streamAwareDuration(item, durationMsHint)
        recoveryJob?.cancel()
        recoveryJob = service.scope.launch {
            delay(PlaybackService.TemporaryRecoveryDelayMs * attempt)
            if (service.loadToken.get() != token) return@launch
            NeteaseRepository.invalidateStreamUrl(songId)
            val ready = withTimeoutOrNull(PlaybackService.StreamUrlTimeoutMs) {
                NeteaseRepository.ensureResumableStreamUrl(songId)
            } ?: false
            if (service.loadToken.get() != token) return@launch
            service.commandMutex.withLock {
                if (service.loadToken.get() != token) return@withLock
                if (service.queue.snapshot().currentTrackId != item.trackId) return@withLock
                val targetPosMs = pendingRecoverySeek?.takeIf { it.first == item.trackId }?.second ?: positionMs
                pendingRecoverySeek = null
                Log.d(PlaybackLogTag, "NETSTREAM retry song=$songId attempt=$attempt pos=$targetPosMs")
                if (!ready) {
                    settlePausedAfterStreamFailure(item, targetPosMs, fallbackDurationMs, "retry failed")
                    return@withLock
                }
                service.playCurrent(targetPosMs, startTracking = false, prepareIntent = true)
            }
        }
        return true
    }

    /**
     * 试听提示挂在播放服务，不依赖全屏播放页：只有小播放条时同样会弹。
     * 同一曲目同一次进入播放只提示一次，暂停/拖动不重复。
     */
    fun notePreviewPlayback(songId: Long) {
        if (!NeteaseRepository.isPreviewStream(songId)) return
        val trackId = "netease:$songId"
        if (lastPreviewToastTrackId == trackId) return
        lastPreviewToastTrackId = trackId
        val seconds = (NeteaseRepository.previewDurationMs(songId) / 1_000L).coerceAtLeast(1L)
        service.mainHandler.post {
            Toast.makeText(
                service.applicationContext,
                service.getString(R.string.netease_preview_toast, seconds),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun settlePausedAfterStreamFailure(
        item: PlaybackItem,
        positionMs: Long,
        durationMs: Long,
        reason: String,
    ) {
        Log.w(PlaybackLogTag, "Stream playback unavailable id=${item.trackId} reason=$reason")
        val stateDurationMs = when (val latest = service.stateStore.state.value) {
            is PlaybackState.Playing -> if (latest.item.trackId == item.trackId) latest.durationMs else 0L
            is PlaybackState.Paused -> if (latest.item.trackId == item.trackId) latest.durationMs else 0L
            else -> 0L
        }
        val resolvedDurationMs = maxOf(
            durationMs,
            stateDurationMs,
            streamAwareDuration(item, 0L),
        )
        val targetPosMs = pendingRecoverySeek?.takeIf { it.first == item.trackId }?.second ?: positionMs
        pendingRecoverySeek = null
        service.preparingStartedAt = null
        service.closeCurrentDecoderSafely()
        currentStreamSongId = null
        pendingStreamResume = null
        val settledMs = resolveSettledStreamFailurePosition(targetPosMs, resolvedDurationMs)
        service.stateStore.state.value = PlaybackState.Paused(item, settledMs, resolvedDurationMs)
        service.publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, settledMs, resolvedDurationMs)
        service.updateNotification()
        if (streamSongIdOf(item) != null && NeteaseRepository.sessionExpired.value) {
            NeteaseRepository.requestReloginPrompt()
        }
    }

    fun scheduleDeferredStreamPlay(
        songId: Long,
        positionMs: Long = 0L,
        prepareIntent: Boolean = false,
        fallbackDurationMs: Long = 0L,
    ) {
        val token = service.loadToken.get()
        service.scope.launch {
            val ready = withTimeoutOrNull(PlaybackService.StreamUrlTimeoutMs) {
                NeteaseRepository.ensureResumableStreamUrl(songId)
            } ?: false
            if (service.loadToken.get() != token) return@launch
            service.commandMutex.withLock {
                if (service.loadToken.get() != token) return@withLock
                if (service.queue.snapshot().currentTrackId != "netease:$songId") return@withLock
                val item = service.playbackRuntime.resolve("netease:$songId") ?: return@withLock
                val targetPosMs = pendingRecoverySeek?.takeIf { it.first == item.trackId }?.second ?: positionMs
                pendingRecoverySeek = null
                if (!ready || resolveAudioTarget(service.filesDir, item.audioPath) !is AudioTarget.StreamTarget) {
                    Log.w(PlaybackLogTag, "NETSTREAM deferred failed song=$songId ready=$ready")
                    settlePausedAfterStreamFailure(item, targetPosMs, fallbackDurationMs, "stream url unavailable")
                    return@withLock
                }
                service.playCurrent(targetPosMs, prepareIntent = prepareIntent)
            }
        }
    }
}
