package com.exodidio.tune.netease

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * 首页「专属精选推荐」里两张固定卡片（每日推荐、私人雷达）上次的封面文件路径。
 * 这两张卡的封面只在联网歌单数据里下发，但封面文件本身是持久化的；
 * 记住路径后冷启动可以直接出图，新数据回来后覆盖。
 * 心动/漫游/相似三张卡每次进入都会换内容，不缓存封面。
 */
internal object FeaturedCardFaceCache {
    private const val FileName = "netease-featured-card-faces.json"
    private val faces = ConcurrentHashMap<String, String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null

    @Volatile private var filesDir: File? = null

    fun initialize(context: Context) {
        val dir = context.applicationContext.filesDir
        filesDir = dir
        scope.launch {
            readFeaturedCardFaces(File(dir, FileName))
                .forEach { (id, path) -> faces.putIfAbsent(id, path) }
        }
    }

    /** 返回上次记录且文件仍存在的封面路径；没有则 null。 */
    fun coverPath(id: String?): String? {
        val path = id?.let(faces::get) ?: return null
        return path.takeIf { File(it).isFile }
    }

    /** 记录卡片封面的最新路径；原图文件被重新下载导致路径变化时随之更新。 */
    fun put(id: String?, coverPath: String?) {
        val key = id?.takeIf { it.isNotBlank() } ?: return
        val path = coverPath?.takeIf { it.isNotBlank() } ?: return
        val base = filesDir ?: return
        val absolute = if (File(path).isAbsolute) path else File(base, path).absolutePath
        if (faces.put(key, absolute) != absolute) scheduleSave()
    }

    private fun scheduleSave() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            delay(1000)
            val dir = filesDir ?: return@launch
            writeFeaturedCardFaces(File(dir, FileName), faces.toMap())
        }
    }
}

private val facesJson = Json { ignoreUnknownKeys = true }

internal fun parseFeaturedCardFaces(text: String?): Map<String, String> = runCatching {
    text?.takeIf { it.isNotBlank() }?.let { facesJson.decodeFromString<Map<String, String>>(it) } ?: emptyMap()
}.getOrDefault(emptyMap())

internal fun encodeFeaturedCardFaces(faces: Map<String, String>): String =
    facesJson.encodeToString(faces)

internal fun readFeaturedCardFaces(file: File): Map<String, String> =
    runCatching { if (file.isFile) parseFeaturedCardFaces(file.readText()) else emptyMap() }
        .getOrDefault(emptyMap())

internal fun writeFeaturedCardFaces(file: File, faces: Map<String, String>) {
    runCatching {
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(encodeFeaturedCardFaces(faces))
        Files.move(
            temp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }
}
