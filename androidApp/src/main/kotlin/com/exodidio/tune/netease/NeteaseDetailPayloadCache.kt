package com.exodidio.tune.netease

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class CachedDetailPayload(
    val version: Int = 1,
    val fetchedAt: Long = 0L,
    val payload: NeteasePlaylistPayload,
)

/**
 * 歌单/专辑详情的整包快照（元数据 + 曲目列表）。
 * 打开页面时先渲染它避免空白/骨架，网络刷新成功后原子覆盖；失败保留旧文件。
 * 每个 (账号, 类型, id) 一个文件，按 key 覆盖，不按时间失效。
 */
internal object NeteaseDetailPayloadCache {
    internal const val KindPlaylist = "playlist"
    internal const val KindAlbum = "album"

    private val json = com.exodidio.tune.serialization.TuneJson.EncodeDefaults

    /** 账号隔离：按稳定 uid 分 key（cookie 轮换不换 key），游客单独一份。 */
    fun ownerKey(accountUid: String?): String = NeteaseCacheIdentity.ownerKey(accountUid)

    private fun dir(context: Context): File = File(context.filesDir, "netease-detail-payloads")

    private fun file(context: Context, ownerKey: String, kind: String, id: String): File =
        File(dir(context), "$ownerKey-$kind-${safeId(id)}.json")

    private fun safeId(id: String): String =
        id.replace(Regex("[^0-9A-Za-z]"), "_")

    suspend fun read(
        context: Context,
        ownerKey: String,
        kind: String,
        id: String,
    ): NeteasePlaylistPayload? = withContext(Dispatchers.IO) {
        runCatching {
            val target = file(context, ownerKey, kind, id)
            if (!target.isFile) return@runCatching null
            val cached = json.decodeFromString<CachedDetailPayload>(target.readText())
            if (cached.version != 1 || cached.payload.entries.isEmpty()) return@runCatching null
            cached.payload
        }.getOrNull()
    }

    suspend fun write(
        context: Context,
        ownerKey: String,
        kind: String,
        id: String,
        payload: NeteasePlaylistPayload,
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val parent = dir(context).apply { mkdirs() }
            val text = json.encodeToString(
                CachedDetailPayload.serializer(),
                CachedDetailPayload(fetchedAt = System.currentTimeMillis(), payload = payload),
            )
            val target = File(parent, "$ownerKey-$kind-${safeId(id)}.json")
            val temp = File(parent, ".$ownerKey-$kind-${safeId(id)}-${UUID.randomUUID()}.tmp")
            try {
                temp.outputStream().use { output ->
                    output.write(text.toByteArray(Charsets.UTF_8))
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
        // 歌单/专辑数量可无限增长，按最近写入时间保留有限份快照。
        prune(context, ownerKey)
    }

    /** 只保留最近写入的 [MaxFiles] 份快照；详情快照没有“单实例”语义，允许淘汰旧文件。 */
    suspend fun prune(context: Context, ownerKey: String, maxFiles: Int = MaxFiles) =
        withContext(Dispatchers.IO) {
            runCatching {
                val parent = dir(context)
                if (!parent.isDirectory) return@runCatching
                val files = parent.listFiles { file ->
                    file.isFile && !file.name.startsWith(".") && file.name.startsWith("$ownerKey-")
                } ?: return@runCatching
                if (files.size <= maxFiles) return@runCatching
                files.sortedBy { it.lastModified() }
                    .take(files.size - maxFiles)
                    .forEach { it.delete() }
            }
        }

    private const val MaxFiles = 300
}
