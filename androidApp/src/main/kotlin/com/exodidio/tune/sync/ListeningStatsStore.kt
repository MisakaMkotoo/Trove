package com.exodidio.tune.sync

import com.exodidio.tune.player.DailyPlaybackAttemptStat
import com.exodidio.tune.player.DailyTrackListeningStat
import com.exodidio.tune.player.ListeningWrite
import com.exodidio.tune.player.PlaybackEndReason
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 本地听歌统计、最近播放与时序足迹持久化模块（全本地存储）。 */
internal class ListeningStatsStore(
    private val listeningFile: File,
    private val isInitialStateLoaded: AtomicBoolean,
    private val trackLookup: (String) -> LibraryTrack?,
) {
    private val trackDayStats = mutableMapOf<Pair<String, String>, DailyTrackListeningStat>()
    private val attemptDayStats = mutableMapOf<String, DailyPlaybackAttemptStat>()
    private val listeningMutex = Mutex()
    private var listeningDirty = false
    private var lastListeningPersistAt = 0L

    private val _recentlyPlayed = MutableStateFlow(emptyList<AndroidLibrarySyncStore.RecentPlayRecord>())
    val recentlyPlayed: StateFlow<List<AndroidLibrarySyncStore.RecentPlayRecord>> = _recentlyPlayed.asStateFlow()

    private val _listeningFootprints = MutableStateFlow(emptyList<AndroidLibrarySyncStore.ListeningFootprintRecord>())
    val listeningFootprints: StateFlow<List<AndroidLibrarySyncStore.ListeningFootprintRecord>> = _listeningFootprints.asStateFlow()

    private val _dailyTrackListeningStats = MutableStateFlow(emptyList<DailyTrackListeningStat>())
    val dailyTrackListeningStats: StateFlow<List<DailyTrackListeningStat>> = _dailyTrackListeningStats.asStateFlow()

    private val _dailyPlaybackAttemptStats = MutableStateFlow(emptyList<DailyPlaybackAttemptStat>())
    val dailyPlaybackAttemptStats: StateFlow<List<DailyPlaybackAttemptStat>> = _dailyPlaybackAttemptStats.asStateFlow()

    suspend fun loadFromDisk() {
        val persisted = listeningFile.readJsonOrBackup<PersistedListening?>(null) { raw ->
            LibrarySyncProtocol.json.decodeFromString<PersistedListening>(raw)
        } ?: return
        listeningMutex.withLock {
            persisted.tracks.forEach { trackDayStats.putIfAbsent(it.localDate to it.trackId, it) }
            persisted.attempts.forEach { attemptDayStats.putIfAbsent(it.localDate, it) }
            _dailyTrackListeningStats.value = trackDayStats.values.sortedBy { it.localDate }
            _dailyPlaybackAttemptStats.value = attemptDayStats.values.sortedBy { it.localDate }
            if (_recentlyPlayed.value.isEmpty()) _recentlyPlayed.value = persisted.recent
            if (_listeningFootprints.value.isEmpty()) _listeningFootprints.value = persisted.footprints
        }
    }

    suspend fun flushIfDirty() {
        listeningMutex.withLock {
            if (listeningDirty) {
                runCatching { persistListeningLocked(System.currentTimeMillis()) }
            }
        }
    }

    companion object {
        private const val PERIODIC_PERSIST_INTERVAL_MS = 30_000L
    }

    suspend fun recordListening(event: ListeningWrite) {
        if (event is ListeningWrite.AttemptStarted) return
        withContext(Dispatchers.IO) {
            listeningMutex.withLock {
                val now = System.currentTimeMillis()
                var updatedTrackStat: DailyTrackListeningStat? = null
                var trackKeyAdded = false
                var updatedAttemptStat: DailyPlaybackAttemptStat? = null
                var attemptKeyAdded = false
                when (event) {
                    is ListeningWrite.QualifiedPlay -> {
                        if (event.trackId.isBlank()) return@withLock
                        val date = dateOf(event.occurredAt)
                        val key = date to event.trackId
                        val current = trackDayStats[key]
                        if (current == null) trackKeyAdded = true
                        val next = DailyTrackListeningStat(
                            sourceDeviceId = event.sourceDeviceId,
                            localDate = date,
                            trackId = event.trackId,
                            listenedSeconds = current?.listenedSeconds ?: 0,
                            playCount = (current?.playCount ?: 0) + 1,
                        )
                        trackDayStats[key] = next
                        updatedTrackStat = next
                    }
                    is ListeningWrite.RecentPlay -> {
                        if (event.trackId.isBlank()) return@withLock
                        val track = trackLookup(event.trackId)
                        val coverUrl = track?.metadataObject()?.get("coverUrl")
                            ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                        _recentlyPlayed.update { list ->
                            (
                                listOf(
                                    AndroidLibrarySyncStore.RecentPlayRecord(
                                        trackId = event.trackId,
                                        playedAt = event.occurredAt,
                                        title = track?.title.orEmpty(),
                                        artists = track?.artists.orEmpty(),
                                        album = track?.album.orEmpty(),
                                        coverUrl = coverUrl,
                                    ),
                                ) + list.filterNot { it.trackId == event.trackId }
                                ).take(100)
                        }
                    }
                    is ListeningWrite.Session -> {
                        val session = event.value
                        if (session.trackId.isBlank() || session.listenedSeconds <= 0) return@withLock
                        val date = dateOf(session.endedAt)
                        val key = date to session.trackId
                        val current = trackDayStats[key]
                        if (current == null) trackKeyAdded = true
                        val next = DailyTrackListeningStat(
                            sourceDeviceId = session.sourceDeviceId,
                            localDate = date,
                            trackId = session.trackId,
                            listenedSeconds = (current?.listenedSeconds ?: 0) + session.listenedSeconds,
                            playCount = current?.playCount ?: 0,
                        )
                        trackDayStats[key] = next
                        updatedTrackStat = next
                    }
                    is ListeningWrite.AttemptFinished -> {
                        val attempt = event.value
                        val endedAt = attempt.endedAt.takeIf { it > 0 } ?: now
                        val date = dateOf(endedAt)
                        val existing = attemptDayStats[date]
                        if (existing == null) attemptKeyAdded = true
                        val current = existing ?: DailyPlaybackAttemptStat(
                            sourceDeviceId = attempt.sourceDeviceId,
                            localDate = date,
                            attempts = 0,
                            completed = 0,
                            skipped = 0,
                            stopped = 0,
                            listenedSeconds = 0,
                        )
                        val nextAttempt = current.copy(
                            attempts = current.attempts + 1,
                            completed = current.completed + if (attempt.endReason == PlaybackEndReason.COMPLETED) 1 else 0,
                            skipped = current.skipped + if (attempt.endReason == PlaybackEndReason.SKIPPED) 1 else 0,
                            stopped = current.stopped + if (attempt.endReason == PlaybackEndReason.STOPPED) 1 else 0,
                            listenedSeconds = current.listenedSeconds + attempt.listenedSeconds.coerceAtLeast(0),
                        )
                        attemptDayStats[date] = nextAttempt
                        updatedAttemptStat = nextAttempt
                        val seconds = attempt.listenedSeconds.coerceAtLeast(0)
                        if (attempt.trackId.isNotBlank() && (seconds >= 3 || attempt.endReason == PlaybackEndReason.COMPLETED)) {
                            val track = trackLookup(attempt.trackId)
                            val coverUrl = track?.metadataObject()?.get("coverUrl")
                                ?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                            val startedAt = attempt.startedAt.takeIf { it > 0 }
                                ?: (endedAt - seconds * 1_000L).coerceAtLeast(0L)
                            val entryId = attempt.id.ifBlank { "${attempt.trackId}:$endedAt" }
                            val record = AndroidLibrarySyncStore.ListeningFootprintRecord(
                                id = entryId,
                                trackId = attempt.trackId,
                                title = track?.title.orEmpty(),
                                artists = track?.artists.orEmpty(),
                                album = track?.album.orEmpty(),
                                artworkPath = track?.artworkPath,
                                coverUrl = coverUrl,
                                startedAt = startedAt,
                                endedAt = endedAt,
                                listenedSeconds = seconds,
                                endReason = attempt.endReason ?: PlaybackEndReason.STOPPED,
                            )
                            _listeningFootprints.update { list ->
                                (listOf(record) + list.filterNot { it.id == entryId }).take(5_000)
                            }
                        }
                    }
                    is ListeningWrite.AttemptStarted -> Unit
                }
                updatedTrackStat?.let { stat ->
                    _dailyTrackListeningStats.value = if (trackKeyAdded) {
                        trackDayStats.values.sortedBy { it.localDate }
                    } else {
                        _dailyTrackListeningStats.value.map {
                            if (it.localDate == stat.localDate && it.trackId == stat.trackId) stat else it
                        }
                    }
                }
                updatedAttemptStat?.let { stat ->
                    _dailyPlaybackAttemptStats.value = if (attemptKeyAdded) {
                        attemptDayStats.values.sortedBy { it.localDate }
                    } else {
                        _dailyPlaybackAttemptStats.value.map {
                            if (it.localDate == stat.localDate) stat else it
                        }
                    }
                }
                listeningDirty = true
                if (event is ListeningWrite.AttemptFinished ||
                    now - lastListeningPersistAt >= PERIODIC_PERSIST_INTERVAL_MS
                ) {
                    persistListeningLocked(now)
                }
            }
        }
    }

    suspend fun exportSnapshot(): PersistedListening = listeningMutex.withLock {
        PersistedListening(
            tracks = trackDayStats.values.toList(),
            attempts = attemptDayStats.values.toList(),
            recent = _recentlyPlayed.value,
            footprints = _listeningFootprints.value,
        )
    }

    suspend fun restoreSnapshot(persistedListening: PersistedListening) {
        listeningMutex.withLock {
            trackDayStats.clear()
            attemptDayStats.clear()
            persistedListening.tracks.forEach { trackDayStats[it.localDate to it.trackId] = it }
            persistedListening.attempts.forEach { attemptDayStats[it.localDate] = it }
            _dailyTrackListeningStats.value = trackDayStats.values.sortedBy { it.localDate }
            _dailyPlaybackAttemptStats.value = attemptDayStats.values.sortedBy { it.localDate }
            _recentlyPlayed.value = persistedListening.recent
            _listeningFootprints.value = persistedListening.footprints
            listeningDirty = true
            withContext(Dispatchers.IO) {
                persistListeningLocked(System.currentTimeMillis())
            }
        }
    }

    private fun persistListeningLocked(nowMs: Long) {
        if (!listeningDirty) return
        if (!isInitialStateLoaded.get()) return
        val payload = PersistedListening(
            tracks = trackDayStats.values.toList(),
            attempts = attemptDayStats.values.toList(),
            recent = _recentlyPlayed.value,
            footprints = _listeningFootprints.value,
        )
        runCatching { listeningFile.writeTextAtomically(LibrarySyncProtocol.json.encodeToString(payload)) }
        listeningDirty = false
        lastListeningPersistAt = nowMs
    }

    private fun dateOf(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
}
