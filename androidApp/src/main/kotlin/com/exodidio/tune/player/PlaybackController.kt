package com.exodidio.tune.player

import android.content.Context
import android.content.Intent
import android.util.Log
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.LibraryTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val PlayTapDebounceMs = 800L

/**
 * 只保留结构字段的播放状态：位置清零。
 * 5Hz 的位置 tick 不再改变这份状态，避免整棵播放页组合树跟着重组。
 */
internal fun PlaybackState.withoutPosition(): PlaybackState = when (this) {
    is PlaybackState.Playing -> copy(positionMs = 0L)
    is PlaybackState.Paused -> copy(positionMs = 0L)
    else -> this
}

private fun PlaybackState.uiPositionOrNull(): Long? = when (this) {
    is PlaybackState.Playing -> positionMs
    is PlaybackState.Paused -> positionMs
    else -> null
}

/**
 * Android-only command boundary for the UI. Observes [stateStore] rather than
 * reading static [PlaybackService] mutable fields.
 */
internal class PlaybackController(
    private val context: Context,
    private val resolver: PlaybackItemResolver,
    internal val stateStore: PlaybackStateStore = PlaybackStateStore(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val trackLookup: (String) -> LibraryTrack? = { id -> AndroidSyncRuntime.syncStore.trackForPlayback(id) },
) {
    private val preferences by lazy { PlaybackPreferences(context.applicationContext) }
    val state: StateFlow<PlaybackState> get() = stateStore.state
    private val positionScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default)
    /**
     * 高频播放位置，只给进度条/时间/歌词这类叶子订阅。
     * Preparing/Idle 等瞬时状态不发射，保留上一个位置，避免进度条闪回开头。
     */
    val positionMs: StateFlow<Long> = stateStore.state
        .mapNotNull { it.uiPositionOrNull() }
        .distinctUntilChanged()
        .stateIn(
            positionScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
            stateStore.state.value.uiPositionOrNull() ?: 0L,
        )
    val queue: StateFlow<PlaybackQueueSnapshot> get() = stateStore.queueState
    val artworkCrossfade: StateFlow<ArtworkCrossfadeTransition?> get() = stateStore.artworkCrossfade
    val moodRadioActive: StateFlow<Boolean> get() = stateStore.moodRadioActive
    val crossfadeSeconds: Flow<Int> get() = stateStore.crossfadeSeconds
    val playbackSpeed: StateFlow<Float> get() = stateStore.playbackSpeed
    val abLoopState: StateFlow<AbLoopState> get() = stateStore.abLoopState
    val sleepTimerState: StateFlow<SleepTimerState> get() = stateStore.sleepTimerState

    // 连点同一首的防抖：短时间内重复的同一目标直接吞掉；若期间已切到其它歌则立即失效。
    private var lastTapTrackId: String? = null
    private var lastTapAtMs: Long = 0L

    fun close() {
        positionScope.cancel()
    }

    private fun resetTapDebounce() {
        lastTapTrackId = null
        lastTapAtMs = 0L
    }

    private fun currentActiveTrackId(): String? = when (val current = stateStore.state.value) {
        is PlaybackState.Playing -> current.item.trackId
        is PlaybackState.Paused -> current.item.trackId
        is PlaybackState.Preparing -> current.item.trackId
        else -> stateStore.queueState.value.currentTrackId
    }

    private fun shouldDropRepeatedTap(trackId: String): Boolean {
        if (trackId.isBlank()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        val repeated = shouldDropRepeatedPlayTap(
            trackId = trackId,
            lastTapTrackId = lastTapTrackId,
            lastTapAtMs = lastTapAtMs,
            nowElapsedMs = now,
            currentActiveTrackId = currentActiveTrackId(),
            debounceMs = PlayTapDebounceMs,
        )
        lastTapTrackId = trackId
        lastTapAtMs = now
        return repeated
    }

    fun play(request: PlaybackRequest) {
        if (shouldDropRepeatedTap(request.trackIds.getOrNull(request.startIndex).orEmpty())) return
        Log.d(PlaybackLogTag, "Queue play requested size=${request.trackIds.size} startIndex=${request.startIndex} startId=${request.trackIds[request.startIndex]}")
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionPlay)
                .putExtra(PlaybackService.TrackIdsExtra, request.trackIds.toTypedArray())
                .putExtra(PlaybackService.StartIndexExtra, request.startIndex),
        )
    }

    fun pause() {
        if (stateStore.isRunning) startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionPause))
    }

    fun resume() {
        if (stateStore.isRunning || hasActiveTrack()) {
            dispatchPlaybackStart(PlaybackService.intent(context, PlaybackService.ActionResume))
        }
    }

    fun togglePlayPause() {
        if (stateStore.isRunning || hasActiveTrack()) {
            dispatchPlaybackStart(PlaybackService.intent(context, PlaybackService.ActionToggle))
        }
    }

    fun stop() {
        resetTapDebounce()
        if (stateStore.isRunning) startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionStop))
    }

    fun clearQueue() {
        resetTapDebounce()
        if (stateStore.isRunning) startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionClearQueue))
    }

    fun next() {
        resetTapDebounce()
        if (stateStore.isRunning || hasActiveTrack()) {
            dispatchPlaybackStart(PlaybackService.intent(context, PlaybackService.ActionNext))
        }
    }

    fun previous() {
        resetTapDebounce()
        if (stateStore.isRunning || hasActiveTrack()) {
            dispatchPlaybackStart(PlaybackService.intent(context, PlaybackService.ActionPrevious))
        }
    }

    /** 心动模式的首次入队：仍是换队列，但不算用户主动切队列，不触发退出。 */
    fun playHeartbeat(request: PlaybackRequest) {
        resetTapDebounce()
        Log.d(PlaybackLogTag, "Heartbeat play requested size=${request.trackIds.size} startIndex=${request.startIndex}")
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionPlay)
                .putExtra(PlaybackService.TrackIdsExtra, request.trackIds.toTypedArray())
                .putExtra(PlaybackService.StartIndexExtra, request.startIndex)
                .putExtra(PlaybackService.HeartbeatStartExtra, true),
        )
    }

    /** 私人漫游的首次入队：换队列但不触发漫游退出。 */
    fun playRoam(request: PlaybackRequest) {
        resetTapDebounce()
        Log.d(PlaybackLogTag, "Roam play requested size=${request.trackIds.size} startIndex=${request.startIndex}")
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionPlay)
                .putExtra(PlaybackService.TrackIdsExtra, request.trackIds.toTypedArray())
                .putExtra(PlaybackService.StartIndexExtra, request.startIndex)
                .putExtra(PlaybackService.RoamStartExtra, true),
        )
    }

    /** 相似歌曲电台的首次入队：换队列但不触发相似模式退出。 */
    fun playSimilar(request: PlaybackRequest) {
        resetTapDebounce()
        Log.d(PlaybackLogTag, "Similar play requested size=${request.trackIds.size} startIndex=${request.startIndex}")
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionPlay)
                .putExtra(PlaybackService.TrackIdsExtra, request.trackIds.toTypedArray())
                .putExtra(PlaybackService.StartIndexExtra, request.startIndex)
                .putExtra(PlaybackService.SimilarStartExtra, true),
        )
    }

    fun shuffle(request: PlaybackRequest) {
        resetTapDebounce()
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionShuffle)
                .putExtra(PlaybackService.TrackIdsExtra, request.trackIds.toTypedArray())
                .putExtra(PlaybackService.StartIndexExtra, request.startIndex),
        )
    }

    fun setShuffle(enabled: Boolean) = startServiceSafe(
        PlaybackService.intent(context, PlaybackService.ActionSetShuffle).putExtra(PlaybackService.EnabledExtra, enabled),
    )

    fun setRepeatMode(mode: RepeatMode) = startServiceSafe(
        PlaybackService.intent(context, PlaybackService.ActionSetRepeat).putExtra(PlaybackService.RepeatModeExtra, mode.name),
    )

    fun playNext(trackId: String) = playNext(listOf(trackId))
    fun playNext(trackIds: List<String>) {
        resetTapDebounce()
        tracksCommand(PlaybackService.ActionPlayNext, trackIds)
    }
    fun append(trackIds: List<String>) = tracksCommand(PlaybackService.ActionAppend, trackIds)
    fun startMoodRadio(seedTrackId: String) {
        resetTapDebounce()
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionStartMoodRadio).putExtra(PlaybackService.TrackIdExtra, seedTrackId),
        )
    }

    fun selectQueueTrack(trackId: String) {
        if (shouldDropRepeatedTap(trackId)) return
        dispatchPlaybackStart(
            PlaybackService.intent(context, PlaybackService.ActionSelect).putExtra(PlaybackService.TrackIdExtra, trackId),
        )
    }

    fun removeFromQueue(trackId: String) {
        resetTapDebounce()
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionRemove).putExtra(PlaybackService.TrackIdExtra, trackId),
            )
        }
    }

    fun reorderQueue(trackIds: List<String>) {
        resetTapDebounce()
        tracksCommand(PlaybackService.ActionReorder, trackIds)
    }

    fun syncPositionOnForeground() {
        if (stateStore.isRunning) {
            stateStore.syncPositionNow()
        }
    }
    fun seekTo(positionMs: Long) {
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionSeek).putExtra(PlaybackService.PositionMsExtra, positionMs),
            )
        }
    }
    /**
     * A preference edit must not start the media foreground service: when no
     * track is playing it has no notification to promote within Android's
     * foreground-service deadline. A running service observes this DataStore
     * value and resyncs its preload itself.
     */
    fun setCrossfadeSeconds(seconds: Int) {
        val clamped = clampCrossfadeSeconds(seconds)
        scope.launch {
            preferences.setCrossfadeSeconds(clamped)
        }
    }

    fun setBlendArtworkDuringCrossfade(enabled: Boolean) {
        scope.launch {
            preferences.setBlendArtworkDuringCrossfade(enabled)
        }
    }

    fun setGaplessPlayback(enabled: Boolean) {
        scope.launch {
            preferences.setGaplessPlayback(enabled)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = clampPlaybackSpeed(speed)
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionSetSpeed)
                    .putExtra(PlaybackService.SpeedExtra, clamped),
            )
        } else {
            stateStore.playbackSpeed.value = clamped
        }
    }

    fun setCassetteScrub(active: Boolean, normalizedVelocity: Float) {
        stateStore.updateCassetteScrub(
            active = active,
            pitchFactor = computeCassetteScrubPitch(active, normalizedVelocity),
        )
    }

    fun readAudioLevels(outLevels: FloatArray): Boolean = stateStore.readAudioLevels(outLevels)

    fun setAbLoopPointA() {
        if (stateStore.isRunning) {
            startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionSetAbLoopPointA))
        }
    }

    fun setAbLoopPointB() {
        if (stateStore.isRunning) {
            startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionSetAbLoopPointB))
        }
    }

    fun fineTuneAbLoop(isPointA: Boolean, deltaMs: Long) {
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionFineTuneAbLoop)
                    .putExtra(PlaybackService.AbLoopPointIsAExtra, isPointA)
                    .putExtra(PlaybackService.AbLoopDeltaMsExtra, deltaMs),
            )
        }
    }

    fun clearAbLoop() {
        if (stateStore.isRunning) {
            startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionClearAbLoop))
        } else {
            stateStore.abLoopState.value = AbLoopState()
        }
    }

    fun deduplicateQueue(): Int {
        val activeIds = queue.value.activeTrackIds
        if (activeIds.size <= 1) return 0
        val seenKeys = HashSet<String>(activeIds.size)
        var duplicates = 0
        for (id in activeIds) {
            val track = trackLookup(id)
            val key = if (track != null) trackDedupKey(track).ifEmpty { id } else id
            if (!seenKeys.add(key)) duplicates += 1
        }
        if (duplicates > 0) {
            startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionDeduplicateQueue))
        }
        return duplicates
    }

    fun setSleepTimerMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionSetSleepTimer)
                    .putExtra(PlaybackService.SleepTimerMinutesExtra, minutes)
                    .putExtra(PlaybackService.SleepTimerAfterTrackExtra, false),
            )
        }
    }

    fun setSleepTimerAfterCurrentTrack() {
        if (stateStore.isRunning) {
            startServiceSafe(
                PlaybackService.intent(context, PlaybackService.ActionSetSleepTimer)
                    .putExtra(PlaybackService.SleepTimerAfterTrackExtra, true),
            )
        }
    }

    fun cancelSleepTimer() {
        if (stateStore.isRunning) {
            startServiceSafe(PlaybackService.intent(context, PlaybackService.ActionCancelSleepTimer))
        } else {
            stateStore.sleepTimerState.value = SleepTimerState()
        }
    }

    internal suspend fun resolve(trackId: String): PlaybackItem? = resolver.resolve(trackId)

    private fun hasActiveTrack(): Boolean = stateStore.hasActiveTrack()

    private fun dispatchPlaybackStart(intent: Intent) {
        if (stateStore.isRunning) {
            startServiceSafe(intent)
        } else {
            context.startForegroundService(intent)
        }
    }

    private fun startServiceSafe(intent: Intent) {
        runCatching { context.startService(intent) }.onFailure { error ->
            Log.w(PlaybackLogTag, "startService failed action=${intent.action}: ${error.message}")
        }
    }

    private fun tracksCommand(action: String, trackIds: List<String>) = startServiceSafe(
        PlaybackService.intent(context, action).putExtra(PlaybackService.TrackIdsExtra, trackIds.toTypedArray()),
    )
}

internal fun shouldDropRepeatedPlayTap(
    trackId: String,
    lastTapTrackId: String?,
    lastTapAtMs: Long,
    nowElapsedMs: Long,
    currentActiveTrackId: String?,
    debounceMs: Long = PlayTapDebounceMs,
): Boolean {
    if (trackId.isBlank() || lastTapTrackId != trackId) return false
    if (nowElapsedMs - lastTapAtMs >= debounceMs) return false
    return currentActiveTrackId == trackId
}

