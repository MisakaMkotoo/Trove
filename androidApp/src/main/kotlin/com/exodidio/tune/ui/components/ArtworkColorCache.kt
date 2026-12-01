package com.exodidio.tune.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import coil3.BitmapImage
import coil3.Image
import coil3.SingletonImageLoader
import com.exodidio.tune.netease.NeteaseImageStore
import com.exodidio.tune.netease.NeteaseRepository
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val UrlParamSizeRegex = Regex("[?&]param=\\d+y\\d+")
private const val ColorSampleTargetPx = 48
private const val ColorAverageSize = 24

internal object DominantColorCache {
    private const val MaxEntries = 512
    private const val DiskFileName = "artwork-colors.json"
    private val map = object : LinkedHashMap<String, Color>(MaxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean =
            size > MaxEntries
    }

    @Volatile private var appContext: Context? = null
    private val diskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: kotlinx.coroutines.Job? = null

    /** 启动时调用：异步加载上次进程提取过的封面色，跨进程直接命中、免重复解码。 */
    fun initialize(context: Context) {
        appContext = context.applicationContext
        diskScope.launch {
            runCatching {
                val file = File(context.applicationContext.filesDir, DiskFileName)
                if (!file.isFile) return@launch
                val json = org.json.JSONObject(file.readText())
                val loaded = LinkedHashMap<String, Color>()
                json.keys().forEach { key ->
                    val argb = json.optInt(key, 0)
                    if (argb != 0) loaded[key] = Color(argb)
                }
                synchronized(this@DominantColorCache) {
                    loaded.forEach { (key, color) -> if (!map.containsKey(key)) map[key] = color }
                }
            }
        }
    }

    @Synchronized
    fun get(key: String?): Color? = key?.takeIf { it.isNotBlank() }?.let { map[it] }

    @Synchronized
    fun contains(key: String?): Boolean = key?.takeIf { it.isNotBlank() }?.let(map::containsKey) == true

    @Synchronized
    fun put(key: String?, color: Color) {
        if (!key.isNullOrBlank() && color != Color.Transparent) {
            map[key] = color
            scheduleSave()
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    private fun scheduleSave() {
        if (appContext == null || saveJob?.isActive == true) return
        saveJob = diskScope.launch {
            kotlinx.coroutines.delay(1500)
            persist()
        }
    }

    private suspend fun persist() {
        val context = appContext ?: return
        val snapshot = synchronized(this) {
            map.entries.toList().takeLast(MaxEntries).associate { it.key to it.value.toArgb() }
        }
        runCatching {
            val json = org.json.JSONObject()
            snapshot.forEach { (key, argb) -> json.put(key, argb) }
            val file = File(context.filesDir, DiskFileName)
            val temp = File(context.filesDir, ".$DiskFileName.tmp")
            temp.writeText(json.toString())
            if (!temp.renameTo(file)) {
                file.writeText(json.toString())
                temp.delete()
            }
        }
    }
}

internal fun normalizeArtworkColorKey(source: String?, filesDir: File? = null): String? {
    val trimmed = source?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        return UrlParamSizeRegex.replace(trimmed) { match ->
            if (match.value.startsWith("?")) "?" else ""
        }.trimEnd('?', '&')
    }
    if (trimmed.startsWith("file://", ignoreCase = true)) {
        val rawPath = runCatching { java.net.URI(trimmed).path }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: trimmed.removePrefix("file://").removePrefix("FILE://").substringBefore('?')
        return File(rawPath).absolutePath
    }
    if (trimmed.startsWith("content://", ignoreCase = true)) {
        return trimmed
    }
    val file = File(trimmed)
    return if (file.isAbsolute) file.absolutePath else filesDir?.let { File(it, trimmed).absolutePath } ?: trimmed
}

internal fun cachedArtworkDominantColor(
    artworkPath: String?,
    artworkUrl: String? = null,
    filesDir: File? = null,
): Color? {
    val pathKey = normalizeArtworkColorKey(artworkPath, filesDir)
    DominantColorCache.get(pathKey)?.let { return it }
    if (pathKey != artworkPath) {
        DominantColorCache.get(artworkPath)?.let { return it }
    }
    val urlKey = normalizeArtworkColorKey(artworkUrl, filesDir)
    DominantColorCache.get(urlKey)?.let { return it }
    if (urlKey != artworkUrl) {
        DominantColorCache.get(artworkUrl)?.let { return it }
    }
    return null
}

internal fun cachedArtworkDominantColor(
    artworkPaths: List<String>,
    artworkUrl: String? = null,
    filesDir: File? = null,
): Color? {
    for (path in artworkPaths) {
        cachedArtworkDominantColor(path, null, filesDir)?.let { return it }
    }
    return cachedArtworkDominantColor(null, artworkUrl, filesDir)
}

internal fun artworkAverageColor(bitmap: ImageBitmap): Color =
    artworkAverageColor(bitmap.asAndroidBitmap())

internal fun artworkAverageColor(source: Bitmap): Color {
    if (source.isRecycled) return Color.Transparent
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
        return Color.Transparent
    }
    val sample = Bitmap.createScaledBitmap(source, ColorAverageSize, ColorAverageSize, true)
    val pixels = IntArray(ColorAverageSize * ColorAverageSize)
    try {
        sample.getPixels(pixels, 0, ColorAverageSize, 0, 0, ColorAverageSize, ColorAverageSize)
    } finally {
        if (sample !== source && !sample.isRecycled) sample.recycle()
    }
    var redSum = 0L
    var greenSum = 0L
    var blueSum = 0L
    var count = 0
    for (pixel in pixels) {
        if (android.graphics.Color.alpha(pixel) > 32) {
            redSum += android.graphics.Color.red(pixel)
            greenSum += android.graphics.Color.green(pixel)
            blueSum += android.graphics.Color.blue(pixel)
            count++
        }
    }
    if (count == 0) return Color.Transparent
    return Color(
        red = (redSum / count).toInt(),
        green = (greenSum / count).toInt(),
        blue = (blueSum / count).toInt(),
    )
}

private object ArtworkColorExtractor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<Color?>>()

    fun prewarmFromBitmap(path: String, bitmap: ImageBitmap) {
        val key = normalizeArtworkColorKey(path) ?: return
        if (DominantColorCache.contains(key)) return
        inFlight.computeIfAbsent(key) {
            scope.async {
                try {
                    val color = withContext(Dispatchers.Default) {
                        runCatching { artworkAverageColor(bitmap) }.getOrNull()?.takeIf { it != Color.Transparent }
                    }
                    if (color != null) {
                        DominantColorCache.put(key, color)
                        if (path != key) DominantColorCache.put(path, color)
                    }
                    color
                } finally {
                    inFlight.remove(key)
                }
            }
        }
    }

    fun prewarmFromRemoteImage(context: Context, rawUrl: String, sizedUrl: String, image: Image) {
        val urlKey = normalizeArtworkColorKey(rawUrl) ?: return
        if (DominantColorCache.contains(urlKey)) return
        val app = context.applicationContext
        inFlight.computeIfAbsent(urlKey) {
            scope.async {
                try {
                    val softwareBitmap = (image as? BitmapImage)?.bitmap?.takeIf { bmp ->
                        !bmp.isRecycled &&
                            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || bmp.config != Bitmap.Config.HARDWARE)
                    }
                    val color = if (softwareBitmap != null) {
                        withContext(Dispatchers.Default) {
                            runCatching { artworkAverageColor(softwareBitmap) }.getOrNull()?.takeIf { it != Color.Transparent }
                        }
                    } else {
                        val decoded = decodeSampledFromCoilOrStore(app, rawUrl, sizedUrl)
                        try {
                            decoded?.let { bmp ->
                                withContext(Dispatchers.Default) {
                                    runCatching { artworkAverageColor(bmp) }.getOrNull()?.takeIf { it != Color.Transparent }
                                }
                            }
                        } finally {
                            if (decoded != null && !decoded.isRecycled) decoded.recycle()
                        }
                    }
                    if (color != null) {
                        DominantColorCache.put(urlKey, color)
                        if (rawUrl != urlKey) DominantColorCache.put(rawUrl, color)
                    }
                    color
                } finally {
                    inFlight.remove(urlKey)
                }
            }
        }
    }

    fun extract(context: Context, artworkPaths: List<String>, artworkUrl: String?): Deferred<Color?> {
        val app = context.applicationContext
        val filesDir = app.filesDir
        cachedArtworkDominantColor(artworkPaths, artworkUrl, filesDir)?.let { return CompletableDeferred(it) }
        val normalizedPaths = artworkPaths.mapNotNull { normalizeArtworkColorKey(it, filesDir) }
        val urlKey = normalizeArtworkColorKey(artworkUrl, filesDir)
        val dedupKey = normalizedPaths.firstOrNull() ?: urlKey ?: return CompletableDeferred(null)
        return inFlight.computeIfAbsent(dedupKey) {
            scope.async {
                try {
                    // 1. Check any already-decoded bitmap in ArtworkThumbnailCache (0 disk I/O).
                    for (path in normalizedPaths) {
                        val inMemory = ArtworkThumbnailCache.findAnyCached(path)
                        if (inMemory != null) {
                            val computed = withContext(Dispatchers.Default) {
                                runCatching { artworkAverageColor(inMemory) }.getOrNull()?.takeIf { it != Color.Transparent }
                            }
                            if (computed != null) {
                                cacheColor(computed, normalizedPaths, artworkPaths, urlKey, artworkUrl)
                                return@async computed
                            }
                        }
                    }
                    // 2. Decode tiny 48px sample from local file / content URI on Dispatchers.IO.
                    for (rawPath in artworkPaths) {
                        val decoded = decodeTinySampleFromSource(app, rawPath) ?: continue
                        val computed = try {
                            withContext(Dispatchers.Default) {
                                runCatching { artworkAverageColor(decoded) }.getOrNull()?.takeIf { it != Color.Transparent }
                            }
                        } finally {
                            if (!decoded.isRecycled) decoded.recycle()
                        }
                        if (computed != null) {
                            cacheColor(computed, normalizedPaths, artworkPaths, urlKey, artworkUrl)
                            return@async computed
                        }
                    }
                    // 3. Fallback to remote artworkUrl (NeteaseImageStore any cached size -> Coil disk cache -> download 600px).
                    if (!artworkUrl.isNullOrBlank()) {
                        val decoded = decodeSampledFromCoilOrStore(app, artworkUrl, tuneSizedUrl(artworkUrl, 600))
                            ?: NeteaseImageStore.ensure(app, tuneSizedUrl(artworkUrl, 600), NeteaseRepository.cookie(app))
                                .await()
                                ?.let { decodeTinySampleFromFile(it) }
                        if (decoded != null) {
                            val computed = try {
                                withContext(Dispatchers.Default) {
                                    runCatching { artworkAverageColor(decoded) }.getOrNull()?.takeIf { it != Color.Transparent }
                                }
                            } finally {
                                if (!decoded.isRecycled) decoded.recycle()
                            }
                            if (computed != null) {
                                cacheColor(computed, normalizedPaths, artworkPaths, urlKey, artworkUrl)
                                return@async computed
                            }
                        }
                    }
                    null
                } finally {
                    inFlight.remove(dedupKey)
                }
            }
        }
    }

    private fun cacheColor(
        color: Color,
        normalizedPaths: List<String>,
        rawPaths: List<String>,
        urlKey: String?,
        rawUrl: String?,
    ) {
        normalizedPaths.firstOrNull()?.let { DominantColorCache.put(it, color) }
        rawPaths.firstOrNull()?.let { DominantColorCache.put(it, color) }
        DominantColorCache.put(urlKey, color)
        DominantColorCache.put(rawUrl, color)
    }

    private fun decodeSampledFromCoilOrStore(context: Context, rawUrl: String, sizedUrl: String): Bitmap? {
        NeteaseImageStore.cachedAnySize(context, rawUrl)?.let { file ->
            decodeTinySampleFromFile(file)?.let { return it }
        }
        val diskCache = runCatching { SingletonImageLoader.get(context).diskCache }.getOrNull() ?: return null
        val candidates = listOf(
            sizedUrl,
            tuneSizedUrl(rawUrl, 600),
            tuneSizedUrl(rawUrl, 400),
            tuneSizedUrl(rawUrl, 800),
            rawUrl,
        ).distinct()
        for (key in candidates) {
            val snapshot = runCatching { diskCache.openSnapshot(key) }.getOrNull() ?: continue
            try {
                decodeTinySampleFromFile(snapshot.data.toFile())?.let { return it }
            } finally {
                runCatching { snapshot.close() }
            }
        }
        return null
    }

    private fun decodeTinySampleFromSource(context: Context, source: String): Bitmap? {
        if (source.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(source)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, ColorSampleTargetPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            return runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, opts)
                }
            }.getOrNull()
        }
        val normalized = normalizeArtworkColorKey(source, context.filesDir) ?: return null
        return decodeTinySampleFromFile(File(normalized))
    }

    private fun decodeTinySampleFromFile(file: File): Bitmap? {
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, ColorSampleTargetPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        }.getOrNull()
    }

    private fun computeSampleSize(width: Int, height: Int, targetPx: Int): Int {
        var sampleSize = 1
        while (width / (sampleSize * 2) >= targetPx && height / (sampleSize * 2) >= targetPx) {
            sampleSize *= 2
        }
        return sampleSize
    }
}

internal fun prewarmDominantColorFromBitmap(path: String, bitmap: ImageBitmap) {
    ArtworkColorExtractor.prewarmFromBitmap(path, bitmap)
}

internal fun prewarmDominantColorFromRemoteImage(
    context: Context,
    rawUrl: String,
    sizedUrl: String,
    image: Image,
) {
    ArtworkColorExtractor.prewarmFromRemoteImage(context, rawUrl, sizedUrl, image)
}

internal suspend fun extractArtworkDominantColor(
    context: Context,
    artworkPaths: List<String>,
    artworkUrl: String? = null,
): Color? = ArtworkColorExtractor.extract(context, artworkPaths, artworkUrl).await()

@Composable
internal fun rememberArtworkDominantColor(
    artworkPath: String?,
    artworkUrl: String? = null,
): Color? {
    val paths = remember(artworkPath) {
        if (artworkPath.isNullOrBlank()) emptyList() else listOf(artworkPath)
    }
    return rememberArtworkDominantColor(artworkPaths = paths, artworkUrl = artworkUrl)
}

@Composable
internal fun rememberArtworkDominantColor(
    artworkPaths: List<String>,
    artworkUrl: String? = null,
): Color? {
    val context = LocalContext.current
    val filesDir = context.filesDir
    val cacheKeys = remember(artworkPaths, artworkUrl, filesDir) {
        artworkPaths.mapNotNull { normalizeArtworkColorKey(it, filesDir) } to
            normalizeArtworkColorKey(artworkUrl, filesDir)
    }
    val cached = remember(cacheKeys) {
        cachedArtworkDominantColor(artworkPaths, artworkUrl, filesDir)
    }
    var color by remember(cacheKeys) { mutableStateOf(cached) }
    LaunchedEffect(cacheKeys, cached) {
        if (cached != null) {
            color = cached
            return@LaunchedEffect
        }
        val extracted = extractArtworkDominantColor(context, artworkPaths, artworkUrl)
        if (extracted != null) {
            color = extracted
        }
    }
    return color
}
