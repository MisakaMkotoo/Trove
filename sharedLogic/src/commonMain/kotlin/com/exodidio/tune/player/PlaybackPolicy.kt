package com.exodidio.tune.player

fun clampSeekPosition(positionMs: Long, durationMs: Long): Long =
    positionMs.coerceAtLeast(0L).let { position -> if (durationMs > 0L) position.coerceAtMost(durationMs) else position }

/** Queue item IDs are their active-order indexes, as required by Android's MediaSession. */
fun activeQueueItemId(snapshot: PlaybackQueueSnapshot): Long =
    snapshot.currentIndex.takeIf { it in snapshot.activeTrackIds.indices }?.toLong() ?: -1L

/** Drops queue entries no longer represented by the current synced library. */
fun queueForAvailableTracks(
    snapshot: PlaybackQueueSnapshot,
    availableTrackIds: Set<String>,
): PlaybackQueueSnapshot = snapshot.copy(
    originalTrackIds = snapshot.originalTrackIds.filter(availableTrackIds::contains),
    activeTrackIds = snapshot.activeTrackIds.filter(availableTrackIds::contains),
)

/** A natural repeat-off completion releases the decoder; Play then begins the active queue again. */
fun shouldRestartQueueOnResume(
    pausedPositionMs: Long,
    durationMs: Long,
    hasDecoder: Boolean,
): Boolean = !hasDecoder && durationMs > 0L && pausedPositionMs >= durationMs

/** Manual exhaustion rewinds the retained track; natural exhaustion leaves it completed. */
fun stoppedCurrentPosition(reason: PlaybackEndReason, durationMs: Long): Long =
    if (reason == PlaybackEndReason.COMPLETED) durationMs else 0L

/** Pure policy shared by the service ticker and host tests. */
fun shouldStartCrossfade(
    crossfadeSeconds: Int,
    positionMs: Long,
    durationMs: Long,
    hasPreloadedNext: Boolean,
): Boolean {
    if (!hasPreloadedNext || crossfadeSeconds <= 0 || durationMs < 2_000L) return false
    val remainingMs = durationMs - positionMs
    val effectiveFadeMs = minOf(crossfadeSeconds * 1_000L, durationMs / 2)
    return remainingMs in 401..effectiveFadeMs
}

/**
 * Consecutive tracks within the same album (concept/live records) in sequential order
 * prefer pure gapless playback over crossfade when gapless is enabled.
 */
fun shouldPreferGaplessForAlbum(
    gaplessEnabled: Boolean,
    current: PlaybackItem?,
    next: PlaybackItem?,
    isShuffled: Boolean,
): Boolean {
    if (!gaplessEnabled || isShuffled || current == null || next == null) return false
    if (current.trackId == next.trackId) return false
    val sameAlbumId = current.albumId.isNotBlank() && current.albumId == next.albumId
    val sameAlbumTitle = current.album.isNotBlank() && current.album == next.album &&
        (current.albumArtist.isBlank() || next.albumArtist.isBlank() || current.albumArtist == next.albumArtist)
    if (!sameAlbumId && !sameAlbumTitle) return false
    val curNo = current.trackNumber
    val nextNo = next.trackNumber
    if (curNo > 0 && nextNo > 0) {
        return nextNo == curNo + 1 || (nextNo == 1 && curNo > 1)
    }
    return true
}

/** Keep the outgoing gain ramp within the audible remainder of its source. */
fun crossfadeDurationMs(crossfadeSeconds: Int, positionMs: Long, durationMs: Long): Long =
    minOf(
        crossfadeSeconds.coerceAtLeast(0) * 1_000L,
        durationMs.coerceAtLeast(0L) / 2,
        (durationMs - positionMs).coerceAtLeast(0L),
    )

/**
 * The native engine has exactly two source slots. During a fade they belong to
 * the incoming and outgoing tracks, so the queue's following item cannot be
 * loaded until the outgoing slot has been retired.
 */
fun canPreloadNext(isCrossfading: Boolean): Boolean = !isCrossfading

/** An item the native player can resolve from the synced library. */
data class PlaybackItem(
    val trackId: String,
    val title: String,
    val artist: String,
    val audioPath: String,
    val artworkPath: String? = null,
    val albumId: String = "",
    val analysis: TrackAnalysis? = null,
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: Int = 0,
)

/** Visual lifecycle for an automatic native audio crossfade; manual changes never create one. */
data class ArtworkCrossfadeTransition(
    val id: Long,
    val fromArtworkPath: String?,
    val toArtworkPath: String?,
    val durationMs: Long,
)

sealed interface PlaybackState {
    data object Idle : PlaybackState

    /** [resumeIntent]：用户刚点了播放，正在重连在线歌曲；按钮先显示“正在播放”，失败会退回暂停。 */
    data class Preparing(val item: PlaybackItem, val resumeIntent: Boolean = false) : PlaybackState
    data class Playing(
        val item: PlaybackItem,
        val positionMs: Long,
        val durationMs: Long,
        val isBuffering: Boolean = false,
    ) : PlaybackState
    data class Paused(val item: PlaybackItem, val positionMs: Long, val durationMs: Long) : PlaybackState
    data class Failed(val trackId: String?, val reason: String) : PlaybackState
}

/** 播放中，或点了播放正在重连：传输按钮显示“暂停”形态。 */
fun PlaybackState.showsPauseGlyph(): Boolean =
    this is PlaybackState.Playing || (this is PlaybackState.Preparing && resumeIntent)

fun interface PlaybackItemResolver {
    suspend fun resolve(trackId: String): PlaybackItem?
}
