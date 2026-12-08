package com.exodidio.tune.player

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.session.MediaSession
import android.media.session.PlaybackState as AndroidMediaPlaybackState
import android.os.Bundle
import android.os.PowerManager
import android.service.quicksettings.TileService
import com.exodidio.tune.netease.NeteaseRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Bridges [PlaybackService] to Android system playback infrastructure:
 * MediaSession, AudioManager focus, noisy audio receiver, WakeLock,
 * notification/widget/tile refreshes, and coalesced session persistence.
 */
internal class PlaybackSystemBridge(
    private val service: PlaybackService,
    private val sessionStore: PlaybackSessionStore,
) {
    private val queuePublishRequests = Channel<PlaybackQueueSnapshot>(Channel.CONFLATED)
    private val sessionSaveRequests = Channel<PlaybackSession?>(Channel.CONFLATED)
    internal val notificationRequests = Channel<Unit>(Channel.CONFLATED)

    private val playbackWakeLock: PowerManager.WakeLock by lazy {
        (service.getSystemService(Service.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tune:playback")
            .apply { setReferenceCounted(false) }
    }

    @Volatile private var lastQueueTracksSignature: Int = Int.MIN_VALUE
    var resumeOnFocusGain = false
    var isDucked = false

    private lateinit var audioManager: AudioManager
    lateinit var mediaSession: MediaSession
        private set
    private lateinit var focusRequest: AudioFocusRequest

    val noisyAudioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (audioBecomingNoisyRequiresPause(intent.action)) {
                service.commandProcessor.dispatch(PlaybackService.ActionPause)
            }
        }
    }

    fun initialize() {
        audioManager = service.getSystemService(AudioManager::class.java)
        service.registerNoisyAudioReceiver()
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                when (audioFocusChangeAction(change)) {
                    AudioFocusChangeAction.Pause -> service.commandProcessor.dispatch(PlaybackService.ActionPause)
                    AudioFocusChangeAction.PauseAndResumeOnGain -> service.commandProcessor.dispatch(
                        PlaybackService.ActionPauseForTransientFocusLoss,
                    )
                    AudioFocusChangeAction.Duck -> service.commandProcessor.dispatch(PlaybackService.ActionDuck)
                    AudioFocusChangeAction.Restore -> service.commandProcessor.dispatch(PlaybackService.ActionRestoreFocus)
                    AudioFocusChangeAction.Ignore -> Unit
                }
            }
            .build()
        mediaSession = MediaSession(service, "TunePlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { service.commandProcessor.dispatch(PlaybackService.ActionResume) }
                override fun onPause() { service.commandProcessor.dispatch(PlaybackService.ActionPause) }
                override fun onSkipToNext() { service.commandProcessor.dispatch(PlaybackService.ActionNext) }
                override fun onSkipToPrevious() { service.commandProcessor.dispatch(PlaybackService.ActionPrevious) }
                override fun onSkipToQueueItem(id: Long) {
                    service.queue.snapshot().activeTrackIds.getOrNull(id.toInt())?.let {
                        service.commandProcessor.dispatch(PlaybackService.ActionSelect, trackIds = listOf(it))
                    }
                }
                override fun onSeekTo(pos: Long) { service.commandProcessor.dispatch(PlaybackService.ActionSeek, positionMs = pos) }
                override fun onStop() { service.commandProcessor.dispatch(PlaybackService.ActionStop) }
                override fun onCustomAction(action: String, extras: Bundle?) {
                    when (action) {
                        PlaybackService.ActionToggleFavorite -> service.toggleCurrentFavoriteAsync()
                        PlaybackService.ActionCycleRepeat -> service.commandProcessor.dispatch(PlaybackService.ActionCycleRepeat)
                    }
                }
            })
            setPlaybackToLocal(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            isActive = false
        }
        AndroidPlaybackSession.publish(mediaSession.sessionToken)

        service.scope.launch {
            for (snapshot in queuePublishRequests) publishQueueSideEffects(snapshot)
        }
        service.scope.launch {
            for (session in sessionSaveRequests) {
                if (session == null) {
                    runCatching { sessionStore.clear() }
                } else {
                    runCatching { sessionStore.save(session) }
                    runCatching { persistQueueTracks(session.queue) }
                }
            }
        }
        service.scope.launch {
            for (ignored in notificationRequests) service.updateNotification()
        }
        service.scope.launch {
            val store = service.syncStore
            combine(
                service.stateStore.state.map { snapshot ->
                    when (snapshot) {
                        is PlaybackState.Playing -> listOf("P", snapshot.item.trackId, snapshot.item.title, snapshot.item.artist, snapshot.item.artworkPath)
                        is PlaybackState.Paused -> listOf("S", snapshot.item.trackId, snapshot.item.title, snapshot.item.artist, snapshot.item.artworkPath)
                        is PlaybackState.Preparing -> listOf("B", snapshot.item.trackId, snapshot.item.title, snapshot.item.artist, snapshot.item.artworkPath)
                        else -> listOf("I")
                    }
                }.distinctUntilChanged(),
                store.favoriteIds,
                store.favoriteOverrides,
                NeteaseRepository.likedSongIds,
            ) { _, _, _, _ -> Unit }
                .collectLatest {
                    service.updateNowPlayingTransportState()
                    notificationRequests.trySend(Unit)
                    runCatching { TuneAppWidgetProvider.pushUpdate(service.applicationContext) }
                    runCatching {
                        TileService.requestListeningState(
                            service.applicationContext,
                            ComponentName(service.applicationContext, PlaybackQuickTileService::class.java),
                        )
                    }
                }
        }
    }

    fun release() {
        runCatching { if (playbackWakeLock.isHeld) playbackWakeLock.release() }
        runCatching { service.unregisterReceiver(noisyAudioReceiver) }
        AndroidPlaybackSession.clear()
        mediaSession.release()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun requestNotificationUpdate() {
        notificationRequests.trySend(Unit)
    }

    fun publishQueueSnapshot(snapshot: PlaybackQueueSnapshot, session: PlaybackSession) {
        queuePublishRequests.trySend(snapshot)
        sessionSaveRequests.trySend(session)
    }

    fun clearSessionPersistence() {
        mediaSession.setQueue(emptyList())
        mediaSession.setPlaybackState(service.androidPlaybackState(AndroidMediaPlaybackState.STATE_NONE, 0L))
        mediaSession.isActive = false
        sessionSaveRequests.trySend(null)
    }

    fun requestAudioFocus(): Boolean =
        audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    fun abandonAudioFocus() {
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    fun duckFocusGain() {
        isDucked = true
        service.decoder?.setFocusGain(PlaybackService.DuckedFocusGain)
    }

    fun restoreFocusGain() {
        isDucked = false
        service.decoder?.setFocusGain(1f)
    }

    fun currentFocusGain(): Float = if (isDucked) PlaybackService.DuckedFocusGain else 1f

    fun syncPlaybackWakeLock() {
        val hold = service.stateStore.state.value is PlaybackState.Playing || service.stateStore.state.value is PlaybackState.Preparing
        runCatching {
            if (hold) {
                playbackWakeLock.acquire(PlaybackService.PlaybackWakeLockTimeoutMs)
            } else if (playbackWakeLock.isHeld) {
                playbackWakeLock.release()
            }
        }
    }

    private fun publishQueueSideEffects(snapshot: PlaybackQueueSnapshot) {
        val store = service.syncStore
        val tracks = store.restoredQueueTracksFlow.value +
            store.playbackOnlyTracksFlow.value.associateBy { it.id } +
            store.tracks.value.associateBy { it.id }
        mediaSession.setQueue(snapshot.activeTrackIds.mapIndexedNotNull { index, trackId ->
            tracks[trackId]?.let { track ->
                MediaSession.QueueItem(
                    MediaDescription.Builder()
                        .setMediaId(track.id)
                        .setTitle(track.title)
                        .setSubtitle(track.artists)
                        .setDescription(track.album)
                        .build(),
                    index.toLong(),
                )
            }
        })
        service.updateNowPlayingTransportState()
    }

    private fun persistQueueTracks(snapshot: PlaybackQueueSnapshot) {
        val ids = snapshot.activeTrackIds
        if (ids.isEmpty()) return
        val signature = ids.joinToString("|").hashCode()
        if (signature == lastQueueTracksSignature) return
        val store = service.syncStore
        val byId = (store.tracks.value + store.playbackOnlyTracksFlow.value).associateBy { it.id }
        val tracks = ids.mapNotNull(byId::get)
        if (tracks.isEmpty()) return
        lastQueueTracksSignature = signature
        PlaybackQueueTracksStore.write(service.applicationContext, tracks)
    }
}
