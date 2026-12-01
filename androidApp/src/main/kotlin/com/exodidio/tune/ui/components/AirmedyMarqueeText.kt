package com.exodidio.tune.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal fun shouldAnimateMarquee(travelPx: Int, reduceMotion: Boolean, enabled: Boolean = true): Boolean =
    enabled && !reduceMotion && travelPx > 0

/** A single-line marquee that travels to the end of overflowing text and reverses direction. */
@Composable
fun TuneMarqueeText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    animated: Boolean = true,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth().clipToBounds()) {
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val availableWidthPx = with(density) { maxWidth.roundToPx() }
        val textWidthPx = remember(text, style, density) {
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = style,
                softWrap = false,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            ).size.width
        }
        val travelDistancePx = (textWidthPx - availableWidthPx).coerceAtLeast(0)
        val targetOffset = if (travelDistancePx > 0) -travelDistancePx.toFloat() else 0f
        val totalDurationMs = if (travelDistancePx > 0) {
            ((travelDistancePx / 20f + 4f) * 1000f).roundToInt().coerceAtLeast(4_000)
        } else {
            4_000
        }
        val pauseStartMs = (totalDurationMs * 0.15f).roundToInt()
        val moveEndMs = (totalDurationMs * 0.45f).roundToInt()
        val pauseEndMs = (totalDurationMs * 0.55f).roundToInt()
        val moveBackMs = (totalDurationMs * 0.85f).roundToInt()

        val reduceMotion = LocalReduceMotion.current
        if (!shouldAnimateMarquee(travelDistancePx, reduceMotion, animated)) {
            Text(
                text = text,
                modifier = Modifier.wrapContentWidth(align = Alignment.Start, unbounded = true),
                color = color,
                style = style,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            // 只滚一轮展示完整文字后停住：无限跑马灯会让所在页面永远逐帧重绘。
            val offset = remember { Animatable(0f) }
            LaunchedEffect(text, targetOffset, reduceMotion) {
                offset.snapTo(0f)
                delay(pauseStartMs.toLong())
                offset.animateTo(
                    targetValue = targetOffset,
                    animationSpec = tween(
                        durationMillis = (moveEndMs - pauseStartMs).coerceAtLeast(1),
                        easing = FastOutSlowInEasing,
                    ),
                )
                delay((pauseEndMs - moveEndMs).coerceAtLeast(0).toLong())
                offset.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = (moveBackMs - pauseEndMs).coerceAtLeast(1),
                        easing = FastOutSlowInEasing,
                    ),
                )
            }
            Text(
                text = text,
                modifier = Modifier.wrapContentWidth(align = Alignment.Start, unbounded = true)
                    .graphicsLayer { this.translationX = offset.value },
                color = color,
                style = style,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}
