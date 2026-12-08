package com.exodidio.tune.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.exodidio.tune.R
import com.exodidio.tune.player.FunFeaturesSettings
import com.exodidio.tune.player.PlaybackItem
import com.exodidio.tune.player.PlaybackState
import com.exodidio.tune.player.computeVinylWearProgress
import com.exodidio.tune.ui.components.MaterialSymbol
import com.exodidio.tune.ui.components.MaterialSymbols
import com.exodidio.tune.ui.theme.LocalTuneColors
import kotlin.math.abs

@Composable
internal fun BoxScope.DoubleTapSeekFeedbackBadge(
    feedback: Pair<Boolean, Long>?,
) {
    AnimatedVisibility(
        visible = feedback != null,
        enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.85f, animationSpec = tween(160)),
        exit = fadeOut(tween(220)),
        modifier = Modifier
            .align(if (feedback?.first == true) Alignment.CenterEnd else Alignment.CenterStart)
            .padding(horizontal = 20.dp),
    ) {
        val isForward = feedback?.first == true
        val pillShape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(Color.Black.copy(alpha = 0.62f))
                .border(0.5.dp, Color.White.copy(alpha = 0.24f), pillShape)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!isForward) {
                MaterialSymbol(
                    symbol = MaterialSymbols.ChevronLeft,
                    contentDescription = null,
                    tint = Color.White,
                    size = 16.dp,
                )
            }
            Text(
                text = stringResource(
                    if (isForward) R.string.player_seek_forward_10s else R.string.player_seek_backward_10s,
                ),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            )
            if (isForward) {
                MaterialSymbol(
                    symbol = MaterialSymbols.ChevronRight,
                    contentDescription = null,
                    tint = Color.White,
                    size = 16.dp,
                )
            }
        }
    }
}

@Composable
internal fun FullScreenPlayerCardInspectLayer(
    active: Boolean,
    dragDelta: Offset,
    restingArtworkRectInRoot: Rect?,
    panelOriginInRoot: Offset,
    artworkScale: Float,
    coverArtwork: FullScreenArtwork?,
    outgoingArtwork: FullScreenArtwork?,
    incomingArtwork: FullScreenArtwork?,
    crossfadeProgress: Float,
    isArtworkCrossfading: Boolean,
    artworkSwap: ArtworkSwap?,
    funFeatures: FunFeaturesSettings,
    currentTrackPlayCount: Int,
    onLiftProgressChanged: (Float) -> Unit,
) {
    val restingVisualArtworkRect = restingArtworkRectInRoot
        ?.translate(-panelOriginInRoot.x, -panelOriginInRoot.y)
        ?.let { r ->
            if (abs(artworkScale - 1f) < 0.001f) r
            else {
                val halfW = r.width * artworkScale * 0.5f
                val halfH = r.height * artworkScale * 0.5f
                Rect(r.center.x - halfW, r.center.y - halfH, r.center.x + halfW, r.center.y + halfH)
            }
        }
    ArtworkCardInspectOverlay(
        active = active,
        dragDelta = dragDelta,
        restingArtworkRect = restingVisualArtworkRect,
        restingCornerRadius = FullScreenArtworkCornerRadius,
        dominantColor = coverArtwork?.dominant ?: LocalTuneColors.current.playerBackdrop,
        onLiftProgressChanged = onLiftProgressChanged,
        modifier = Modifier
            .fillMaxSize()
            .zIndex(20f),
    ) {
        ArtworkLayers(
            artwork = coverArtwork,
            outgoingArtwork = outgoingArtwork,
            incomingArtwork = incomingArtwork,
            crossfadeProgress = crossfadeProgress,
            isArtworkCrossfading = isArtworkCrossfading,
            swap = artworkSwap,
        )
        if (funFeatures.vinylRingWear) {
            val wearProgress = computeVinylWearProgress(currentTrackPlayCount)
            if (wearProgress > 0.01f) {
                ArtworkVinylWearOverlay(vinylWearProgress = wearProgress)
            }
        }
    }
}

internal fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

internal fun dismissDragExpansionProgress(
    dragDistancePx: Float,
    dismissTravelPx: Float,
    startProgress: Float = 1f,
): Float {
    if (dismissTravelPx <= 0f) return startProgress.coerceIn(0f, 1f)
    // 跟手收起允许直接拖到 0f，使全屏卡片在到达 MiniPlayer 位置前不会卡住并完成交叉淡出。
    val clampedStart = startProgress.coerceIn(0f, 1f)
    return (clampedStart - (dragDistancePx.coerceAtLeast(0f) / dismissTravelPx)).coerceIn(0f, 1f)
}

internal fun PlaybackState.fullScreenItemOrNull(): PlaybackItem? = when (this) {
    PlaybackState.Idle, is PlaybackState.Failed -> null
    is PlaybackState.Preparing -> item
    is PlaybackState.Playing -> item
    is PlaybackState.Paused -> item
}
