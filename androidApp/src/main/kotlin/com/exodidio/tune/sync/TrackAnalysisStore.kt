package com.exodidio.tune.sync

import com.exodidio.tune.player.TrackAnalysis
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/** 本地曲目响度（LUFS / True Peak）分析缓存与批量节流持久化。 */
internal class TrackAnalysisStore(
    private val analysesFile: File,
    private val scope: CoroutineScope? = null,
) {
    private val analyses = ConcurrentHashMap<String, TrackAnalysis>()
    private val analysesWriteMutex = Mutex()
    private val dirtyCount = AtomicInteger(0)
    private val flushLock = Any()
    private var scheduledFlushJob: Job? = null

    fun loadFromDisk() {
        analysesFile.readJsonOrBackup(emptyList<PersistedTrackAnalysis>()) { raw ->
            LibrarySyncProtocol.json.decodeFromString<List<PersistedTrackAnalysis>>(raw)
        }.forEach { item ->
            if (item.trackId.isNotBlank()) {
                analyses[item.trackId] = TrackAnalysis(item.loudnessLufs, item.truePeak)
            }
        }
    }

    fun get(trackId: String): TrackAnalysis? = analyses[trackId]

    fun snapshot(): Map<String, TrackAnalysis> = analyses.toMap()

    suspend fun save(trackId: String, analysis: TrackAnalysis) {
        if (trackId.isBlank()) return
        analyses[trackId] = analysis
        val pending = dirtyCount.incrementAndGet()
        if (scope == null || pending >= BATCH_FLUSH_THRESHOLD) {
            flushIfDirty()
            return
        }
        synchronized(flushLock) {
            if (scheduledFlushJob?.isActive != true) {
                scheduledFlushJob = scope.launch(Dispatchers.IO) {
                    delay(FLUSH_DEBOUNCE_MS.milliseconds)
                    flushIfDirty()
                }
            }
        }
    }

    suspend fun flushIfDirty() {
        if (dirtyCount.get() == 0) return
        withContext(Dispatchers.IO) {
            analysesWriteMutex.withLock {
                val pending = dirtyCount.getAndSet(0)
                if (pending == 0) return@withLock
                val payload = analyses.entries.map { (id, value) ->
                    PersistedTrackAnalysis(
                        trackId = id,
                        loudnessLufs = value.loudnessLufs,
                        truePeak = value.truePeak,
                    )
                }
                runCatching {
                    analysesFile.writeTextAtomically(LibrarySyncProtocol.json.encodeToString(payload))
                }.onFailure {
                    dirtyCount.addAndGet(pending)
                }
            }
        }
    }

    companion object {
        private const val BATCH_FLUSH_THRESHOLD = 10
        private const val FLUSH_DEBOUNCE_MS = 1_500L
    }
}
