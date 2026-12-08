package com.exodidio.tune.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.exodidio.tune.ui.navigation.LocalCardInspectHost
import com.exodidio.tune.ui.navigation.LocalPageEnterCompleted
import com.exodidio.tune.ui.navigation.zoomSharedContainer
import kotlinx.coroutines.delay
import com.exodidio.tune.ui.navigation.artworkCardInspectGesture
import com.exodidio.tune.ui.theme.LocalTuneColors
import com.exodidio.tune.ui.theme.TuneRadii

internal data class HeroBackdropStyle(val topAlpha: Float, val scrimAlpha: Float, val animate: Boolean)

internal fun heroBackdropColors(reduceTransparency: Boolean): HeroBackdropStyle =
    if (reduceTransparency) HeroBackdropStyle(topAlpha = 1f, scrimAlpha = 0f, animate = false)
    else HeroBackdropStyle(topAlpha = 0.52f, scrimAlpha = 0.28f, animate = true)

enum class DetailHeroArtworkShape { Square, Circle }

/** Solid theme-tinted hero backdrop for Playlist & Album pages (no gradient fallback). */
@Composable
fun SolidThemeHeroBackdrop(
    modifier: Modifier = Modifier,
    overscrollEffect: OverscrollEffect? = LocalTuneBounceOverscrollEffect.current,
    content: @Composable () -> Unit,
) {
    val colors = LocalTuneColors.current
    val bounceOverscroll = overscrollEffect as? TuneBounceOverscrollEffect
    Box(modifier = modifier) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val pull = (bounceOverscroll?.verticalOffsetPx ?: 0f).coerceAtLeast(0f)
                    if (pull > 0.01f && size.height > 0f) {
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        scaleY = (size.height + pull) / size.height
                    }
                }
                .background(colors.background),
        )
        content()
    }
}

/** Artwork-derived hero backdrop that fades into the active theme background. */
@Composable
fun ArtworkHeroBackdrop(
    artworkPath: String?,
    modifier: Modifier = Modifier,
    onDominantColorChanged: (Color) -> Unit = {},
    reduceTransparency: Boolean = false,
    overscrollEffect: OverscrollEffect? = LocalTuneBounceOverscrollEffect.current,
    artworkUrl: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalTuneColors.current
    val bounceOverscroll = overscrollEffect as? TuneBounceOverscrollEffect
    val extractedDominant = rememberArtworkDominantColor(artworkPath = artworkPath, artworkUrl = artworkUrl)
    LaunchedEffect(extractedDominant) {
        extractedDominant?.let(onDominantColorChanged)
    }
    val dominant = extractedDominant ?: colors.background
    val style = heroBackdropColors(reduceTransparency)
    Box(modifier = modifier) {
        val animatedDominantState = animateColorAsState(
            targetValue = dominant,
            animationSpec = tween(280, easing = FastOutSlowInEasing),
            label = "detail-hero-artwork-colour",
        )
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val pull = (bounceOverscroll?.verticalOffsetPx ?: 0f).coerceAtLeast(0f)
                    if (pull > 0.01f && size.height > 0f) {
                        transformOrigin = TransformOrigin(0.5f, 1f)
                        scaleY = (size.height + pull) / size.height
                    }
                }
                .background(colors.background),
        ) {
            if (!reduceTransparency) {
                Box(
                    Modifier
                        .matchParentSize()
                        .drawBehind {
                            val top = animatedDominantState.value
                            drawRect(
                                Brush.verticalGradient(
                                    0f to top.copy(alpha = style.topAlpha),
                                    0.68f to colors.background.copy(alpha = 0.10f),
                                    1f to colors.background,
                                ),
                            )
                        },
                )
                Box(Modifier.matchParentSize().background(colors.background.copy(alpha = style.scrimAlpha)))
            }
        }
        content()
    }
}

/** Centered reusable identity and primary-action header for entity detail pages. */
@Composable
fun DetailHero(
    title: String,
    subtitle: String? = null,
    metadata: String? = null,
    playLabel: String,
    shuffleLabel: String,
    moreLabel: String,
    modifier: Modifier = Modifier,
    artworkPath: String? = null,
    artworkUrl: String? = null,
    artworkShape: DetailHeroArtworkShape = DetailHeroArtworkShape.Square,
    artworkSize: Dp = 248.dp,
    fallbackSymbol: String = MaterialSymbols.Album,
    showArtwork: Boolean = true,
    artworkContent: (@Composable () -> Unit)? = null,
    enableCardInspect: Boolean = false,
    inspectArtworkContent: (@Composable () -> Unit)? = null,
    onPlayClick: () -> Unit = {},
    onShuffleClick: () -> Unit = {},
    onMoreClick: () -> Unit = {},
    moreSymbol: String = MaterialSymbols.MoreVert,
    showMoreAction: Boolean = true,
    moreBusy: Boolean = false,
    moreAction: @Composable (@Composable () -> Unit) -> Unit = { it() },
    reduceTransparency: Boolean = false,
    zoomKey: String? = null,
    /** 当前 Hero 所属实体（歌单/专辑/歌手 ID）。变化时立即丢弃上一实体封面，避免切实体时闪旧图。 */
    identity: Any? = null,
) {
    val colors = LocalTuneColors.current
    val bitmap = rememberArtworkThumbnail(artworkPath, targetPx = 480)
    val pageEnterCompleted = LocalPageEnterCompleted.current
    val animatedCover = rememberIsAnimatedWebpArtwork(artworkPath)
    // 封面替换做成交叉淡化：旧图垫底，新图淡入（约 220ms），完成后再释放旧图。
    // 旧图与"它属于哪个实体"绑定：组合被复用到另一个歌单/专辑时，组合期就判定不能复用旧图，
    // 否则快速切换会闪出上一个实体的封面。
    var retainedArtwork by remember { mutableStateOf<Pair<Any?, ImageBitmap>?>(null) }
    val previousBitmap = retainedArtwork
        ?.takeIf { (retainedIdentity, _) -> retainedIdentity == identity }
        ?.second
    val coverSourceKey = when {
        artworkContent != null -> null
        bitmap != null -> "file:${artworkPath.orEmpty()}"
        !artworkUrl.isNullOrBlank() -> "url:$artworkUrl"
        else -> null
    }
    val coverFade = remember(identity, coverSourceKey) {
        Animatable(if (previousBitmap == null) 1f else 0f)
    }
    LaunchedEffect(coverSourceKey, identity) {
        if (coverSourceKey != null && coverFade.value < 0.999f) {
            coverFade.animateTo(1f, animationSpec = tween(220, easing = FastOutSlowInEasing))
        }
        // 旧图必须当完垫底再换：新图淡入期间撤掉旧图会露出底色，表现为"中间闪一下"。
        val current = bitmap
        if (current != null) retainedArtwork = identity to current
    }
    val artworkCorner = if (artworkShape == DetailHeroArtworkShape.Circle) 999.dp else TuneRadii.LargeArtwork
    // 与卡片封面同一比例圆角：两端形状相同，纯缩放即可重合。
    val artworkClip = if (artworkShape == DetailHeroArtworkShape.Circle) {
        CircleShape
    } else {
        RoundedCornerShape(percent = TuneRadii.ArtworkCornerPercent)
    }
    val cardInspectHost = LocalCardInspectHost.current
    val inspectOwnerId = remember { Any() }
    var artworkBoundsInRoot by remember { mutableStateOf<Rect?>(null) }
    val canInspect = enableCardInspect &&
        showArtwork &&
        artworkShape == DetailHeroArtworkShape.Square &&
        cardInspectHost?.enabled == true &&
        (artworkContent != null || inspectArtworkContent != null || bitmap != null || !artworkUrl.isNullOrBlank())
    val isThisCardLifted = cardInspectHost != null &&
        cardInspectHost.activeOwnerId === inspectOwnerId &&
        cardInspectHost.liftProgress > 0.01f
    val extractedDominant = rememberArtworkDominantColor(artworkPath = artworkPath, artworkUrl = artworkUrl)
    val inspectDominant = extractedDominant ?: colors.playerBackdrop
    DisposableEffect(cardInspectHost, inspectOwnerId) {
        onDispose {
            cardInspectHost?.dismissIfOwner(inspectOwnerId)
        }
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showArtwork) {
            Box(
                modifier = Modifier
                    .size(artworkSize)
                    .zoomSharedContainer(
                        zoomKey,
                        clipShape = artworkClip,
                        // 目标端：完整进入后退场等缩回结束再淡出；被打断的进入则立即快速淡出。
                        enter = fadeIn(animationSpec = tween(durationMillis = 120)),
                        exit = if (pageEnterCompleted) {
                            fadeOut(animationSpec = tween(durationMillis = 60, delayMillis = 300))
                        } else {
                            fadeOut(animationSpec = tween(durationMillis = 90))
                        },
                    )
                    .onGloballyPositioned { coords ->
                        artworkBoundsInRoot = coords.boundsInRoot()
                    }
                    .artworkCardInspectGesture(
                        enabled = canInspect,
                        trackKey = artworkPath ?: artworkUrl ?: title,
                        onInspectStart = {
                            cardInspectHost?.startInspect(
                                ownerId = inspectOwnerId,
                                restingRect = artworkBoundsInRoot,
                                cornerRadius = artworkCorner,
                                dominant = inspectDominant,
                                artworkContent = {
                                    when {
                                        inspectArtworkContent != null -> inspectArtworkContent()
                                        artworkContent != null -> artworkContent()
                                        else -> {
                                            val hiRes = rememberArtworkThumbnail(artworkPath, targetPx = 960)
                                            val display = hiRes ?: bitmap
                                            if (display != null) {
                                                Image(
                                                    bitmap = display,
                                                    contentDescription = null,
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                )
                                            } else if (!artworkUrl.isNullOrBlank()) {
                                                TuneRemoteImage(
                                                    url = artworkUrl,
                                                    sizePx = 960,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        },
                        onInspectDragDelta = { delta ->
                            cardInspectHost?.updateDrag(inspectOwnerId, delta)
                        },
                        onInspectEnd = {
                            cardInspectHost?.endInspect(inspectOwnerId)
                        },
                    )
                    .graphicsLayer {
                        alpha = if (isThisCardLifted) 0f else 1f
                    }
                    .clip(artworkClip)
                    .background(colors.glassElevated)
                    .border(0.5.dp, colors.borderGlass, artworkClip),
                contentAlignment = Alignment.Center,
            ) {
                // 旧图垫底：新图就绪期间不露底色，新图淡入后覆盖。
                val stablePrevious = previousBitmap
                if (stablePrevious != null && stablePrevious !== bitmap) {
                    Image(
                        bitmap = stablePrevious,
                        contentDescription = null,
                        modifier = Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            alpha = if (artworkContent != null) 1f else coverFade.value.coerceIn(0f, 1f)
                        },
                ) {
                    when {
                        artworkContent != null -> artworkContent()
                        // 动态 WebP 交给 Coil 播放；BitmapFactory 只能解出静态首帧。
                        animatedCover && !artworkUrl.isNullOrBlank() -> TuneRemoteImage(
                            url = artworkUrl,
                            sizePx = 600,
                            modifier = Modifier.matchParentSize(),
                        )
                        bitmap != null -> Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        !artworkUrl.isNullOrBlank() -> TuneRemoteImage(
                            url = artworkUrl,
                            sizePx = 600,
                            modifier = Modifier.matchParentSize(),
                            fallback = { MaterialSymbol(fallbackSymbol, null, size = 44.dp, tint = colors.textMuted) },
                        )
                        else -> MaterialSymbol(fallbackSymbol, null, size = 44.dp, tint = colors.textMuted)
                    }
                }
            }
        }
        Column(
            modifier = Modifier.padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = colors.textMain, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            subtitle?.takeIf(String::isNotBlank)?.let { value ->
                Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            metadata?.takeIf(String::isNotBlank)?.let { value ->
                Text(value, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            DetailHeroGlassAction(MaterialSymbols.Shuffle, shuffleLabel, onShuffleClick, reduceTransparency)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(colors.textMain)
                    .semantics { contentDescription = playLabel }
                    .clickable(role = Role.Button, onClick = onPlayClick)
                    .padding(horizontal = 26.dp, vertical = 10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MaterialSymbol(MaterialSymbols.PlayArrow, null, size = 20.dp, tint = colors.background, filled = true)
                    Text(playLabel, style = MaterialTheme.typography.labelLarge, color = colors.background)
                }
            }
            if (showMoreAction) {
                moreAction { DetailHeroGlassAction(moreSymbol, moreLabel, onMoreClick, reduceTransparency, busy = moreBusy) }
            }
        }
    }
}

@Composable
private fun DetailHeroGlassAction(
    symbol: String,
    label: String,
    onClick: () -> Unit,
    reduceTransparency: Boolean = false,
    busy: Boolean = false,
) {
    val colors = LocalTuneColors.current
    val reduceMotion = LocalReduceMotion.current || reduceTransparency
    val isLiquidGlass = LocalControlStyle.current == com.exodidio.tune.settings.ControlStyle.LiquidGlass && !reduceMotion
    val useOpticalGlass = isLiquidGlass && tuneGlassBackdrop() != null
    val glassBlurDp = LocalLiquidGlassBlurDp.current.dp
    val physics = rememberTuneLiquidButtonPhysics(
        maxDisplacementDp = 4.5.dp,
        pressedScale = if (isLiquidGlass) 1.12f else 1.05f,
    )
    Box(
        modifier = Modifier
            .size(48.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                onClick(label = label) {
                    onClick()
                    true
                }
            }
            .liquidButtonGesture(
                physics = physics,
                reduceMotion = reduceMotion,
                allowParentVerticalScroll = true,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .then(
                    if (useOpticalGlass) {
                        Modifier.tuneLiquidGlassBackground(
                            hazeState = null,
                            colors = colors,
                            shape = CircleShape,
                            glassBlurRadius = glassBlurDp,
                            enableLens = true,
                            lensRadius = 16.dp,
                            refractionHeight = 10.dp,
                            chromaticAberration = true,
                            pressProgress = physics.pressProgress,
                            layerBlock = physics.layerBlock,
                        )
                    } else {
                        Modifier
                            .graphicsLayer(physics.layerBlock)
                            .clip(CircleShape)
                            .background(if (reduceTransparency) colors.glassOpaque else colors.glassElevated)
                            .border(0.5.dp, colors.borderGlass, CircleShape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.textMain,
                )
            } else {
                MaterialSymbol(symbol, null, size = 20.dp, tint = colors.textMain, filled = true)
            }
        }
    }
}
