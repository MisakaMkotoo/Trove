package com.exodidio.tune.netease

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object NeteaseCatalogClient {
    suspend fun fetchPlaylist(playlistId: String, cookie: String?): Result<NeteasePlaylistPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestApi(
                    "/api/v6/playlist/detail",
                    mapOf("id" to playlistId, "n" to "100000", "s" to "0"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val playlist = root["playlist"]?.jsonObject ?: error("歌单不存在或无法访问")
                val id = playlist.string("id").ifBlank { playlistId }
                val name = playlist.string("name").ifBlank { "网易云歌单" }
                val cover = playlist.string("coverImgUrl")
                val remoteTrackCount = playlist.string("trackCount").toIntOrNull() ?: 0
                val tracks = playlist["tracks"]?.jsonArrayOrNull().orEmpty()
                val trackIds = playlist["trackIds"]?.jsonArrayOrNull().orEmpty()
                    .mapNotNull { it.jsonObjectOrNull()?.get("id")?.jsonPrimitive?.contentOrNull?.toLongOrNull() }
                val parsed = tracks.mapNotNull { parseNeteaseTrack(it.jsonObjectOrNull() ?: return@mapNotNull null, cover) }
                val orderedIds = trackIds.distinct()
                val entries = if (orderedIds.isNotEmpty()) {
                    val parsedById = parsed.associateBy { it.songId }
                    val missing = orderedIds.filterNot { it in parsedById }
                    val fetchedById = if (missing.isNotEmpty()) {
                        fetchTrackDetails(missing, cover, cookie).associateBy { it.songId }
                    } else {
                        emptyMap()
                    }
                    val allById = HashMap<Long, NeteaseEntryPayload>(parsedById.size + fetchedById.size).apply {
                        putAll(parsedById)
                        putAll(fetchedById)
                    }
                    val ordered = orderedIds.mapNotNull { allById[it] }
                    if (ordered.isNotEmpty()) ordered else parsed.distinctBy { it.songId }
                } else {
                    parsed.distinctBy { it.songId }
                }
                val resolvedCount = maxOf(remoteTrackCount, orderedIds.size, entries.size)
                Log.d(
                    "NeteaseClient",
                    "playlist id=$id tracks=${parsed.size} trackIds=${orderedIds.size} hydrated=${entries.size} remoteCount=$remoteTrackCount",
                )
                NeteasePlaylistPayload(
                    id = id,
                    name = name,
                    coverUrl = cover,
                    entries = entries,
                    description = playlist.string("description"),
                    remoteTrackCount = resolvedCount,
                    privacy = playlist.stringOrNull("privacy")?.toIntOrNull() ?: 0,
                    subscribed = playlist.stringOrNull("subscribed")?.toBooleanStrictOrNull(),
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Log.w("NeteaseClient", "fetchPlaylist failed id=$playlistId err=${err.message}")
            }
        }

    suspend fun fetchTrackDetails(ids: List<Long>, fallbackCover: String, cookie: String?): List<NeteaseEntryPayload> {
        val uniqueIds = ids.distinct()
        if (uniqueIds.isEmpty()) return emptyList()
        val semaphore = Semaphore(3)
        return coroutineScope {
            uniqueIds.chunked(500).map { chunk ->
                async(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    semaphore.withPermit {
                        val body = chunk.joinToString(",", prefix = "[", postfix = "]") { """{"id":$it}""" }
                        val root = NeteaseWireTransport.requestApi(
                            "/api/v3/song/detail",
                            mapOf("c" to body),
                            cookie,
                        )
                        val code = root.stringOrNull("code")?.toIntOrNull()
                        if (code != null && code != 200) {
                            val msg = root.stringOrNull("message") ?: root.stringOrNull("msg") ?: "code=$code"
                            error("获取歌曲详情失败（$msg）")
                        }
                        val songs = root["songs"]?.jsonArrayOrNull() ?: error("歌曲详情响应格式异常")
                        songs.mapNotNull { element ->
                            parseNeteaseTrack(element.jsonObjectOrNull() ?: return@mapNotNull null, fallbackCover)
                        }
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /** 歌单摘要：只取名称/封面/数量，不解析歌曲，用于首页雷达卡片。 */
    suspend fun fetchPlaylistSummary(playlistId: String, cookie: String?): Result<NeteaseClient.PlaylistSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestApi(
                    "/api/v6/playlist/detail",
                    mapOf("id" to playlistId, "n" to "0", "s" to "0"),
                    cookie,
                )
                val playlist = root["playlist"]?.jsonObject ?: error("歌单不存在或无法访问")
                NeteaseClient.PlaylistSummary(
                    id = playlist.string("id").ifBlank { playlistId },
                    name = playlist.string("name").ifBlank { "网易云歌单" },
                    coverUrl = playlist.string("coverImgUrl"),
                    trackCount = playlist.string("trackCount").toIntOrNull() ?: 0,
                    description = playlist.string("description"),
                )
            }
        }

    /** 登录用户的全部歌单（自建 + 收藏），用 creatorId 区分。 */
    suspend fun fetchUserPlaylists(uid: String, cookie: String?): Result<List<NeteaseClient.UserPlaylistInfo>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/user/playlist",
                    mapOf("uid" to uid, "offset" to "0", "limit" to "1000"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val list = root["playlist"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj.string("id").ifBlank { return@mapNotNull null }
                    val name = obj.string("name").ifBlank { return@mapNotNull null }
                    NeteaseClient.UserPlaylistInfo(
                        id = id,
                        name = name,
                        coverUrl = obj.string("coverImgUrl"),
                        trackCount = obj.string("trackCount").toIntOrNull() ?: 0,
                        subscribed = obj.string("subscribed").equals("true", ignoreCase = true),
                        specialType = obj.string("specialType").toIntOrNull() ?: 0,
                        creatorId = obj["creator"]?.jsonObjectOrNull()?.string("userId").orEmpty(),
                        updateTimeMillis = obj.stringOrNull("updateTime")?.toLongOrNull() ?: 0L,
                        privacy = obj.stringOrNull("privacy")?.toIntOrNull() ?: 0,
                    )
                }
                Log.d("NeteaseClient", "user playlists uid=$uid playlists=${list.size}")
                list
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 我关注的歌手。 */
    suspend fun fetchSubscribedArtists(cookie: String?, limit: Int = 200): Result<List<NeteaseClient.SubscribedArtist>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/artist/sublist",
                    mapOf("limit" to "$limit", "offset" to "0", "total" to "true"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val list = root["data"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj.string("id").ifBlank { return@mapNotNull null }
                    val name = obj.string("name").ifBlank { return@mapNotNull null }
                    val cover = obj.string("picUrl")
                        .ifBlank { obj.string("img1v1Url") }
                        .ifBlank { obj.string("avatar") }
                    NeteaseClient.SubscribedArtist(id, name, cover)
                }
                Log.d("NeteaseClient", "artists=${list.size} missingCover=${list.count { it.coverUrl.isBlank() }}")
                list
            }
        }

    /** 专辑详情：专辑信息 + 曲目，用于“前往专辑”的在线页。 */
    suspend fun fetchAlbumDetail(albumId: Long, cookie: String?): Result<NeteasePlaylistPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.request("/api/v1/album/$albumId", emptyMap(), cookie)
                NeteaseClient.ensureSessionOk(root)
                val album = root["album"]?.jsonObjectOrNull() ?: error("专辑不存在或无法访问")
                val name = album.string("name").ifBlank { "专辑" }
                val cover = album.string("picUrl").ifBlank { album.string("blurPicUrl") }
                val songs = root["songs"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    element.jsonObjectOrNull()?.let { parseNeteaseTrack(it, cover) }
                }.distinctBy { it.songId }
                Log.d("NeteaseClient", "album id=$albumId songs=${songs.size} code=${root.string("code")}")
                if (songs.isEmpty()) error("专辑返回为空（code=${root.string("code")}）")
                NeteasePlaylistPayload(albumId.toString(), name, cover, songs)
            }
        }

    /** 歌手热门歌曲（兼容旧调用）。 */
    suspend fun fetchArtistTopSongs(artistId: String, cookie: String?): Result<List<NeteaseEntryPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi("/api/artist/top/song", mapOf("id" to artistId), cookie)
                NeteaseClient.ensureSessionOk(root)
                val songs = root["songs"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    element.jsonObjectOrNull()?.let { parseNeteaseTrack(it, "") }
                }.distinctBy { it.songId }
                Log.d("NeteaseClient", "artistTop id=$artistId songs=${songs.size} code=${root.string("code")}")
                if (songs.isEmpty()) error("歌手歌曲为空（code=${root.string("code")}）")
                songs
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 歌手详情（头部信息 + 关注状态）。 */
    suspend fun fetchArtistDetail(artistId: String, cookie: String?): Result<NeteaseArtistDetailPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                coroutineScope {
                    val headJob = async {
                        runCatching {
                            NeteaseWireTransport.requestWeapi(
                                "/api/artist/head/info/get",
                                mapOf("id" to artistId),
                                cookie,
                            ).also { NeteaseClient.ensureSessionOk(it) }
                        }
                    }
                    val profileJob = async {
                        runCatching {
                            NeteaseWireTransport.requestWeapi(
                                "/api/v1/artist/$artistId",
                                emptyMap(),
                                cookie,
                            ).also { NeteaseClient.ensureSessionOk(it) }
                        }
                    }
                    val headResult = headJob.await()
                    val profileResult = profileJob.await()
                    (headResult.exceptionOrNull() as? NeteaseWriteException.LoginRequired)?.let { throw it }
                    (profileResult.exceptionOrNull() as? NeteaseWriteException.LoginRequired)?.let { throw it }
                    val headRoot = headResult.getOrNull()
                    val profileRoot = profileResult.getOrNull()
                    val followed = profileRoot?.get("artist")?.jsonObjectOrNull()
                        ?.stringOrNull("followed")?.toBooleanStrictOrNull()
                    val primary = headRoot?.let {
                        runCatching { parseArtistDetail(it, artistId, followed) }.getOrNull()
                    }
                    val detail = primary ?: profileRoot?.let { parseArtistDetail(it, artistId, followed) }
                        ?: error("无法获取歌手详情")
                    Log.d("NeteaseClient", "artistDetail id=$artistId name=${detail.name} followed=${detail.followed}")
                    detail
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 歌手全部歌曲分页（order: "hot" 或 "time"）。 */
    suspend fun fetchArtistSongsPage(
        artistId: String,
        offset: Int = 0,
        limit: Int = 50,
        order: String = "hot",
        cookie: String?,
    ): Result<NeteaseArtistSongsPagePayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/v1/artist/songs",
                    mapOf(
                        "id" to artistId,
                        "private_cloud" to "true",
                        "work_type" to "1",
                        "order" to order,
                        "offset" to "$offset",
                        "limit" to "$limit",
                    ),
                    cookie,
                )
                val code = root.stringOrNull("code")?.toIntOrNull()
                NeteaseClient.ensureSessionOk(root)
                if (code != null && code != 200) {
                    error(root.stringOrNull("message") ?: root.stringOrNull("msg") ?: "获取歌手歌曲失败（$code）")
                }
                parseArtistSongsPage(root).also {
                    Log.d("NeteaseClient", "artistSongs id=$artistId offset=$offset count=${it.songs.size} more=${it.hasMore} total=${it.total}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 歌手专辑列表分页。 */
    suspend fun fetchArtistAlbumsPage(
        artistId: String,
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteaseArtistAlbumsPagePayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/artist/albums/$artistId",
                    mapOf("offset" to "$offset", "limit" to "$limit", "total" to "true"),
                    cookie,
                )
                val code = root.stringOrNull("code")?.toIntOrNull()
                NeteaseClient.ensureSessionOk(root)
                if (code != null && code != 200) {
                    error(root.stringOrNull("message") ?: root.stringOrNull("msg") ?: "获取歌手专辑失败（$code）")
                }
                parseArtistAlbumsPage(root).also {
                    Log.d("NeteaseClient", "artistAlbums id=$artistId offset=$offset count=${it.albums.size} more=${it.hasMore}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 我收藏的专辑列表分页。 */
    suspend fun fetchSubscribedAlbums(
        cookie: String?,
        offset: Int = 0,
        limit: Int = 50,
    ): Result<NeteaseSavedAlbumsPagePayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/album/sublist",
                    mapOf("offset" to "$offset", "limit" to "$limit", "total" to "true"),
                    cookie,
                )
                NeteaseWriteApi.ensureWriteSuccess(root)
                parseSubscribedAlbumsPage(root).also {
                    Log.d("NeteaseClient", "subAlbums offset=$offset count=${it.albums.size} total=${it.total} more=${it.hasMore}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 检查单张专辑的动态收藏状态。 */
    suspend fun fetchAlbumSubscribed(albumId: String, cookie: String?): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/album/detail/dynamic",
                    mapOf("id" to albumId),
                    cookie,
                )
                NeteaseWriteApi.ensureWriteSuccess(root)
                parseAlbumSubscribed(root)
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 云端最近播放单曲（最多 100 条）。 */
    suspend fun fetchRecentPlayedSongs(
        cookie: String?,
        limit: Int = 100,
    ): Result<List<NeteasePlayRecordPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/play-record/song/list",
                    mapOf("limit" to "$limit"),
                    cookie,
                )
                NeteaseWriteApi.ensureWriteSuccess(root)
                parseRecentPlayedSongs(root).also {
                    Log.d("NeteaseClient", "recentPlayed count=${it.size}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 听歌排行（allTime = false 为最近一周，true 为所有时间）。 */
    suspend fun fetchUserPlayRecords(
        uid: String,
        allTime: Boolean,
        cookie: String?,
    ): Result<List<NeteasePlayRecordPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                if (uid.isBlank()) throw NeteaseWriteException.LoginRequired("无法获取网易云账号")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/v1/play/record",
                    mapOf("uid" to uid, "type" to if (allTime) "0" else "1"),
                    cookie,
                )
                parseUserPlayRecords(root, allTime).also {
                    Log.d("NeteaseClient", "playRecord allTime=$allTime count=${it.size}")
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 登录用户“我喜欢的音乐”的摘要：首页只展示封面/名称/数量，不拉整份歌曲列表。 */
    suspend fun fetchLikedPlaylistSummary(cookie: String?): Result<NeteaseClient.LikedPlaylistSummary?> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val account = NeteaseWireTransport.requestWeapi("/api/nuser/account/get", emptyMap(), cookie)
                val uid = NeteaseAuthClient.parseAccountInfoResponse(account).uid
                Log.d("NeteaseClient", "hb account uid=$uid")
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/user/playlist",
                    mapOf("uid" to uid, "offset" to "0", "limit" to "1000", "includeVideo" to "true"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val playlists = root["playlist"]?.jsonArrayOrNull().orEmpty().mapNotNull { it.jsonObjectOrNull() }
                Log.d("NeteaseClient", "hb playlists=${playlists.size}")
                val liked = playlists.firstOrNull { it.stringOrNull("specialType") == "5" }
                Log.d("NeteaseClient", "hb liked id=${liked?.stringOrNull("id")} total=${playlists.size}")
                liked?.let { playlist ->
                    val id = playlist.stringOrNull("id")?.takeIf { it.all(Char::isDigit) }
                        ?: return@runCatching null
                    NeteaseClient.LikedPlaylistSummary(
                        id = id,
                        name = playlist.stringOrNull("name").orEmpty(),
                        coverUrl = playlist.stringOrNull("coverImgUrl").orEmpty(),
                        trackCount = playlist.stringOrNull("trackCount")?.toIntOrNull() ?: 0,
                        description = playlist.stringOrNull("description").orEmpty(),
                    )
                }
            }
        }

    fun parseArtistDetail(
        root: JsonObject,
        artistId: String,
        followedOverride: Boolean? = null,
    ): NeteaseArtistDetailPayload {
        val dataObj = root["data"]?.jsonObjectOrNull()
        val artist = dataObj?.get("artist")?.jsonObjectOrNull()
            ?: root["artist"]?.jsonObjectOrNull()
            ?: dataObj
            ?: error("歌手不存在或无法访问")
        val name = artist.string("name").ifBlank { error("歌手名称为空") }
        val cover = artist.string("avatar")
            .ifBlank { artist.string("cover") }
            .ifBlank { artist.string("picUrl") }
            .ifBlank { artist.string("img1v1Url") }
        val alias = buildList {
            (artist["alias"] as? JsonArray).orEmpty().forEach { elem ->
                elem.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank)?.let(::add)
            }
            (artist["transNames"] as? JsonArray).orEmpty().forEach { elem ->
                elem.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank)?.let(::add)
            }
        }.distinct()
        return NeteaseArtistDetailPayload(
            id = artist.string("id").ifBlank { artistId },
            name = name,
            coverUrl = cover,
            description = artist.string("briefDesc").ifBlank { artist.string("description") },
            alias = alias,
            musicCount = artist.stringOrNull("musicSize")?.toIntOrNull() ?: 0,
            albumCount = artist.stringOrNull("albumSize")?.toIntOrNull() ?: 0,
            mvCount = artist.stringOrNull("mvSize")?.toIntOrNull() ?: 0,
            followed = followedOverride ?: artist.stringOrNull("followed")?.toBooleanStrictOrNull(),
        )
    }

    fun parseArtistSongsPage(root: JsonObject): NeteaseArtistSongsPagePayload {
        val songs = root["songs"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            element.jsonObjectOrNull()?.let { parseNeteaseTrack(it, "") }
        }.distinctBy { it.songId }
        val total = root.stringOrNull("total")?.toIntOrNull() ?: songs.size
        val hasMore = root.stringOrNull("more")?.toBooleanStrictOrNull() ?: false
        return NeteaseArtistSongsPagePayload(songs = songs, hasMore = hasMore, total = total)
    }

    fun parseArtistAlbumsPage(root: JsonObject): NeteaseArtistAlbumsPagePayload {
        val albums = root["hotAlbums"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.string("id").ifBlank { return@mapNotNull null }
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            val artistName = (obj["artists"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonObjectOrNull()?.string("name")?.takeIf(String::isNotBlank) }
                .joinToString(" / ")
                .ifBlank { obj["artist"]?.jsonObjectOrNull()?.string("name").orEmpty() }
            NeteaseArtistAlbumPayload(
                id = id,
                name = name,
                artistName = artistName,
                coverUrl = obj.string("picUrl").ifBlank { obj.string("blurPicUrl") },
                trackCount = obj.stringOrNull("size")?.toIntOrNull() ?: 0,
                publishTimeMs = obj.stringOrNull("publishTime")?.toLongOrNull() ?: 0L,
            )
        }
        val hasMore = root.stringOrNull("more")?.toBooleanStrictOrNull() ?: false
        return NeteaseArtistAlbumsPagePayload(albums = albums, hasMore = hasMore)
    }

    fun parseSubscribedAlbumsPage(root: JsonObject): NeteaseSavedAlbumsPagePayload {
        val albums = root["data"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.string("id").ifBlank { return@mapNotNull null }
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            val artistName = (obj["artists"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonObjectOrNull()?.string("name")?.takeIf(String::isNotBlank) }
                .joinToString(" / ")
                .ifBlank { obj["artist"]?.jsonObjectOrNull()?.string("name").orEmpty() }
            NeteaseSavedAlbumPayload(
                id = id,
                name = name,
                artistName = artistName,
                coverUrl = obj.string("picUrl").ifBlank { obj.string("blurPicUrl") },
                trackCount = obj.stringOrNull("size")?.toIntOrNull()
                    ?: obj.stringOrNull("songCount")?.toIntOrNull()
                    ?: 0,
                subTimeMs = obj.stringOrNull("subTime")?.toLongOrNull() ?: 0L,
            )
        }
        val hasMore = root.stringOrNull("hasMore")?.toBooleanStrictOrNull() ?: false
        val total = root.stringOrNull("count")?.toIntOrNull() ?: albums.size
        return NeteaseSavedAlbumsPagePayload(albums = albums, hasMore = hasMore, total = total)
    }

    fun parseAlbumSubscribed(root: JsonObject): Boolean =
        root.stringOrNull("isSub")?.toBooleanStrictOrNull()
            ?: root.stringOrNull("subscribed")?.toBooleanStrictOrNull()
            ?: false

    fun parseRecentPlayedSongs(root: JsonObject): List<NeteasePlayRecordPayload> {
        val list = root["data"]?.jsonObjectOrNull()?.get("list")?.jsonArrayOrNull().orEmpty()
        val dedup = LinkedHashMap<Long, NeteasePlayRecordPayload>()
        for (element in list) {
            val obj = element.jsonObjectOrNull() ?: continue
            val songObj = obj["data"]?.jsonObjectOrNull()
                ?: obj["song"]?.jsonObjectOrNull()
                ?: continue
            val song = parseNeteaseTrack(songObj, "") ?: continue
            val playedAtMs = obj.stringOrNull("playTime")?.toLongOrNull() ?: 0L
            val existing = dedup[song.songId]
            if (existing == null || playedAtMs > existing.playedAtMs) {
                dedup[song.songId] = NeteasePlayRecordPayload(song = song, playedAtMs = playedAtMs)
            }
        }
        return dedup.values.toList()
    }

    fun parseUserPlayRecords(root: JsonObject, allTime: Boolean): List<NeteasePlayRecordPayload> {
        val code = root.stringOrNull("code")?.toIntOrNull() ?: 200
        if (code == -2) {
            throw NeteaseWriteException.ServerError(-2, "账号开启了听歌排行隐私保护，无法查看")
        }
        if (code != 200) {
            NeteaseWriteApi.ensureWriteSuccess(root)
        }
        val primaryKey = if (allTime) "allData" else "weekData"
        val items = (root[primaryKey] as? JsonArray) ?: return emptyList()
        return items.mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val songObj = obj["song"]?.jsonObjectOrNull() ?: return@mapNotNull null
            val song = parseNeteaseTrack(songObj, "") ?: return@mapNotNull null
            NeteasePlayRecordPayload(
                song = song,
                playCount = obj.stringOrNull("playCount")?.toIntOrNull() ?: 0,
                score = obj.stringOrNull("score")?.toIntOrNull() ?: 0,
            )
        }
    }
}
