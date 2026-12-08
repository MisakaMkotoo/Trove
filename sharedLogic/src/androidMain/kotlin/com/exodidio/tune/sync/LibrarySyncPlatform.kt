package com.exodidio.tune.sync

import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId

actual fun stableId(prefix: String, name: String): String {
    val digest = MessageDigest.getInstance("SHA-1").digest(name.lowercase().toByteArray())
    return prefix + digest.joinToString("") { "%02x".format(it) }.take(12)
}

fun searchFtsMatch(query: String): String? {
    val normalized = Normalizer.normalize(query, Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    val tokens = normalized
        .lowercase()
        .split(Regex("[\\s/]+"))
        .filter { it.isNotBlank() }
        .map { it.replace(Regex("[^a-z0-9]"), "") }
        .filter { it.isNotBlank() }
    return if (tokens.isEmpty()) null else tokens.joinToString(" AND ") { "$it*" }
}

/** Splits listening duration across local calendar dates. */
fun splitListeningByDate(startMs: Long, endMs: Long, intervalMs: Long): Map<String, Int> {
    if (endMs <= startMs) return emptyMap()
    val zone = ZoneId.systemDefault()
    val result = linkedMapOf<String, Int>()
    var cursor = startMs
    while (cursor < endMs) {
        val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
        val nextMidnightMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val sliceEnd = minOf(endMs, nextMidnightMs)
        val seconds = ((sliceEnd - cursor) / 1000).coerceAtLeast(0).toInt()
        if (seconds > 0) {
            val key = date.toString()
            result[key] = (result[key] ?: 0) + seconds
        }
        cursor = sliceEnd
    }
    return result
}

/** Stub: returns cached asset path if the file exists and path is safe. */
fun cachedAssetPath(filesDir: File, entity: SyncAssetEntity): String? {
    val file = File(filesDir, entity.relativePath)
    return if (file.exists() && !entity.relativePath.contains("..")) entity.relativePath else null
}
