package com.exodidio.tune.netease

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal object NeteaseSearchAndCloudClient {
    private fun cloudSearchForm(keyword: String, type: Int, limit: Int) =
        mapOf("s" to keyword, "type" to "$type", "limit" to "$limit", "offset" to "0")

    /** 按关键词在网易云搜索单曲。 */
    suspend fun searchSongs(keyword: String, limit: Int = 30, cookie: String?): Result<List<NeteaseClient.SearchSong>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (keyword.isBlank()) return@runCatching emptyList()
                val form = mapOf("s" to keyword, "type" to "1", "limit" to "$limit", "offset" to "0")
                val root = runCatching { NeteaseWireTransport.request("/api/cloudsearch/pc", form, cookie) }
                    .getOrElse { NeteaseWireTransport.request("/api/search/get", form, cookie) }
                val songs = root["result"]?.jsonObjectOrNull()?.get("songs")?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                    val name = obj.string("name")
                    if (name.isBlank()) return@mapNotNull null
                    val artists = obj["ar"]?.jsonArrayOrNull() ?: obj["artists"]?.jsonArrayOrNull()
                    val artistNames = artists?.mapNotNull { entry ->
                        entry.jsonObjectOrNull()?.string("name")?.takeIf { it.isNotBlank() }
                    }?.joinToString(" / ").orEmpty()
                    val duration = obj["dt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: obj["duration"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                        ?: 0L
                    val albumObj = obj["al"]?.jsonObjectOrNull() ?: obj["album"]?.jsonObjectOrNull()
                    NeteaseClient.SearchSong(
                        songId = id,
                        title = name,
                        artists = artistNames,
                        durationMs = duration,
                        album = albumObj?.string("name").orEmpty(),
                        coverUrl = albumObj?.string("picUrl").orEmpty(),
                        albumId = albumObj?.stringOrNull("id")?.toLongOrNull() ?: 0L,
                        artistIds = artists.orEmpty().mapNotNull { entry ->
                            entry.jsonObjectOrNull()?.stringOrNull("id")?.toLongOrNull()
                        },
                    )
                }
                Log.d(
                    "NeteaseClient",
                    "search q=$keyword results=${songs.size} covers=${songs.count { it.coverUrl.isNotBlank() }}",
                )
                songs
            }.onFailure { Log.w("NeteaseClient", "search failed q=$keyword err=${it.message}") }
        }

    /** 搜索歌单（type=1000）。 */
    suspend fun searchPlaylists(keyword: String, limit: Int = 8, cookie: String?): Result<List<NeteaseClient.SearchPlaylist>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (keyword.isBlank()) return@runCatching emptyList()
                val root = NeteaseWireTransport.request("/api/cloudsearch/pc", cloudSearchForm(keyword, 1000, limit), cookie)
                root["result"]?.jsonObjectOrNull()?.get("playlists")?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                    val name = obj.string("name")
                    if (name.isBlank()) return@mapNotNull null
                    NeteaseClient.SearchPlaylist(
                        id = id,
                        name = name,
                        creator = obj["creator"]?.jsonObjectOrNull()?.string("nickname").orEmpty(),
                        trackCount = obj["trackCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                        coverUrl = obj.string("coverImgUrl"),
                    )
                }
            }
        }

    /** 搜索歌手（type=100）。 */
    suspend fun searchArtists(keyword: String, limit: Int = 8, cookie: String?): Result<List<NeteaseClient.SearchArtist>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (keyword.isBlank()) return@runCatching emptyList()
                val root = NeteaseWireTransport.request("/api/cloudsearch/pc", cloudSearchForm(keyword, 100, limit), cookie)
                root["result"]?.jsonObjectOrNull()?.get("artists")?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                    val name = obj.string("name")
                    if (name.isBlank()) return@mapNotNull null
                    NeteaseClient.SearchArtist(id = id, name = name, coverUrl = obj.string("picUrl"))
                }
            }
        }

    /** 搜索专辑（type=10）。 */
    suspend fun searchAlbums(keyword: String, limit: Int = 8, cookie: String?): Result<List<NeteaseClient.SearchAlbum>> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (keyword.isBlank()) return@runCatching emptyList()
                val root = NeteaseWireTransport.request("/api/cloudsearch/pc", cloudSearchForm(keyword, 10, limit), cookie)
                root["result"]?.jsonObjectOrNull()?.get("albums")?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
                    val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
                    val name = obj.string("name")
                    if (name.isBlank()) return@mapNotNull null
                    NeteaseClient.SearchAlbum(
                        id = id,
                        name = name,
                        artist = obj["artist"]?.jsonObjectOrNull()?.string("name").orEmpty(),
                        coverUrl = obj.string("picUrl"),
                    )
                }
            }
        }

    /** 热搜榜详情。 */
    suspend fun fetchSearchHotDetail(cookie: String?): Result<List<NeteaseSearchHotItemPayload>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/hotsearchlist/get",
                    emptyMap(),
                    cookie,
                )
                val parsed = parseSearchHotDetail(root)
                if (parsed.isNotEmpty()) {
                    parsed
                } else {
                    val fallback = NeteaseWireTransport.requestWeapi(
                        "/api/search/hot",
                        mapOf("type" to "1111"),
                        cookie,
                    )
                    parseSearchHotDetail(fallback)
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    /** 实时搜索建议（mobile allMatch）。 */
    suspend fun fetchSearchSuggest(keyword: String, cookie: String?): Result<NeteaseSearchSuggestPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = keyword.trim()
                if (trimmed.isEmpty()) return@runCatching NeteaseSearchSuggestPayload()
                val root = NeteaseWireTransport.requestWeapi(
                    "/api/search/suggest/keyword",
                    mapOf("s" to trimmed),
                    cookie,
                )
                parseSearchSuggest(root)
            }.onFailure { if (it is CancellationException) throw it }
        }

    fun parseSearchHotDetail(root: JsonObject): List<NeteaseSearchHotItemPayload> {
        val dataList = root["data"]?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val word = obj.string("searchWord").ifBlank { return@mapNotNull null }
            NeteaseSearchHotItemPayload(
                keyword = word,
                score = obj.stringOrNull("score")?.toLongOrNull() ?: 0L,
                content = obj.string("content"),
                iconType = obj.stringOrNull("iconType")?.toIntOrNull() ?: 0,
            )
        }
        if (dataList.isNotEmpty()) return dataList
        return root["result"]?.jsonObjectOrNull()?.get("hots")?.jsonArrayOrNull().orEmpty().mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val word = obj.string("first").ifBlank { return@mapNotNull null }
            NeteaseSearchHotItemPayload(keyword = word)
        }
    }

    fun parseSearchSuggest(root: JsonObject): NeteaseSearchSuggestPayload {
        val result = root["result"]?.jsonObjectOrNull() ?: return NeteaseSearchSuggestPayload()
        val keywords = LinkedHashSet<String>()
        result["allMatch"]?.jsonArrayOrNull().orEmpty().forEach { elem ->
            elem.jsonObjectOrNull()?.string("keyword")?.trim()?.takeIf(String::isNotBlank)?.let(keywords::add)
        }
        for (key in listOf("songs", "artists", "albums", "playlists")) {
            result[key]?.jsonArrayOrNull().orEmpty().forEach { elem ->
                elem.jsonObjectOrNull()?.string("name")?.trim()?.takeIf(String::isNotBlank)?.let(keywords::add)
            }
        }
        return NeteaseSearchSuggestPayload(keywords = keywords.toList())
    }

    private suspend fun requestCloudWithFallback(
        path: String,
        form: Map<String, String>,
        cookie: String,
        retry: Boolean,
        fallback: Boolean = true,
    ): JsonObject {
        val attempts: List<suspend () -> JsonObject> = if (fallback) {
            listOf(
                { NeteaseWireTransport.requestWeapi(path, form, cookie, retry = retry, forceWeapi = true) },
                { NeteaseWireTransport.requestApi(path, form, cookie, retry = retry) },
                { NeteaseWireTransport.requestWeapi(path, form, cookie, retry = retry, forceWeapi = false) },
            )
        } else {
            listOf(
                { NeteaseWireTransport.requestWeapi(path, form, cookie, retry = retry, forceWeapi = true) },
            )
        }
        var lastError: Throwable? = null
        for (attempt in attempts) {
            try {
                val root = attempt()
                NeteaseWriteApi.ensureWriteSuccess(root)
                return root
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                lastError = err
                Log.w("NeteaseClient", "cloud request $path attempt failed: ${err.message}")
            }
        }
        throw lastError ?: NeteaseWriteException.ServerError(-1, "请求云盘失败")
    }

    /** 音乐云盘列表（分页）。 */
    suspend fun fetchCloudDiskTracks(
        offset: Int = 0,
        limit: Int = 100,
        cookie: String?,
    ): Result<NeteaseCloudDiskPagePayload> = withContext(Dispatchers.IO) {
        runCatching {
            if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("请先登录网易云账号")
            val root = requestCloudWithFallback(
                path = "/api/v1/cloud/get",
                form = mapOf("offset" to "$offset", "limit" to "$limit"),
                cookie = cookie,
                retry = true,
            )
            parseCloudDiskPage(root)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** 删除云盘歌曲。 */
    suspend fun deleteCloudTracks(
        songIds: List<Long>,
        cookie: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (cookie.isNullOrBlank()) throw NeteaseWriteException.LoginRequired("请先登录网易云账号")
            val cleanIds = songIds.distinct()
            if (cleanIds.isEmpty()) return@runCatching
            requestCloudWithFallback(
                path = "/api/cloud/del",
                form = mapOf("songIds" to "[${cleanIds.joinToString(",")}]"),
                cookie = cookie,
                retry = false,
                fallback = false,
            )
            Unit
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun parseCloudDiskPage(root: JsonObject): NeteaseCloudDiskPagePayload {
        val data = root["data"]?.jsonArrayOrNull().orEmpty()
        val tracks = data.mapNotNull { element ->
            val obj = element.jsonObjectOrNull() ?: return@mapNotNull null
            val simpleSong = obj["simpleSong"]?.jsonObjectOrNull()
            val songId = simpleSong?.stringOrNull("id")?.toLongOrNull()
                ?: obj.stringOrNull("songId")?.toLongOrNull()
                ?: return@mapNotNull null
            val simpleAlbum = simpleSong?.get("al")?.jsonObjectOrNull()
                ?: simpleSong?.get("album")?.jsonObjectOrNull()
            val simpleDuration = simpleSong?.stringOrNull("dt")?.toLongOrNull()
                ?: simpleSong?.stringOrNull("duration")?.toLongOrNull()
                ?: 0L
            val simpleCover = simpleAlbum?.string("picUrl").orEmpty()
                .ifBlank { simpleAlbum?.string("blurPicUrl").orEmpty() }
            val parsed = simpleSong?.let { parseNeteaseTrack(it, "") } ?: NeteaseEntryPayload(
                songId = songId,
                title = obj.string("songName").ifBlank { obj.string("fileName").substringBeforeLast('.') }.ifBlank { "云盘曲目" },
                artists = obj.string("artist").ifBlank { "未知歌手" },
                album = obj.string("album").ifBlank { simpleAlbum?.string("name").orEmpty() }.ifBlank { "音乐云盘" },
                durationMs = simpleDuration,
                coverUrl = simpleCover,
            )
            NeteaseCloudDiskTrackPayload(
                song = parsed,
                fileName = obj.string("fileName"),
                fileSizeBytes = obj.stringOrNull("fileSize")?.toLongOrNull() ?: 0L,
                addTimeMs = obj.stringOrNull("addTime")?.toLongOrNull() ?: 0L,
            )
        }
        return NeteaseCloudDiskPagePayload(
            tracks = tracks,
            count = root.stringOrNull("count")?.toIntOrNull() ?: tracks.size,
            sizeBytes = root.stringOrNull("size")?.toLongOrNull() ?: 0L,
            maxSizeBytes = root.stringOrNull("maxSize")?.toLongOrNull() ?: 0L,
            hasMore = root.stringOrNull("hasMore")?.toBooleanStrictOrNull() ?: false,
        )
    }
}
