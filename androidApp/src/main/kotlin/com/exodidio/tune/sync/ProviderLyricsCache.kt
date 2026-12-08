package com.exodidio.tune.sync

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** 进程内歌词缓存：保留对齐前原文以便关闭自动对齐时回退，同时支持切换源后清非手动缓存。 */
internal class ProviderLyricsCache {
    private val lock = Any()
    private val store = ConcurrentHashMap<String, String>()
    private val sources = ConcurrentHashMap<String, String>()
    private val rawStore = ConcurrentHashMap<String, Pair<String, String>>()
    private val manualTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val flows = ConcurrentHashMap<String, MutableStateFlow<String?>>()
    private val sourceFlows = ConcurrentHashMap<String, MutableStateFlow<String?>>()

    fun providerLyrics(trackId: String): Flow<String?> =
        synchronized(lock) {
            flows.getOrPut(trackId) { MutableStateFlow(store[trackId]) }
        }

    fun providerLyricsSource(trackId: String): Flow<String?> =
        synchronized(lock) {
            sourceFlows.getOrPut(trackId) { MutableStateFlow(sources[trackId]) }
        }

    fun currentProviderLyrics(trackId: String): String? =
        synchronized(lock) { store[trackId] }

    fun currentProviderLyricsSource(trackId: String): String? =
        synchronized(lock) { sources[trackId] }

    fun currentProviderLyricsBaseSource(trackId: String): String? =
        synchronized(lock) { rawStore[trackId]?.second }

    fun save(trackId: String, content: String, source: String, manual: Boolean = false) {
        synchronized(lock) {
            if (manual) {
                manualTrackIds.add(trackId)
            }
            if (source != "autosync") {
                rawStore[trackId] = content to source
            }
            store[trackId] = content
            sources[trackId] = source
            flows.getOrPut(trackId) { MutableStateFlow(content) }.value = content
            sourceFlows.getOrPut(trackId) { MutableStateFlow(source) }.value = source
        }
    }

    fun restoreAligned(trackId: String): Boolean {
        synchronized(lock) {
            if (sources[trackId] != "autosync") return false
            val raw = rawStore[trackId]
            if (raw != null) {
                store[trackId] = raw.first
                sources[trackId] = raw.second
                flows[trackId]?.value = raw.first
                sourceFlows[trackId]?.value = raw.second
            } else {
                store.remove(trackId)
                sources.remove(trackId)
                flows[trackId]?.value = null
                sourceFlows[trackId]?.value = null
            }
            return true
        }
    }

    fun restoreAllAligned(): Int {
        var restored = 0
        synchronized(lock) {
            val alignedIds = sources.entries
                .filter { it.value == "autosync" }
                .map { it.key }
            for (trackId in alignedIds) {
                val raw = rawStore[trackId]
                if (raw != null) {
                    store[trackId] = raw.first
                    sources[trackId] = raw.second
                    flows[trackId]?.value = raw.first
                    sourceFlows[trackId]?.value = raw.second
                } else {
                    store.remove(trackId)
                    sources.remove(trackId)
                    flows[trackId]?.value = null
                    sourceFlows[trackId]?.value = null
                }
                restored += 1
            }
        }
        return restored
    }

    fun clearTrack(trackId: String) {
        synchronized(lock) {
            manualTrackIds.remove(trackId)
            store.remove(trackId)
            sources.remove(trackId)
            rawStore.remove(trackId)
            flows[trackId]?.value = null
            sourceFlows[trackId]?.value = null
        }
    }

    fun clearNonManual() {
        synchronized(lock) {
            val toClear = (store.keys + flows.keys + rawStore.keys + sourceFlows.keys)
                .distinct()
                .filter { it !in manualTrackIds }
            for (trackId in toClear) {
                store.remove(trackId)
                sources.remove(trackId)
                rawStore.remove(trackId)
                flows[trackId]?.value = null
                sourceFlows[trackId]?.value = null
            }
        }
    }
}
