package com.exodidio.tune.netease

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class CachedHomeFeed(
    val version: Int = 1,
    val fetchedAt: Long = 0L,
    val feed: HomeFeedData = HomeFeedData(),
)

/**
 * 首页推荐 feed 的磁盘缓存（对齐 MeiloX 策略）：
 * 每天 06:00 之前拉取的内容在当天 06:00 后视为"该刷新"，但缓存本身永不失效、始终可显示；
 * 新数据成功落盘才覆盖旧文件，失败保留旧内容。每个账号一个文件，互不删除。
 */
internal object HomeFeedCache {
    private const val MaxBytes = 16L * 1024 * 1024
    private val zone = ZoneId.of("Asia/Shanghai")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 账号隔离：登录态用 cookie 哈希，游客单独一份。 */
    fun ownerKey(cookie: String?): String {
        val identity = "v1|" + (cookie?.takeIf { it.isNotBlank() } ?: "guest")
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** 缓存是否仍"属于今天"：以每天 06:00 为日界。 */
    fun isFresh(fetchedAt: Long, now: Long): Boolean {
        if (fetchedAt <= 0L || fetchedAt > now) return false
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val today = local.toLocalDate().atTime(LocalTime.of(6, 0)).atZone(zone)
        val boundary = if (local.isBefore(today)) today.minusDays(1) else today
        return fetchedAt >= boundary.toInstant().toEpochMilli()
    }

    private fun dir(context: Context): File = File(context.filesDir, "netease-home-feed")

    private fun file(context: Context, ownerKey: String): File = File(dir(context), "$ownerKey.json")

    suspend fun read(context: Context, ownerKey: String): CachedHomeFeed? = withContext(Dispatchers.IO) {
        runCatching {
            val target = file(context, ownerKey)
            if (!target.isFile || target.length() > MaxBytes) return@runCatching null
            val cached = json.decodeFromString<CachedHomeFeed>(target.readText())
            if (cached.version != 1 || cached.fetchedAt <= 0L) return@runCatching null
            cached
        }.getOrNull()
    }

    suspend fun write(context: Context, ownerKey: String, feed: HomeFeedData) = withContext(Dispatchers.IO) {
        runCatching {
            val parent = dir(context).apply { mkdirs() }
            val payload = json.encodeToString(
                CachedHomeFeed.serializer(),
                CachedHomeFeed(fetchedAt = System.currentTimeMillis(), feed = feed.copy(loading = false, error = null)),
            )
            val bytes = payload.toByteArray(Charsets.UTF_8)
            if (bytes.size > MaxBytes) return@runCatching
            val target = File(parent, "$ownerKey.json")
            val temp = File(parent, ".$ownerKey-${UUID.randomUUID()}.tmp")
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
