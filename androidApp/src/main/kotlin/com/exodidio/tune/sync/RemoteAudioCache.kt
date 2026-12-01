package com.exodidio.tune.sync

import android.content.Context
import java.io.File
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 电脑音乐库音频缓存：独立目录，默认不限制配额（0 = 不自动清理），
 * 只服务资源库/remote 曲目，与网易云的流缓存、封面缓存完全分离。
 */
internal object RemoteAudioCache {
    private const val PREFS = "remote_audio_cache"
    private const val KEY_SIZE_MB = "size_mb"
    private const val DEFAULT_SIZE_MB = 0
    internal const val UNLIMITED_SIZE_MB = 0
    private const val DIR_NAME = "remote-audio-cache"
    private const val LEGACY_DIR_NAME = "remote-audio"
    private const val PART_MAX_AGE_MS = 7L * 24 * 3600 * 1000
    private val lastTrimAt = AtomicLong(0L)
    private val trimRunning = AtomicBoolean(false)

    fun sizeLimitMb(context: Context): Int {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SIZE_MB, DEFAULT_SIZE_MB)
        return if (raw <= 0) UNLIMITED_SIZE_MB else raw.coerceIn(100, 16384)
    }

    fun setSizeLimitMb(context: Context, sizeMb: Int) {
        val normalized = if (sizeMb <= 0) UNLIMITED_SIZE_MB else sizeMb.coerceIn(100, 16384)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SIZE_MB, normalized).apply()
        if (normalized > 0) trim(context, force = true)
    }

    fun usageBytes(context: Context): Long = files(context.filesDir).sumOf { it.length() }

    fun clear(context: Context) {
        files(context.filesDir).forEach { file -> runCatching { file.delete() } }
        lastTrimAt.set(System.currentTimeMillis())
    }

    fun dir(context: Context): File = cacheDir(context.filesDir).apply { mkdirs() }

    /** 缓存文件：key 只取文件身份（URL 的 p 参数），不受主机和 s 签名变化影响。 */
    fun target(context: Context, url: String): File = targetForFilesDir(context.filesDir, url)

    internal fun targetForFilesDir(filesDir: File, url: String): File {
        val identity = identity(url)
        return fileForIdentity(cacheDir(filesDir), identity, extension(url))
    }

    /** 只读查询是否已有本地缓存（不刷新 mtime，适合歌曲信息展示等只读场景）。 */
    fun peekCached(context: Context, url: String): File? =
        findCachedInFilesDir(context.filesDir, url, touchHit = false)

    /** 命中缓存；旧 key（含签名或不同 URL 编码）存在时迁移到新 key 后返回。 */
    fun cached(context: Context, url: String): File? =
        findCachedInFilesDir(context.filesDir, url, touchHit = true)

    internal fun findCachedInFilesDir(filesDir: File, url: String, touchHit: Boolean): File? {
        val primary = targetForFilesDir(filesDir, url)
        if (primary.isFile && primary.length() > 0) {
            if (touchHit) touch(primary)
            return primary
        }
        val ext = extension(url)
        val decodedIdentity = decodedIdentity(url)
        if (decodedIdentity != null) {
            val alt = fileForIdentity(cacheDir(filesDir), decodedIdentity, ext)
            if (alt.isFile && alt.length() > 0) {
                val resolved = migrateOrKeep(alt, primary)
                if (touchHit) touch(resolved)
                return resolved
            }
        }
        for (legacy in legacyTargets(filesDir, url, ext)) {
            if (legacy.isFile && legacy.length() > 0) {
                val resolved = migrateOrKeep(legacy, primary)
                if (touchHit) touch(resolved)
                return resolved
            }
        }
        return null
    }

    private fun migrateOrKeep(source: File, destination: File): File {
        if (source == destination) return source
        destination.parentFile?.mkdirs()
        if (runCatching { source.renameTo(destination) }.getOrDefault(false) &&
            destination.isFile && destination.length() > 0
        ) {
            return destination
        }
        return source
    }

    fun touch(file: File) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }

    /** 超配额时按最后访问时间淘汰；默认不限制（<= 0）时不自动删除任何已缓存曲目。 */
    fun trim(context: Context, force: Boolean = false) {
        val limitMb = sizeLimitMb(context)
        if (limitMb <= 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastTrimAt.get() < 10_000L) return
        if (!trimRunning.compareAndSet(false, true)) return
        try {
            lastTrimAt.set(now)
            trimFilesDir(context.filesDir, limitMb)
        } finally {
            trimRunning.set(false)
        }
    }

    internal fun trimFilesDir(filesDir: File, limitMb: Int) {
        if (limitMb <= 0) return
        val limit = limitMb * 1024L * 1024L
        val entries = files(filesDir).filterNot { it.name.endsWith(".part") }
            .map { file -> file to file.lastModified() }
        var total = entries.sumOf { (file, _) -> file.length() }
        if (total <= limit) return
        entries.sortedBy { (_, modified) -> modified }.forEach { (file, _) ->
            if (total <= limit) return@forEach
            val length = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) total -= length
        }
    }

    /** 启动清理：超过 7 天的半成品文件。 */
    fun cleanupPartials(context: Context) {
        val cutoff = System.currentTimeMillis() - PART_MAX_AGE_MS
        listOf(cacheDir(context.filesDir), legacyDir(context.filesDir)).forEach { directory ->
            directory.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part") && file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private fun cacheDir(filesDir: File): File = File(filesDir, DIR_NAME)

    private fun legacyDir(filesDir: File): File = File(filesDir, LEGACY_DIR_NAME)

    private fun files(filesDir: File): List<File> =
        listOf(cacheDir(filesDir), legacyDir(filesDir))
            .flatMap { directory -> directory.listFiles()?.filter { it.isFile }.orEmpty() }

    private fun fileForIdentity(dir: File, identity: String, ext: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        return File(dir, "$key.$ext")
    }

    /** URL 的文件身份：优先 p 参数（不含 s 签名）；否则用去主机后的路径。 */
    private fun identity(url: String): String {
        val query = runCatching { URL(url).query }.getOrNull().orEmpty()
        query.split('&').firstOrNull { it.startsWith("p=") }
            ?.substringAfter("p=")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return url.substringAfter("://", url)
            .substringAfter('/', "")
            .substringBefore('?')
            .ifBlank { url }
    }

    private fun decodedIdentity(url: String): String? {
        val raw = identity(url)
        return runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() && it != raw }
    }

    private fun extension(url: String): String {
        val id = decodedIdentity(url) ?: identity(url)
        val decoded = runCatching {
            String(Base64.getUrlDecoder().decode(id))
        }.getOrNull().orEmpty()
        val ext = decoded.substringAfterLast('.', "")
            .ifBlank { url.substringBefore('?').substringAfterLast('.', "") }
            .lowercase()
            .take(5)
        return ext.ifBlank { "bin" }
    }

    /** 旧版本 key：主机以下完整路径（含 s 签名），覆盖 .bin 与原扩展名。 */
    private fun legacyTargets(filesDir: File, url: String, ext: String): List<File> {
        val legacy = legacyDir(filesDir)
        if (!legacy.isDirectory) return emptyList()
        val path = if (url.startsWith("http", ignoreCase = true)) {
            val rest = url.substringAfter("://", url)
            val slash = rest.indexOf('/')
            if (slash >= 0) rest.substring(slash) else rest
        } else {
            url
        }
        val key = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        val extensions = linkedSetOf("bin", ext).filter { it.isNotBlank() }
        return extensions.map { candidateExt -> File(legacy, "$key.$candidateExt") }
    }
}
