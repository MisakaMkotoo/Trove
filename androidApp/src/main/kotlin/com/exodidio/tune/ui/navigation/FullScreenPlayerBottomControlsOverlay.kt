package com.exodidio.tune.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.exodidio.tune.settings.PlayerTheme

/** 进度条触摸区比可见轨道高出的部分：实心遮挡层从这里开始，歌词一直露到进度条。 */
internal val SliderTrackTopOverhang = 20.dp

@Composable
internal fun BoxScope.FullScreenPlayerBottomControlsOverlay(
    lyricsView: Boolean,
    lyricsOverlayAlpha: Float,
    contentRevealAlpha: Float,
    lyricsBottomInsetPx: Float,
    lyricsBottomInsetDp: Dp,
    lyricsControlsInteractive: Boolean,
    lyricsControlsHeightPx: Int,
    playerTheme: PlayerTheme,
    lyricsOverlayColor: Color,
    onOverlayHeightChanged: (Int) -> Unit,
    onControlsHeightChanged: (Int) -> Unit,
    onNoteLyricsInteraction: () -> Unit,
    controlsContent: @Composable (Modifier) -> Unit,
) {
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .graphicsLayer { alpha = (if (lyricsView) lyricsOverlayAlpha else 1f) * contentRevealAlpha }
            .onSizeChanged { onOverlayHeightChanged(it.height) },
    ) {
        // 触摸吞噬层：高度与歌词硬裁切一致，只拦被控件遮住的歌词，可见歌词仍可拖动/点按。
        // 完全淡出后不留任何触摸节点，否则会挡住下面歌词的点击与滚动。
        if (lyricsView && lyricsBottomInsetPx > 0.01f) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(lyricsBottomInsetDp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                            onNoteLyricsInteraction()
                        }
                    },
            )
        }
        // 实心背景从进度条的可见轨道开始：上方触摸区保持透明，歌词露到进度条为止。
        Box(
            Modifier
                .matchParentSize()
                .padding(top = SliderTrackTopOverhang)
                .background(
                    when {
                        !lyricsView -> Color.Transparent
                        // 苹果式 / 动态背景直接透出来；歌词由边缘截止渐隐挡住，不需要实色面板。
                        playerTheme == PlayerTheme.Apple ||
                            playerTheme == PlayerTheme.Dynamic -> Color.Transparent
                        else -> lyricsOverlayColor
                    },
                ),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 35.dp, end = 35.dp),
        ) {
            if (lyricsControlsInteractive) {
                Box(Modifier.onSizeChanged { onControlsHeightChanged(it.height) }) {
                    controlsContent(Modifier.fillMaxWidth())
                }
            } else {
                // 用同高占位保持遮挡层尺寸，不让歌词裁切线在显隐时跳动。
                Spacer(
                    Modifier.height(
                        with(LocalDensity.current) {
                            lyricsControlsHeightPx.toDp()
                        },
                    ),
                )
            }
        }
    }
}
