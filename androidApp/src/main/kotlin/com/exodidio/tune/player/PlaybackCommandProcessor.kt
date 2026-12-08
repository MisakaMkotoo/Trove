package com.exodidio.tune.player

import android.content.Intent
import android.media.session.PlaybackState as AndroidMediaPlaybackState
import android.os.SystemClock
import android.util.Log
import com.exodidio.tune.library.AudioTarget
import com.exodidio.tune.library.resolveAudioTarget
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.sync.cancelRemoteAudioDownloads
import com.exodidio.tune.sync.ensureRemoteAudioFile
import com.exodidio.tune.sync.remoteAudioCached
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Owns transport command dispatch, skip-burst coalescing, A-B loop state
 * transitions, queue deduplication, and sleep timer orchestration.
 */
internal class PlaybackCommandProcessor(
    private val service: PlaybackService,
) {
    // 每次指令进来就自增：正在下载的上一首尽快放弃，连续切歌不必排队等整首下完。
    val loadToken = AtomicInteger(0)
    // 点选类指令的代际号：连点十来下时，旧指令轮到自己时已被更新，直接丢弃。
    private val selectionGeneration = AtomicInteger(0)
    private val seekGeneration = AtomicInteger(0)
    private val skipGeneration = AtomicInteger(0)

    // 连点的上一首/下一首合并处理：锁内只推进队列下标，只对最终曲目启动播放。
    private val pendingSkips = ConcurrentLinkedQueue<Boolean>()
    private val skipRequests = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lastSkipAtMs = 0L
    @Volatile private var skipBurstActive = false
    private val skipStartJobRef = AtomicReference<Job?>(null)
    @Volatile private var pendingStartPaused = false

    fun start() {
        service.scope.launch {
            for (ignored in skipRequests) {
                runCatching { advanceSkipsAndScheduleStart() }
            }
        }
    }

    fun cancelForDestroy() {
        loadToken.incrementAndGet()
        skipGeneration.incrementAndGet()
        pendingSkips.clear()
        skipStartJobRef.getAndSet(null)?.cancel()
    }

    fun handleStartCommandIntent(intent: Intent?) {
        when (intent?.action) {
            PlaybackService.ActionPlay, PlaybackService.ActionShuffle -> dispatch(
                action = intent.action!!,
                trackIds = intent.getStringArrayExtra(PlaybackService.TrackIdsExtra).orEmpty().toList(),
                startIndex = intent.getIntExtra(PlaybackService.StartIndexExtra, 0),
                heartbeatStart = intent.getBooleanExtra(PlaybackService.HeartbeatStartExtra, false),
                roamStart = intent.getBooleanExtra(PlaybackService.RoamStartExtra, false),
                similarStart = intent.getBooleanExtra(PlaybackService.SimilarStartExtra, false),
            )
            PlaybackService.ActionSeek -> dispatch(
                PlaybackService.ActionSeek,
                positionMs = intent.getLongExtra(PlaybackService.PositionMsExtra, 0L),
            )
            PlaybackService.ActionSetShuffle -> dispatch(
                PlaybackService.ActionSetShuffle,
                enabled = intent.getBooleanExtra(PlaybackService.EnabledExtra, false),
            )
            PlaybackService.ActionSetRepeat -> dispatch(
                PlaybackService.ActionSetRepeat,
                repeat = intent.getStringExtra(PlaybackService.RepeatModeExtra)?.let { value ->
                    runCatching { RepeatMode.valueOf(value) }.getOrNull()
                },
            )
            PlaybackService.ActionSetCrossfade -> service.scope.launch {
                service.playbackPreferences.setCrossfadeSeconds(
                    intent.getIntExtra(PlaybackService.CrossfadeSecondsExtra, CrossfadeDisabledSeconds),
                )
            }
            PlaybackService.ActionPlayNext, PlaybackService.ActionAppend, PlaybackService.ActionReorder -> dispatch(
                action = intent.action!!,
                trackIds = intent.getStringArrayExtra(PlaybackService.TrackIdsExtra).orEmpty().toList(),
            )
            PlaybackService.ActionStartMoodRadio -> dispatch(
                PlaybackService.ActionStartMoodRadio,
                trackIds = listOfNotNull(intent.getStringExtra(PlaybackService.TrackIdExtra)),
            )
            PlaybackService.ActionSelect -> dispatch(
                PlaybackService.ActionSelect,
                trackIds = listOfNotNull(intent.getStringExtra(PlaybackService.TrackIdExtra)),
            )
            PlaybackService.ActionRemove -> dispatch(
                PlaybackService.ActionRemove,
                trackIds = listOfNotNull(intent.getStringExtra(PlaybackService.TrackIdExtra)),
            )
            PlaybackService.ActionSetSpeed -> {
                val speed = clampPlaybackSpeed(intent.getFloatExtra(PlaybackService.SpeedExtra, 1f))
                if (service.commandMutex.tryLock()) {
                    try {
                        service.stateStore.playbackSpeed.value = speed
                        service.decoder?.setSpeed(speed)
                        service.updateNowPlayingTransportState()
                    } finally {
                        service.commandMutex.unlock()
                    }
                } else {
                    dispatch(action = PlaybackService.ActionSetSpeed, speed = speed)
                }
            }
            PlaybackService.ActionSetSleepTimer -> dispatch(
                action = PlaybackService.ActionSetSleepTimer,
                sleepMinutes = intent.getIntExtra(PlaybackService.SleepTimerMinutesExtra, 0),
                sleepAfterTrack = intent.getBooleanExtra(PlaybackService.SleepTimerAfterTrackExtra, false),
            )
            PlaybackService.ActionCancelSleepTimer,
            PlaybackService.ActionSetAbLoopPointA,
            PlaybackService.ActionSetAbLoopPointB,
            PlaybackService.ActionClearAbLoop,
            PlaybackService.ActionDeduplicateQueue,
            PlaybackService.ActionCycleRepeat -> dispatch(intent.action!!)
            PlaybackService.ActionFineTuneAbLoop -> dispatch(
                action = PlaybackService.ActionFineTuneAbLoop,
                abIsA = intent.getBooleanExtra(PlaybackService.AbLoopPointIsAExtra, true),
                abDeltaMs = intent.getLongExtra(PlaybackService.AbLoopDeltaMsExtra, 0L),
            )
            PlaybackService.ActionToggleFavorite -> service.toggleCurrentFavoriteAsync()
            null -> Unit
            else -> dispatch(intent.action!!)
        }
    }

    fun dispatch(
        action: String,
        positionMs: Long = 0L,
        trackIds: List<String> = emptyList(),
        startIndex: Int = 0,
        enabled: Boolean = false,
        repeat: RepeatMode? = null,
        heartbeatStart: Boolean = false,
        roamStart: Boolean = false,
        similarStart: Boolean = false,
        speed: Float = 1f,
        sleepMinutes: Int = 0,
        sleepAfterTrack: Boolean = false,
        abIsA: Boolean = true,
        abDeltaMs: Long = 0L,
    ): Job? {
        // 心动模式/漫游/相似电台绑定当前队列：任何换成另一个队列的操作都退出，模式自身的入队除外。
        if (action in PlaybackService.HeartbeatExitActions) {
            if (!heartbeatStart) NeteaseRepository.setHeartbeatEnabled(false)
            if (!roamStart) NeteaseRepository.setRoamEnabled(false)
            if (!similarStart) NeteaseRepository.setSimilarEnabled(false)
        }
        if (action in PlaybackService.LoadCancellingActions ||
            action == PlaybackService.ActionPause ||
            action == PlaybackService.ActionStop
        ) {
            loadToken.incrementAndGet()
            skipGeneration.incrementAndGet()
            pendingSkips.clear()
            skipStartJobRef.getAndSet(null)?.cancel()
            service.streamRecovery.pendingStreamResume = null
            cancelRemoteAudioDownloads()
        }
        // 上一首/下一首不进单条指令队列：整批合并推进，只启动最终那一首。
        if (action == PlaybackService.ActionNext || action == PlaybackService.ActionPrevious) {
            skipGeneration.incrementAndGet()
            val now = SystemClock.elapsedRealtime()
            skipBurstActive = now - lastSkipAtMs <= PlaybackService.SkipBurstGapMs
            lastSkipAtMs = now
            pendingSkips.add(action == PlaybackService.ActionNext)
            skipRequests.trySend(Unit)
            return null
        }
        val dispatchToken = loadToken.get()
        val selectionTicket = if (action in PlaybackService.SelectionActions) selectionGeneration.incrementAndGet() else 0
        val seekTicket = if (action == PlaybackService.ActionSeek) seekGeneration.incrementAndGet() else 0
        val superseded = {
            (selectionTicket != 0 && (selectionGeneration.get() != selectionTicket || loadToken.get() != dispatchToken)) ||
                (seekTicket != 0 && seekGeneration.get() != seekTicket)
        }
        return service.scope.launch {
            service.awaitRestored()
            if (selectionTicket != 0) prepareSelectionOffLock(action, trackIds, startIndex, superseded)
            val lockWaitStartedAt = SystemClock.elapsedRealtime()
            service.commandMutex.withLock {
                val lockWaitMs = SystemClock.elapsedRealtime() - lockWaitStartedAt
                if (lockWaitMs >= 50L) Log.w(PlaybackLogTag, "LOCKWAIT action=$action ms=$lockWaitMs")
                if (superseded()) return@withLock
                service.consumeNativeTransition()
                Log.d(PlaybackLogTag, "Handling action=$action queueSize=${service.queue.snapshot().activeTrackIds.size}")
                if (action in PlaybackService.MoodRadioStoppingActions) service.radioController.stopMoodRadio()
                when (action) {
                    PlaybackService.ActionPlay -> if (service.isAlreadyLoadingOrPlaying(trackIds.getOrNull(startIndex))) {
                        Log.d(PlaybackLogTag, "PLAYACTION play skip-already head=${trackIds.firstOrNull()} state=${service.stateStore.state.value::class.simpleName}")
                        QueueTransition.Unchanged
                    } else {
                        Log.d(
                            PlaybackLogTag,
                            "PLAYACTION play head=${trackIds.firstOrNull()} size=${trackIds.size} " +
                                "prev=${service.stateStore.state.value::class.simpleName} hb=$heartbeatStart roam=$roamStart",
                        )
                        service.handleTransition(
                            runCatching { service.queue.play(PlaybackRequest(trackIds, startIndex)) }
                                .getOrElse { QueueTransition.Stop },
                            PlaybackEndReason.SKIPPED,
                        )
                        Log.d(PlaybackLogTag, "PLAYACTION play done state=${service.stateStore.state.value::class.simpleName}")
                    }
                    PlaybackService.ActionShuffle -> service.handleTransition(
                        runCatching { service.queue.playShuffled(PlaybackRequest(trackIds, startIndex)) }
                            .getOrElse { QueueTransition.Stop },
                        PlaybackEndReason.SKIPPED,
                    )
                    PlaybackService.ActionPause -> {
                        service.systemBridge.resumeOnFocusGain = false
                        service.systemBridge.restoreFocusGain()
                        service.pauseCurrent()
                    }
                    PlaybackService.ActionPauseForTransientFocusLoss -> service.pauseForTransientFocusLoss()
                    PlaybackService.ActionDuck -> service.systemBridge.duckFocusGain()
                    PlaybackService.ActionRestoreFocus -> service.restoreAfterFocusGain()
                    PlaybackService.ActionResume -> {
                        service.systemBridge.resumeOnFocusGain = false
                        service.resumeCurrent()
                    }
                    PlaybackService.ActionToggle -> {
                        service.systemBridge.resumeOnFocusGain = false
                        when (val current = service.stateStore.state.value) {
                            is PlaybackState.Playing -> {
                                service.systemBridge.restoreFocusGain()
                                service.pauseCurrent()
                            }
                            is PlaybackState.Preparing -> {
                                skipGeneration.incrementAndGet()
                                pendingSkips.clear()
                                skipStartJobRef.getAndSet(null)?.cancel()
                                if (current.resumeIntent) {
                                    service.streamRecovery.cancelPendingStreamResume()
                                } else {
                                    cancelRemoteAudioDownloads()
                                    loadToken.incrementAndGet()
                                    service.settlePausedAfterRemoteFailure(current.item, "cancelled by user")
                                }
                            }
                            else -> service.resumeCurrent()
                        }
                    }
                    PlaybackService.ActionStop -> service.stopPlayback()
                    PlaybackService.ActionClearQueue -> service.handleTransition(service.queue.clear())
                    PlaybackService.ActionSeek -> service.seekCurrent(positionMs)
                    PlaybackService.ActionSetShuffle -> service.handleTransition(service.queue.setShuffle(enabled))
                    PlaybackService.ActionSetRepeat -> {
                        repeat?.let(service.queue::setRepeatMode)
                        service.systemBridge.requestNotificationUpdate()
                    }
                    PlaybackService.ActionCycleRepeat -> {
                        val nextRepeat = when (service.queue.snapshot().repeatMode) {
                            RepeatMode.Off -> RepeatMode.All
                            RepeatMode.All -> RepeatMode.One
                            RepeatMode.One -> RepeatMode.Off
                        }
                        service.queue.setRepeatMode(nextRepeat)
                        service.systemBridge.requestNotificationUpdate()
                    }
                    PlaybackService.ActionPlayNext -> service.queue.playNext(trackIds)
                    PlaybackService.ActionAppend -> service.queue.append(trackIds)
                    PlaybackService.ActionStartMoodRadio -> trackIds.firstOrNull()?.let {
                        service.radioController.startMoodRadio(it)
                    }
                    PlaybackService.ActionSelect -> trackIds.firstOrNull()?.let { trackId ->
                        if (service.isAlreadyLoadingOrPlaying(trackId)) {
                            QueueTransition.Unchanged
                        } else {
                            val transition = service.queue.select(trackId)
                            service.handleTransition(transition, PlaybackEndReason.SKIPPED)
                            if (transition == QueueTransition.Unchanged &&
                                (service.stateStore.state.value as? PlaybackState.Preparing)?.item?.trackId == trackId
                            ) {
                                service.restoreStateAfterRejectedSelectLocked()
                            }
                        }
                    }
                    PlaybackService.ActionRemove -> trackIds.firstOrNull()?.let {
                        service.handleTransition(service.queue.removeFromQueue(it), PlaybackEndReason.SKIPPED)
                    }
                    PlaybackService.ActionReorder -> service.queue.reorderQueue(trackIds)
                    PlaybackService.ActionSetSpeed -> {
                        val clamped = clampPlaybackSpeed(speed)
                        service.stateStore.playbackSpeed.value = clamped
                        service.decoder?.setSpeed(clamped)
                        service.updateNowPlayingTransportState()
                    }
                    PlaybackService.ActionSetAbLoopPointA -> setAbLoopPointLocked(isA = true)
                    PlaybackService.ActionSetAbLoopPointB -> setAbLoopPointLocked(isA = false)
                    PlaybackService.ActionFineTuneAbLoop -> fineTuneAbLoopPointLocked(isA = abIsA, deltaMs = abDeltaMs)
                    PlaybackService.ActionClearAbLoop -> service.stateStore.abLoopState.value = AbLoopState()
                    PlaybackService.ActionDeduplicateQueue -> deduplicateQueueLocked()
                    PlaybackService.ActionSetSleepTimer -> setSleepTimerLocked(sleepMinutes, sleepAfterTrack)
                    PlaybackService.ActionCancelSleepTimer -> cancelSleepTimerLocked()
                }
                if (action in PlaybackService.PreloadResyncActions) {
                    if (service.decoder?.isCrossfading() == true) {
                        service.stateStore.clearArtworkCrossfade()
                        service.decoder?.snapCrossfade()
                    }
                    service.preloadNext()
                }
                service.publishQueue()
            }
        }
    }

    /**
     * 点选后的“先切界面、后下载”：短暂进锁把当前曲目切过去并关掉旧解码器，
     * 然后在锁外下载目标文件（可被下一次点击取消），最后才在锁内正式接管播放。
     */
    private suspend fun prepareSelectionOffLock(
        action: String,
        trackIds: List<String>,
        startIndex: Int,
        superseded: () -> Boolean,
    ) {
        val targetId = when (action) {
            PlaybackService.ActionPlay, PlaybackService.ActionShuffle -> trackIds.getOrNull(startIndex)
            PlaybackService.ActionSelect, PlaybackService.ActionStartMoodRadio -> trackIds.firstOrNull()
            else -> null
        } ?: return
        if (action == PlaybackService.ActionSelect && targetId !in service.stateStore.queueState.value.activeTrackIds) return
        val currentId = when (val current = service.stateStore.state.value) {
            is PlaybackState.Preparing -> current.item.trackId
            is PlaybackState.Playing -> current.item.trackId
            is PlaybackState.Paused -> current.item.trackId
            else -> ""
        }
        if (targetId == currentId) return
        if (targetId == service.queue.snapshot().currentTrackId && service.stateStore.state.value is PlaybackState.Playing) return
        val item = service.playbackRuntime.resolve(targetId) ?: return
        if (superseded()) return
        if (service.preparingStartedAt?.first != targetId) {
            service.preparingStartedAt = targetId to SystemClock.elapsedRealtime()
        }
        service.stateStore.state.value = PlaybackState.Preparing(item)
        service.publishNowPlaying(item, AndroidMediaPlaybackState.STATE_BUFFERING, 0L, 0L)
        when (val target = resolveAudioTarget(service.filesDir, item.audioPath)) {
            is AudioTarget.RemoteTarget -> {
                if (remoteAudioCached(service.applicationContext, target.url)) return
                ensureRemoteAudioFile(service.applicationContext, target.url) { superseded() }
            }
            is AudioTarget.StreamTarget -> Unit
            else -> Unit
        }
    }

    private suspend fun <T> timedLock(phase: String, block: suspend () -> T): T = service.commandMutex.withLock {
        val startedAt = SystemClock.elapsedRealtime()
        try {
            block()
        } finally {
            val heldMs = SystemClock.elapsedRealtime() - startedAt
            if (heldMs >= 50L) Log.w(PlaybackLogTag, "DRAINHOLD phase=$phase ms=$heldMs")
        }
    }

    private enum class SkipAdvance { None, Stopped, Play }

    private suspend fun advanceSkipsAndScheduleStart() {
        runCatching { service.awaitRestored() }
        if (pendingSkips.isEmpty()) return
        val advance = timedLock("steps") { advancePendingSkipsLocked() }
        if (advance != SkipAdvance.Play) return
        scheduleSkipStart()
    }

    private suspend fun advancePendingSkipsLocked(): SkipAdvance {
        service.consumeNativeTransition()
        val wasPaused = service.stateStore.state.value is PlaybackState.Paused
        var transition: QueueTransition? = null
        var restartedCurrent = false
        var stepped = false
        while (true) {
            val next = pendingSkips.poll() ?: break
            if (next) {
                transition = service.queue.next()
                restartedCurrent = false
                stepped = true
            } else if (!stepped &&
                service.decoderTrackId == service.queue.snapshot().currentTrackId &&
                (service.decoder?.positionMs() ?: 0L) > PlaybackService.PreviousRestartThresholdMs
            ) {
                service.seekCurrent(0L)
                transition = QueueTransition.Unchanged
                restartedCurrent = true
            } else {
                transition = service.queue.previous()
                restartedCurrent = false
                stepped = true
            }
        }
        val finalTransition = transition ?: return SkipAdvance.None
        if (restartedCurrent) return SkipAdvance.None
        when (finalTransition) {
            is QueueTransition.Play -> Unit
            QueueTransition.StopAtCurrent -> {
                service.stopAtCurrentTrack(PlaybackEndReason.SKIPPED)
                return SkipAdvance.Stopped
            }
            QueueTransition.Stop -> {
                service.stopPlayback()
                return SkipAdvance.Stopped
            }
            QueueTransition.Unchanged -> return SkipAdvance.None
        }
        val trackId = service.queue.snapshot().currentTrackId ?: return SkipAdvance.None
        val item = service.playbackRuntime.resolve(trackId) ?: return SkipAdvance.None
        service.publishQueue()
        pendingStartPaused = wasPaused
        if (service.preparingStartedAt?.first != trackId) {
            service.preparingStartedAt = trackId to SystemClock.elapsedRealtime()
        }
        service.stateStore.state.value = PlaybackState.Preparing(item)
        return SkipAdvance.Play
    }

    private fun scheduleSkipStart() {
        val skipTicket = skipGeneration.incrementAndGet()
        val quietMs = if (skipBurstActive) PlaybackService.SkipStartQuietMs else 0L
        val shouldSpinDown = !skipBurstActive &&
            service.stateStore.funFeaturesSettings.cassetteMode &&
            !pendingStartPaused &&
            service.decoder != null
        val job = service.scope.launch {
            if (quietMs > 0L) {
                delay(quietMs)
            } else if (shouldSpinDown) {
                service.triggerActiveSpinDown(120)
                delay(105L)
            }
            if (skipGeneration.get() != skipTicket || pendingSkips.isNotEmpty()) return@launch
            startPendingSkip(skipTicket)
        }
        skipStartJobRef.getAndSet(job)?.cancel()
    }

    private suspend fun startPendingSkip(skipTicket: Int) {
        runCatching { service.awaitRestored() }
        if (skipGeneration.get() != skipTicket || pendingSkips.isNotEmpty()) return
        val switch = timedLock("switch") {
            if (skipGeneration.get() != skipTicket || pendingSkips.isNotEmpty()) return@timedLock null
            service.prepareSkipSwitchLocked(pendingStartPaused)
        } ?: return
        val prepared = try {
            service.prepareDecoder(switch.item, 0L, switch.startPaused, switch.dspConfig, switch.focusGain, switch.normalizedGain)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            timedLock("error") {
                if (skipGeneration.get() != skipTicket || loadToken.get() != switch.token) return@timedLock
                service.handleStartFailure(switch.item, error, 0L, prepareIntent = false)
            }
            return
        }
        timedLock("commit") {
            if (skipGeneration.get() != skipTicket ||
                service.queue.snapshot().currentTrackId != switch.item.trackId ||
                loadToken.get() != switch.token
            ) {
                runCatching { prepared.decoder.close() }
                return@timedLock
            }
            service.commitPrepared(prepared, startTracking = true)
            service.preloadNext()
            service.showForeground(switch.item)
            Log.d(PlaybackLogTag, "Playback started id=${switch.item.trackId} durationMs=${prepared.durationMs}")
        }
    }

    fun clearAbLoopIfTrackChanged(trackId: String) {
        val current = service.stateStore.abLoopState.value
        if (current.trackId.isNotEmpty() && current.trackId != trackId) {
            service.stateStore.abLoopState.value = AbLoopState()
        }
    }

    private fun setAbLoopPointLocked(isA: Boolean) {
        val (item, fallbackPosMs) = when (val current = service.stateStore.state.value) {
            is PlaybackState.Playing -> current.item to current.positionMs
            is PlaybackState.Paused -> current.item to current.positionMs
            else -> return
        }
        val posMs = service.decoder?.positionMs() ?: fallbackPosMs
        val current = service.stateStore.abLoopState.value
        if (isA) {
            val keepB = current.trackId == item.trackId && current.pointB != null && current.pointB > posMs + 200L
            service.stateStore.abLoopState.value = AbLoopState(
                trackId = item.trackId,
                pointA = posMs,
                pointB = if (keepB) current.pointB else null,
            )
            return
        }
        val existingA = if (current.trackId == item.trackId) current.pointA else null
        if (existingA == null) {
            service.stateStore.abLoopState.value = AbLoopState(
                trackId = item.trackId,
                pointA = 0L,
                pointB = posMs.coerceAtLeast(500L),
            )
        } else if (posMs > existingA + 200L) {
            service.stateStore.abLoopState.value = AbLoopState(trackId = item.trackId, pointA = existingA, pointB = posMs)
            if (service.decoder?.isCrossfading() == true) {
                service.stateStore.clearArtworkCrossfade()
                service.decoder?.snapCrossfade()
            }
            service.seekCurrent(existingA)
        } else if (existingA > posMs + 200L) {
            service.stateStore.abLoopState.value = AbLoopState(trackId = item.trackId, pointA = posMs, pointB = existingA)
        }
    }

    private fun fineTuneAbLoopPointLocked(isA: Boolean, deltaMs: Long) {
        val (item, durationMs) = when (val current = service.stateStore.state.value) {
            is PlaybackState.Playing -> current.item to current.durationMs
            is PlaybackState.Paused -> current.item to current.durationMs
            else -> return
        }
        val effectiveDurationMs = (service.decoder?.durationMs()?.takeIf { it > 0L } ?: durationMs)
        val updated = fineTuneAbLoop(
            state = service.stateStore.abLoopState.value,
            trackId = item.trackId,
            isPointA = isA,
            deltaMs = deltaMs,
            durationMs = effectiveDurationMs,
        )
        service.stateStore.abLoopState.value = updated
        if (updated.isActive) {
            if (service.decoder?.isCrossfading() == true) {
                service.stateStore.clearArtworkCrossfade()
                service.decoder?.snapCrossfade()
            }
            val currentPosMs = service.decoder?.positionMs() ?: 0L
            val pointA = updated.pointA ?: return
            val pointB = updated.pointB ?: return
            if (currentPosMs < pointA || currentPosMs >= pointB) {
                service.seekCurrent(pointA)
            }
        }
    }

    private fun deduplicateQueueLocked() {
        val store = service.syncStore
        val removed = service.queue.deduplicateQueue { trackId ->
            val track = store.trackForPlayback(trackId)
            if (track != null) trackDedupKey(track).ifEmpty { trackId } else trackId
        }
        if (removed > 0) {
            service.systemBridge.requestNotificationUpdate()
        }
    }

    private suspend fun setSleepTimerLocked(minutes: Int, afterTrack: Boolean) {
        if (afterTrack) {
            service.stateStore.sleepTimerState.value = SleepTimerState(SleepTimerMode.AfterCurrentTrack, 0L)
            service.decoder?.setFocusGain(service.systemBridge.currentFocusGain())
            if (service.decoder?.isCrossfading() == true) {
                service.stateStore.clearArtworkCrossfade()
                service.decoder?.snapCrossfade()
                service.consumeNativeTransition()
            }
            service.decoder?.clearPreloaded()
            service.preloadedItem = null
            return
        }
        if (minutes <= 0) {
            cancelSleepTimerLocked()
            return
        }
        val totalMs = minutes.toLong() * 60_000L
        val endElapsed = SystemClock.elapsedRealtime() + totalMs
        service.stateStore.sleepTimerState.value = SleepTimerState(SleepTimerMode.Countdown(endElapsed, totalMs), totalMs)
        service.decoder?.setFocusGain(service.systemBridge.currentFocusGain())
        if (canPreloadNext(service.decoder?.isCrossfading() == true)) service.preloadNext()
    }

    private suspend fun cancelSleepTimerLocked() {
        val wasAfterTrack = service.stateStore.sleepTimerState.value.afterCurrentTrack
        service.stateStore.sleepTimerState.value = SleepTimerState()
        service.decoder?.setFocusGain(service.systemBridge.currentFocusGain())
        if (wasAfterTrack && canPreloadNext(service.decoder?.isCrossfading() == true)) service.preloadNext()
    }

    fun tickSleepTimerLocked() {
        val current = service.stateStore.sleepTimerState.value
        val mode = current.mode as? SleepTimerMode.Countdown ?: return
        val remaining = (mode.endElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (remaining <= 0L) {
            service.stateStore.sleepTimerState.value = SleepTimerState()
            service.systemBridge.resumeOnFocusGain = false
            service.pauseCurrent()
            service.decoder?.setFocusGain(service.systemBridge.currentFocusGain())
            return
        }
        if (remaining != current.remainingMs) {
            service.stateStore.sleepTimerState.value = current.copy(remainingMs = remaining)
        }
        if (remaining <= 5_000L && service.stateStore.state.value is PlaybackState.Playing) {
            val fade = (remaining / 5_000f).coerceIn(0.05f, 1f)
            service.decoder?.setFocusGain(service.systemBridge.currentFocusGain() * fade)
        }
    }
}
