package com.exodidio.tune.netease

import android.content.Context
import com.exodidio.tune.sync.LibraryTrack
import com.exodidio.tune.sync.albumIdFor
import com.exodidio.tune.sync.artistIdFor
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 首页动态分区、新发现页、“我的”页、在线搜索、歌手详情、云盘与广场统一门面：
 * 按领域拆分为 NeteaseHomeDiscoverLoader / NeteaseMineLoader / NeteaseArtistAndRecordsLoader /
 * NeteaseCloudDiskLoader / NeteaseSquareAndSearchLoader。
 */
internal object NeteaseFeedLoader {
    val discover: StateFlow<DiscoverData> get() = NeteaseHomeDiscoverLoader.discover
    val homeFeed: StateFlow<HomeFeedData> get() = NeteaseHomeDiscoverLoader.homeFeed
    val mine: StateFlow<MineData> get() = NeteaseMineLoader.mine
    val artistDetail: StateFlow<NeteaseArtistDetailState> get() = NeteaseArtistAndRecordsLoader.artistDetail
    val albumSubscribedMap: StateFlow<Map<String, Boolean>> get() = NeteaseMineLoader.albumSubscribedMap
    val playRecords: StateFlow<NeteasePlayRecordsState> get() = NeteaseArtistAndRecordsLoader.playRecords
    val recommendedPlaylists: StateFlow<RecommendedPlaylistsState> get() = NeteaseHomeDiscoverLoader.recommendedPlaylists
    val cloudDisk: StateFlow<NeteaseCloudDiskState> get() = NeteaseCloudDiskLoader.cloudDisk
    val discoverSquare: StateFlow<DiscoverSquareState> get() = NeteaseSquareAndSearchLoader.discoverSquare
    val searchHot: StateFlow<List<NeteaseSearchHotItem>> get() = NeteaseSquareAndSearchLoader.searchHot
    val searchHotLoading: StateFlow<Boolean> get() = NeteaseSquareAndSearchLoader.searchHotLoading
    val searchGuess: StateFlow<List<String>> get() = NeteaseSquareAndSearchLoader.searchGuess
    val searchGuessLoading: StateFlow<Boolean> get() = NeteaseSquareAndSearchLoader.searchGuessLoading
    val searchSuggestions: StateFlow<List<String>> get() = NeteaseSquareAndSearchLoader.searchSuggestions
    val searchHistory: StateFlow<List<String>> get() = NeteaseSquareAndSearchLoader.searchHistory
    val recentTracks: StateFlow<List<LibraryTrack>> get() = NeteaseArtistAndRecordsLoader.recentTracks

    fun applyCachedMine(cache: MineCache) = NeteaseMineLoader.applyCachedMine(cache)

    fun resetOnLogout() {
        NeteaseHomeDiscoverLoader.resetOnLogout()
        NeteaseMineLoader.resetOnLogout()
        NeteaseArtistAndRecordsLoader.resetOnLogout()
        NeteaseCloudDiskLoader.resetOnLogout()
        NeteaseSquareAndSearchLoader.resetOnLogout()
    }

    // ---- 搜索与广场 ----
    suspend fun searchOnline(query: String): Result<OnlineSearchResult> =
        NeteaseSquareAndSearchLoader.searchOnline(query)

    fun ensureOnlineArtwork(url: String, onReady: (String) -> Unit) =
        NeteaseSquareAndSearchLoader.ensureOnlineArtwork(url, onReady)

    fun openDiscoverSquare(tab: DiscoverSquareTab = DiscoverSquareTab.Playlists, category: String? = null) =
        NeteaseSquareAndSearchLoader.openDiscoverSquare(tab, category)

    fun selectSquareTab(tab: DiscoverSquareTab) =
        NeteaseSquareAndSearchLoader.selectSquareTab(tab)

    fun selectSquareCategory(category: String) =
        NeteaseSquareAndSearchLoader.selectSquareCategory(category)

    fun selectNewAlbumsArea(area: String) =
        NeteaseSquareAndSearchLoader.selectNewAlbumsArea(area)

    fun loadMoreSquareTopPlaylists() =
        NeteaseSquareAndSearchLoader.loadMoreSquareTopPlaylists()

    fun loadMoreSquareHighQualityPlaylists() =
        NeteaseSquareAndSearchLoader.loadMoreSquareHighQualityPlaylists()

    fun loadSquareRankings() =
        NeteaseSquareAndSearchLoader.loadSquareRankings()

    fun loadMoreSquareNewAlbums() =
        NeteaseSquareAndSearchLoader.loadMoreSquareNewAlbums()

    fun loadMoreSquareTopArtists() =
        NeteaseSquareAndSearchLoader.loadMoreSquareTopArtists()

    fun loadSearchHot(force: Boolean = false) =
        NeteaseSquareAndSearchLoader.loadSearchHot(force)

    fun loadSearchGuess(force: Boolean = false) =
        NeteaseSquareAndSearchLoader.loadSearchGuess(force)

    internal fun buildSearchGuessKeywords(
        recommendSongs: List<NeteaseEntryPayload>,
        newSongs: List<NeteaseEntryPayload>,
        hotItems: List<NeteaseSearchHotItemPayload>,
        shuffle: Boolean = false,
        limit: Int = 12,
    ): List<String> =
        NeteaseSquareAndSearchLoader.buildSearchGuessKeywords(recommendSongs, newSongs, hotItems, shuffle, limit)

    suspend fun fetchSearchSuggestions(keyword: String): List<String> =
        NeteaseSquareAndSearchLoader.fetchSearchSuggestions(keyword)

    fun loadSearchHistory(context: Context) =
        NeteaseSquareAndSearchLoader.loadSearchHistory(context)

    fun recordSearchHistory(context: Context, keyword: String) =
        NeteaseSquareAndSearchLoader.recordSearchHistory(context, keyword)

    fun removeSearchHistory(context: Context, keyword: String) =
        NeteaseSquareAndSearchLoader.removeSearchHistory(context, keyword)

    fun clearSearchHistory(context: Context) =
        NeteaseSquareAndSearchLoader.clearSearchHistory(context)

    internal fun decodeSearchHistory(raw: String?): List<String> =
        NeteaseSquareAndSearchLoader.decodeSearchHistory(raw)

    // ---- 首页与新发现 ----
    fun loadDiscover(force: Boolean = false) = NeteaseHomeDiscoverLoader.loadDiscover(force)

    fun restoreHomeFeedFromCache() = NeteaseHomeDiscoverLoader.restoreHomeFeedFromCache()

    fun loadHomeFeed(force: Boolean = false) = NeteaseHomeDiscoverLoader.loadHomeFeed(force)

    internal fun resolveHomeFeedError(
        hasSession: Boolean,
        hasAnyContent: Boolean,
        blocksError: String?,
        recommendSongsError: String?,
        recommendedError: String?,
        publicFallbackError: String?,
    ): String? = NeteaseHomeDiscoverLoader.resolveHomeFeedError(
        hasSession,
        hasAnyContent,
        blocksError,
        recommendSongsError,
        recommendedError,
        publicFallbackError,
    )

    fun loadRecommendedPlaylistsPage(force: Boolean = false) =
        NeteaseHomeDiscoverLoader.loadRecommendedPlaylistsPage(force)

    fun updateFavoriteRecFromDaily(entries: List<NeteaseEntryRecord>) =
        NeteaseHomeDiscoverLoader.updateFavoriteRecFromDaily(entries)

    // ---- 我的与收藏增量 ----
    fun loadMine(force: Boolean = false) = NeteaseMineLoader.loadMine(force)

    fun loadMoreSavedAlbums() = NeteaseMineLoader.loadMoreSavedAlbums()

    fun isPlaylistSaved(playlistId: String): Boolean = NeteaseMineLoader.isPlaylistSaved(playlistId)

    fun isPlaylistCreated(playlistId: String): Boolean = NeteaseMineLoader.isPlaylistCreated(playlistId)

    fun onPlaylistCreated(context: Context, playlist: DiscoverPlaylist, likedRemoteId: String?) =
        NeteaseMineLoader.onPlaylistCreated(context, playlist, likedRemoteId)

    fun onPlaylistUpdated(context: Context, playlistId: String, name: String, description: String) =
        NeteaseMineLoader.onPlaylistUpdated(context, playlistId, name, description)

    fun onPlaylistDeleted(context: Context, playlistId: String) =
        NeteaseMineLoader.onPlaylistDeleted(context, playlistId)

    fun onPlaylistTrackCountChanged(context: Context, playlistId: String, likedRemoteId: String?, nextCount: Int) =
        NeteaseMineLoader.onPlaylistTrackCountChanged(context, playlistId, likedRemoteId, nextCount)

    fun onPlaylistSubscribed(context: Context, playlist: DiscoverPlaylist, subscribe: Boolean) =
        NeteaseMineLoader.onPlaylistSubscribed(context, playlist, subscribe)

    fun isArtistFollowed(artistId: String): Boolean = NeteaseMineLoader.isArtistFollowed(artistId)

    fun artistCardFallback(artistId: String): MineArtist = NeteaseMineLoader.artistCardFallback(artistId)

    fun onArtistFollowed(context: Context, artist: MineArtist, follow: Boolean) =
        NeteaseMineLoader.onArtistFollowed(context, artist, follow)

    fun isAlbumSubscribed(albumId: String): Boolean = NeteaseMineLoader.isAlbumSubscribed(albumId)

    fun albumCardFallback(albumId: String): MineAlbum = NeteaseMineLoader.albumCardFallback(albumId)

    fun checkAlbumSubscribed(albumId: String, force: Boolean = false) =
        NeteaseMineLoader.checkAlbumSubscribed(albumId, force)

    fun onAlbumSubscribed(context: Context, album: MineAlbum, subscribe: Boolean) =
        NeteaseMineLoader.onAlbumSubscribed(context, album, subscribe)

    // ---- 歌手详情、最近播放与听歌排行 ----
    fun subscribeRecentTracks() = NeteaseArtistAndRecordsLoader.subscribeRecentTracks()

    fun loadArtistDetail(
        artistId: String,
        initialName: String = "",
        initialCoverUrl: String = "",
        force: Boolean = false,
        order: String? = null,
    ) = NeteaseArtistAndRecordsLoader.loadArtistDetail(artistId, initialName, initialCoverUrl, force, order)

    fun switchArtistSongsOrder(order: String) = NeteaseArtistAndRecordsLoader.switchArtistSongsOrder(order)

    fun loadMoreArtistSongs() = NeteaseArtistAndRecordsLoader.loadMoreArtistSongs()

    fun loadMoreArtistAlbums() = NeteaseArtistAndRecordsLoader.loadMoreArtistAlbums()

    fun loadPlayRecords(force: Boolean = false) = NeteaseArtistAndRecordsLoader.loadPlayRecords(force)

    // ---- 云盘 ----
    fun loadCloudDisk(force: Boolean = false) = NeteaseCloudDiskLoader.loadCloudDisk(force)

    fun loadMoreCloudDisk() = NeteaseCloudDiskLoader.loadMoreCloudDisk()

    suspend fun deleteCloudDiskTracks(context: Context, songIds: List<Long>): Result<Unit> =
        NeteaseCloudDiskLoader.deleteCloudDiskTracks(context, songIds)

    // ---- 共享物化工具 ----
    internal fun materializeEntries(entries: List<NeteaseEntryPayload>): List<LibraryTrack> =
        entries.mapNotNull { song ->
            runCatching {
                NeteaseRepository.materializeStreamingTrack(
                    NeteaseEntryRecord(
                        songId = song.songId,
                        title = song.title,
                        artists = song.artists,
                        album = song.album,
                        durationMs = song.durationMs,
                        coverUrl = song.coverUrl,
                        albumId = song.albumId,
                        artistIds = song.artistIds,
                    ),
                )
            }.getOrNull()
        }

    fun buildStreamingTrack(entry: NeteaseEntryRecord, cover: File?): LibraryTrack {
        val albumTitle = entry.album.ifBlank { "未知专辑" }
        val artists = entry.artists.ifBlank { "未知歌手" }
        val artistNames = artists.split(" / ").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf(artists) }
        val albumId = albumIdFor(albumTitle)
        val seconds = entry.durationMs.coerceAtLeast(0L) / 1000L
        val metadata = buildJsonObject {
            put("title", entry.title)
            if (seconds > 0) put("duration", seconds)
            put(
                "artists",
                JsonArray(artistNames.map { name -> buildJsonObject { put("id", artistIdFor(name)); put("name", name) } }),
            )
            put("album", buildJsonObject { put("id", albumId); put("title", albumTitle) })
            if (entry.albumId > 0) put("neteaseAlbumId", entry.albumId)
            if (entry.artistIds.isNotEmpty()) {
                put("neteaseArtistId", entry.artistIds.first())
                put("neteaseArtistIds", JsonArray(entry.artistIds.map { JsonPrimitive(it) }))
            }
            if (entry.coverUrl.isNotBlank()) put("coverUrl", entry.coverUrl)
        }.toString()
        val createdAt = Instant.now().toString()
        return LibraryTrack(
            id = "netease:${entry.songId}",
            title = entry.title,
            artists = artists,
            album = albumTitle,
            albumId = albumId,
            metadataJson = metadata,
            artworkPath = cover?.absolutePath,
            audioPath = "netease://${entry.songId}",
            createdAt = createdAt,
            updatedAt = createdAt,
            sortTitle = entry.title,
            sortArtists = artistNames.first(),
        )
    }
}
