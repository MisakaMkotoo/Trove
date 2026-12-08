package com.exodidio.tune.netease

import java.io.File
import java.io.OutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * 网易云原生 /api 接口统一门面：按认证、媒体流/歌词/评论、目录/详情、推荐/广场、搜索/云盘拆分实现。
 */
private val CoverSizeParamRegex = Regex("[?&]param=\\d+y\\d+")

/** 把网易云封面 URL 统一下调到指定尺寸（替换已有的 ?param=WxH），避免各接口给的缩略尺寸不一致。 */
internal fun tuneNeteaseCoverUrl(url: String, sizePx: Int): String {
    if (!url.startsWith("http", ignoreCase = true)) return url
    if (url.contains("imageView=")) {
        return "${url.substringBefore('?')}?param=${sizePx}y$sizePx"
    }
    if (CoverSizeParamRegex.containsMatchIn(url)) {
        return CoverSizeParamRegex.replace(url, "param=${sizePx}y$sizePx")
    }
    if (url.contains("param=")) return url
    val separator = if (url.contains('?')) '&' else '?'
    return "$url${separator}param=${sizePx}y$sizePx"
}

internal object NeteaseClient {
    internal const val PrivateRadarPlaylistId = "3136952023"

    fun playlistIdFrom(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val patterns = listOf(
            Regex("""playlist[/?].*?id=(\d+)"""),
            Regex("""[?&]id=(\d+)"""),
            Regex("""^(\d{5,})$"""),
        )
        return patterns.firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1) }
    }

    internal fun ensureSessionOk(root: JsonObject) {
        val code = root.stringOrNull("code")?.toIntOrNull()
        if (NeteaseWireTransport.isLoginRequiredCode(code)) {
            val msg = root.stringOrNull("message")?.takeIf(String::isNotBlank)
                ?: root.stringOrNull("msg")?.takeIf(String::isNotBlank)
                ?: "登录已失效，请重新登录网易云"
            throw NeteaseWriteException.LoginRequired(msg)
        }
    }

    /** 取流结果分类：完整音源、试听、登录失效、不可播放（无版权/下架/会员）。 */
    sealed interface NeteaseStream {
        data class Playable(
            val url: String,
            val type: String,
            val durationMs: Long = 0L,
            val sizeBytes: Long = 0L,
        ) : NeteaseStream

        data class Preview(
            val url: String,
            val type: String,
            val durationMs: Long,
        ) : NeteaseStream

        data object LoginRequired : NeteaseStream

        data class Unavailable(val reason: String) : NeteaseStream
    }

    data class SearchSong(
        val songId: Long,
        val title: String,
        val artists: String,
        val durationMs: Long,
        val album: String = "",
        val coverUrl: String = "",
        val albumId: Long = 0L,
        val artistIds: List<Long> = emptyList(),
    )

    data class SearchPlaylist(
        val id: Long,
        val name: String,
        val creator: String,
        val trackCount: Int,
        val coverUrl: String,
    )

    data class SearchArtist(
        val id: Long,
        val name: String,
        val coverUrl: String,
    )

    data class SearchAlbum(
        val id: Long,
        val name: String,
        val artist: String,
        val coverUrl: String,
    )

    data class PlaylistSummary(
        val id: String,
        val name: String,
        val coverUrl: String,
        val trackCount: Int,
        val description: String = "",
    )

    data class LikedPlaylistSummary(
        val id: String,
        val name: String,
        val coverUrl: String,
        val trackCount: Int,
        val description: String = "",
    )

    /** 账号页展示用的登录信息（手机/邮箱由服务端打码后返回）。 */
    @Serializable
    internal data class AccountInfo(
        val nickname: String,
        val uid: String,
        val loginName: String,
        val createdAtMillis: Long,
        val avatarUrl: String = "",
        val signature: String = "",
        val gender: Int = 0,
    ) {
        val isEmailLogin: Boolean get() = loginName.contains("@")
    }

    internal data class UserPlaylistInfo(
        val id: String,
        val name: String,
        val coverUrl: String,
        val trackCount: Int,
        val subscribed: Boolean,
        val specialType: Int,
        val creatorId: String,
        val updateTimeMillis: Long = 0L,
        val privacy: Int = 0,
    )

    internal data class SubscribedArtist(
        val id: String,
        val name: String,
        val coverUrl: String,
    )

    internal data class Toplist(
        val id: String,
        val name: String,
        val coverUrl: String,
        val updateFrequency: String,
    )

    internal typealias HomeBlock = NeteaseHomeBlock

    data class NeteasePhoneLogin(
        val code: Int,
        val message: String,
        val cookie: String?,
    )

    data class SmsCodeSent(
        val code: Int,
        val message: String,
        val cookie: String?,
    )

    data class NeteaseSongComment(
        val commentId: Long,
        val userName: String,
        val avatarUrl: String,
        val content: String,
        val likedCount: Int,
        val timeStr: String,
        val timeMs: Long,
        val ipLocation: String,
        val repliedUser: String? = null,
        val repliedContent: String? = null,
    )

    data class NeteaseSongCommentsPage(
        val hotComments: List<NeteaseSongComment>,
        val comments: List<NeteaseSongComment>,
        val totalCount: Int,
        val hasMore: Boolean,
    )

    // ---- 目录与详情 ----
    suspend fun fetchPlaylist(playlistId: String, cookie: String?): Result<NeteasePlaylistPayload> =
        NeteaseCatalogClient.fetchPlaylist(playlistId, cookie)

    suspend fun fetchPlaylistSummary(playlistId: String, cookie: String?): Result<PlaylistSummary> =
        NeteaseCatalogClient.fetchPlaylistSummary(playlistId, cookie)

    suspend fun fetchUserPlaylists(uid: String, cookie: String?): Result<List<UserPlaylistInfo>> =
        NeteaseCatalogClient.fetchUserPlaylists(uid, cookie)

    suspend fun fetchSubscribedArtists(cookie: String?, limit: Int = 200): Result<List<SubscribedArtist>> =
        NeteaseCatalogClient.fetchSubscribedArtists(cookie, limit)

    suspend fun fetchAlbumDetail(albumId: Long, cookie: String?): Result<NeteasePlaylistPayload> =
        NeteaseCatalogClient.fetchAlbumDetail(albumId, cookie)

    suspend fun fetchArtistTopSongs(artistId: String, cookie: String?): Result<List<NeteaseEntryPayload>> =
        NeteaseCatalogClient.fetchArtistTopSongs(artistId, cookie)

    suspend fun fetchArtistDetail(artistId: String, cookie: String?): Result<NeteaseArtistDetailPayload> =
        NeteaseCatalogClient.fetchArtistDetail(artistId, cookie)

    suspend fun fetchArtistSongsPage(
        artistId: String,
        offset: Int = 0,
        limit: Int = 50,
        order: String = "hot",
        cookie: String?,
    ): Result<NeteaseArtistSongsPagePayload> =
        NeteaseCatalogClient.fetchArtistSongsPage(artistId, offset, limit, order, cookie)

    suspend fun fetchArtistAlbumsPage(
        artistId: String,
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteaseArtistAlbumsPagePayload> =
        NeteaseCatalogClient.fetchArtistAlbumsPage(artistId, offset, limit, cookie)

    suspend fun fetchSubscribedAlbums(
        cookie: String?,
        offset: Int = 0,
        limit: Int = 50,
    ): Result<NeteaseSavedAlbumsPagePayload> =
        NeteaseCatalogClient.fetchSubscribedAlbums(cookie, offset, limit)

    suspend fun fetchAlbumSubscribed(albumId: String, cookie: String?): Result<Boolean> =
        NeteaseCatalogClient.fetchAlbumSubscribed(albumId, cookie)

    suspend fun fetchRecentPlayedSongs(cookie: String?, limit: Int = 100): Result<List<NeteasePlayRecordPayload>> =
        NeteaseCatalogClient.fetchRecentPlayedSongs(cookie, limit)

    suspend fun fetchUserPlayRecords(uid: String, allTime: Boolean, cookie: String?): Result<List<NeteasePlayRecordPayload>> =
        NeteaseCatalogClient.fetchUserPlayRecords(uid, allTime, cookie)

    suspend fun fetchLikedPlaylistSummary(cookie: String?): Result<LikedPlaylistSummary?> =
        NeteaseCatalogClient.fetchLikedPlaylistSummary(cookie)

    suspend fun fetchLikedPlaylistId(cookie: String?): Result<String?> =
        fetchLikedPlaylistSummary(cookie).map { it?.id }

    internal fun parseArtistDetail(root: JsonObject, artistId: String, followedOverride: Boolean? = null): NeteaseArtistDetailPayload =
        NeteaseCatalogClient.parseArtistDetail(root, artistId, followedOverride)

    internal fun parseArtistSongsPage(root: JsonObject): NeteaseArtistSongsPagePayload =
        NeteaseCatalogClient.parseArtistSongsPage(root)

    internal fun parseArtistAlbumsPage(root: JsonObject): NeteaseArtistAlbumsPagePayload =
        NeteaseCatalogClient.parseArtistAlbumsPage(root)

    internal fun parseSubscribedAlbumsPage(root: JsonObject): NeteaseSavedAlbumsPagePayload =
        NeteaseCatalogClient.parseSubscribedAlbumsPage(root)

    internal fun parseAlbumSubscribed(root: JsonObject): Boolean =
        NeteaseCatalogClient.parseAlbumSubscribed(root)

    internal fun parseRecentPlayedSongs(root: JsonObject): List<NeteasePlayRecordPayload> =
        NeteaseCatalogClient.parseRecentPlayedSongs(root)

    internal fun parseUserPlayRecords(root: JsonObject, allTime: Boolean): List<NeteasePlayRecordPayload> =
        NeteaseCatalogClient.parseUserPlayRecords(root, allTime)

    // ---- 媒体流 / 歌词 / 下载 / 评论 ----
    suspend fun fetchSongStream(songId: Long, cookie: String?, preferLossless: Boolean = false): Result<NeteaseStream> =
        NeteaseMediaClient.fetchSongStream(songId, cookie, preferLossless)

    suspend fun fetchSongStreamLevels(songId: Long, cookie: String?, levels: List<String>): Result<NeteaseStream> =
        NeteaseMediaClient.fetchSongStreamLevels(songId, cookie, levels)

    suspend fun fetchLyrics(songId: Long, cookie: String?): Result<String> =
        NeteaseMediaClient.fetchLyrics(songId, cookie)

    suspend fun download(url: String, cookie: String?, target: File): Result<Long> =
        NeteaseMediaClient.download(url, cookie, target)

    suspend fun downloadToOutput(
        url: String,
        cookie: String?,
        expectedBytes: Long = 0L,
        onProgress: (loadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        openOutput: () -> OutputStream,
    ): Result<Long> =
        NeteaseMediaClient.downloadToOutput(url, cookie, expectedBytes, onProgress, openOutput)

    suspend fun fetchSongComments(
        songId: Long,
        limit: Int = 20,
        offset: Int = 0,
        beforeTime: Long = 0L,
        cookie: String?,
    ): Result<NeteaseSongCommentsPage> =
        NeteaseMediaClient.fetchSongComments(songId, limit, offset, beforeTime, cookie)

    // ---- 推荐 / 发现 / 广场 ----
    suspend fun fetchDailyRecommend(cookie: String?, afresh: Boolean = false): Result<NeteasePlaylistPayload> =
        NeteaseExploreClient.fetchDailyRecommend(cookie, afresh)

    suspend fun fetchRadar(cookie: String?): Result<NeteasePlaylistPayload> =
        NeteaseExploreClient.fetchRadar(cookie)

    suspend fun fetchSimilarSongs(songId: Long, limit: Int = 30, offset: Int = 0, cookie: String?): Result<List<NeteaseEntryPayload>> =
        NeteaseExploreClient.fetchSimilarSongs(songId, limit, offset, cookie)

    suspend fun fetchRoamSongs(cookie: String?): Result<List<NeteaseEntryPayload>> =
        NeteaseExploreClient.fetchRoamSongs(cookie)

    suspend fun fetchHeartbeatNext(
        songId: Long,
        startMusicId: Long,
        playlistId: String?,
        cookie: String?,
        count: Int = 1,
    ): Result<List<NeteaseEntryPayload>> =
        NeteaseExploreClient.fetchHeartbeatNext(songId, startMusicId, playlistId, cookie, count)

    suspend fun fetchToplists(cookie: String?): Result<List<Toplist>> =
        NeteaseExploreClient.fetchToplists(cookie)

    suspend fun fetchHomeBlocks(cookie: String?): Result<List<HomeBlock>> =
        NeteaseExploreClient.fetchHomeBlocks(cookie)

    suspend fun fetchRecommendSongs(cookie: String?, limit: Int = 30, afresh: Boolean = false): Result<List<NeteaseEntryPayload>> =
        NeteaseExploreClient.fetchRecommendSongs(cookie, limit, afresh)

    suspend fun fetchNewSongs(cookie: String?, limit: Int = 12): Result<List<NeteaseEntryPayload>> =
        NeteaseExploreClient.fetchNewSongs(cookie, limit)

    suspend fun fetchRecommendedResources(cookie: String?, limit: Int = 30): Result<List<NeteasePlaylistPayload>> =
        NeteaseExploreClient.fetchRecommendedResources(cookie, limit)

    suspend fun fetchRecommendedPlaylists(cookie: String?, limit: Int = 12): Result<List<NeteasePlaylistPayload>> =
        NeteaseExploreClient.fetchRecommendedPlaylists(cookie, limit)

    suspend fun fetchPlaylistCategories(cookie: String?): Result<NeteasePlaylistCatlistPayload> =
        NeteaseExploreClient.fetchPlaylistCategories(cookie)

    suspend fun fetchTopPlaylists(
        cat: String = "全部",
        order: String = "hot",
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteasePlaylistsPagePayload> =
        NeteaseExploreClient.fetchTopPlaylists(cat, order, offset, limit, cookie)

    suspend fun fetchHighQualityPlaylists(
        cat: String = "全部",
        lastTime: Long = 0L,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteasePlaylistsPagePayload> =
        NeteaseExploreClient.fetchHighQualityPlaylists(cat, lastTime, limit, cookie)

    suspend fun fetchNewAlbums(
        area: String = "ALL",
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteaseNewAlbumsPagePayload> =
        NeteaseExploreClient.fetchNewAlbums(area, offset, limit, cookie)

    suspend fun fetchTopArtists(offset: Int = 0, limit: Int = 50, cookie: String?): Result<NeteaseTopArtistsPagePayload> =
        NeteaseExploreClient.fetchTopArtists(offset, limit, cookie)

    suspend fun fmTrashTrack(songId: Long, timeSeconds: Long = 0L, cookie: String?): Result<Unit> =
        NeteaseExploreClient.fmTrashTrack(songId, timeSeconds, cookie)

    internal fun parsePlaylistCatlist(root: JsonObject): NeteasePlaylistCatlistPayload =
        NeteaseExploreClient.parsePlaylistCatlist(root)

    internal fun parseTopPlaylistsPage(root: JsonObject): NeteasePlaylistsPagePayload =
        NeteaseExploreClient.parseTopPlaylistsPage(root)

    internal fun parseHighQualityPlaylistsPage(root: JsonObject): NeteasePlaylistsPagePayload =
        NeteaseExploreClient.parseHighQualityPlaylistsPage(root)

    internal fun parseNewAlbumsPage(root: JsonObject, offset: Int, limit: Int = 30): NeteaseNewAlbumsPagePayload =
        NeteaseExploreClient.parseNewAlbumsPage(root, offset, limit)

    internal fun parseTopArtistsPage(root: JsonObject): NeteaseTopArtistsPagePayload =
        NeteaseExploreClient.parseTopArtistsPage(root)

    // ---- 搜索 / 云盘 ----
    suspend fun searchSongs(keyword: String, limit: Int = 30, cookie: String?): Result<List<SearchSong>> =
        NeteaseSearchAndCloudClient.searchSongs(keyword, limit, cookie)

    suspend fun searchSong(title: String, artist: String, cookie: String?): Result<List<SearchSong>> {
        val keyword = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ").ifBlank { title }
        return searchSongs(keyword, limit = 10, cookie = cookie)
    }

    suspend fun searchPlaylists(keyword: String, limit: Int = 8, cookie: String?): Result<List<SearchPlaylist>> =
        NeteaseSearchAndCloudClient.searchPlaylists(keyword, limit, cookie)

    suspend fun searchArtists(keyword: String, limit: Int = 8, cookie: String?): Result<List<SearchArtist>> =
        NeteaseSearchAndCloudClient.searchArtists(keyword, limit, cookie)

    suspend fun searchAlbums(keyword: String, limit: Int = 8, cookie: String?): Result<List<SearchAlbum>> =
        NeteaseSearchAndCloudClient.searchAlbums(keyword, limit, cookie)

    suspend fun fetchSearchHotDetail(cookie: String?): Result<List<NeteaseSearchHotItemPayload>> =
        NeteaseSearchAndCloudClient.fetchSearchHotDetail(cookie)

    suspend fun fetchSearchSuggest(keyword: String, cookie: String?): Result<NeteaseSearchSuggestPayload> =
        NeteaseSearchAndCloudClient.fetchSearchSuggest(keyword, cookie)

    suspend fun fetchCloudDiskTracks(offset: Int = 0, limit: Int = 100, cookie: String?): Result<NeteaseCloudDiskPagePayload> =
        NeteaseSearchAndCloudClient.fetchCloudDiskTracks(offset, limit, cookie)

    suspend fun deleteCloudTracks(songIds: List<Long>, cookie: String?): Result<Unit> =
        NeteaseSearchAndCloudClient.deleteCloudTracks(songIds, cookie)

    internal fun parseCloudDiskPage(root: JsonObject): NeteaseCloudDiskPagePayload =
        NeteaseSearchAndCloudClient.parseCloudDiskPage(root)

    internal fun parseSearchHotDetail(root: JsonObject): List<NeteaseSearchHotItemPayload> =
        NeteaseSearchAndCloudClient.parseSearchHotDetail(root)

    internal fun parseSearchSuggest(root: JsonObject): NeteaseSearchSuggestPayload =
        NeteaseSearchAndCloudClient.parseSearchSuggest(root)

    // ---- 登录与账号 ----
    internal fun parseAccountInfoResponse(root: JsonObject): AccountInfo =
        NeteaseAuthClient.parseAccountInfoResponse(root)

    suspend fun fetchAccountInfo(cookie: String?): Result<AccountInfo> =
        NeteaseAuthClient.fetchAccountInfo(cookie)

    suspend fun createQrLogin(cookie: String? = null): Result<NeteaseLoginQr> =
        NeteaseAuthClient.createQrLogin(cookie)

    suspend fun pollQrLogin(key: String, cookie: String?): Result<NeteaseQrStatus> =
        NeteaseAuthClient.pollQrLogin(key, cookie)

    suspend fun sendSmsCode(phone: String, countryCode: String, cookie: String?): Result<SmsCodeSent> =
        NeteaseAuthClient.sendSmsCode(phone, countryCode, cookie)

    suspend fun loginBySmsCode(phone: String, countryCode: String, captcha: String, cookie: String?): Result<NeteasePhoneLogin> =
        NeteaseAuthClient.loginBySmsCode(phone, countryCode, captcha, cookie)

    suspend fun loginCellphone(phone: String, password: String, countryCode: String = "86"): Result<NeteasePhoneLogin> =
        NeteaseAuthClient.loginCellphone(phone, password, countryCode)
}
