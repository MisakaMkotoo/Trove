package com.exodidio.tune.player

import android.os.SystemClock
import android.util.Log
import com.exodidio.tune.mood.MoodRadioBatchSize
import com.exodidio.tune.mood.MoodRadioRefillThreshold
import com.exodidio.tune.mood.selectMoodRadio
import com.exodidio.tune.netease.NeteaseRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates Mood Radio, Heartbeat Mode, Personal Roam, and Similar Track
 * auto-refill and exponential backoff retries for [PlaybackService].
 */
internal class PlaybackRadioController(
    private val service: PlaybackService,
) {
    private var moodRefillJob: Job? = null
    private var moodRadioSeedId: String? = null
    private var moodRadioLastRefillAttempt: Pair<String?, Int>? = null

    private var heartbeatJob: Job? = null
    private var heartbeatNextAttemptAtMs = 0L
    private var heartbeatRetryDelayMs = 0L
    private var heartbeatWasEnabled = false

    private var roamJob: Job? = null
    private var roamNextAttemptAtMs = 0L
    private var roamRetryDelayMs = 0L
    private var roamWasEnabled = false

    private var similarJob: Job? = null
    private var similarNextAttemptAtMs = 0L
    private var similarRetryDelayMs = 0L
    private var similarWasEnabled = false

    suspend fun startMoodRadio(seedId: String) {
        val store = service.syncStore
        if (!store.libraryAnalysisEnabled.first()) {
            Log.d(PlaybackLogTag, "Mood Radio ignored: library analysis is disabled")
            return
        }
        val tracks = store.moodRadioTracks()
        val selected = selectMoodRadio(seedId, tracks, emptySet(), MoodRadioBatchSize)
        if (selected.isEmpty()) {
            Log.d(
                PlaybackLogTag,
                "Mood Radio has no candidates seed=$seedId analyzed=${tracks.count { it.energy != null && it.danceability != null && it.brightness != null && it.tempo != null }}",
            )
            return
        }
        moodRadioSeedId = seedId
        moodRadioLastRefillAttempt = null
        service.stateStore.moodRadioActive.value = true
        if (service.queue.snapshot().currentTrackId == seedId) {
            service.queue.replaceKeepingCurrent(listOf(seedId) + selected.map { it.id })
        } else {
            service.handleTransition(
                service.queue.play(PlaybackRequest(listOf(seedId) + selected.map { it.id })),
                PlaybackEndReason.SKIPPED,
            )
        }
        Log.d(PlaybackLogTag, "Mood Radio started seed=$seedId added=${selected.size} queueSize=${service.queue.snapshot().activeTrackIds.size}")
    }

    /**
     * 锁内只做便宜判断；全库候选与 selectMoodRadio 的计算放到锁外任务里，
     * 完成后再回锁确认 seed 没变、追加队列。
     */
    fun maybeRefillMoodRadio() {
        val seedId = moodRadioSeedId ?: return
        if (moodRefillJob?.isActive == true) return
        val snapshot = service.queue.snapshot()
        if (snapshot.activeTrackIds.size - snapshot.currentIndex - 1 >= MoodRadioRefillThreshold) return
        val attempt = snapshot.currentTrackId to snapshot.activeTrackIds.size
        if (attempt == moodRadioLastRefillAttempt) return
        moodRadioLastRefillAttempt = attempt
        moodRefillJob = service.scope.launch {
            val store = service.syncStore
            if (!store.libraryAnalysisEnabled.first()) return@launch
            val selected = selectMoodRadio(seedId, store.moodRadioTracks(), snapshot.activeTrackIds.toSet(), MoodRadioBatchSize)
            if (selected.isEmpty()) return@launch
            service.commandMutex.withLock {
                if (moodRadioSeedId != seedId) return@withLock
                service.queue.append(selected.map { it.id })
                service.publishQueue()
                Log.d(PlaybackLogTag, "Mood Radio refilled seed=$seedId added=${selected.size} queueSize=${service.queue.snapshot().activeTrackIds.size}")
            }
        }
    }

    fun stopMoodRadio() {
        moodRadioSeedId = null
        moodRadioLastRefillAttempt = null
        service.stateStore.moodRadioActive.value = false
    }

    /**
     * 心动模式：当前歌曲在队尾（没有下一首）时取推荐。
     * 失败不清模式，按退避重试，直到队列被换掉或用户重新开播。
     */
    fun maybeAppendHeartbeat() {
        if (!NeteaseRepository.heartbeatEnabled.value) {
            heartbeatWasEnabled = false
            heartbeatNextAttemptAtMs = 0L
            heartbeatRetryDelayMs = 0L
            return
        }
        if (!heartbeatWasEnabled) {
            heartbeatWasEnabled = true
            heartbeatNextAttemptAtMs = 0L
            heartbeatRetryDelayMs = 0L
        }
        if (heartbeatJob?.isActive == true) return
        if (service.queue.peekNext() != null) return
        if (service.stateStore.state.value !is PlaybackState.Playing && service.stateStore.state.value !is PlaybackState.Paused) return
        if (SystemClock.elapsedRealtime() < heartbeatNextAttemptAtMs) return
        val snapshot = service.queue.snapshot()
        val currentId = snapshot.currentTrackId ?: return
        val headId = snapshot.originalTrackIds.firstOrNull()
        heartbeatJob = service.scope.launch {
            Log.d(PlaybackLogTag, "NETHB append trigger current=$currentId head=$headId")
            val appendId = runCatching {
                NeteaseRepository.appendHeartbeatNext(service.applicationContext, currentId, headId)
            }.getOrNull()
            if (appendId == null) {
                heartbeatRetryDelayMs = if (heartbeatRetryDelayMs == 0L) 2_000L
                else (heartbeatRetryDelayMs * 2).coerceAtMost(PlaybackService.HeartbeatRetryMaxDelayMs)
                heartbeatNextAttemptAtMs = SystemClock.elapsedRealtime() + heartbeatRetryDelayMs
                Log.d(PlaybackLogTag, "NETHB append retry in ${heartbeatRetryDelayMs}ms")
                return@launch
            }
            heartbeatRetryDelayMs = 0L
            heartbeatNextAttemptAtMs = 0L
            if (!NeteaseRepository.heartbeatEnabled.value) return@launch
            service.commandMutex.withLock {
                if (!NeteaseRepository.heartbeatEnabled.value) return@withLock
                service.queue.append(listOf(appendId))
                service.publishQueue()
            }
        }
    }

    /** 私人漫游：当前歌曲在队尾时取下一批推荐；失败按退避重试，不关闭模式。 */
    fun maybeAppendRoam() {
        if (!NeteaseRepository.roamEnabled.value) {
            roamWasEnabled = false
            roamNextAttemptAtMs = 0L
            roamRetryDelayMs = 0L
            return
        }
        if (!roamWasEnabled) {
            roamWasEnabled = true
            roamNextAttemptAtMs = 0L
            roamRetryDelayMs = 0L
        }
        if (roamJob?.isActive == true) return
        if (service.queue.peekNext() != null) return
        if (service.stateStore.state.value !is PlaybackState.Playing && service.stateStore.state.value !is PlaybackState.Paused) return
        if (SystemClock.elapsedRealtime() < roamNextAttemptAtMs) return
        roamJob = service.scope.launch {
            val appendIds = runCatching { NeteaseRepository.appendRoamNext(service.applicationContext) }.getOrNull()
            if (appendIds.isNullOrEmpty()) {
                roamRetryDelayMs = if (roamRetryDelayMs == 0L) 2_000L
                else (roamRetryDelayMs * 2).coerceAtMost(PlaybackService.HeartbeatRetryMaxDelayMs)
                roamNextAttemptAtMs = SystemClock.elapsedRealtime() + roamRetryDelayMs
                Log.d(PlaybackLogTag, "NETROAM append retry in ${roamRetryDelayMs}ms")
                return@launch
            }
            roamRetryDelayMs = 0L
            roamNextAttemptAtMs = 0L
            if (!NeteaseRepository.roamEnabled.value) return@launch
            service.commandMutex.withLock {
                if (!NeteaseRepository.roamEnabled.value) return@withLock
                service.queue.append(appendIds)
                service.publishQueue()
            }
        }
    }

    /** 相似歌曲电台：当前歌曲在队尾时根据当前歌曲取下一批相似歌曲；失败按退避重试，不关闭模式。 */
    fun maybeAppendSimilar() {
        if (!NeteaseRepository.similarEnabled.value) {
            similarWasEnabled = false
            similarNextAttemptAtMs = 0L
            similarRetryDelayMs = 0L
            return
        }
        if (!similarWasEnabled) {
            similarWasEnabled = true
            similarNextAttemptAtMs = 0L
            similarRetryDelayMs = 0L
        }
        if (similarJob?.isActive == true) return
        if (service.queue.peekNext() != null) return
        if (service.stateStore.state.value !is PlaybackState.Playing && service.stateStore.state.value !is PlaybackState.Paused) return
        if (SystemClock.elapsedRealtime() < similarNextAttemptAtMs) return
        val currentId = service.queue.snapshot().currentTrackId ?: return
        similarJob = service.scope.launch {
            val appendIds = runCatching { NeteaseRepository.appendSimilarNext(service.applicationContext, currentId) }.getOrNull()
            if (appendIds.isNullOrEmpty()) {
                similarRetryDelayMs = if (similarRetryDelayMs == 0L) 2_000L
                else (similarRetryDelayMs * 2).coerceAtMost(PlaybackService.HeartbeatRetryMaxDelayMs)
                similarNextAttemptAtMs = SystemClock.elapsedRealtime() + similarRetryDelayMs
                Log.d(PlaybackLogTag, "NETSIMILAR append retry in ${similarRetryDelayMs}ms")
                return@launch
            }
            similarRetryDelayMs = 0L
            similarNextAttemptAtMs = 0L
            if (!NeteaseRepository.similarEnabled.value) return@launch
            service.commandMutex.withLock {
                if (!NeteaseRepository.similarEnabled.value) return@withLock
                service.queue.append(appendIds)
                service.publishQueue()
            }
        }
    }

    fun tickRefills() {
        maybeRefillMoodRadio()
        maybeAppendHeartbeat()
        maybeAppendRoam()
        maybeAppendSimilar()
    }
}
