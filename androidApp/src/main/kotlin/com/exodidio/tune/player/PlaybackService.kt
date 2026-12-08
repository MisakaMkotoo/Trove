package com.exodidio.tune.player

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState as AndroidMediaPlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.exodidio.tune.TuneAppContainer
import com.exodidio.tune.library.AudioTarget
import com.exodidio.tune.library.resolveAudioTarget
import com.exodidio.tune.lyrics.LyricOffsetStore
import com.exodidio.tune.lyrics.LyricsPreferences
import com.exodidio.tune.lyrics.LyricsSettings
import com.exodidio.tune.lyrics.SystemLyricMode
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.netease.NeteaseStreamProxy
import com.exodidio.tune.netease.NeteaseWifiAutoCacheManager
import com.exodidio.tune.sync.AndroidLibrarySyncStore
import com.exodidio.tune.sync.RemoteMusicLibrary
import com.exodidio.tune.sync.remoteAudioCached
import com.exodidio.tune.ui.navigation.PlayerLyricLine
import com.exodidio.tune.ui.navigation.parsePlayerLyricsDocument
import java.util.UUID
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns Android transport; queue semantics are delegated to sharedLogic and cohesive collaborators. */
class PlaybackService : Service(), PlaybackServiceControlBridge {
    internal lateinit var appContainer: TuneAppContainer
        private set
    internal val stateStore: PlaybackStateStore
        get() = appContainer.playbackStateStore
    internal val syncStore: AndroidLibrarySyncStore
        get() = appContainer.syncStore
    internal val playbackRuntime: PlaybackRuntime
        get() = appContainer.playbackRuntime
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val commandMutex = kotlinx.coroutines.sync.Mutex()
    internal val mainHandler = Handler(Looper.getMainLooper())

    internal val radioController = PlaybackRadioController(this)
    internal val streamRecovery = PlaybackStreamRecovery(this)
    internal val commandProcessor = PlaybackCommandProcessor(this)
    internal lateinit var systemBridge: PlaybackSystemBridge
        private set

    internal val loadToken get() = commandProcessor.loadToken
    internal val mediaSession: MediaSession get() = systemBridge.mediaSession
    internal val noisyAudioReceiver: BroadcastReceiver get() = systemBridge.noisyAudioReceiver
    internal val notificationRequests get() = systemBridge.notificationRequests

    private val restored = CompletableDeferred<Unit>()
    private lateinit var restoreJob: Job
    internal val queue = PlaybackQueue()
    @Volatile internal var decoder: FfmpegDecoder? = null
    @Volatile internal var decoderTrackId: String? = null
    internal val decoderAccessLock = ReentrantReadWriteLock()
    private var pauseSpinDownJob: Job? = null
    @Volatile internal var preparingStartedAt: Pair<String, Long>? = null
    internal var preloadedItem: PlaybackItem? = null
    internal var prefetchJob: Job? = null
    internal var prefetchedTrackId: String? = null

    private lateinit var sessionStore: PlaybackSessionStore
    internal lateinit var playbackPreferences: PlaybackPreferences
    private lateinit var equalizerPreferences: EqualizerPreferences
    internal lateinit var normalizationPreferences: NormalizationPreferences
    private lateinit var lyricsPreferences: LyricsPreferences
    internal var lyriconPublisher: LyriconPublisher? = null

    // 系统歌词（媒体通知/独立通知/超级岛）的状态：ticker 与歌词流协程共享，用 @Volatile 保证跨协程可见。
    @Volatile internal var lyricSettings = LyricsSettings()
    @Volatile internal var trackedLyricLines: List<PlayerLyricLine> = emptyList()
    @Volatile internal var trackedNativeLyric: String? = null
    @Volatile internal var trackedLyricTrackId: String? = null
    @Volatile internal var lastLyricLineIndex = -1
    @Volatile internal var lastLyricSurfaceTrackId: String? = null
    @Volatile internal var lastLyricPlaying = false
    @Volatile internal var currentLyricText = ""
    @Volatile internal var currentNextLyricText = ""
    @Volatile internal var currentLyricOffsetMs = 0L
    @Volatile internal var mediaNotificationStyle = MediaNotificationStyle.Default

    private lateinit var listeningTracker: ListeningTracker
    private val listeningWrites = Channel<ListeningWrite>(64)
    private var lastSessionPositionAtMs = 0L
    private var listeningFadeOutgoing: String? = null
    private var listeningFadeStartedAt = 0L
    private var listeningFadeStartedElapsed = 0L
    private var listeningFadeMaxMs = 0L

    internal var normalizationSettings = NormalizationSettings()
    private var equalizerSettings = EqualizerSettings()
    private var preferencesJob: Job? = null
    private var moodRadioJob: Job? = null
    @Volatile internal var isForegroundStarted = false

    internal suspend fun awaitRestored() {
        restored.await()
    }

    override fun onCreate() {
        super.onCreate()
        appContainer = TuneAppContainer.from(applicationContext)
        stateStore.attachService(this)
        LyricOffsetStore.initialize(applicationContext)
        NeteaseWifiAutoCacheManager.initialize(applicationContext)
        listeningTracker = ListeningTracker("local") { UUID.randomUUID().toString() }
        // 写盘协程挂在容器级 scope：Service 销毁时不能把它一起取消，否则最后一条听歌记录会丢。
        appContainer.appScope.launch {
            for (write in listeningWrites) {
                syncStore.recordListening(write)
                NeteaseRepository.reportListeningWrite(write)
            }
        }
        sessionStore = PlaybackSessionStore(applicationContext)
        playbackPreferences = PlaybackPreferences(applicationContext)
        equalizerPreferences = EqualizerPreferences(applicationContext)
        normalizationPreferences = NormalizationPreferences(applicationContext)
        lyricsPreferences = LyricsPreferences(applicationContext)
        systemBridge = PlaybackSystemBridge(this, sessionStore)
        systemBridge.initialize()
        commandProcessor.start()

        moodRadioJob = scope.launch {
            syncStore.libraryAnalysisEnabled.collectLatest { enabled ->
                if (!enabled) commandMutex.withLock { radioController.stopMoodRadio() }
            }
        }
        lyriconPublisher = LyriconPublisher(applicationContext).also { publisher ->
            scope.launch { publisher.start() }
        }
        observeLyricsAndOffsets()
        observePlaybackPreferences()
        observeCoverBackfill()

        restoreJob = scope.launch {
            runCatching { appContainer.awaitServiceCleanup() }
            runCatching { syncStore.awaitLoaded() }
            runCatching { RemoteMusicLibrary.restoreCached(applicationContext) }
            try {
                sessionStore.load()?.let { session ->
                    val saved = session.queue
                    val restoredQueueTracks = PlaybackQueueTracksStore.read(applicationContext)
                    if (restoredQueueTracks.isNotEmpty()) {
                        syncStore.putRestoredQueueTracks(restoredQueueTracks)
                        val streaming = restoredQueueTracks.filter { it.audioPath?.startsWith("netease://") == true }
                        if (streaming.isNotEmpty()) {
                            syncStore.putPlaybackOnlyTracks(streaming)
                        }
                    }
                    val availableTrackIds = playbackRuntime.availableTrackIds(saved.originalTrackIds)
                    commandMutex.withLock {
                        if (availableTrackIds.isEmpty()) {
                            clearRestoredSession()
                            return@withLock
                        }
                        queue.restore(queueForAvailableTracks(saved, availableTrackIds))
                        restoreCurrent(session.positionMs)
                    }
                }
            } catch (error: Throwable) {
                if (error !is CancellationException) {
                    Log.w(PlaybackLogTag, "Unable to restore playback session; clearing it", error)
                    commandMutex.withLock { clearRestoredSession() }
                }
            } finally {
                restored.complete(Unit)
            }
        }

        // 统一 200ms 播放状态驱动循环：仅在 Playing / Preparing / 睡眠倒计时时活跃，Paused / Idle 静止零唤醒。
        scope.launch {
            combine(
                stateStore.state.map { it is PlaybackState.Playing || it is PlaybackState.Preparing },
                stateStore.sleepTimerState.map { it.mode is SleepTimerMode.Countdown },
            ) { activePlayback, countdownActive -> activePlayback || countdownActive }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) {
                        updateLyricSurfaces()
                        syncLyricon()
                        systemBridge.syncPlaybackWakeLock()
                        return@collectLatest
                    }
                    while (true) {
                        delay(200)
                        tickPlaybackPosition()
                        updateLyricSurfaces()
                        syncLyricon()
                        systemBridge.syncPlaybackWakeLock()
                        val clampSample = streamRecovery.sampleStreamClampIfFinished()
                        commandMutex.withLock {
                            tickPlaybackStateMachineLocked(clampSample)
                        }
                    }
                }
        }
    }

    private fun observeLyricsAndOffsets() {
        scope.launch {
            lyricsPreferences.settings.collectLatest { settings ->
                val previous = lyricSettings
                lyricSettings = settings
                if (settings.systemLyricMode == SystemLyricMode.Off && previous.systemLyricMode != SystemLyricMode.Off) {
                    currentLyricText = ""
                    currentNextLyricText = ""
                    systemBridge.requestNotificationUpdate()
                }
                if (!settings.standaloneLyricNotification) cancelStandaloneLyricNotification()
                if (!settings.hyperosSuperIsland) SuperIslandLyrics.stop(applicationContext)
                lastLyricLineIndex = -1
                updateLyricSurfaces()
            }
        }
        scope.launch {
            stateStore.state
                .map { snapshot ->
                    when (snapshot) {
                        is PlaybackState.Playing -> snapshot.item.trackId
                        is PlaybackState.Paused -> snapshot.item.trackId
                        is PlaybackState.Preparing -> snapshot.item.trackId
                        else -> null
                    }
                }
                .distinctUntilChanged()
                .collectLatest { trackId ->
                    trackedLyricTrackId = trackId
                    trackedLyricLines = emptyList()
                    trackedNativeLyric = null
                    lastLyricLineIndex = -1
                    currentLyricOffsetMs = LyricOffsetStore.offsetFor(trackId)
                    if (trackId == null) {
                        clearLyricSurfaces()
                        return@collectLatest
                    }
                    syncStore.providerLyrics(trackId).collect { content ->
                        val lines = content
                            ?.let { parsePlayerLyricsDocument(it).lines }
                            .orEmpty()
                            .filter { it.timestampSeconds != null }
                        trackedLyricLines = lines
                        trackedNativeLyric = buildNativeLyric(lines, currentLyricOffsetMs)
                        lastLyricLineIndex = -1
                        lastLyricSurfaceTrackId = null
                        republishCurrentMetadata()
                        updateLyricSurfaces()
                        syncLyricon()
                    }
                }
        }
        scope.launch {
            LyricOffsetStore.offsets.collect { map ->
                val tid = trackedLyricTrackId
                val nextOffset = if (tid != null) map[tid] ?: 0L else 0L
                if (nextOffset != currentLyricOffsetMs) {
                    currentLyricOffsetMs = nextOffset
                    trackedNativeLyric = buildNativeLyric(trackedLyricLines, nextOffset)
                    lastLyricLineIndex = -1
                    lastLyricSurfaceTrackId = null
                    republishCurrentMetadata()
                    updateLyricSurfaces()
                    syncLyricon()
                }
            }
        }
    }

    private fun observePlaybackPreferences() {
        preferencesJob = scope.launch {
            playbackPreferences.settings.collectLatest { settings ->
                commandMutex.withLock {
                    stateStore.crossfadeSeconds.value = settings.seconds
                    stateStore.blendArtworkDuringCrossfade.value = settings.blendArtworkDuringCrossfade
                    stateStore.gaplessPlayback.value = settings.gaplessPlayback
                    if (!settings.blendArtworkDuringCrossfade) stateStore.clearArtworkCrossfade()
                    if (decoder?.isCrossfading() != true) preloadNext()
                }
            }
        }
        scope.launch {
            playbackPreferences.funFeatures.collectLatest { settings ->
                stateStore.funFeaturesSettings = settings
                commandMutex.withLock {
                    decoder?.setCassetteEnabled(settings.cassetteMode)
                }
            }
        }
        scope.launch {
            playbackPreferences.mediaNotificationStyle.collectLatest { style ->
                if (mediaNotificationStyle != style) {
                    mediaNotificationStyle = style
                    republishCurrentMetadata()
                    systemBridge.requestNotificationUpdate()
                }
            }
        }
        scope.launch {
            equalizerPreferences.settings.collectLatest { settings ->
                commandMutex.withLock {
                    equalizerSettings = settings
                    decoder?.setGlobalDspConfig(equalizerDspConfig(settings))
                }
            }
        }
        scope.launch {
            normalizationPreferences.settings.collectLatest { settings ->
                commandMutex.withLock {
                    normalizationSettings = settings
                    refreshNormalizationGains()
                }
            }
        }
    }

    private fun observeCoverBackfill() {
        scope.launch {
            combine(
                syncStore.playbackOnlyTracksFlow,
                syncStore.tracks,
            ) { _, _ -> Unit }.collectLatest {
                val current = when (val snapshot = stateStore.state.value) {
                    is PlaybackState.Playing -> snapshot.item
                    is PlaybackState.Paused -> snapshot.item
                    is PlaybackState.Preparing -> snapshot.item
                    else -> null
                } ?: return@collectLatest
                val artwork = syncStore.trackForPlayback(current.trackId)?.artworkPath
                    ?: return@collectLatest
                if (artwork == current.artworkPath) return@collectLatest
                commandMutex.withLock {
                    val now = stateStore.state.value
                    val item = when (now) {
                        is PlaybackState.Playing -> now.item
                        is PlaybackState.Paused -> now.item
                        is PlaybackState.Preparing -> now.item
                        else -> null
                    } ?: return@withLock
                    if (item.trackId != current.trackId || item.artworkPath == artwork) return@withLock
                    val updated = item.copy(artworkPath = artwork)
                    stateStore.state.value = when (now) {
                        is PlaybackState.Playing -> now.copy(item = updated)
                        is PlaybackState.Paused -> now.copy(item = updated)
                        is PlaybackState.Preparing -> now.copy(item = updated)
                        else -> now
                    }
                    when (now) {
                        is PlaybackState.Playing -> publishNowPlaying(updated, AndroidMediaPlaybackState.STATE_PLAYING, now.positionMs, now.durationMs)
                        is PlaybackState.Paused -> publishNowPlaying(updated, AndroidMediaPlaybackState.STATE_PAUSED, now.positionMs, now.durationMs)
                        is PlaybackState.Preparing -> publishNowPlaying(updated, AndroidMediaPlaybackState.STATE_BUFFERING, 0L, 0L)
                        else -> Unit
                    }
                    updateNotification()
                }
            }
        }
        scope.launch {
            var requestedTrackId: String? = null
            stateStore.state.collect { snapshot ->
                val item = when (snapshot) {
                    is PlaybackState.Playing -> snapshot.item
                    is PlaybackState.Paused -> snapshot.item
                    is PlaybackState.Preparing -> snapshot.item
                    else -> null
                } ?: return@collect
                if (item.trackId == requestedTrackId) return@collect
                requestedTrackId = item.trackId
                if (item.trackId.startsWith("netease:")) {
                    val hasValidFile = withContext(Dispatchers.IO) {
                        val path = item.artworkPath
                        !path.isNullOrBlank() && java.io.File(path).isFile
                    }
                    if (!hasValidFile) {
                        NeteaseRepository.ensurePlaybackCover(item.trackId)
                    }
                }
            }
        }
    }

    private suspend fun tickPlaybackStateMachineLocked(clampSample: StreamClampSample?) {
        val playing = stateStore.state.value as? PlaybackState.Playing
        if (playing != null && !playing.isBuffering) {
            enqueueListening(
                listeningTracker.tick(
                    playing.positionMs,
                    playing.durationMs,
                    System.currentTimeMillis(),
                    SystemClock.elapsedRealtime(),
                ),
            )
            streamRecovery.onHealthyTick(playing)
        }
        consumeNativeTransition()
        if (listeningFadeOutgoing != null && decoder?.isCrossfading() != true) finishListeningCrossfade()
        if (decoder?.isCrossfading() != true) stateStore.clearArtworkCrossfade()
        if (audioOutputDisconnectRequiresRecovery(decoder?.isOutputDisconnected() == true)) {
            recoverAfterOutputDisconnect()
        } else if (maybeStartCrossfade()) {
            consumeNativeTransition()
        } else if (decoder?.isFinished() == true && stateStore.state.value is PlaybackState.Playing) {
            val current = stateStore.state.value as PlaybackState.Playing
            val ab = stateStore.abLoopState.value
            if (ab.isActive && ab.trackId == current.item.trackId) {
                seekCurrent(ab.pointA!!)
                decoder?.play()
            } else if (stateStore.sleepTimerState.value.afterCurrentTrack) {
                streamRecovery.currentStreamSongId = null
                stateStore.sleepTimerState.value = SleepTimerState()
                stopAtCurrentTrack(PlaybackEndReason.COMPLETED)
                publishQueue()
            } else if (!streamRecovery.handleStreamFinishedLocked(current, clampSample)) {
                enqueueBackgroundLoudnessAnalysis(current.item)
                handleTransition(queue.next(), PlaybackEndReason.COMPLETED)
                publishQueue()
            }
        } else {
            streamRecovery.handleBufferingTickLocked(playing)
        }
        commandProcessor.tickSleepTimerLocked()
        radioController.tickRefills()
        if (canPreloadNext(decoder?.isCrossfading() == true)) preloadNext()
    }

    private fun resolveImmediatePlaybackItem(intent: Intent?): PlaybackItem? {
        when (val current = stateStore.state.value) {
            is PlaybackState.Playing -> return current.item
            is PlaybackState.Paused -> return current.item
            is PlaybackState.Preparing -> return current.item
            else -> Unit
        }
        val action = intent?.action ?: return null
        val targetId = when (action) {
            ActionPlay, ActionShuffle -> {
                val trackIds = intent.getStringArrayExtra(TrackIdsExtra).orEmpty()
                val startIndex = intent.getIntExtra(StartIndexExtra, 0)
                trackIds.getOrNull(startIndex) ?: trackIds.firstOrNull()
            }
            ActionSelect, ActionStartMoodRadio -> intent.getStringExtra(TrackIdExtra)
            else -> queue.snapshot().currentTrackId
        } ?: return null
        val track = syncStore.trackForPlayback(targetId) ?: return null
        return PlaybackItem(
            trackId = track.id,
            title = track.title,
            artist = track.artists,
            audioPath = track.audioPath.orEmpty(),
            artworkPath = track.artworkPath,
            albumId = track.albumId,
            album = track.album,
            trackNumber = track.trackNumber,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action in PlaybackForegroundPromotionActions && !isForegroundStarted) {
            resolveImmediatePlaybackItem(intent)?.let { item ->
                showForeground(item, fromCacheOnly = true)
            }
        }
        if (playbackActionReplacesRestoredQueue(action)) {
            restoreJob.cancel()
            restored.complete(Unit)
        }
        commandProcessor.handleStartCommandIntent(intent)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stateStore.detachService(this)
        commandProcessor.cancelForDestroy()
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        preparingStartedAt = null
        val finalSession = currentSession()
        finishListeningCrossfade()
        enqueueListening(listeningTracker.finish(PlaybackEndReason.STOPPED, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        listeningWrites.close()
        val closingDecoder = decoder
        decoder = null
        appContainer.registerServiceCleanup {
            runCatching { sessionStore.save(finalSession) }
            runCatching { syncStore.flushPendingPersistence() }
            appContainer.decoderLifecycleMutex.withLock {
                runCatching { commandMutex.withLock { closeDecoderSafely(closingDecoder) } }
            }
        }
        preferencesJob?.cancel()
        moodRadioJob?.cancel()
        lyriconPublisher?.destroy()
        lyriconPublisher = null
        systemBridge.release()
        scope.cancel()
        stateStore.clearArtworkCrossfade()
        stateStore.state.value = PlaybackState.Idle
        super.onDestroy()
    }

    internal fun isAlreadyLoadingOrPlaying(trackId: String?): Boolean {
        if (trackId.isNullOrBlank()) return false
        if (queue.snapshot().currentTrackId != trackId) return false
        return stateStore.state.value is PlaybackState.Preparing || stateStore.state.value is PlaybackState.Playing
    }

    internal suspend fun handleTransition(
        transition: QueueTransition,
        previousReason: PlaybackEndReason = PlaybackEndReason.STOPPED,
        preservePlaybackState: Boolean = false,
    ) {
        when (transition) {
            is QueueTransition.Play -> {
                finishListeningCrossfade()
                enqueueListening(listeningTracker.finish(previousReason, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
                publishQueue()
                playCurrent(startPaused = preservePlaybackState && stateStore.state.value is PlaybackState.Paused)
            }
            QueueTransition.StopAtCurrent -> stopAtCurrentTrack(previousReason)
            QueueTransition.Stop -> stopPlayback()
            QueueTransition.Unchanged -> Unit
        }
    }

    internal class PreparedPlayback(
        val item: PlaybackItem,
        val decoder: FfmpegDecoder,
        val positionMs: Long,
        val durationMs: Long,
        val startPaused: Boolean,
    )

    internal suspend fun prepareDecoder(
        item: PlaybackItem,
        startPositionMs: Long,
        startPaused: Boolean,
        dspConfig: GlobalDspConfig,
        focusGain: Float,
        normalizedGain: ResolvedNormalizationGain,
    ): PreparedPlayback {
        appContainer.awaitServiceCleanup()
        val prepared = appContainer.decoderLifecycleMutex.withLock { FfmpegDecoder() }
        try {
            prepared.setGlobalDspConfig(dspConfig)
            prepared.setFocusGain(focusGain)
            prepared.setSpeed(stateStore.playbackSpeed.value)
            prepared.setNormalizationConfig(normalizationSettings)
            prepared.setCassetteEnabled(stateStore.funFeaturesSettings.cassetteMode)
            prepareDecoderPath(prepared, item.audioPath, normalizedGain.gainDb, normalizedGain.hasStaticAnalysis)
            val effectiveDurationMs = streamRecovery.streamAwareDuration(item, prepared.durationMs())
            if (startPositionMs > 0L) prepared.seekTo(clampSeekPosition(startPositionMs, effectiveDurationMs))
            if (!startPaused) {
                val startedAt = preparingStartedAt?.takeIf { it.first == item.trackId }?.second
                val elapsedMs = if (startedAt != null) (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L) else 0L
                if (shouldTriggerRadioCrosstalk(
                        enabled = stateStore.funFeaturesSettings.radioCrosstalk,
                        isStreamingTrack = streamSongIdOf(item) != null,
                        elapsedPrepareMs = elapsedMs,
                        roll = Random.nextFloat(),
                    )
                ) {
                    prepared.triggerRadioCrosstalk(500)
                }
            }
            if (startPaused) prepared.pause() else prepared.play()
            return PreparedPlayback(item, prepared, prepared.positionMs(), effectiveDurationMs, startPaused)
        } catch (error: Throwable) {
            runCatching { prepared.close() }
            throw error
        }
    }

    internal fun commitPrepared(prepared: PreparedPlayback, startTracking: Boolean) {
        val item = prepared.item
        preparingStartedAt = null
        commandProcessor.clearAbLoopIfTrackChanged(item.trackId)
        streamRecovery.onCommitPrepared(item, prepared.startPaused, prepared.positionMs, startTracking)
        val durationMs = streamRecovery.streamAwareDuration(item, prepared.durationMs)
        if (prepared.startPaused) {
            stateStore.state.value = PlaybackState.Paused(item, prepared.positionMs, durationMs)
            publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, prepared.positionMs, durationMs)
        } else {
            val isBuffering = prepared.decoder.isBuffering()
            stateStore.state.value = PlaybackState.Playing(item, prepared.positionMs, durationMs, isBuffering = isBuffering)
            publishNowPlaying(
                item,
                if (isBuffering) AndroidMediaPlaybackState.STATE_BUFFERING else AndroidMediaPlaybackState.STATE_PLAYING,
                prepared.positionMs,
                durationMs,
            )
        }
        decoder = prepared.decoder
        decoderTrackId = item.trackId
        updateNowPlayingTransportState()
        enqueueBackgroundLoudnessAnalysis(item)
        if (!prepared.startPaused && startTracking) {
            enqueueListening(
                listeningTracker.start(item.trackId, prepared.positionMs, System.currentTimeMillis(), SystemClock.elapsedRealtime()),
            )
        }
        if (!prepared.startPaused && !startTracking) {
            listeningTracker.resumeAfterInterruption(SystemClock.elapsedRealtime())
        }
    }

    private fun enqueueBackgroundLoudnessAnalysis(item: PlaybackItem) {
        appContainer.loudnessAnalyzer.enqueue(item) {
            scope.launch {
                commandMutex.withLock {
                    if (decoder != null) refreshNormalizationGains()
                }
            }
        }
    }

    internal fun handleStartFailure(item: PlaybackItem, error: Throwable, startPositionMs: Long, prepareIntent: Boolean) {
        val fallbackDurationMs = streamRecovery.streamAwareDuration(item, 0L)
        if (error is RemoteAudioNotReady) {
            scheduleDeferredRemotePlay(error.url)
            return
        }
        if (error is StreamUrlNotReady) {
            Log.d(PlaybackLogTag, "NETSTREAM not ready song=${error.songId}; deferring")
            streamRecovery.scheduleDeferredStreamPlay(error.songId, startPositionMs, prepareIntent, fallbackDurationMs)
            return
        }
        val songId = streamSongIdOf(item)
        if (songId != null) {
            val terminal = NeteaseRepository.streamFailureReason(songId)
            if (terminal == null && streamRecovery.scheduleTemporaryStreamRecovery(item, startPositionMs, fallbackDurationMs)) {
                Log.w(PlaybackLogTag, "NETSTREAM retry scheduled song=$songId reason=${error.message}")
                return
            }
            streamRecovery.settlePausedAfterStreamFailure(
                item,
                startPositionMs,
                fallbackDurationMs,
                terminal ?: error.message ?: "stream failed",
            )
            return
        }
        fail(item.trackId, error.message ?: "Unable to decode audio")
    }

    internal suspend fun playCurrent(
        startPositionMs: Long = 0L,
        startPaused: Boolean = false,
        startTracking: Boolean = true,
        prepareIntent: Boolean = false,
    ) {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        finishListeningCrossfade()
        stateStore.clearArtworkCrossfade()
        val trackId = queue.snapshot().currentTrackId ?: return stopPlayback()
        Log.d(PlaybackLogTag, "Preparing current queue track id=$trackId")
        val item = playbackRuntime.resolve(trackId) ?: return fail(trackId, "Audio asset is not available")
        Log.d(
            PlaybackLogTag,
            "PLAYPREP id=$trackId path=${item.audioPath} " +
                "target=${runCatching { resolveAudioTarget(filesDir, item.audioPath)?.let { it::class.simpleName } }.getOrNull()}",
        )
        if (preparingStartedAt?.first != trackId) {
            preparingStartedAt = trackId to SystemClock.elapsedRealtime()
        }
        stateStore.state.value = PlaybackState.Preparing(item, resumeIntent = prepareIntent)
        showForeground(item)
        publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, positionMs = startPositionMs, durationMs = 0L)
        if (!systemBridge.requestAudioFocus()) return fail(trackId, "Audio focus was not granted")
        systemBridge.restoreFocusGain()
        try {
            closeCurrentDecoderSafely()
            val prepared = prepareDecoder(
                item,
                startPositionMs,
                startPaused,
                equalizerDspConfig(equalizerSettings),
                systemBridge.currentFocusGain(),
                normalizationGain(item, queue.peekNext()),
            )
            commitPrepared(prepared, startTracking)
            preloadNext()
            showForeground(item)
            Log.d(PlaybackLogTag, "Playback started id=$trackId durationMs=${decoder?.durationMs()}")
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            handleStartFailure(item, error, startPositionMs, prepareIntent)
        }
    }

    internal class SkipSwitch(
        val item: PlaybackItem,
        val startPaused: Boolean,
        val token: Int,
        val dspConfig: GlobalDspConfig,
        val focusGain: Float,
        val normalizedGain: ResolvedNormalizationGain,
    )

    internal suspend fun prepareSkipSwitchLocked(wasPaused: Boolean): SkipSwitch? {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        finishListeningCrossfade()
        enqueueListening(
            listeningTracker.finish(PlaybackEndReason.SKIPPED, System.currentTimeMillis(), SystemClock.elapsedRealtime()),
        )
        val trackId = queue.snapshot().currentTrackId ?: run {
            stopPlayback()
            return null
        }
        val item = playbackRuntime.resolve(trackId) ?: run {
            fail(trackId, "Audio asset is not available")
            return null
        }
        Log.d(
            PlaybackLogTag,
            "PLAYPREP id=$trackId path=${item.audioPath} " +
                "target=${runCatching { resolveAudioTarget(filesDir, item.audioPath)?.let { it::class.simpleName } }.getOrNull()}",
        )
        stateStore.state.value = PlaybackState.Preparing(item)
        publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, positionMs = 0L, durationMs = 0L)
        if (!systemBridge.requestAudioFocus()) {
            fail(trackId, "Audio focus was not granted")
            return null
        }
        systemBridge.restoreFocusGain()
        val token = loadToken.get()
        val dspConfig = equalizerDspConfig(equalizerSettings)
        val focusGain = systemBridge.currentFocusGain()
        val normalizedGain = normalizationGain(item, queue.peekNext())
        closeCurrentDecoderSafely()
        return SkipSwitch(item, wasPaused, token, dspConfig, focusGain, normalizedGain)
    }

    private suspend fun restoreCurrent(savedPositionMs: Long) {
        val trackId = queue.snapshot().currentTrackId ?: return clearRestoredSession()
        val item = playbackRuntime.resolve(trackId) ?: run {
            Log.w(PlaybackLogTag, "Queue restored; current track not resolvable yet: $trackId")
            publishQueue()
            return
        }
        stateStore.state.value = PlaybackState.Paused(item, savedPositionMs.coerceAtLeast(0L), durationMs = 0L)
        val restoredTarget = resolveAudioTarget(filesDir, item.audioPath)
        if (restoredTarget is AudioTarget.StreamTarget) {
            val songId = restoredTarget.url.removePrefix("netease://").toLongOrNull() ?: 0L
            if (NeteaseRepository.cachedStreamUrl(songId) == null && !NeteaseRepository.hasCachedStream(songId)) {
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, savedPositionMs.coerceAtLeast(0L), 0L)
                showForeground(item)
                publishQueue()
                return
            }
        }
        if (restoredTarget is AudioTarget.RemoteTarget && !remoteAudioCached(applicationContext, restoredTarget.url)) {
            publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, savedPositionMs.coerceAtLeast(0L), 0L)
            showForeground(item)
            publishQueue()
            return
        }
        try {
            appContainer.awaitServiceCleanup()
            closeCurrentDecoderSafely()
            decoder = appContainer.decoderLifecycleMutex.withLock { FfmpegDecoder() }.also {
                it.setGlobalDspConfig(equalizerDspConfig(equalizerSettings))
                it.setFocusGain(systemBridge.currentFocusGain())
                it.setSpeed(stateStore.playbackSpeed.value)
                it.setNormalizationConfig(normalizationSettings)
                it.setCassetteEnabled(stateStore.funFeaturesSettings.cassetteMode)
                val norm = normalizationGain(item, queue.peekNext())
                prepareDecoderPath(it, item.audioPath, norm.gainDb, norm.hasStaticAnalysis)
                val positionMs = clampSeekPosition(savedPositionMs, it.durationMs())
                if (positionMs > 0L) it.seekTo(positionMs)
                it.pause()
                decoderTrackId = item.trackId
                stateStore.state.value = PlaybackState.Paused(item, positionMs, it.durationMs())
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, positionMs, it.durationMs())
            }
            enqueueBackgroundLoudnessAnalysis(item)
            preloadNext()
            showForeground(item)
            publishQueue()
            Log.d(PlaybackLogTag, "Restored paused playback id=$trackId positionMs=${decoder?.positionMs()}")
        } catch (error: Throwable) {
            Log.w(PlaybackLogTag, "Unable to restore playback id=$trackId; clearing session", error)
            clearRestoredSession()
        }
    }

    internal fun pauseCurrent() {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        finishListeningCrossfade()
        stateStore.clearArtworkCrossfade()
        streamRecovery.onPause()
        enqueueListening(listeningTracker.pause(System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        val playing = stateStore.state.value as? PlaybackState.Playing
        val activeDecoder = decoder
        if (playing != null && activeDecoder != null && stateStore.funFeaturesSettings.cassetteMode &&
            !playing.isBuffering && !activeDecoder.isFinished()
        ) {
            val positionMs = activeDecoder.positionMs()
            stateStore.state.value = PlaybackState.Paused(playing.item, positionMs, playing.durationMs)
            publishNowPlaying(playing.item, AndroidMediaPlaybackState.STATE_PAUSED, positionMs, playing.durationMs)
            activeDecoder.triggerCassetteSpinDown(220)
            val token = loadToken.get()
            pauseSpinDownJob = scope.launch {
                delay(210L)
                commandMutex.withLock {
                    if (loadToken.get() == token && stateStore.state.value is PlaybackState.Paused && decoder === activeDecoder) {
                        activeDecoder.pause()
                    }
                }
            }
        } else {
            activeDecoder?.pause()
            playing?.let { current ->
                val positionMs = activeDecoder?.positionMs() ?: current.positionMs
                stateStore.state.value = PlaybackState.Paused(current.item, positionMs, current.durationMs)
                publishNowPlaying(current.item, AndroidMediaPlaybackState.STATE_PAUSED, positionMs, current.durationMs)
            }
            (stateStore.state.value as? PlaybackState.Preparing)?.let { current ->
                preparingStartedAt = null
                if (decoderTrackId != null && decoderTrackId != current.item.trackId) {
                    closeCurrentDecoderSafely()
                }
                stateStore.state.value = PlaybackState.Paused(current.item, 0L, 0L)
                publishNowPlaying(current.item, AndroidMediaPlaybackState.STATE_PAUSED, 0L, 0L)
            }
        }
        updateNotification()
    }

    internal fun pauseForTransientFocusLoss() {
        systemBridge.resumeOnFocusGain = stateStore.state.value is PlaybackState.Playing
        systemBridge.restoreFocusGain()
        pauseCurrent()
    }

    internal suspend fun restoreAfterFocusGain() {
        systemBridge.restoreFocusGain()
        if (!systemBridge.resumeOnFocusGain) return
        systemBridge.resumeOnFocusGain = false
        resumeCurrent()
    }

    internal suspend fun resumeCurrent() {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        val paused = stateStore.state.value as? PlaybackState.Paused
        val currentDecoder = decoder
        if (paused != null && shouldRestartQueueOnResume(paused.positionMs, paused.durationMs, currentDecoder != null)) {
            handleTransition(queue.restart())
            return
        }
        val streamSongId = paused?.let { streamSongIdOf(it.item) }
        if (paused != null && streamSongId != null) {
            streamRecovery.beginStreamResume(streamSongId, paused)
            return
        }
        if (paused == null || currentDecoder == null ||
            decoderTrackId != paused.item.trackId ||
            currentDecoder.isOutputDisconnected() || currentDecoder.isFinished()
        ) {
            if (decoderTrackId != paused?.item?.trackId ||
                currentDecoder?.isOutputDisconnected() == true || currentDecoder?.isFinished() == true
            ) {
                closeCurrentDecoderSafely()
            }
            streamRecovery.currentStreamSongId = null
            playCurrent(paused?.positionMs ?: 0L)
            return
        }
        if (!systemBridge.requestAudioFocus()) {
            fail(paused.item.trackId, "Audio focus was not granted")
            return
        }
        systemBridge.restoreFocusGain()
        currentDecoder.cancelCassetteSpinDown()
        currentDecoder.play()
        val positionMs = currentDecoder.positionMs()
        if (listeningTracker.activeTrackId == paused.item.trackId) {
            listeningTracker.resume(System.currentTimeMillis(), SystemClock.elapsedRealtime())
        } else {
            enqueueListening(listeningTracker.start(paused.item.trackId, positionMs, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        }
        stateStore.state.value = PlaybackState.Playing(paused.item, positionMs, paused.durationMs)
        publishNowPlaying(paused.item, AndroidMediaPlaybackState.STATE_PLAYING, positionMs, paused.durationMs)
        updateNotification()
        Log.d(PlaybackLogTag, "Playback resumed id=${paused.item.trackId} positionMs=$positionMs")
    }

    private suspend fun recoverAfterOutputDisconnect() {
        val current = stateStore.state.value as? PlaybackState.Playing ?: return
        val positionMs = decoder?.positionMs() ?: current.positionMs
        listeningTracker.suspendForInterruption(SystemClock.elapsedRealtime())
        closeCurrentDecoderSafely()
        Log.w(PlaybackLogTag, "Audio output changed; recreating stream id=${current.item.trackId} positionMs=$positionMs")
        playCurrent(positionMs, startTracking = false)
    }

    internal fun seekCurrent(requestedPositionMs: Long) {
        val current = stateStore.state.value
        val item: PlaybackItem
        val durationMs: Long
        val playing: Boolean
        when (current) {
            is PlaybackState.Playing -> {
                item = current.item
                durationMs = current.durationMs
                playing = true
            }
            is PlaybackState.Paused -> {
                item = current.item
                durationMs = current.durationMs
                playing = false
            }
            is PlaybackState.Preparing -> {
                val resolvedDuration = streamRecovery.streamAwareDuration(current.item, 0L)
                val targetPositionMs = clampSeekPosition(requestedPositionMs, resolvedDuration)
                streamRecovery.onSeekPreparing(current.item, targetPositionMs, resolvedDuration)
                publishNowPlaying(
                    current.item,
                    AndroidMediaPlaybackState.STATE_BUFFERING,
                    targetPositionMs,
                    resolvedDuration,
                )
                return
            }
            else -> return
        }
        val effectiveDurationMs = streamRecovery.streamAwareDuration(item, durationMs)
        val targetPositionMs = clampSeekPosition(requestedPositionMs, effectiveDurationMs)
        finishListeningCrossfade()
        stateStore.clearArtworkCrossfade()
        val streamId = streamSongIdOf(item)
        streamRecovery.onSeekAttempt(item, streamId)
        val activeDecoder = decoder
        if (activeDecoder == null) {
            if (!playing) {
                streamRecovery.pendingRecoverySeek = item.trackId to targetPositionMs
                stateStore.state.value = PlaybackState.Paused(item, targetPositionMs, effectiveDurationMs)
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, targetPositionMs, effectiveDurationMs)
                updateLyricSurfaces()
                syncLyricon()
            } else if (streamId != null) {
                streamRecovery.pendingRecoverySeek = null
                stateStore.state.value = PlaybackState.Preparing(item, resumeIntent = true)
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, targetPositionMs, effectiveDurationMs)
                streamRecovery.scheduleDeferredStreamPlay(streamId, targetPositionMs, prepareIntent = true, fallbackDurationMs = effectiveDurationMs)
            }
            return
        }
        if (streamId != null && activeDecoder.isFinished()) {
            closeCurrentDecoderSafely()
            streamRecovery.currentStreamSongId = null
            streamRecovery.pendingRecoverySeek = null
            if (playing) {
                stateStore.state.value = PlaybackState.Preparing(item, resumeIntent = true)
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, targetPositionMs, effectiveDurationMs)
                streamRecovery.scheduleDeferredStreamPlay(streamId, targetPositionMs, prepareIntent = true, fallbackDurationMs = effectiveDurationMs)
            } else {
                stateStore.state.value = PlaybackState.Paused(item, targetPositionMs, effectiveDurationMs)
                publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, targetPositionMs, effectiveDurationMs)
                updateLyricSurfaces()
                syncLyricon()
            }
            return
        }
        streamRecovery.pendingRecoverySeek = null
        streamRecovery.bufferingStallAnchor = null
        streamRecovery.seekBufferingGraceUntilMs = if (playing && streamId != null) SystemClock.elapsedRealtime() + SeekBufferingGraceMs else 0L
        activeDecoder.seekTo(targetPositionMs)
        if (playing) {
            stateStore.state.value = PlaybackState.Playing(item, targetPositionMs, effectiveDurationMs, isBuffering = false)
            mediaSession.setPlaybackState(androidPlaybackState(AndroidMediaPlaybackState.STATE_PLAYING, targetPositionMs))
        } else {
            stateStore.state.value = PlaybackState.Paused(item, targetPositionMs, effectiveDurationMs)
            mediaSession.setPlaybackState(androidPlaybackState(AndroidMediaPlaybackState.STATE_PAUSED, targetPositionMs))
            updateLyricSurfaces()
            syncLyricon()
        }
        Log.d(PlaybackLogTag, "Seek requested id=${item.trackId} targetMs=$targetPositionMs playing=$playing")
    }

    internal fun stopPlayback() {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        preparingStartedAt = null
        finishListeningCrossfade()
        enqueueListening(listeningTracker.finish(PlaybackEndReason.STOPPED, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        stateStore.clearArtworkCrossfade()
        streamRecovery.onStopOrFail()
        stateStore.abLoopState.value = AbLoopState()
        decoder?.snapCrossfade()
        closeCurrentDecoderSafely(); preloadedItem = null
        systemBridge.abandonAudioFocus()
        stateStore.state.value = PlaybackState.Idle
        mediaSession.setPlaybackState(androidPlaybackState(AndroidMediaPlaybackState.STATE_STOPPED, 0L))
        mediaSession.isActive = false
        isForegroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    internal fun stopAtCurrentTrack(reason: PlaybackEndReason = PlaybackEndReason.COMPLETED) {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        preparingStartedAt = null
        val current = stateStore.state.value
        val item: PlaybackItem
        val durationMs: Long
        when (current) {
            is PlaybackState.Playing -> {
                item = current.item
                durationMs = current.durationMs
            }
            is PlaybackState.Paused -> {
                item = current.item
                durationMs = current.durationMs
            }
            else -> return stopPlayback()
        }
        enqueueListening(listeningTracker.finish(reason, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        stateStore.clearArtworkCrossfade()
        streamRecovery.onStopOrFail()
        stateStore.abLoopState.value = AbLoopState()
        decoder?.snapCrossfade()
        closeCurrentDecoderSafely()
        systemBridge.abandonAudioFocus()
        val positionMs = stoppedCurrentPosition(reason, durationMs)
        stateStore.state.value = PlaybackState.Paused(item, positionMs, durationMs)
        publishNowPlaying(item, AndroidMediaPlaybackState.STATE_PAUSED, positionMs, durationMs)
        updateNotification()
        Log.d(PlaybackLogTag, "Playback stopped at final queue track id=${item.trackId} positionMs=$positionMs")
    }

    internal fun fail(trackId: String?, reason: String) {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        preparingStartedAt = null
        Log.e(PlaybackLogTag, "Playback failed id=$trackId reason=$reason")
        finishListeningCrossfade()
        enqueueListening(listeningTracker.finish(PlaybackEndReason.STOPPED, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        stateStore.clearArtworkCrossfade()
        streamRecovery.onStopOrFail()
        stateStore.abLoopState.value = AbLoopState()
        closeCurrentDecoderSafely(); preloadedItem = null
        stateStore.state.value = PlaybackState.Failed(trackId, reason)
        mediaSession.setPlaybackState(androidPlaybackState(AndroidMediaPlaybackState.STATE_ERROR, 0L))
        mediaSession.isActive = false
        isForegroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    internal fun closeCurrentDecoderSafely() {
        val closing = decoder
        decoder = null
        decoderTrackId = null
        closeDecoderSafely(closing)
    }

    internal suspend fun restoreStateAfterRejectedSelectLocked() {
        preparingStartedAt = null
        val currentId = queue.snapshot().currentTrackId
        val activeDecoder = decoder
        if (currentId == null) {
            stopPlayback()
            return
        }
        if (activeDecoder != null && decoderTrackId == currentId) {
            val item = playbackRuntime.resolve(currentId)
            if (item != null) {
                val durationMs = streamRecovery.streamAwareDuration(item, activeDecoder.durationMs())
                val positionMs = clampSeekPosition(activeDecoder.positionMs(), durationMs)
                val isBuffering = activeDecoder.isBuffering()
                stateStore.state.value = PlaybackState.Playing(item, positionMs, durationMs, isBuffering = isBuffering)
                publishNowPlaying(
                    item,
                    if (isBuffering) AndroidMediaPlaybackState.STATE_BUFFERING else AndroidMediaPlaybackState.STATE_PLAYING,
                    positionMs,
                    durationMs,
                )
                return
            }
        }
        closeCurrentDecoderSafely()
        playCurrent(startPaused = true, startTracking = false)
    }

    private fun closeDecoderSafely(target: FfmpegDecoder?) {
        if (target == null) return
        val writeLock = decoderAccessLock.writeLock()
        writeLock.lock()
        try {
            target.close()
        } finally {
            writeLock.unlock()
        }
    }

    internal fun triggerActiveSpinDown(durationMs: Int) {
        val readLock = decoderAccessLock.readLock()
        if (!readLock.tryLock()) return
        try {
            decoder?.triggerCassetteSpinDown(durationMs)
        } finally {
            readLock.unlock()
        }
    }

    internal fun publishQueue() {
        val snapshot = queue.snapshot()
        stateStore.queueState.value = snapshot
        systemBridge.publishQueueSnapshot(snapshot, currentSession(snapshot))
    }

    private fun currentSession(snapshot: PlaybackQueueSnapshot = queue.snapshot()): PlaybackSession {
        val positionMs = when (val current = stateStore.state.value) {
            is PlaybackState.Playing -> decoder?.positionMs() ?: current.positionMs
            is PlaybackState.Paused -> decoder?.positionMs() ?: current.positionMs
            else -> 0L
        }
        return PlaybackSession(snapshot, positionMs.coerceAtLeast(0L))
    }

    private suspend fun clearRestoredSession() {
        pauseSpinDownJob?.cancel()
        pauseSpinDownJob = null
        preparingStartedAt = null
        closeCurrentDecoderSafely(); preloadedItem = null
        queue.clear()
        stateStore.queueState.value = queue.snapshot()
        stateStore.state.value = PlaybackState.Idle
        isForegroundStarted = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        systemBridge.clearSessionPersistence()
        sessionStore.clear()
    }

    internal suspend fun preloadNext() {
        val currentDecoder = decoder ?: return
        if (stateStore.sleepTimerState.value.afterCurrentTrack) {
            currentDecoder.clearPreloaded()
            preloadedItem = null
            return
        }
        val shouldPreload = stateStore.gaplessPlayback.value || stateStore.crossfadeSeconds.value > 0
        val nextId = queue.peekNext()
        if (!shouldPreload) {
            currentDecoder.clearPreloaded()
            preloadedItem = null
            return
        }
        if (nextId == preloadedItem?.trackId && currentDecoder.hasPreloaded()) return
        currentDecoder.clearPreloaded()
        currentDecoder.setSpeed(stateStore.playbackSpeed.value)
        val item = nextId?.let { id -> playbackRuntime.resolve(id) }
        if (item == null) {
            preloadedItem = null
            return
        }
        val target = resolveAudioTarget(filesDir, item.audioPath)
        if (target is AudioTarget.StreamTarget) {
            val songId = target.url.removePrefix("netease://").toLongOrNull()
            val canPreloadNow = songId != null &&
                !NeteaseRepository.isPreviewStream(songId) &&
                NeteaseStreamProxy.hasWarmedPrefix(songId) &&
                (NeteaseRepository.cachedStreamUrl(songId) != null || NeteaseRepository.hasCachedStream(songId))
            if (!canPreloadNow) {
                preloadedItem = null
                if (prefetchedTrackId == item.trackId && prefetchJob?.isActive == true) return
                prefetchedTrackId = item.trackId
                prefetchStreamAudio(item)
                return
            }
        }
        if (target is AudioTarget.RemoteTarget) {
            if (!remoteAudioCached(applicationContext, target.url)) {
                preloadedItem = null
                if (prefetchedTrackId == item.trackId && prefetchJob?.isActive == true) return
                prefetchedTrackId = item.trackId
                prefetchRemoteAudio(item)
                return
            }
        }
        preloadedItem = item
        val duplicateOfCurrent = nextId != null && nextId == queue.snapshot().currentTrackId
        val norm = normalizationGain(item, queue.peekNext())
        runCatching {
            preloadDecoderPath(
                currentDecoder,
                item.audioPath,
                norm.gainDb,
                norm.hasStaticAnalysis,
                allowStreamCache = !duplicateOfCurrent,
            )
        }
            .onSuccess { loaded -> if (!loaded) preloadedItem = null }
            .onFailure { error ->
                Log.w(PlaybackLogTag, "Unable to preload next id=${item.trackId}", error)
                preloadedItem = null
            }
    }

    internal suspend fun consumeNativeTransition() {
        val transition = decoder?.consumeTransition() ?: return
        val incoming = preloadedItem
        if (incoming == null) {
            Log.w(PlaybackLogTag, "Native transition $transition without preloaded item; queue not advanced")
            return
        }
        val previousItem = (stateStore.state.value as? PlaybackState.Playing)?.item
        val queueTransition = queue.next()
        if (queueTransition !is QueueTransition.Play || queueTransition.trackId != incoming.trackId) {
            fail(incoming.trackId, "Native transition no longer matches the playback queue")
            return
        }
        preloadedItem = null
        commandProcessor.clearAbLoopIfTrackChanged(incoming.trackId)
        val currentDecoder = decoder ?: return
        val positionMs = currentDecoder.positionMs()
        val durationMs = streamRecovery.streamAwareDuration(incoming, currentDecoder.durationMs())
        if (transition == NativeTransition.CrossfadeStarted) {
            listeningFadeOutgoing = previousItem?.trackId
            listeningFadeStartedAt = System.currentTimeMillis()
            listeningFadeStartedElapsed = SystemClock.elapsedRealtime()
            listeningFadeMaxMs = stateStore.artworkCrossfade.value?.durationMs ?: 0L
        }
        streamRecovery.onNativeTransition(incoming, positionMs)

        decoderTrackId = incoming.trackId
        stateStore.state.value = PlaybackState.Playing(incoming, positionMs, durationMs)
        enqueueListening(listeningTracker.finish(PlaybackEndReason.COMPLETED, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        enqueueListening(listeningTracker.start(incoming.trackId, positionMs, System.currentTimeMillis(), SystemClock.elapsedRealtime()))
        publishNowPlaying(incoming, AndroidMediaPlaybackState.STATE_PLAYING, positionMs, durationMs)
        updateNowPlayingTransportState()
        showForeground(incoming)
        previousItem?.let { enqueueBackgroundLoudnessAnalysis(it) }
        enqueueBackgroundLoudnessAnalysis(incoming)
        if (canPreloadNext(currentDecoder.isCrossfading())) preloadNext()
        publishQueue()
        Log.d(PlaybackLogTag, "Consumed native transition=$transition id=${incoming.trackId}")
    }

    private fun tickPlaybackPosition() {
        if (!commandMutex.tryLock()) return
        try {
            tickPlaybackPositionLocked(forceSessionUpdate = false, allowSideEffects = true)
        } finally {
            commandMutex.unlock()
        }
    }

    private fun tickPlaybackPositionLocked(
        forceSessionUpdate: Boolean,
        allowSideEffects: Boolean,
    ) {
        val current = stateStore.state.value as? PlaybackState.Playing ?: return
        val activeDecoder = decoder ?: return
        val positionMs = clampSeekPosition(activeDecoder.positionMs(), current.durationMs)
        if (allowSideEffects) {
            val ab = stateStore.abLoopState.value
            if (ab.isActive && ab.trackId == current.item.trackId && positionMs >= ab.pointB!!) {
                seekCurrent(ab.pointA!!)
                return
            }
        }
        val now = SystemClock.elapsedRealtime()
        val nativeBuffering = activeDecoder.isBuffering()
        if (!nativeBuffering) streamRecovery.seekBufferingGraceUntilMs = 0L
        val isBuffering = effectiveStreamBufferingState(nativeBuffering, now, streamRecovery.seekBufferingGraceUntilMs)
        if (streamRecovery.currentStreamSongId != null) streamRecovery.lastStreamPositionMs = positionMs
        if (positionMs != current.positionMs || isBuffering != current.isBuffering) {
            stateStore.state.update { latest ->
                if (latest is PlaybackState.Playing &&
                    latest.item.trackId == current.item.trackId &&
                    latest.positionMs == current.positionMs &&
                    latest.isBuffering == current.isBuffering
                ) {
                    latest.copy(positionMs = positionMs, isBuffering = isBuffering)
                } else {
                    latest
                }
            }
        }
        if (!allowSideEffects) return
        val bufferingChanged = isBuffering != current.isBuffering
        if (!forceSessionUpdate && !bufferingChanged && now - lastSessionPositionAtMs < 1_000L) return
        lastSessionPositionAtMs = now
        val sessionState = if (isBuffering) AndroidMediaPlaybackState.STATE_BUFFERING else AndroidMediaPlaybackState.STATE_PLAYING
        mediaSession.setPlaybackState(androidPlaybackState(sessionState, positionMs))
    }

    override fun syncPositionFromForeground() {
        if (commandMutex.tryLock()) {
            try {
                tickPlaybackPositionLocked(forceSessionUpdate = false, allowSideEffects = false)
            } finally {
                commandMutex.unlock()
            }
        } else {
            scope.launch {
                commandMutex.withLock {
                    tickPlaybackPositionLocked(forceSessionUpdate = true, allowSideEffects = true)
                }
            }
        }
    }

    override fun updateCassetteScrub(active: Boolean, pitchFactor: Float) {
        if (active && !stateStore.funFeaturesSettings.cassetteMode) return
        val readLock = decoderAccessLock.readLock()
        if (!readLock.tryLock()) return
        try {
            decoder?.setCassetteScrub(active, pitchFactor)
        } finally {
            readLock.unlock()
        }
    }

    override fun readAudioLevels(outLevels: FloatArray): Boolean {
        val readLock = decoderAccessLock.readLock()
        if (!readLock.tryLock()) return false
        return try {
            decoder?.readAudioLevels(outLevels) == true
        } finally {
            readLock.unlock()
        }
    }

    private fun enqueueListening(writes: List<ListeningWrite>) {
        writes.forEach { write ->
            if (listeningWrites.trySend(write).isFailure) Log.w(PlaybackLogTag, "Listening write queue is full")
        }
    }

    private fun finishListeningCrossfade() {
        val outgoing = listeningFadeOutgoing ?: return
        val elapsed = (SystemClock.elapsedRealtime() - listeningFadeStartedElapsed).coerceAtLeast(0).coerceAtMost(listeningFadeMaxMs)
        enqueueListening(listeningTracker.splitCrossfadeOverlap(outgoing, listeningFadeStartedAt, elapsed))
        listeningFadeOutgoing = null
        listeningFadeStartedAt = 0
        listeningFadeStartedElapsed = 0
        listeningFadeMaxMs = 0
    }

    companion object {
        internal const val ActionPlay = "com.exodidio.tune.player.PLAY"
        internal const val ActionShuffle = "com.exodidio.tune.player.SHUFFLE"
        internal const val ActionPause = "com.exodidio.tune.player.PAUSE"
        internal const val ActionPauseForTransientFocusLoss = "com.exodidio.tune.player.PAUSE_FOR_TRANSIENT_FOCUS_LOSS"
        internal const val ActionDuck = "com.exodidio.tune.player.DUCK"
        internal const val ActionRestoreFocus = "com.exodidio.tune.player.RESTORE_FOCUS"
        internal const val ActionResume = "com.exodidio.tune.player.RESUME"
        internal const val ActionToggle = "com.exodidio.tune.player.TOGGLE"
        internal const val ActionStop = "com.exodidio.tune.player.STOP"
        internal const val ActionClearQueue = "com.exodidio.tune.player.CLEAR_QUEUE"
        internal const val ActionNext = "com.exodidio.tune.player.NEXT"
        internal const val ActionPrevious = "com.exodidio.tune.player.PREVIOUS"
        internal const val ActionSeek = "com.exodidio.tune.player.SEEK"
        internal const val ActionSetShuffle = "com.exodidio.tune.player.SET_SHUFFLE"
        internal const val ActionSetRepeat = "com.exodidio.tune.player.SET_REPEAT"
        internal const val ActionPlayNext = "com.exodidio.tune.player.PLAY_NEXT"
        internal const val ActionAppend = "com.exodidio.tune.player.APPEND"
        internal const val ActionSelect = "com.exodidio.tune.player.SELECT"
        internal const val ActionRemove = "com.exodidio.tune.player.REMOVE"
        internal const val ActionReorder = "com.exodidio.tune.player.REORDER"
        internal const val ActionStartMoodRadio = "com.exodidio.tune.player.START_MOOD_RADIO"
        internal const val ActionToggleFavorite = "com.exodidio.tune.player.TOGGLE_FAVORITE"
        internal const val ActionCycleRepeat = "com.exodidio.tune.player.CYCLE_REPEAT"
        internal const val TrackIdsExtra = "track_ids"
        internal const val TrackIdExtra = "track_id"
        internal const val StartIndexExtra = "start_index"
        internal const val HeartbeatStartExtra = "heartbeat_start"
        internal const val RoamStartExtra = "roam_start"
        internal const val SimilarStartExtra = "similar_start"
        internal const val PositionMsExtra = "position_ms"
        internal const val EnabledExtra = "enabled"
        internal const val RepeatModeExtra = "repeat_mode"
        internal const val PreviousRestartThresholdMs = 3_000L
        internal const val PlaybackWakeLockTimeoutMs = 10L * 60_000L
        internal const val SkipStartQuietMs = 250L
        internal const val SkipBurstGapMs = 400L
        internal const val DuckedFocusGain = 0.2f
        internal const val ChannelId = "playback"
        internal const val NativeLyricMetadataKey = "android.media.metadata.LYRIC"
        internal const val LyricsChannelId = "lyrics"
        internal const val NotificationId = 2002
        internal const val LyricsNotificationId = 1702
        internal const val NowPlayingArtworkSizePx = 512
        internal const val LargeNowPlayingArtworkSizePx = 1024
        internal const val StreamUrlTimeoutMs = 12_000L
        internal const val MaxTemporaryRecoveryAttempts = 3
        internal const val TemporaryRecoveryDelayMs = 1_000L
        internal const val HealthyPlaybackMs = 10_000L
        internal const val HeartbeatRetryMaxDelayMs = 15_000L
        internal val PreloadResyncActions = setOf(
            ActionSetShuffle, ActionSetRepeat, ActionCycleRepeat, ActionPlayNext, ActionRemove, ActionReorder, ActionDeduplicateQueue, ActionStartMoodRadio,
        )
        internal val LoadCancellingActions = setOf(
            ActionPlay, ActionShuffle, ActionNext, ActionPrevious, ActionSelect, ActionStartMoodRadio, ActionClearQueue,
        )
        internal val SelectionActions = setOf(
            ActionPlay, ActionShuffle, ActionSelect, ActionStartMoodRadio,
        )
        internal val MoodRadioStoppingActions = setOf(
            ActionPlay, ActionShuffle, ActionStop, ActionClearQueue, ActionPlayNext, ActionAppend, ActionRemove, ActionReorder, ActionDeduplicateQueue,
        )
        internal val HeartbeatExitActions = setOf(ActionPlay, ActionShuffle, ActionClearQueue)
        internal val PlaybackForegroundPromotionActions = setOf(
            ActionPlay, ActionShuffle, ActionSelect, ActionStartMoodRadio, ActionToggle, ActionResume, ActionNext, ActionPrevious,
        )
        internal const val ActionSetCrossfade = "com.exodidio.tune.player.SET_CROSSFADE"
        internal const val CrossfadeSecondsExtra = "crossfade_seconds"
        internal const val ActionSetSpeed = "com.exodidio.tune.player.SET_SPEED"
        internal const val SpeedExtra = "speed"
        internal const val ActionSetAbLoopPointA = "com.exodidio.tune.player.SET_AB_POINT_A"
        internal const val ActionSetAbLoopPointB = "com.exodidio.tune.player.SET_AB_POINT_B"
        internal const val ActionFineTuneAbLoop = "com.exodidio.tune.player.FINE_TUNE_AB_LOOP"
        internal const val AbLoopPointIsAExtra = "ab_loop_is_a"
        internal const val AbLoopDeltaMsExtra = "ab_loop_delta_ms"
        internal const val ActionClearAbLoop = "com.exodidio.tune.player.CLEAR_AB_LOOP"
        internal const val ActionDeduplicateQueue = "com.exodidio.tune.player.DEDUPLICATE_QUEUE"
        internal const val ActionSetSleepTimer = "com.exodidio.tune.player.SET_SLEEP_TIMER"
        internal const val ActionCancelSleepTimer = "com.exodidio.tune.player.CANCEL_SLEEP_TIMER"
        internal const val SleepTimerMinutesExtra = "sleep_timer_minutes"
        internal const val SleepTimerAfterTrackExtra = "sleep_timer_after_track"
        internal fun intent(context: Context, action: String) = Intent(context, PlaybackService::class.java).setAction(action)
    }
}
