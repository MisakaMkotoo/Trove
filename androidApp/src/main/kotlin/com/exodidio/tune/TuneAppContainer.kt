package com.exodidio.tune

import android.content.Context
import androidx.annotation.VisibleForTesting
import com.exodidio.tune.lyrics.autosync.AutoSyncCoordinator
import com.exodidio.tune.netease.NeteaseDownloadManager
import com.exodidio.tune.netease.NeteaseRepository
import com.exodidio.tune.netease.NeteaseStreamProxy
import com.exodidio.tune.netease.NeteaseWifiAutoCacheManager
import com.exodidio.tune.player.AndroidPlaybackRuntime
import com.exodidio.tune.player.PlaybackRuntime
import com.exodidio.tune.player.PlaybackStateStore
import com.exodidio.tune.player.TrackLoudnessAnalyzer
import com.exodidio.tune.player.TrackLoudnessAnalyzerEngine
import com.exodidio.tune.sync.AndroidLibrarySyncStore
import com.exodidio.tune.sync.AndroidSyncRuntime
import com.exodidio.tune.sync.RemoteMusicLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Application-scoped dependency and coroutine lifecycle root.
 * Replaces ad-hoc global mutable singletons and unmanaged [CoroutineScope]s with
 * explicit app/session lifecycle boundaries and test injection support.
 */
internal class TuneAppContainer(
    context: Context,
    private val bindLegacyFacades: Boolean = true,
) {
    val appContext: Context = context.applicationContext
    private val rootJob = SupervisorJob()
    val appScope: CoroutineScope = CoroutineScope(rootJob + Dispatchers.IO)

    private val sessionLock = Any()
    @Volatile
    private var currentSessionJob: Job = SupervisorJob(rootJob)
    @Volatile
    private var currentSessionScope: CoroutineScope = CoroutineScope(currentSessionJob + Dispatchers.IO)

    private val serviceCleanupLock = Any()
    @Volatile
    private var pendingServiceCleanup: Job? = null
    val decoderLifecycleMutex = Mutex()

    val sessionScope: CoroutineScope
        get() = currentSessionScope

    val playbackStateStore = PlaybackStateStore()
    val syncStore = AndroidLibrarySyncStore(appContext, appScope)
    val playbackRuntime = PlaybackRuntime(appContext, syncStore, playbackStateStore, appScope)
    val loudnessAnalyzer = TrackLoudnessAnalyzerEngine(appContext, syncStore, appScope)

    init {
        if (bindLegacyFacades) {
            AndroidSyncRuntime.bind(syncStore, appScope)
            AndroidPlaybackRuntime.bind(playbackRuntime)
            TrackLoudnessAnalyzer.bind(loudnessAnalyzer)
            NeteaseRepository.bindScopes(appScope) { sessionScope }
            NeteaseStreamProxy.bindScope(appScope)
            NeteaseDownloadManager.bindScope(appScope)
            NeteaseWifiAutoCacheManager.bindScope(appScope)
            RemoteMusicLibrary.bindScope(appScope)
        }
    }

    /**
     * Registers serialized teardown of an outgoing [com.exodidio.tune.player.PlaybackService]
     * so any restarted service awaits session persistence & native decoder closure before re-opening.
     */
    fun registerServiceCleanup(block: suspend () -> Unit): Job {
        val previous = synchronized(serviceCleanupLock) { pendingServiceCleanup }
        val job = appScope.launch {
            previous?.join()
            block()
        }
        synchronized(serviceCleanupLock) {
            pendingServiceCleanup = job
        }
        job.invokeOnCompletion {
            synchronized(serviceCleanupLock) {
                if (pendingServiceCleanup === job) {
                    pendingServiceCleanup = null
                }
            }
        }
        return job
    }

    suspend fun awaitServiceCleanup() {
        val job = synchronized(serviceCleanupLock) { pendingServiceCleanup } ?: return
        job.join()
    }

    /**
     * Cancels in-flight user-session coroutines (such as NetEase authenticated requests)
     * and allocates a fresh child [sessionScope] rooted under [rootJob].
     */
    fun resetUserSession() {
        val previousJob: Job
        synchronized(sessionLock) {
            previousJob = currentSessionJob
            val nextJob = SupervisorJob(rootJob)
            currentSessionJob = nextJob
            currentSessionScope = CoroutineScope(nextJob + Dispatchers.IO)
        }
        previousJob.cancel()
    }

    /** Tears down container-owned scopes, caches, downloads, and system callbacks. */
    fun shutdown() {
        synchronized(sessionLock) {
            currentSessionJob.cancel()
        }
        loudnessAnalyzer.shutdown()
        playbackRuntime.shutdown()
        if (bindLegacyFacades) {
            AutoSyncCoordinator.releaseIdleEngines()
            NeteaseWifiAutoCacheManager.shutdown(appContext)
            RemoteMusicLibrary.shutdown(appContext)
            NeteaseDownloadManager.shutdown()
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { NeteaseStreamProxy.shutdown() }
            }
        }
        appScope.cancel()
    }

    companion object {
        @Volatile
        private var testOverride: TuneAppContainer? = null

        @Volatile
        private var fallbackInstance: TuneAppContainer? = null

        fun from(context: Context): TuneAppContainer {
            testOverride?.let { return it }
            val app = context.applicationContext
            if (app is TuneApplication) {
                return app.appContainer
            }
            return fallbackInstance ?: synchronized(this) {
                fallbackInstance ?: TuneAppContainer(app).also { fallbackInstance = it }
            }
        }

        @VisibleForTesting
        fun installForTesting(container: TuneAppContainer?) {
            testOverride = container
        }

        @VisibleForTesting
        fun clearFallbackForTesting() {
            synchronized(this) {
                fallbackInstance?.shutdown()
                fallbackInstance = null
            }
        }
    }
}
