package com.exodidio.tune.ui.components

import android.content.Context
import com.exodidio.tune.netease.NeteaseImageStore
import com.exodidio.tune.netease.NeteaseRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val detailsPrewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * 按下精选卡片时预热详情页要用的封面：列表行缩略图（120px）、Hero 大图（650px）与封面色。
 * 把解码挪到转场开始之前，转场首帧与尾段不再被封面解码抢 CPU。
 */
internal fun prewarmPlaylistDetails(context: Context, playlistId: String) {
    val record = NeteaseRepository.playlistById(playlistId) ?: return
    val app = context.applicationContext
    // 按下瞬间只补卡片自身尺寸（650）和列表缩略图；详情页 Hero 的 480 在卡片出现后由卡片自己后台预热，
    // 避免按下到抬手这几十毫秒里多发一次大图解码、和转场首帧抢 CPU。
    record.coverPath?.takeIf { it.isNotBlank() }?.let { path ->
        prewarmArtworkThumbnail(path, 650)
    }
    record.entries.take(12).forEach { entry ->
        entry.coverPath?.takeIf { it.isNotBlank() }?.let { prewarmArtworkThumbnail(it, 120) }
    }
    val coverPath = record.coverPath?.takeIf { it.isNotBlank() }
    val coverUrl = record.coverUrl.takeIf { it.isNotBlank() }
    if (coverPath != null || coverUrl != null) {
        detailsPrewarmScope.launch {
            extractArtworkDominantColor(
                context = app,
                artworkPaths = listOfNotNull(coverPath),
                artworkUrl = coverUrl,
            )
        }
    }
}

/**
 * 只有远程封面、没有本地歌单记录的入口（艺人卡、专辑卡）按下预热：
 * 先确保 480 尺寸文件到盘，再按 Hero 尺寸解码并提取封面色。
 */
internal fun prewarmRemoteArtwork(context: Context, url: String?) {
    val app = context.applicationContext
    val cover = url?.takeIf { it.isNotBlank() } ?: return
    detailsPrewarmScope.launch {
        runCatching {
            val file = NeteaseImageStore.ensure(app, tuneSizedUrl(cover, 480), NeteaseRepository.cookie(app)).await()
                ?: return@launch
            prewarmArtworkThumbnail(file.absolutePath, 480)
            prewarmArtworkThumbnail(file.absolutePath, 650)
            extractArtworkDominantColor(
                context = app,
                artworkPaths = listOf(file.absolutePath),
                artworkUrl = cover,
            )
        }
    }
}

/**
 * 本地歌单（资料库）按下预热：详情页 Hero 与首屏行用的都是歌单封面/曲目封面文件，
 * 提前按同尺寸规则解码进缩略图缓存。
 */
internal fun prewarmLocalPlaylistDetails(context: Context, artworkPaths: List<String>) {
    if (artworkPaths.isEmpty()) return
    val filesDir = context.applicationContext.filesDir
    fun absolute(path: String): String =
        if (File(path).isAbsolute) path else File(filesDir, path).absolutePath
    artworkPaths.take(12).forEach { prewarmArtworkThumbnail(absolute(it), 120) }
    artworkPaths.firstOrNull()?.let { prewarmArtworkThumbnail(absolute(it), 480) }
}
