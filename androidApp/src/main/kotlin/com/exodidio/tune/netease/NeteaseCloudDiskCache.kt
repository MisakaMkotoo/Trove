package com.exodidio.tune.netease

import android.content.Context
import com.exodidio.tune.sync.LibraryTrack
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class CachedCloudDiskItem(
    val songId: Long,
    val track: LibraryTrack,
    val fileName: String = "",
    val fileSizeBytes: Long = 0L,
    val addTimeMs: Long = 0L,
)

@Serializable
internal data class CachedCloudDisk(
    val version: Int = 1,
    val fetchedAt: Long = 0L,
    val items: List<CachedCloudDiskItem> = emptyList(),
    val totalCount: Int = 0,
    val sizeBytes: Long = 0L,
    val maxSizeBytes: Long = 0L,
    val hasMore: Boolean = false,
)

/**
 * 音乐云盘的整包快照：进入页面先渲染它，随后照常联网刷新并原子覆盖。
 * 每个账号一份文件，只按 key 覆盖、不按时间失效，失败保留旧文件。
 */
internal object NeteaseCloudDiskCache {
    private val json = com.exodidio.tune.serialization.TuneJson.EncodeDefaults

    /** 账号隔离：按稳定 uid 分 key（cookie 轮换不换 key），游客单独一份。 */
    fun ownerKey(accountUid: String?): String = NeteaseCacheIdentity.ownerKey(accountUid)

    private fun file(context: Context, ownerKey: String): File =
        File(File(context.filesDir, "netease-cloud-disk"), "$ownerKey.json")

    suspend fun read(context: Context, ownerKey: String): CachedCloudDisk? =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = file(context, ownerKey)
                if (!target.isFile) return@runCatching null
                val cached = json.decodeFromString<CachedCloudDisk>(target.readText())
                if (cached.version != 1 || cached.items.isEmpty()) return@runCatching null
                cached
            }.getOrNull()
        }

    suspend fun write(context: Context, ownerKey: String, snapshot: CachedCloudDisk) =
        withContext(Dispatchers.IO) {
            runCatching {
                val parent = File(context.filesDir, "netease-cloud-disk").apply { mkdirs() }
                val target = File(parent, "$ownerKey.json")
                val temp = File(parent, ".$ownerKey.tmp")
                temp.writeText(json.encodeToString(CachedCloudDisk.serializer(), snapshot))
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }
        }
}
