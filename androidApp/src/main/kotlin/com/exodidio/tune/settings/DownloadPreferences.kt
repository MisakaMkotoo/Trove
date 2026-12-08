package com.exodidio.tune.settings

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.documentfile.provider.DocumentFile
import com.exodidio.tune.R
import com.exodidio.tune.player.NeteaseAudioLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 网易云下载音质档位（与在线流播共用 [NeteaseAudioLevel] 的 7 档定义与回退链）。
 */
enum class DownloadQuality(
    val level: NeteaseAudioLevel,
    @StringRes val labelRes: Int,
) {
    Standard(NeteaseAudioLevel.Standard, R.string.download_quality_standard),
    High(NeteaseAudioLevel.High, R.string.download_quality_exhigh),
    Lossless(NeteaseAudioLevel.Lossless, R.string.download_quality_lossless),
    HiResolution(NeteaseAudioLevel.HiResolution, R.string.download_quality_hires),
    HighDefinitionSurround(NeteaseAudioLevel.HighDefinitionSurround, R.string.download_quality_jyeffect),
    ImmersiveSurround(NeteaseAudioLevel.ImmersiveSurround, R.string.download_quality_sky),
    UltraClearMaster(NeteaseAudioLevel.UltraClearMaster, R.string.download_quality_jymaster);

    val apiLevel: String
        get() = level.apiLevel

    val requiresImmersiveType: Boolean
        get() = level.immerseType != null

    val downloadFallbacks: List<DownloadQuality>
        get() = level.fallbackLevels.map(::fromLevel)

    companion object {
        fun fromLevel(level: NeteaseAudioLevel): DownloadQuality =
            entries.firstOrNull { it.level == level } ?: Standard

        fun fromApiLevel(level: String?): DownloadQuality =
            fromLevel(NeteaseAudioLevel.fromApiLevel(level))
    }
}

data class DownloadSettingsSnapshot(
    val quality: DownloadQuality = DownloadQuality.Standard,
    val usePrivateFolder: Boolean = true,
    val customFolderUri: String? = null,
)

/**
 * 下载音质与保存位置偏好：
 * - `usePrivateFolder` 默认为 true（保存在应用私有目录，开关关闭后可自选 SAF 文件夹）。
 * - 切换保存位置仅作用于后续新下载的歌曲；已下载曲目的 `audioPath` 保持原样不变，不会失效。
 */
internal object DownloadPreferences {
    internal const val PREFS_NAME = "download_preferences"
    internal const val KEY_QUALITY = "download_quality"
    internal const val KEY_USE_PRIVATE = "download_use_private_folder"
    internal const val KEY_CUSTOM_FOLDER_URI = "download_custom_folder_uri"

    private val _snapshot = MutableStateFlow(DownloadSettingsSnapshot())
    val snapshotFlow: StateFlow<DownloadSettingsSnapshot> = _snapshot.asStateFlow()

    private val prefsMutex = Mutex()

    @Volatile
    private var loadedFromDisk = false

    val isLoaded: Boolean
        get() = loadedFromDisk

    internal fun resetForTesting() {
        loadedFromDisk = false
        _snapshot.value = DownloadSettingsSnapshot()
    }

    suspend fun awaitLoaded(context: Context): DownloadSettingsSnapshot =
        if (loadedFromDisk) _snapshot.value else refreshAsync(context)

    suspend fun refreshAsync(context: Context): DownloadSettingsSnapshot =
        prefsMutex.withLock {
            withContext(Dispatchers.IO) { readSnapshotLocked(context) }
        }

    /** 仅应在 Dispatchers.IO / 工作线程中调用，避免主线程触发 SharedPreferences 磁盘加载。 */
    fun readSnapshotBlocking(context: Context): DownloadSettingsSnapshot =
        readSnapshotLocked(context)

    private fun readSnapshotLocked(context: Context): DownloadSettingsSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val snapshot = DownloadSettingsSnapshot(
            quality = DownloadQuality.fromApiLevel(prefs.getString(KEY_QUALITY, DownloadQuality.Standard.apiLevel)),
            usePrivateFolder = prefs.getBoolean(KEY_USE_PRIVATE, true),
            customFolderUri = prefs.getString(KEY_CUSTOM_FOLDER_URI, null)?.takeIf { it.isNotBlank() },
        )
        loadedFromDisk = true
        _snapshot.value = snapshot
        return snapshot
    }

    suspend fun setDownloadQuality(context: Context, quality: DownloadQuality) {
        prefsMutex.withLock {
            withContext(Dispatchers.IO) {
                val current = if (!loadedFromDisk) readSnapshotLocked(context) else _snapshot.value
                _snapshot.value = current.copy(quality = quality)
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_QUALITY, quality.apiLevel)
                    .apply()
            }
        }
    }

    suspend fun setUsePrivateFolder(context: Context, usePrivate: Boolean) {
        prefsMutex.withLock {
            withContext(Dispatchers.IO) {
                val current = if (!loadedFromDisk) readSnapshotLocked(context) else _snapshot.value
                _snapshot.value = current.copy(usePrivateFolder = usePrivate)
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_USE_PRIVATE, usePrivate)
                    .apply()
            }
        }
    }

    suspend fun setCustomFolderUri(context: Context, uriString: String?) {
        val normalized = uriString?.takeIf { it.isNotBlank() }
        prefsMutex.withLock {
            withContext(Dispatchers.IO) {
                val current = if (!loadedFromDisk) readSnapshotLocked(context) else _snapshot.value
                _snapshot.value = current.copy(customFolderUri = normalized)
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CUSTOM_FOLDER_URI, normalized)
                    .apply()
            }
        }
    }

    /** 解析 SAF 树 URI 的人类可读目录名；需在 IO 线程调用，避免主线程查询 ContentResolver。 */
    suspend fun resolveFolderDisplayName(context: Context, uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                DocumentFile.fromTreeUri(context.applicationContext, uri)?.name
                    ?: uri.lastPathSegment?.substringAfterLast(':')?.ifBlank { null }
                    ?: uriString
            }.getOrNull()
        }
    }
}
