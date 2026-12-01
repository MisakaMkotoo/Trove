package com.exodidio.tune.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * 烘焙结果的缓存：内存 LRU + 磁盘持久化。
 * 内存命中即时返回；进程重启后从磁盘加载，避免每次冷启动重新烘焙。
 * key 带封面文件 mtime，图片内容更新时自动失效重烘。
 */
internal object FeaturedBlurCache {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    fun key(artworkPath: String, widthPx: Int, heightPx: Int, style: String): String =
        //来源分辨率写进 key：缩略图规格变化时旧烘焙图自动失效。
        "$artworkPath|${widthPx}x$heightPx|$style|src650"

    fun get(key: String): ImageBitmap? = runCatching { cache.get(key) }.getOrNull()

    fun put(key: String, bitmap: ImageBitmap?) {
        if (bitmap == null) return
        runCatching { cache.put(key, bitmap) }
    }

    private const val DiskDirName = "featured-blur"
    private const val DiskLimitBytes = 64L * 1024 * 1024

    /** 磁盘文件名：对 key 做 SHA-256，避免路径/尺寸直接暴露在文件名里。 */
    internal fun diskFileName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".webp"
    }

    private fun diskFile(context: Context, key: String): File =
        File(File(context.cacheDir, DiskDirName), diskFileName(key))

    /** 磁盘读取（调用方在 IO 线程）：文件存在则解码为位图并回填内存缓存。 */
    suspend fun loadFromDisk(context: Context, key: String): ImageBitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val file = diskFile(context, key)
                if (!file.isFile) return@runCatching null
                // 命中后刷新 mtime，LRU 淘汰按最近使用排序。
                file.setLastModified(System.currentTimeMillis())
                val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@runCatching null
                bitmap.asImageBitmap().also { cache.put(key, it) }
            }.getOrNull()
        }

    /** 磁盘写入（调用方在 IO 线程）：webp 有损压缩，观感无损且体积小。 */
    suspend fun saveToDisk(context: Context, key: String, bitmap: ImageBitmap) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, DiskDirName).apply { mkdirs() }
                val file = File(dir, diskFileName(key))
                if (file.isFile) return@runCatching
                file.outputStream().use { output ->
                    bitmap.asAndroidBitmap().compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, output)
                }
                trimDisk(dir)
            }
        }

    private fun trimDisk(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= DiskLimitBytes) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= DiskLimitBytes) return@forEach
            val length = file.length()
            if (file.delete()) total -= length
        }
    }
}

/**
 * 「专属精选推荐」的递进模糊一次性烘焙：
 * 原实现是 4 个带 RenderEffect 的实时模糊层，内容其实是静态的；这里在后台按同样管线
 * （封面画布 + 4 档半径渐进的越往下越糊 + 垂直 DstIn 遮罩）合成一张位图，
 * 滚动时只画一张图，避免每帧重算 20 个模糊层。
 */
internal fun renderFeaturedBlurredOverlay(
    artwork: Bitmap,
    widthPx: Int,
    heightPx: Int,
    layers: List<Pair<Float, Float>>,
    style: com.exodidio.tune.settings.FeaturedCardStyle = com.exodidio.tune.settings.FeaturedCardStyle.Smooth,
): ImageBitmap? {
    if (widthPx <= 0 || heightPx <= 0 || artwork.isRecycled) return null
    val coverPx = widthPx.toFloat()
    val base = runCatching { drawArtBitmap(artwork, widthPx, heightPx) }.getOrNull() ?: return null
    val final = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val finalCanvas = Canvas(final)
    val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    // 底图先铺满：模糊层只覆盖"越往下越糊"的下半段，上半段必须由底图提供。
    finalCanvas.drawBitmap(base, 0f, 0f, drawPaint)
    val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    val layerBitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val layerCanvas = Canvas(layerBitmap)
    layers.forEach { (radiusPx, startOfCover) ->
        // 先对"不透明底图"做模糊，再套垂直遮罩：避免透明区域参与颜色平均导致发灰发脏。
        val blurred = when (style) {
            com.exodidio.tune.settings.FeaturedCardStyle.Smooth -> smoothBlur(base, radiusPx)
            com.exodidio.tune.settings.FeaturedCardStyle.Pixel -> approximateBlur(base, radiusPx)
        }
        layerCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        layerCanvas.drawBitmap(blurred, 0f, 0f, drawPaint)
        runCatching { if (blurred !== base) blurred.recycle() }
        val start = (coverPx * startOfCover) / heightPx
        val end = coverPx / heightPx
        maskPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            heightPx.toFloat(),
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.BLACK, Color.BLACK),
            floatArrayOf(
                0f,
                start.coerceIn(0.001f, 0.997f),
                end.coerceIn(0.002f, 1f),
                1f,
            ),
            Shader.TileMode.CLAMP,
        )
        layerCanvas.drawRect(0f, 0f, widthPx.toFloat(), heightPx.toFloat(), maskPaint)
        finalCanvas.drawBitmap(layerBitmap, 0f, 0f, drawPaint)
    }
    runCatching { layerBitmap.recycle() }
    return runCatching { final.asImageBitmap() }.getOrNull()
}

/** 封面 + 底部拉伸区画进一张位图，和 drawCardArt 的绘制规则一致。 */
private fun drawArtBitmap(artwork: Bitmap, widthPx: Int, heightPx: Int): Bitmap {
    val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    val side = kotlin.math.min(artwork.width, artwork.height)
    val srcX = (artwork.width - side) / 2
    val srcY = (artwork.height - side) / 2
    canvas.drawBitmap(
        artwork,
        Rect(srcX, srcY, srcX + side, srcY + side),
        Rect(0, 0, widthPx, widthPx),
        paint,
    )
    val infoHeight = (heightPx - widthPx).coerceAtLeast(1)
    canvas.drawBitmap(
        artwork,
        Rect(srcX, srcY + side - 1, srcX + side, srcY + side),
        Rect(0, widthPx, widthPx, widthPx + infoHeight),
        paint,
    )
    return out
}

private fun approximateBlur(source: Bitmap, radiusPx: Float): Bitmap {
    // 降采样倍数≈1.6σ 时，双线性放大后的观感接近同 σ 的高斯模糊。
    val factor = (radiusPx * 1.6f).roundToInt().coerceIn(2, 512)
    val smallW = (source.width / factor).coerceAtLeast(1)
    val smallH = (source.height / factor).coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(
        small,
        null,
        Rect(0, 0, source.width, source.height),
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
    )
    if (small !== source) small.recycle()
    return out
}

/** 平滑风格：半分辨率做分离式 box blur 三遍（≈高斯）再放大，像素量降 4 倍、观感几乎无差。 */
private fun smoothBlur(source: Bitmap, sigmaPx: Float): Bitmap {
    val w = source.width
    val h = source.height
    val halfW = (w / 2).coerceAtLeast(1)
    val halfH = (h / 2).coerceAtLeast(1)
    val half = Bitmap.createScaledBitmap(source, halfW, halfH, true)
    val pixels = IntArray(halfW * halfH)
    half.getPixels(pixels, 0, halfW, 0, 0, halfW, halfH)
    val radius = (sigmaPx / 2f).roundToInt().coerceIn(1, 128)
    val blurred = boxBlurArgb(pixels, halfW, halfH, radius, passes = 3)
    val halfBlurred = Bitmap.createBitmap(blurred, halfW, halfH, Bitmap.Config.ARGB_8888)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(
        halfBlurred,
        null,
        Rect(0, 0, w, h),
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
    )
    if (half !== source) half.recycle()
    halfBlurred.recycle()
    return out
}

/**
 * ARGB 分离式 box blur（水平+垂直为一轮），三遍近似高斯。
 * 纯数组运算，便于单测；不依赖 Bitmap。
 */internal fun boxBlurArgb(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    passes: Int = 3,
): IntArray {
    if (width <= 0 || height <= 0) return pixels
    val r = radius.coerceAtLeast(0)
    var src = pixels
    var dst = IntArray(pixels.size)
    repeat(passes.coerceAtLeast(1)) {
        blurHorizontal(src, dst, width, height, r)
        blurVertical(dst, src, width, height, r)
    }
    return src
}

private fun blurHorizontal(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int) {
    for (y in 0 until height) {
        val row = y * width
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        var count = 0
        // 初始化窗口 [-radius, radius]（越界按最近像素钳制）。
        for (x in -radius..radius) {
            val c = src[row + x.coerceIn(0, width - 1)]
            sumA += (c ushr 24) and 0xFF
            sumR += (c ushr 16) and 0xFF
            sumG += (c ushr 8) and 0xFF
            sumB += c and 0xFF
            count++
        }
        for (x in 0 until width) {
            dst[row + x] = pack(sumA / count, sumR / count, sumG / count, sumB / count)
            val outX = (x - radius).coerceIn(0, width - 1)
            val inX = (x + radius + 1).coerceIn(0, width - 1)
            val out = src[row + outX]
            val inc = src[row + inX]
            sumA += ((inc ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
            sumR += ((inc ushr 16) and 0xFF) - ((out ushr 16) and 0xFF)
            sumG += ((inc ushr 8) and 0xFF) - ((out ushr 8) and 0xFF)
            sumB += (inc and 0xFF) - (out and 0xFF)
        }
    }
}

private fun blurVertical(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int) {
    for (x in 0 until width) {
        var sumA = 0
        var sumR = 0
        var sumG = 0
        var sumB = 0
        var count = 0
        for (y in -radius..radius) {
            val c = src[y.coerceIn(0, height - 1) * width + x]
            sumA += (c ushr 24) and 0xFF
            sumR += (c ushr 16) and 0xFF
            sumG += (c ushr 8) and 0xFF
            sumB += c and 0xFF
            count++
        }
        for (y in 0 until height) {
            dst[y * width + x] = pack(sumA / count, sumR / count, sumG / count, sumB / count)
            val outY = (y - radius).coerceIn(0, height - 1)
            val inY = (y + radius + 1).coerceIn(0, height - 1)
            val out = src[outY * width + x]
            val inc = src[inY * width + x]
            sumA += ((inc ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
            sumR += ((inc ushr 16) and 0xFF) - ((out ushr 16) and 0xFF)
            sumG += ((inc ushr 8) and 0xFF) - ((out ushr 8) and 0xFF)
            sumB += (inc and 0xFF) - (out and 0xFF)
        }
    }
}

private fun pack(a: Int, r: Int, g: Int, b: Int): Int =
    ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
