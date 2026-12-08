package com.exodidio.tune.netease

import android.content.Context
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 缓存账号 key。v2 起按稳定的 uid 分 key：网易云会轮换 MUSIC_U/__csrf，
 * 用整串 cookie 哈希会在每次登录后生成一整套新文件。
 * 旧 key 由 [legacyOwnerKey] 复算，供一次性迁移使用。
 */
internal object NeteaseCacheIdentity {
    fun ownerKey(accountUid: String?): String = sha256("v2|" + (accountUid?.takeIf { it.isNotBlank() } ?: "guest"))

    fun legacyOwnerKey(cookie: String?): String = sha256("v1|" + (cookie?.takeIf { it.isNotBlank() } ?: "guest"))

    /** 必须在 IO 协程调用：先查内存，再读账号缓存文件。 */
    suspend fun resolveAccountUid(context: Context): String? = withContext(Dispatchers.IO) {
        NeteaseRepository.cachedAccountUid()
            ?: NeteaseRepository.readPersistedAccountUid(context.applicationContext)
    }

    private fun sha256(identity: String): String =
        MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
