package com.exodidio.tune.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.exodidio.tune.ui.navigation.ZoomCornerSpec
import com.exodidio.tune.ui.navigation.zoomSharedContainer
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneRadii
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Apple「专属精选推荐」卡片：上方正方形封面，下方信息区使用封面**四边平均色**。
 * 信息区会按明暗自动压暗/提亮，保证黑白文字对比度。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeaturedPlaylistCard(
    title: String,
    subtitle: String,
    artworkPath: String?,
    fallbackSymbol: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    zoomKey: String? = null,
    /** 卡片对应的网易云歌单 ID：按下时预热详情页封面，转场期间不再现场解码。 */
    prewarmPlaylistId: String? = null,
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current
    // 卡片固定 227dp：手机约 652px、平板约 482px，650 覆盖最宽场景（平板端为缩小采样）。
    val bitmap = rememberArtworkThumbnail(artworkPath, targetPx = 650)
    // 卡片封面路径会从"上次记忆的路径"切换到联网数据里的新路径（每日推荐/雷达每日换图），
    // 新图解码完成前保留上一张打底，避免中间空一帧。
    val retainedBitmap = remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(bitmap) {
        if (bitmap != null) retainedBitmap.value = bitmap
    }
    val bitmapAlpha = rememberArtworkFadeAlpha(artworkPath, bitmap != null)
    var infoColor by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(bitmap) {
        infoColor = bitmap?.let { image -> withContext(Dispatchers.Default) { artworkInfoBandColor(image) } }
    }
    val targetOnInfo = infoColor?.let { if (it.luminance() < 0.5f) Color.White else Color.Black } ?: colors.textMain
    val onInfo by animateColorAsState(
        targetValue = targetOnInfo,
        animationSpec = if (reduceMotion) snap() else tween(220, easing = FastOutSlowInEasing),
        label = "featured-card-on-info",
    )
    val interactive = onClick != null || onLongClick != null
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(TuneRadii.LargeArtwork)
    var cardWidthPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val cardStyle = LocalFeaturedCardStyle.current
    val blurRadiiPx = remember(density) {
        with(density) { FeaturedBlurLayerSpecs.map { it.first.toPx() to it.second } }
    }
    // 递进模糊内容只依赖封面：一次烘焙成位图，滚动时不再重算多层实时模糊。
    // 像素版烘焙极快，先占位；平滑版随后计算并淡入替换，避免首开先看到拉伸。
    val overlayCacheKey = remember(artworkPath, cardWidthPx, cardHeightPx, cardStyle) {
        artworkPath?.takeIf { it.isNotBlank() }?.let {
            FeaturedBlurCache.key(it, cardWidthPx, cardHeightPx, cardStyle.storageValue)
        }
    }
    var cachedOverlay by remember(overlayCacheKey) {
        mutableStateOf(overlayCacheKey?.let(FeaturedBlurCache::get))
    }
    var finalOverlay by remember(bitmap, cardStyle) { mutableStateOf(cachedOverlay) }
    // 烘焙结果淡入：命中缓存时直接 1，实时计算时从 0 过渡。
    val finalAlpha = remember(bitmap, cardStyle) {
        androidx.compose.animation.core.Animatable(if (cachedOverlay != null) 1f else 0f)
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    // 按下先预热详情页封面（650 + 列表缩略图 + 取色），把解码从转场开始后挪到手指按下期间。
    LaunchedEffect(interactionSource, prewarmPlaylistId) {
        val targetId = prewarmPlaylistId ?: return@LaunchedEffect
        interactionSource.interactions.collect { interaction ->
            if (interaction is androidx.compose.foundation.interaction.PressInteraction.Press) {
                prewarmPlaylistDetails(context, targetId)
            }
        }
    }
    // 详情页 Hero 的 480 改在卡片出现后后台预热：等卡片自身封面/烘焙稳定后再跑，不挤占按下瞬间。
    LaunchedEffect(artworkPath, bitmap != null) {
        val path = artworkPath?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (bitmap == null) return@LaunchedEffect
        kotlinx.coroutines.delay(1_200)
        val absolute = withContext(Dispatchers.IO) {
            val file = File(path)
            (if (file.isAbsolute) file else File(context.filesDir, path)).absolutePath
        }
        prewarmArtworkThumbnail(absolute, 480)
    }
    LaunchedEffect(bitmap, cardWidthPx, cardHeightPx, blurRadiiPx, cardStyle, overlayCacheKey) {
        val image = bitmap
        if (image == null || cardWidthPx <= 0 || cardHeightPx <= 0) {
            finalOverlay = null
            cachedOverlay = null
            return@LaunchedEffect
        }
        val cached = overlayCacheKey?.let(FeaturedBlurCache::get)
        if (cached != null) {
            // 内存命中（滚出再滚回）：直接显示，不再走占位与重算。
            cachedOverlay = cached
            finalOverlay = cached
            finalAlpha.snapTo(1f)
            return@LaunchedEffect
        }
        cachedOverlay = null
        // 进程重启后从磁盘恢复：key 追加封面文件长度作为内容指纹（封面路径按 URL 哈希，
        // 图片更新会换文件；mtime 会被图片缓存的 LRU touch 刷新，不能用）。
        val diskKey = overlayCacheKey?.let { baseKey ->
            val length = withContext(Dispatchers.IO) {
                val path = artworkPath.orEmpty()
                val file = if (File(path).isAbsolute) File(path) else File(context.filesDir, path)
                runCatching { file.length() }.getOrDefault(0L)
            }
            "$baseKey|$length"
        }
        if (diskKey != null) {
            val fromDisk = FeaturedBlurCache.loadFromDisk(context, diskKey)
            if (fromDisk != null) {
                // 冷启动首次显示：底带从原图过渡到烘焙图，用淡入代替硬切，避免"闪一下"。
                cachedOverlay = fromDisk
                finalOverlay = fromDisk
                return@LaunchedEffect
            }
        }
        val android = image.asAndroidBitmap()
        val rendered = withContext(Dispatchers.Default) {
            renderFeaturedBlurredOverlay(android, cardWidthPx, cardHeightPx, blurRadiiPx, cardStyle)
        }
        finalOverlay = rendered
        overlayCacheKey?.let { key -> FeaturedBlurCache.put(key, rendered) }
        if (rendered != null && diskKey != null) {
            FeaturedBlurCache.saveToDisk(context, diskKey, rendered)
        }
    }
    LaunchedEffect(finalOverlay) {
        if (finalOverlay != null && finalAlpha.value < 1f) {
            finalAlpha.animateTo(1f, androidx.compose.animation.core.tween(durationMillis = 180))
        }
    }
    val overlayForDisplay = cachedOverlay ?: finalOverlay
    // 上一张已显示的整卡烘焙图：换封面/重新烘焙完成前继续显示它，避免底带在两种观感间来回切。
    val retainedOverlay = remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(overlayForDisplay) {
        if (overlayForDisplay != null) retainedOverlay.value = overlayForDisplay
    }
    Box(
        modifier = modifier
            .onSizeChanged { size ->
                cardWidthPx = size.width
                cardHeightPx = size.height
            }
            .zoomSharedContainer(zoomKey)
            .then(if (interactive) Modifier.pressScale(interactionSource, pressedScale = 0.975f) else Modifier)
            .clip(shape)
            .artworkBorder(colors, shape)
            .combinedClickable(
                enabled = interactive,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    ZoomCornerSpec.endCornerDp = 12.dp
                    onClick?.invoke()
                },
                onLongClick = onLongClick,
            ),
    ) {
        // 封面切换（记忆路径 → 联网新图）时新图可能还没解码：用上一张顶住，不画空白。
        val cardArtwork = bitmap ?: retainedBitmap.value
        if (cardArtwork != null) {
            val displayed = overlayForDisplay
            val previousFace = retainedOverlay.value
            val smoothStyle = cardStyle == com.exodidio.tune.settings.FeaturedCardStyle.Smooth
            if (displayed == null && previousFace != null) {
                // 新图还在烘焙：整卡保持上一张，不在原图与烘焙图之间切换。
                Image(
                    bitmap = previousFace,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.matchParentSize(),
                )
            } else {
                // 已有旧图时换图直接替换——新图解码前旧图一直顶住，中间不留空帧。
                val artAlpha = if (retainedBitmap.value != null) 1f else bitmapAlpha
                // 平滑风：单层实时高斯 + 渐变遮罩占位，首帧即"上清下糊"；
                // 像素风：等待期直接画底图，烘焙完成后淡入覆盖。
                if (displayed == null || finalAlpha.value < 0.999f) {
                    when {
                        previousFace != null -> Image(
                            bitmap = previousFace,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.matchParentSize(),
                        )
                        smoothStyle && bitmap != null -> FeaturedCardBlurPlaceholder(
                            bitmap = bitmap,
                            modifier = Modifier.matchParentSize().alpha(artAlpha),
                        )
                        else -> Canvas(modifier = Modifier.matchParentSize().alpha(artAlpha)) {
                            drawCardArt(cardArtwork)
                        }
                    }
                }
                if (displayed != null) {
                    Image(
                        bitmap = displayed,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.matchParentSize().alpha(finalAlpha.value),
                    )
                }
            }
        } else {
            Box(Modifier.matchParentSize().background(colors.card))
        }
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (cardArtwork == null) {
                    MaterialSymbol(
                        symbol = fallbackSymbol,
                        contentDescription = null,
                        size = 44.dp,
                        tint = colors.textMuted,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 12.dp),
            ) {
                // 类型在上、介绍在下，两行都是小字；介绍最多两行后截断。
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = if (cardArtwork != null) onInfo else colors.textMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = if (cardArtwork != null) onInfo.copy(alpha = 0.72f) else colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * 首帧过渡占位：单层实时高斯 + 垂直渐变遮罩（上清下糊）。
 * 只有一次模糊渲染，烘焙结果就绪后淡入覆盖并移除本层。
 */
@Composable
private fun FeaturedCardBlurPlaceholder(bitmap: ImageBitmap, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) { drawCardArt(bitmap) }
        Canvas(
            Modifier
                .matchParentSize()
                .blur(26.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            drawCardArt(bitmap)
            val start = (size.width * 0.78f) / size.height
            val end = (size.width * 0.98f) / size.height
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    start.coerceIn(0.001f, 0.997f) to Color.Transparent,
                    end.coerceIn(0.002f, 1f) to Color.Black,
                    1f to Color.Black,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

/** 在整张卡片画布上绘制封面 + 底部拉伸区；两者使用同一张画布，交界处没有独立裁剪。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCardArt(bitmap: ImageBitmap) {
    val width = size.width
    val cover = width
    val side = kotlin.math.min(bitmap.width, bitmap.height)
    val srcX = (bitmap.width - side) / 2
    val srcY = (bitmap.height - side) / 2
    drawImage(
        image = bitmap,
        srcOffset = androidx.compose.ui.unit.IntOffset(srcX, srcY),
        srcSize = androidx.compose.ui.unit.IntSize(side, side),
        dstOffset = androidx.compose.ui.unit.IntOffset.Zero,
        dstSize = androidx.compose.ui.unit.IntSize(width.toInt(), cover.toInt()),
        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
    )
    val infoHeight = (size.height - cover).toInt().coerceAtLeast(1)
    drawImage(
        image = bitmap,
        srcOffset = androidx.compose.ui.unit.IntOffset(srcX, srcY + side - 1),
        srcSize = androidx.compose.ui.unit.IntSize(side, 1),
        dstOffset = androidx.compose.ui.unit.IntOffset(0, cover.toInt()),
        dstSize = androidx.compose.ui.unit.IntSize(width.toInt(), infoHeight),
        filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
    )
}

/**
 * 递进模糊的分层参数：半径（dp）+ 起糊位置（封面高度的比例）。
 * 供一次性烘焙的位图缓存复用，与原先实时模糊的分层保持一致。
 */
internal val FeaturedBlurLayerSpecs = listOf(
    8.dp to 0.85f,
    20.dp to 0.88f,
    36.dp to 0.91f,
    56.dp to 0.94f,
)

/** 「专属精选推荐」卡片的模糊风格，由 App 按外观设置提供（默认像素风）。 */
internal val LocalFeaturedCardStyle = androidx.compose.runtime.staticCompositionLocalOf {
    com.exodidio.tune.settings.FeaturedCardStyle.Pixel
}

/** 取居中裁切正方形的最底一行：信息区就是由这一行拉伸出来的，用它决定文字黑/白。 */
private fun artworkInfoBandColor(bitmap: ImageBitmap): Color? {
    val source = bitmap.asAndroidBitmap()
    if (source.isRecycled) return null
    val side = kotlin.math.min(source.width, source.height)
    if (side <= 0) return null
    val left = (source.width - side) / 2
    val top = (source.height - side) / 2
    val size = 48
    val sample = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val pixels = IntArray(size * size)
    try {
        android.graphics.Canvas(sample).drawBitmap(
            source,
            android.graphics.Rect(left, top, left + side, top + side),
            android.graphics.Rect(0, 0, size, size),
            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
        )
        sample.getPixels(pixels, 0, size, 0, 0, size, size)
    } finally {
        if (!sample.isRecycled) sample.recycle()
    }
    var r = 0L
    var g = 0L
    var b = 0L
    var count = 0L
    fun add(index: Int) {
        val color = pixels[index]
        if (android.graphics.Color.alpha(color) <= 32) return
        r += android.graphics.Color.red(color)
        g += android.graphics.Color.green(color)
        b += android.graphics.Color.blue(color)
        count++
    }
    val lastRow = size - 1
    for (x in 0 until size) add(lastRow * size + x)
    if (count == 0L) return null
    return Color((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
}
