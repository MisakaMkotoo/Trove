package com.exodidio.tune.netease

import android.os.SystemClock
import android.util.Log
import com.exodidio.tune.net.TuneHttp
import com.exodidio.tune.net.executeCancellable
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request

internal object NeteaseMediaClient {
    suspend fun fetchSongStream(
        songId: Long,
        cookie: String?,
        preferLossless: Boolean = false,
    ): Result<NeteaseClient.NeteaseStream> {
        val levels = if (preferLossless) {
            listOf("lossless", "exhigh", "standard")
        } else {
            listOf("exhigh", "standard")
        }
        return fetchSongStreamLevels(songId, cookie, levels)
    }

    internal fun buildPlayerUrlParams(songId: Long, level: String): Map<String, String> {
        val encodeType = com.exodidio.tune.player.NeteaseAudioLevel.encodeTypeFor(level)
        val immerseType = com.exodidio.tune.player.NeteaseAudioLevel.immerseTypeFor(level)
        return buildMap {
            put("ids", "[$songId]")
            put("level", level)
            put("encodeType", encodeType)
            if (immerseType != null) {
                put("immerseType", immerseType)
            }
        }
    }

    /** 按指定音质回退序列解析播放/下载直链；标准/极高用 mp3，无损及以上用 flac，sky 自动附带 immerseType=c51。 */
    suspend fun fetchSongStreamLevels(
        songId: Long,
        cookie: String?,
        levels: List<String>,
    ): Result<NeteaseClient.NeteaseStream> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolvedLevels = levels.ifEmpty { listOf(com.exodidio.tune.player.NeteaseAudioLevel.Standard.apiLevel) }
                var lastReason = "无可用音源"
                for (level in resolvedLevels) {
                    val encodeType = com.exodidio.tune.player.NeteaseAudioLevel.encodeTypeFor(level)
                    val params = buildPlayerUrlParams(songId, level)
                    val root = NeteaseWireTransport.request(
                        "/api/song/enhance/player/url/v1",
                        params,
                        cookie,
                        connectTimeoutMs = 4_000,
                        readTimeoutMs = 6_000,
                        retry = false,
                    )
                    val code = root.stringOrNull("code")?.toIntOrNull()
                    if (NeteaseWireTransport.isLoginRequiredCode(code)) {
                        return@runCatching NeteaseClient.NeteaseStream.LoginRequired
                    }
                    val data = root["data"]?.jsonArrayOrNull()?.firstOrNull()?.jsonObjectOrNull()
                    if (data == null) {
                        Log.d("NeteaseClient", "url song=$songId level=$level code=$code no-data")
                        continue
                    }
                    val dataId = data.stringOrNull("id")?.toLongOrNull()
                    if (dataId != null && dataId != songId) continue
                    val dataCode = data.stringOrNull("code")?.toIntOrNull()
                    val url = data.string("url")
                    val trial = isNeteaseTrialSource(data)
                    val fee = data.stringOrNull("fee")?.toIntOrNull() ?: 0
                    val timeMs = data.stringOrNull("time")?.toLongOrNull() ?: 0L
                    val sizeBytes = data.stringOrNull("size")?.toLongOrNull() ?: 0L
                    val bitrate = data.stringOrNull("br")?.toLongOrNull() ?: 0L
                    val encodedMs = if (sizeBytes > 0L && bitrate > 0L) {
                        sizeBytes * 8_000L / bitrate
                    } else {
                        0L
                    }
                    val unmarkedTrial = encodedMs > 0L && timeMs > 0L && encodedMs < timeMs * 6 / 10
                    Log.d(
                        "NeteaseClient",
                        "url song=$songId level=$level encodeType=$encodeType code=${code ?: dataCode} " +
                            "url=${url.isNotBlank()} fee=$fee trial=$trial unmarked=$unmarkedTrial " +
                            "size=$sizeBytes br=$bitrate time=$timeMs encoded=$encodedMs",
                    )
                    if (url.isNotBlank()) {
                        val type = data.string("type").lowercase().ifBlank { encodeType }
                        if (trial || unmarkedTrial) {
                            val trialEndMs = data["freeTrialInfo"]?.jsonObjectOrNull()
                                ?.stringOrNull("end")?.toLongOrNull()
                                ?.takeIf { it > 0L }
                                ?.times(1_000L)
                            val clipMs = if (trial) {
                                timeMs.takeIf { it > 0L }
                                    ?: trialEndMs
                                    ?: encodedMs.takeIf { it > 0L }
                                    ?: 30_000L
                            } else {
                                encodedMs.takeIf { it > 0L } ?: 30_000L
                            }
                            return@runCatching NeteaseClient.NeteaseStream.Preview(url, type, clipMs)
                        }
                        return@runCatching NeteaseClient.NeteaseStream.Playable(url, type, timeMs, sizeBytes)
                    }
                    lastReason = if (fee > 0) "需要会员" else "无可用音源"
                }
                NeteaseClient.NeteaseStream.Unavailable(lastReason)
            }
        }

    /** 取网易云歌词：有逐字歌词时返回带 yrc 的 JSON 封装，否则返回合并后的 LRC。 */
    suspend fun fetchLyrics(songId: Long, cookie: String?): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = NeteaseWireTransport.request(
                "/api/song/lyric",
                mapOf(
                    "id" to "$songId",
                    "lv" to "-1",
                    "kv" to "-1",
                    "tv" to "-1",
                    "rv" to "-1",
                    "yv" to "-1",
                    "ytv" to "-1",
                    "yrv" to "-1",
                ),
                cookie,
            )
            val lrc = root["lrc"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val tlyric = root["tlyric"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val klyric = root["klyric"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val yrc = root["yrc"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val ytlrc = root["ytlrc"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val romalrc = root["romalrc"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            val yromalrc = root["yromalrc"]?.jsonObjectOrNull()?.string("lyric").orEmpty()
            if (yrc.isNotBlank()) {
                return@runCatching buildJsonObject {
                    put("tuneLyrics", 1)
                    put("lrc", lrc)
                    put("tlyric", tlyric)
                    put("yrc", yrc)
                    put("ytlrc", ytlrc)
                    put("romalrc", romalrc)
                    put("yromalrc", yromalrc)
                }.toString()
            }
            val candidates = listOf(
                mergeNeteaseTranslation(lrc, tlyric),
                mergeNeteaseTranslation(klyric, tlyric),
                mergeNeteaseTranslation(yrcToLrc(yrc), tlyric),
            ).filter { it.isNotBlank() }
            if (candidates.isEmpty()) error("没有歌词")
            candidates.maxByOrNull { content ->
                content.lineSequence().count { it.startsWith("[") && it.getOrNull(1)?.isDigit() == true }
            } ?: error("没有歌词")
        }
    }

    /** 下载到目标文件；每 64KB 检查一次协程取消。 */
    suspend fun download(url: String, cookie: String?, target: File): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .neteaseHeaders(cookie)
                    .get()
                    .build()
                TuneHttp.client(connectTimeoutMs = 10_000L, readTimeoutMs = 30_000L)
                    .executeCancellable(request) { response ->
                        if (!response.isSuccessful) error("下载失败（HTTP ${response.code}）")
                        val body = response.body ?: error("下载内容为空")
                        target.parentFile?.mkdirs()
                        val temp = File(target.parentFile, target.name + ".part")
                        body.byteStream().use { input ->
                            temp.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                }
                            }
                        }
                        check(temp.length() > 0) { "下载内容为空" }
                        if (!temp.renameTo(target)) {
                            temp.delete()
                            error("无法保存下载文件")
                        }
                        target.length()
                    }
            }
        }

    /** 流式下载到调用方提供的输出流（供私有文件与 SAF DocumentFile 共用），支持进度回调与协程取消。 */
    suspend fun downloadToOutput(
        url: String,
        cookie: String?,
        expectedBytes: Long = 0L,
        onProgress: (loadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        openOutput: () -> OutputStream,
    ): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .neteaseHeaders(cookie)
                    .get()
                    .build()
                TuneHttp.client(connectTimeoutMs = 10_000L, readTimeoutMs = 30_000L)
                    .executeCancellable(request) { response ->
                        if (!response.isSuccessful) error("下载失败（HTTP ${response.code}）")
                        val body = response.body ?: error("下载内容为空")
                        val contentLength = body.contentLength().takeIf { it > 0L } ?: expectedBytes.coerceAtLeast(0L)
                        var totalRead = 0L
                        var lastCallbackAt = 0L
                        body.byteStream().use { input ->
                            openOutput().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    totalRead += read
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - lastCallbackAt >= 180L) {
                                        lastCallbackAt = now
                                        onProgress(totalRead, contentLength)
                                    }
                                }
                            }
                        }
                        check(totalRead > 0L) { "下载内容为空" }
                        if (contentLength > 0L && totalRead != contentLength) {
                            error("下载不完整（$totalRead/$contentLength 字节）")
                        }
                        onProgress(totalRead, contentLength.coerceAtLeast(totalRead))
                        totalRead
                    }
            }
        }

    /** 拉取网易云单曲评论（热门评论 + 最新评论分页），全程在 IO 线程并带超时。 */
    suspend fun fetchSongComments(
        songId: Long,
        limit: Int = 20,
        offset: Int = 0,
        beforeTime: Long = 0L,
        cookie: String?,
    ): Result<NeteaseClient.NeteaseSongCommentsPage> = withContext(Dispatchers.IO) {
        runCatching {
            val rid = "R_SO_4_$songId"
            val root = NeteaseWireTransport.requestApi(
                path = "/api/v1/resource/comments/$rid",
                form = mapOf(
                    "rid" to rid,
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "beforeTime" to beforeTime.toString(),
                ),
                cookie = cookie,
            )
            val code = root.stringOrNull("code")?.toIntOrNull()
            if (code != null && code != 200) {
                val msg = root.stringOrNull("message") ?: root.stringOrNull("msg") ?: "code=$code"
                error("获取评论失败（$msg）")
            }
            val hotComments = root["hotComments"]?.jsonArrayOrNull().orEmpty().mapNotNull {
                parseNeteaseComment(it.jsonObjectOrNull() ?: return@mapNotNull null)
            }
            val comments = root["comments"]?.jsonArrayOrNull().orEmpty().mapNotNull {
                parseNeteaseComment(it.jsonObjectOrNull() ?: return@mapNotNull null)
            }
            val totalCount = root.stringOrNull("total")?.toIntOrNull()
                ?: maxOf(hotComments.size, comments.size)
            val hasMore = root["more"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
            NeteaseClient.NeteaseSongCommentsPage(
                hotComments = hotComments,
                comments = comments,
                totalCount = totalCount,
                hasMore = hasMore,
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
            Log.w("NeteaseClient", "fetchSongComments failed songId=$songId err=${err.message}")
        }
    }

    private fun parseNeteaseComment(obj: JsonObject): NeteaseClient.NeteaseSongComment? {
        val commentId = obj["commentId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return null
        val content = obj.string("content").trim()
        if (content.isBlank()) return null
        val user = obj["user"]?.jsonObjectOrNull()
        val userName = user?.string("nickname").orEmpty().ifBlank { "网易云用户" }
        val avatarUrl = user?.string("avatarUrl").orEmpty()
        val likedCount = obj["likedCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val timeMs = obj["time"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val timeStr = obj.string("timeStr")
        val ipLocation = obj["ipLocation"]?.jsonObjectOrNull()?.string("location").orEmpty()
        val replied = obj["beReplied"]?.jsonArrayOrNull()?.firstOrNull()?.jsonObjectOrNull()
        val repliedUser = replied?.get("user")?.jsonObjectOrNull()?.string("nickname")?.takeIf { it.isNotBlank() }
        val repliedContent = replied?.string("content")?.trim()?.takeIf { it.isNotBlank() }
        return NeteaseClient.NeteaseSongComment(
            commentId = commentId,
            userName = userName,
            avatarUrl = avatarUrl,
            content = content,
            likedCount = likedCount,
            timeStr = timeStr,
            timeMs = timeMs,
            ipLocation = ipLocation,
            repliedUser = repliedUser,
            repliedContent = repliedContent,
        )
    }
}
