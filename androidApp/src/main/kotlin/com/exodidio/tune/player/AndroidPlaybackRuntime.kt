package com.exodidio.tune.player

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.exodidio.tune.library.AudioTarget
import com.exodidio.tune.library.resolveAudioTarget
import com.exodidio.tune.sync.AndroidLibrarySyncStore
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.metadataObject

/** Container-owned composition root for Android playback resolution and control. */
internal class PlaybackRuntime(
    context: Context,
    private val syncStore: AndroidLibrarySyncStore,
    val stateStore: PlaybackStateStore = PlaybackStateStore(),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val appContext: Context = context.applicationContext
    private val resolver: PlaybackItemResolver = PlaybackItemResolver { trackId ->
        val track = syncStore.trackForPlayback(trackId)
        if (track == null) {
            Log.w(PlaybackLogTag, "Resolve failed: track is not in local library id=$trackId")
            null
        } else {
            val storedPath = track.audioPath
            val audioPath = resolvePlayableAudioPath(appContext, storedPath)
            if (audioPath == null) {
                Log.w(PlaybackLogTag, "Resolve failed: audio asset missing id=$trackId storedPath=$storedPath")
                null
            } else {
                val artwork = resolveSyncedAudioFile(appContext.filesDir, track.artworkPath)
                    ?.takeIf(File::isFile)
                    ?.absolutePath
                Log.d(PlaybackLogTag, "Resolved audio id=$trackId path=${audioPath} artwork=${artwork != null}")
                val metadata = track.metadataObject()
                fun firstName(key: String): String = ((metadata?.get(key) as? JsonArray)?.firstOrNull() as? JsonObject)
                    ?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                PlaybackItem(
                    trackId = track.id,
                    title = track.title,
                    artist = playbackArtistNames(metadata, track.artists),
                    audioPath = audioPath,
                    artworkPath = artwork,
                    albumId = track.albumId,
                    analysis = syncStore.analysis(track.id),
                    album = track.album,
                    albumArtist = firstName("album_artists"),
                    trackNumber = track.trackNumber,
                )
            }
        }
    }
    private val cachedController = PlaybackController(
        context = appContext,
        resolver = resolver,
        stateStore = stateStore,
        scope = scope,
        trackLookup = syncStore::trackForPlayback,
    )

    /** Validates a restored queue with one library snapshot, without constructing playback items. */
    suspend fun availableTrackIds(trackIds: Collection<String>): Set<String> {
        if (trackIds.isEmpty()) return emptySet()
        val knownTracks = syncStore.tracks.first() + syncStore.playbackOnlyTracksFlow.value
        return availableSyncedTrackIds(appContext.filesDir, knownTracks, trackIds.toSet()) { uri ->
            contentUriExists(appContext.contentResolver, uri)
        }
    }

    suspend fun resolve(trackId: String): PlaybackItem? = resolver.resolve(trackId)

    fun controller(): PlaybackController = cachedController

    fun shutdown() {
        cachedController.close()
    }
}

/** Legacy facade delegating to the active [PlaybackRuntime] bound by [com.exodidio.tune.TuneAppContainer]. */
internal object AndroidPlaybackRuntime {
    @Volatile
    private var runtime: PlaybackRuntime? = null

    fun bind(runtime: PlaybackRuntime) {
        this.runtime = runtime
    }

    fun initialize(context: Context, syncStore: AndroidLibrarySyncStore) {
        if (runtime != null) return
        synchronized(this) {
            if (runtime == null) {
                runtime = PlaybackRuntime(context.applicationContext, syncStore)
            }
        }
    }

    suspend fun availableTrackIds(trackIds: Collection<String>): Set<String> {
        val active = checkNotNull(runtime) { "AndroidPlaybackRuntime is not initialized" }
        return active.availableTrackIds(trackIds)
    }

    suspend fun resolve(trackId: String): PlaybackItem? {
        val active = checkNotNull(runtime) { "AndroidPlaybackRuntime is not initialized" }
        return active.resolve(trackId)
    }

    fun controller(): PlaybackController {
        val active = checkNotNull(runtime) { "AndroidPlaybackRuntime is not initialized" }
        return active.controller()
    }
}

internal fun playbackArtistNames(metadata: JsonObject?, fallback: String): String =
    ((metadata?.get("artists") as? JsonArray).orEmpty())
        .mapNotNull { artist ->
            ((artist as? JsonObject)?.get("name") as? JsonPrimitive)
                ?.contentOrNull
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        }
        .joinToString(", ")
        .ifBlank { fallback }

internal fun resolveSyncedAudioFile(filesDir: File, storedPath: String?): File? = storedPath?.let { path ->
    File(path).let { candidate -> if (candidate.isAbsolute) candidate else File(filesDir, path) }
}

internal fun contentUriExists(resolver: ContentResolver, uriString: String): Boolean = runCatching {
    resolver.openFileDescriptor(Uri.parse(uriString), "r")?.close()
    true
}.getOrDefault(false)

/**
 * 解析歌曲可播放位置，必须是纯本地动作：远程曲目只返回 URL，
 * 下载交给播放服务/预取在命令锁之外完成，绝不能在这里同步拉整首文件。
 */
internal fun resolvePlayableAudioPath(context: Context, storedPath: String?): String? =
    when (val target = resolveAudioTarget(context.filesDir, storedPath)) {
        is AudioTarget.FileTarget -> target.file.takeIf(File::isFile)?.absolutePath
        is AudioTarget.ContentTarget -> target.uri.takeIf { contentUriExists(context.contentResolver, it) }
        is AudioTarget.RemoteTarget -> target.url
        is AudioTarget.StreamTarget -> target.url
        null -> null
    }

internal fun availableSyncedTrackIds(
    filesDir: File,
    tracks: List<LibraryTrack>,
    requestedTrackIds: Set<String>,
    contentExists: (String) -> Boolean = { false },
): Set<String> {
    val known = tracks.filter { it.id in requestedTrackIds }
    val knownIds = known.mapTo(HashSet(known.size)) { it.id }
    val available = known.asSequence()
        .filter { track ->
            when (val target = resolveAudioTarget(filesDir, track.audioPath)) {
                is AudioTarget.FileTarget -> target.file.isFile
                is AudioTarget.ContentTarget -> contentExists(target.uri)
                is AudioTarget.RemoteTarget -> true
                is AudioTarget.StreamTarget -> true
                null -> false
            }
        }
        .mapTo(LinkedHashSet()) { it.id }
    // 曲库还没恢复完时 ids 不在 tracks 里：先保留，等各自数据源就绪后再解析；
    // 只有明确存在但文件已失效的本地曲目才丢弃。
    requestedTrackIds.filterTo(available) { it !in knownIds }
    return available
}