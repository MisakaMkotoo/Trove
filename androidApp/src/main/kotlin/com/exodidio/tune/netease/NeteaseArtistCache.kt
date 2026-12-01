package com.exodidio.tune.netease

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CachedArtistDetail(
    val fetchedAt: Long = 0L,
    val state: NeteaseArtistDetailState = NeteaseArtistDetailState(),
)

/**
 * 网易云歌手详情的磁盘缓存（跨进程复用）：
 * 打开先出缓存再按首页同款"每天 06:00 日界"决定是否联网刷新；保留最近 12 位歌手。
 */
internal object NeteaseArtistCache {
    private const val FileName = "netease-artist-detail.json"
    private const val MaxEntries = 12
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun file(context: Context): File = File(context.filesDir, FileName)

    private suspend fun readAll(context: Context): Map<String, CachedArtistDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val target = file(context)
            if (!target.isFile) return@runCatching emptyMap()
            json.decodeFromString<Map<String, CachedArtistDetail>>(target.readText())
        }.getOrDefault(emptyMap())
    }

    suspend fun read(context: Context, artistId: String): CachedArtistDetail? =
        readAll(context)[artistId]?.takeIf { it.fetchedAt > 0L }

    fun isFresh(detail: CachedArtistDetail, now: Long = System.currentTimeMillis()): Boolean =
        HomeFeedCache.isFresh(detail.fetchedAt, now)

    suspend fun write(context: Context, state: NeteaseArtistDetailState) = withContext(Dispatchers.IO) {
        if (state.artistId.isBlank() || state.songs.isEmpty() && state.albums.isEmpty()) return@withContext
        runCatching {
            val merged = readAll(context).toMutableMap()
            merged[state.artistId] = CachedArtistDetail(
                fetchedAt = System.currentTimeMillis(),
                state = state.copy(loading = false, error = null, loadingMoreSongs = false, loadingMoreAlbums = false),
            )
            val trimmed = merged.entries
                .sortedByDescending { it.value.fetchedAt }
                .take(MaxEntries)
                .associate { it.key to it.value }
            val bytes = json.encodeToString(trimmed).toByteArray(Charsets.UTF_8)
            val target = file(context)
            val temp = File(context.filesDir, ".$FileName-${UUID.randomUUID()}.tmp")
            try {
                temp.outputStream().use { output ->
                    output.write(bytes)
                    output.fd.sync()
                }
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } finally {
                temp.delete()
            }
        }
    }
}
