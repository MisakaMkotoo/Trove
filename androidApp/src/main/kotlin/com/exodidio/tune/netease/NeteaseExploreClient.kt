package com.exodidio.tune.netease

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal object NeteaseExploreClient {
    /** 每日推荐歌曲（支持 afresh=true 强制刷新）。 */
    suspend fun fetchDailyRecommend(cookie: String?, afresh: Boolean = false): Result<NeteasePlaylistPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("需要登录网易云")
                val form = if (afresh) mapOf("afresh" to "true") else mapOf("afresh" to "false")
                val root = NeteaseWireTransport.requestWeapi("/api/v3/discovery/recommend/songs", form, cookie)
                NeteaseClient.ensureSessionOk(root)
                val songs = root["data"]?.jsonObjectOrNull()?.get("dailySongs")?.jsonArrayOrNull().orEmpty()
                val entries = songs.mapNotNull { element ->
                    parseNeteaseTrack(element.jsonObjectOrNull() ?: return@mapNotNull null, "")
                }
                if (entries.isEmpty()) error("没有拿到每日推荐（需要登录）")
                NeteasePlaylistPayload("daily", "每日推荐", entries.firstOrNull()?.coverUrl.orEmpty(), entries)
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 私人雷达：固定歌单 id，服务端按登录账号每天轮换内容。 */
    suspend fun fetchRadar(cookie: String?): Result<NeteasePlaylistPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("私人雷达需要登录网易云")
                val playlist = NeteaseCatalogClient.fetchPlaylist(NeteaseClient.PrivateRadarPlaylistId, cookie).getOrThrow()
                Log.d("NeteaseClient", "radar fixed id entries=${playlist.entries.size}")
                if (playlist.entries.isEmpty()) error("私人雷达返回为空")
                playlist.copy(name = "私人雷达")
            }
        }

    /** 相似歌曲：以歌曲 ID 为基准，weapi。 */
    suspend fun fetchSimilarSongs(
        songId: Long,
        limit: Int = 30,
        offset: Int = 0,
        cookie: String?,
    ): Result<List<NeteaseEntryPayload>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.requestWeapi(
                "/api/v1/discovery/simiSong",
                mapOf("songid" to "$songId", "limit" to "$limit", "offset" to "$offset"),
                cookie,
            )
            val songs = root["songs"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                element.jsonObjectOrNull()?.let { parseNeteaseTrack(it, "") }
            }.distinctBy { it.songId }
            Log.d("NeteaseClient", "simi song=$songId entries=${songs.size} code=${root.string("code")}")
            if (songs.isEmpty()) error("相似歌曲返回为空: ${root.toString().take(200)}")
            songs
        }
    }

    /** 私人漫游（私人 FM）：weapi 空 body。 */
    suspend fun fetchRoamSongs(cookie: String?): Result<List<NeteaseEntryPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi("/api/v1/radio/get", emptyMap(), cookie)
                val candidates = when (val data = root["data"]) {
                    is JsonArray -> data
                    is JsonObject -> data["data"] as? JsonArray ?: JsonArray(emptyList())
                    else -> JsonArray(emptyList())
                }
                val songs = candidates.mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val song = obj["songInfo"]?.jsonObjectOrNull()
                        ?: obj["song"]?.jsonObjectOrNull()
                        ?: obj
                    parseNeteaseTrack(song, "")
                }.distinctBy { it.songId }
                Log.d("NeteaseClient", "roam entries=${songs.size} code=${root.string("code")}")
                if (songs.isEmpty()) error("漫游返回为空: ${root.toString().take(200)}")
                songs
            }
        }

    /** 心动模式：基于当前歌曲取下一首推荐。 */
    suspend fun fetchHeartbeatNext(
        songId: Long,
        startMusicId: Long,
        playlistId: String?,
        cookie: String?,
        count: Int = 1,
    ): Result<List<NeteaseEntryPayload>> = withContext(Dispatchers.IO) {
        runCatching {
            val form = mapOf(
                "songId" to "$songId",
                "type" to "fromPlayOne",
                "playlistId" to (playlistId ?: ""),
                "startMusicId" to "$startMusicId",
                "count" to "$count",
            )
            val root = NeteaseWireTransport.requestWeapi("/api/playmode/intelligence/list", form, cookie)
            val entries = parseHeartbeatEntries(root, songId, count)
            Log.d(
                "NeteaseClient",
                "hb weapi code=${root.string("code")} entries=${entries.size} " +
                    "pid=${playlistId.orEmpty()} song=$songId start=$startMusicId",
            )
            if (entries.isEmpty()) {
                error(
                    "心动模式接口返回为空（song=$songId start=$startMusicId pid=${playlistId.orEmpty()}）: " +
                        root.toString().take(300),
                )
            }
            entries
        }
    }

    /** 排行榜：只要榜单元数据，点开后按普通歌单详情加载。 */
    suspend fun fetchToplists(cookie: String?): Result<List<NeteaseClient.Toplist>> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.request("/api/toplist/detail", emptyMap(), cookie)
            NeteaseClient.ensureSessionOk(root)
            root["list"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                val id = obj.string("id").ifBlank { return@mapNotNull null }
                val name = obj.string("name").ifBlank { return@mapNotNull null }
                if (name.contains("数字")) return@mapNotNull null
                NeteaseClient.Toplist(id, name, obj.string("coverImgUrl"), obj.string("updateFrequency"))
            }
        }
    }

    /** 首页整页块：一次返回 App 推荐页的全部分区。 */
    suspend fun fetchHomeBlocks(cookie: String?): Result<List<NeteaseClient.HomeBlock>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/homepage/block/page",
                    mapOf("refresh" to "false"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val blocks = root["data"]?.jsonObjectOrNull()?.get("blocks")?.jsonArrayOrNull().orEmpty()
                    .mapNotNull { it.jsonObjectOrNull() }
                if (blocks.isEmpty()) {
                    error("首页区块为空（code=${root.string("code")}，需要登录网易云）")
                }
                Log.d("NeteaseClient", "blocks code=${root.string("code")} blocks=${blocks.map { it.string("blockCode") }}")
                blocks.map(::parseHomeBlock)
            }
        }

    /** 每日推荐歌曲（按账号口味）。 */
    suspend fun fetchRecommendSongs(
        cookie: String?,
        limit: Int = 30,
        afresh: Boolean = false,
    ): Result<List<NeteaseEntryPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/v3/discovery/recommend/songs",
                    mapOf("afresh" to if (afresh) "true" else "false"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                val songs = root["data"]?.jsonObjectOrNull()?.get("dailySongs")?.jsonArrayOrNull().orEmpty()
                    .mapNotNull { element -> element.jsonObjectOrNull()?.let { parseNeteaseTrack(it, "") } }
                    .distinctBy { it.songId }
                    .take(limit)
                Log.d("NeteaseClient", "recSongs code=${root.string("code")} entries=${songs.size} afresh=$afresh")
                if (songs.isEmpty()) {
                    error("每日推荐歌曲为空（code=${root.string("code")}，需要登录网易云）")
                }
                songs
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 新歌。 */
    suspend fun fetchNewSongs(cookie: String?, limit: Int = 12): Result<List<NeteaseEntryPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.request(
                    "/api/personalized/newsong",
                    mapOf("type" to "new", "limit" to "$limit", "areaId" to "0"),
                    cookie,
                )
                NeteaseClient.ensureSessionOk(root)
                root["result"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val song = obj["song"]?.jsonObjectOrNull() ?: obj
                    parseNeteaseTrack(song, obj.string("picUrl"))
                }.distinctBy { it.songId }
            }
        }

    /** 推荐歌单：登录后的“每日推荐歌单”。 */
    suspend fun fetchRecommendedResources(cookie: String?, limit: Int = 30): Result<List<NeteasePlaylistPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi("/api/v1/discovery/recommend/resource", emptyMap(), cookie)
                NeteaseClient.ensureSessionOk(root)
                val items = root["recommend"]?.jsonArrayOrNull().orEmpty()
                if (items.isEmpty()) {
                    error("推荐歌单为空（code=${root.string("code")}，需要登录网易云）")
                }
                items.mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj.string("id").ifBlank { return@mapNotNull null }
                    val name = obj.string("name").ifBlank { return@mapNotNull null }
                    NeteasePlaylistPayload(
                        id = id,
                        name = name,
                        coverUrl = obj.string("picUrl").ifBlank { obj.string("coverImgUrl") },
                        entries = emptyList(),
                        description = obj.string("copywriter"),
                    )
                }.take(limit)
            }
        }

    /** 网页版推荐歌单。 */
    suspend fun fetchRecommendedPlaylists(cookie: String?, limit: Int = 12): Result<List<NeteasePlaylistPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi("/api/personalized/playlist", mapOf("limit" to "$limit"), cookie)
                root["result"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj.string("id").ifBlank { return@mapNotNull null }
                    val name = obj.string("name").ifBlank { return@mapNotNull null }
                    val cover = obj.string("picUrl").ifBlank { obj.string("coverImgUrl") }
                    NeteasePlaylistPayload(id, name, cover, emptyList())
                }
            }
        }

    /** 歌单分类列表。 */
    suspend fun fetchPlaylistCategories(cookie: String?): Result<NeteasePlaylistCatlistPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/playlist/catalogue",
                    emptyMap(),
                    cookie,
                )
                parsePlaylistCatlist(root)
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 网友精选碟 / 歌单广场（按分类分页）。 */
    suspend fun fetchTopPlaylists(
        cat: String = "全部",
        order: String = "hot",
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteasePlaylistsPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.requestWeapi(
                "/api/playlist/list",
                mapOf(
                    "cat" to cat,
                    "order" to order,
                    "offset" to "$offset",
                    "limit" to "$limit",
                    "total" to "true",
                ),
                cookie,
            )
            NeteaseClient.ensureSessionOk(root)
            parseTopPlaylistsPage(root)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** 精品歌单广场（按分类 & lasttime 游标分页）。 */
    suspend fun fetchHighQualityPlaylists(
        cat: String = "全部",
        lastTime: Long = 0L,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteasePlaylistsPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.requestWeapi(
                "/api/playlist/highquality/list",
                mapOf(
                    "cat" to cat,
                    "lasttime" to "$lastTime",
                    "limit" to "$limit",
                    "total" to "true",
                ),
                cookie,
            )
            NeteaseClient.ensureSessionOk(root)
            parseHighQualityPlaylistsPage(root)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** 新碟上架。 */
    suspend fun fetchNewAlbums(
        area: String = "ALL",
        offset: Int = 0,
        limit: Int = 30,
        cookie: String?,
    ): Result<NeteaseNewAlbumsPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.requestWeapi(
                "/api/album/new",
                mapOf(
                    "area" to area,
                    "offset" to "$offset",
                    "limit" to "$limit",
                    "total" to "true",
                ),
                cookie,
            )
            NeteaseClient.ensureSessionOk(root)
            parseNewAlbumsPage(root, offset, limit)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** 热门歌手榜。 */
    suspend fun fetchTopArtists(
        offset: Int = 0,
        limit: Int = 50,
        cookie: String?,
    ): Result<NeteaseTopArtistsPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.requestWeapi(
                "/api/artist/top",
                mapOf("offset" to "$offset", "limit" to "$limit", "total" to "true"),
                cookie,
            )
            NeteaseClient.ensureSessionOk(root)
            parseTopArtistsPage(root)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** 私人漫游垃圾桶（不再推荐）。 */
    suspend fun fmTrashTrack(
        songId: Long,
        timeSeconds: Long = 0L,
        cookie: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("请先登录网易云账号")
            val root = NeteaseWireTransport.requestWeapi(
                "/api/radio/trash/add",
                mapOf("songId" to "$songId", "alg" to "RT", "time" to "$timeSeconds"),
                cookie,
                retry = false,
            )
            NeteaseWriteApi.ensureWriteSuccess(root)
            Unit
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun parsePlaylistCatlist(root: JsonObject): NeteasePlaylistCatlistPayload {
        val allName = root["all"]?.jsonObjectOrNull()?.string("name")?.ifBlank { "全部" } ?: "全部"
        val categories = root["sub"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            NeteasePlaylistCategoryPayload(
                name = name,
                category = obj.stringOrNull("category")?.toIntOrNull() ?: 0,
                hot = obj.stringOrNull("hot")?.toBooleanStrictOrNull() ?: false,
            )
        }
        return NeteasePlaylistCatlistPayload(allCategory = allName, categories = categories)
    }

    fun parseTopPlaylistsPage(root: JsonObject): NeteasePlaylistsPagePayload {
        val playlists = root["playlists"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.string("id").ifBlank { return@mapNotNull null }
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            val creator = obj["creator"]?.jsonObjectOrNull()?.string("nickname").orEmpty()
            NeteasePlaylistPayload(
                id = id,
                name = name,
                coverUrl = tuneNeteaseCoverUrl(obj.string("coverImgUrl").ifBlank { obj.string("picUrl") }, 600),
                entries = emptyList(),
                description = obj.string("description").ifBlank { creator },
                remoteTrackCount = obj.stringOrNull("trackCount")?.toIntOrNull() ?: 0,
            )
        }
        val hasMore = root.stringOrNull("more")?.toBooleanStrictOrNull() ?: false
        val total = root.stringOrNull("total")?.toIntOrNull() ?: playlists.size
        return NeteasePlaylistsPagePayload(playlists = playlists, hasMore = hasMore, total = total)
    }

    fun parseHighQualityPlaylistsPage(root: JsonObject): NeteasePlaylistsPagePayload {
        val playlists = root["playlists"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.string("id").ifBlank { return@mapNotNull null }
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            NeteasePlaylistPayload(
                id = id,
                name = name,
                coverUrl = tuneNeteaseCoverUrl(obj.string("coverImgUrl").ifBlank { obj.string("picUrl") }, 600),
                entries = emptyList(),
                description = obj.string("copywriter").ifBlank { obj.string("description") },
                remoteTrackCount = obj.stringOrNull("trackCount")?.toIntOrNull() ?: 0,
            )
        }
        val hasMore = root.stringOrNull("more")?.toBooleanStrictOrNull() ?: false
        val total = root.stringOrNull("total")?.toIntOrNull() ?: playlists.size
        val lastTime = root.stringOrNull("lasttime")?.toLongOrNull() ?: 0L
        return NeteasePlaylistsPagePayload(
            playlists = playlists,
            hasMore = hasMore,
            total = total,
            lastTime = lastTime,
        )
    }

    fun parseNewAlbumsPage(root: JsonObject, offset: Int, limit: Int = 30): NeteaseNewAlbumsPagePayload {
        val albums = root["albums"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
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
        val total = offset + albums.size
        val hasMore = limit > 0 && albums.size >= limit
        return NeteaseNewAlbumsPagePayload(albums = albums, total = total, hasMore = hasMore)
    }

    fun parseTopArtistsPage(root: JsonObject): NeteaseTopArtistsPagePayload {
        val artists = root["artists"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val id = obj.string("id").ifBlank { return@mapNotNull null }
            val name = obj.string("name").ifBlank { return@mapNotNull null }
            NeteaseTopArtistPayload(
                id = id,
                name = name,
                coverUrl = obj.string("picUrl").ifBlank { obj.string("img1v1Url") },
                musicSize = obj.stringOrNull("musicSize")?.toIntOrNull() ?: 0,
                albumSize = obj.stringOrNull("albumSize")?.toIntOrNull() ?: 0,
            )
        }
        val hasMore = root.stringOrNull("more")?.toBooleanStrictOrNull() ?: false
        return NeteaseTopArtistsPagePayload(artists = artists, hasMore = hasMore)
    }
}
