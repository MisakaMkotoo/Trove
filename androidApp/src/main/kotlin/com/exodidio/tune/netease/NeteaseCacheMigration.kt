package com.exodidio.tune.netease

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 一次性缓存 key 迁移（v1：整串 cookie 哈希 → v2：稳定 uid）：
 * - 首页 / 云盘：当前账号的单份快照改名到 v2 key，其它旧 key 文件删除；
 * - 详情快照：全部改名前缀到 v2 key，然后按上限淘汰。
 * 拿不到稳定 uid 时不做任何删除，避免把正在用的文件误判成孤儿。
 */
internal object NeteaseCacheMigration {
    private const val HomeFeedDir = "netease-home-feed"
    private const val CloudDiskDir = "netease-cloud-disk"
    private const val DetailDir = "netease-detail-payloads"

    suspend fun runIfNeeded(context: Context, cookie: String?) = withContext(Dispatchers.IO) {
        runCatching {
            val uid = NeteaseRepository.cachedAccountUid()
                ?: NeteaseRepository.readPersistedAccountUid(context)
                ?: return@runCatching
            val currentKey = NeteaseCacheIdentity.ownerKey(uid)
            val legacyKey = NeteaseCacheIdentity.legacyOwnerKey(cookie)
            // 游客缓存不属于任何登录账号，保留；当前账号的主 key 必须保留。
            val keep = setOf(currentKey, NeteaseCacheIdentity.ownerKey(null), NeteaseCacheIdentity.legacyOwnerKey(null))
            migrateSingleSnapshot(File(context.filesDir, HomeFeedDir), currentKey, legacyKey, keep)
            migrateSingleSnapshot(File(context.filesDir, CloudDiskDir), currentKey, legacyKey, keep)
            migrateDetailSnapshots(File(context.filesDir, DetailDir), currentKey, legacyKey, keep)
            NeteaseDetailPayloadCache.prune(context, currentKey)
        }.onFailure { Log.w("NeteaseCache", "owner key migration failed: ${it.message}") }
    }

    private fun migrateSingleSnapshot(dir: File, currentKey: String, legacyKey: String, keep: Set<String>) {
        if (!dir.isDirectory) return
        val legacy = File(dir, "$legacyKey.json")
        val current = File(dir, "$currentKey.json")
        if (legacyKey != currentKey && legacy.isFile) {
            if (current.isFile) {
                legacy.delete()
            } else {
                Files.move(
                    legacy.toPath(),
                    current.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }
        }
        dir.listFiles().orEmpty().forEach { file ->
            if (!file.isFile || file.name.startsWith(".")) return@forEach
            val key = file.name.removeSuffix(".json")
            if (key !in keep) file.delete()
        }
    }

    private fun migrateDetailSnapshots(dir: File, currentKey: String, legacyKey: String, keep: Set<String>) {
        if (!dir.isDirectory) return
        val files = dir.listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") }
        if (legacyKey != currentKey) {
            files.filter { it.name.startsWith("$legacyKey-") }.forEach { file ->
                val target = File(dir, "$currentKey-${file.name.removePrefix("$legacyKey-")}")
                if (target.isFile) {
                    file.delete()
                } else {
                    Files.move(
                        file.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                }
            }
        }
        dir.listFiles().orEmpty().forEach { file ->
            if (!file.isFile || file.name.startsWith(".")) return@forEach
            val owner = file.name.substringBefore('-')
            if (owner !in keep && owner != currentKey) file.delete()
        }
    }
}
