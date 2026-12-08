package com.exodidio.tune.player

import android.graphics.Bitmap
import android.util.LruCache
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Active [PlaybackService] control hook registered while the service is alive,
 * allowing [PlaybackController] to query/update live audio state without reading static fields.
 */
internal interface PlaybackServiceControlBridge {
    fun syncPositionFromForeground()
    fun updateCassetteScrub(active: Boolean, pitchFactor: Float)
    fun readAudioLevels(outLevels: FloatArray): Boolean
}

/**
 * Process-scoped holder for live playback state, queue snapshots, crossfade/DSP/timer
 * state flows, and service connection bridge — decoupled from [PlaybackService.Companion].
 */
internal class PlaybackStateStore {
    val state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val queueState = MutableStateFlow(PlaybackQueueSnapshot())
    val crossfadeSeconds = MutableStateFlow(CrossfadeDisabledSeconds)
    val blendArtworkDuringCrossfade = MutableStateFlow(true)
    val gaplessPlayback = MutableStateFlow(true)
    val artworkCrossfade = MutableStateFlow<ArtworkCrossfadeTransition?>(null)
    val moodRadioActive = MutableStateFlow(false)
    val playbackSpeed = MutableStateFlow(1f)
    val abLoopState = MutableStateFlow(AbLoopState())
    val sleepTimerState = MutableStateFlow(SleepTimerState())

    private val _isRunning = MutableStateFlow(false)
    val isRunningFlow: StateFlow<Boolean> = _isRunning.asStateFlow()
    val isRunning: Boolean
        get() = _isRunning.value

    @Volatile
    var funFeaturesSettings = FunFeaturesSettings()

    val nowPlayingArtworkCache = LruCache<String, Bitmap>(20)

    private val artworkCrossfadeId = AtomicLong(0L)

    @Volatile
    private var activeBridge: PlaybackServiceControlBridge? = null

    fun attachService(bridge: PlaybackServiceControlBridge) {
        activeBridge = bridge
        _isRunning.value = true
    }

    fun detachService(bridge: PlaybackServiceControlBridge) {
        if (activeBridge === bridge) {
            activeBridge = null
            _isRunning.value = false
        }
    }

    fun nextArtworkCrossfadeId(): Long = artworkCrossfadeId.incrementAndGet()

    fun clearArtworkCrossfade() {
        artworkCrossfade.value = null
    }

    fun hasActiveTrack(): Boolean = when (state.value) {
        is PlaybackState.Playing, is PlaybackState.Paused, is PlaybackState.Preparing -> true
        else -> false
    }

    fun syncPositionNow() {
        activeBridge?.syncPositionFromForeground()
    }

    fun updateCassetteScrub(active: Boolean, pitchFactor: Float) {
        if (active && !funFeaturesSettings.cassetteMode) return
        activeBridge?.updateCassetteScrub(active, pitchFactor)
    }

    fun readAudioLevels(outLevels: FloatArray): Boolean =
        activeBridge?.readAudioLevels(outLevels) == true

    fun resetSessionState() {
        state.value = PlaybackState.Idle
        queueState.value = PlaybackQueueSnapshot()
        artworkCrossfade.value = null
        moodRadioActive.value = false
        playbackSpeed.value = 1f
        abLoopState.value = AbLoopState()
        sleepTimerState.value = SleepTimerState()
    }
}
