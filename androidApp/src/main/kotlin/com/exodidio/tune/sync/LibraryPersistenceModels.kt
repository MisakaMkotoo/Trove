package com.exodidio.tune.sync

import android.util.Log
import com.exodidio.tune.player.DailyPlaybackAttemptStat
import com.exodidio.tune.player.DailyTrackListeningStat
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
internal data class PersistedPlaylist(
    val id: String = "",
    val name: String = "",
    val trackIds: List<String> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
    val metadataJson: String = "{}",
)

@Serializable
internal data class PersistedState(
    /** 结构版本：字段变更时递增；旧文件缺字段用默认值兼容。 */
    val version: Int = 1,
    val favorites: List<String> = emptyList(),
    val hidden: List<String> = emptyList(),
    val onlineFavorites: List<ImportedTrackData> = emptyList(),
    val onlinePlaylistTracks: List<ImportedTrackData> = emptyList(),
    val artworkPaths: Map<String, String> = emptyMap(),
    val artistArtworkKeys: Map<String, String> = emptyMap(),
    val playlists: List<PersistedPlaylist> = emptyList(),
)

@Serializable
internal data class ImportedTrackData(
    val id: String = "",
    val title: String = "",
    val artists: String = "",
    val album: String = "",
    val albumId: String = "",
    val metadataJson: String = "{}",
    val artworkPath: String? = null,
    val audioPath: String? = null,
    val createdAt: String = "",
    val artworkKey: String? = null,
    val discNumber: Int = 0,
    val trackNumber: Int = 0,
    val playCount: Int = 0,
    val syncOrder: Int = 0,
)

@Serializable
internal data class PersistedListening(
    val tracks: List<DailyTrackListeningStat> = emptyList(),
    val attempts: List<DailyPlaybackAttemptStat> = emptyList(),
    val recent: List<AndroidLibrarySyncStore.RecentPlayRecord> = emptyList(),
    val footprints: List<AndroidLibrarySyncStore.ListeningFootprintRecord> = emptyList(),
)

@Serializable
internal data class PersistedTrackAnalysis(
    val trackId: String = "",
    val loudnessLufs: Float = -14f,
    val truePeak: Float = 0f,
)

internal fun ImportedTrackData.toLibraryTrackOrNull(): LibraryTrack? {
    if (id.isBlank()) return null
    return LibraryTrack(
        id = id,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        metadataJson = metadataJson,
        artworkPath = artworkPath,
        audioPath = audioPath,
        createdAt = createdAt,
        updatedAt = createdAt,
        sortTitle = title,
        sortArtists = artists,
    )
}

internal fun LibraryTrack.toImportedData(): ImportedTrackData = ImportedTrackData(
    id = id,
    title = title,
    artists = artists,
    album = album,
    albumId = albumId,
    metadataJson = metadataJson,
    artworkPath = artworkPath,
    audioPath = audioPath,
    createdAt = createdAt,
    artworkKey = artworkKey,
    discNumber = discNumber,
    trackNumber = trackNumber,
    playCount = playCount,
    syncOrder = syncOrder,
)

internal fun ImportedTrackData.toScannedLibraryTrack(): LibraryTrack? {
    if (id.isBlank()) return null
    return LibraryTrack(
        id = id,
        title = title,
        artists = artists,
        album = album,
        albumId = albumId,
        artworkKey = artworkKey,
        playCount = playCount,
        createdAt = createdAt,
        updatedAt = createdAt,
        discNumber = discNumber,
        trackNumber = trackNumber,
        syncOrder = syncOrder,
        metadataJson = metadataJson,
        artworkPath = artworkPath,
        audioPath = audioPath,
        sortTitle = title,
        sortArtists = artists,
    )
}

/**
 * 读取 JSON；解析失败时不静默清空：把坏文件改名备份为 `.corrupt`，本次按空状态继续。
 */
internal inline fun <T> File.readJsonOrBackup(fallback: T, decode: (String) -> T): T {
    if (!isFile) return fallback
    return runCatching { decode(readText()) }.getOrElse { err ->
        Log.w("TuneLibrary", "corrupt data ${name}, backing up", err)
        runCatching {
            val backup = File(parentFile, "$name.corrupt")
            if (backup.exists()) backup.delete()
            renameTo(backup)
        }
        fallback
    }
}
