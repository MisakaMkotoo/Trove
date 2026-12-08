package com.exodidio.tune.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.dp
import com.exodidio.tune.ui.theme.TuneColors
import com.kyant.backdrop.highlight.HighlightStyle
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassTest {
    @Test
    fun backdropKeepsFullInputResolution() {
        val colors = TuneColors(
            background = Color.Unspecified,
            playerBackdrop = Color.Unspecified,
            card = Color.Unspecified,
            glass = Color.White.copy(alpha = 0.4f),
            glassOpaque = Color.White,
            glassElevated = Color.Unspecified,
            sliderInactive = Color.Unspecified,
            buttonSecondary = Color.Unspecified,
            textFieldClear = Color.Unspecified,
            borderGlass = Color.Unspecified,
            textMain = Color.Unspecified,
            textMuted = Color.Unspecified,
            primary = Color.Unspecified,
            onPrimary = Color.Unspecified,
            foregroundSubtle = Color.Unspecified,
            success = Color.Unspecified,
            navigationActive = Color.Unspecified,
        )
        val elements = Modifier.liquidGlassBackground(HazeState(), colors)
            .foldIn(emptyList<ModifierNodeElement<*>>()) { acc, element ->
                if (element is ModifierNodeElement<*>) acc + element else acc
            }
        val blurConfig = elements
            .flatMap { it.inspectableElements.toList() }
            .firstOrNull { it.name == "style" }
            ?.value
            ?: error("Expected typed hazeBlur style element")
        val performanceMode = blurConfig.javaClass
            .getDeclaredField("performanceMode")
            .apply { isAccessible = true }
            .get(blurConfig)
        assertEquals(HazePerformanceMode.Quality, performanceMode)
    }

    @Test
    fun lightModeLiquidGlassShadowsAndAmbientRimRemainVisibleOnWhite() {
        val restDrop = liquidGlassDropShadow(isDark = false, isCircular = true, pressProgress = 0f)
        val pressedDrop = liquidGlassDropShadow(isDark = false, isCircular = true, pressProgress = 1f)
        assertEquals(1f, restDrop.alpha, 1e-4f)
        assertTrue(restDrop.color.alpha >= 0.08f)
        assertTrue(pressedDrop.color.alpha > restDrop.color.alpha)
        assertEquals(12.dp, restDrop.radius)

        val restInner = liquidGlassInnerShadow(isDark = false, pressProgress = 0f)
        val pressedInner = liquidGlassInnerShadow(isDark = false, pressProgress = 1f)
        assertEquals(1f, restInner.alpha, 1e-4f)
        assertTrue(restInner.color.alpha >= 0.06f)
        assertTrue(pressedInner.color.alpha > restInner.color.alpha)

        val lightHighlight = liquidGlassHighlight(isDark = false, pressProgress = 0f)
        assertEquals(HighlightStyle.Ambient, lightHighlight.style)
        assertTrue(lightHighlight.alpha >= 0.20f)
        assertEquals(0.75.dp, lightHighlight.width)

        val darkHighlight = liquidGlassHighlight(isDark = true, pressProgress = 0f)
        assertEquals(HighlightStyle.Default, darkHighlight.style)
        assertTrue(darkHighlight.alpha >= 0.30f)

        assertTrue(resolveGlassEdgeShadowAlpha(isDark = false) >= 0.28f)
        assertTrue(resolveGlassEdgeShadowAlpha(isDark = true) >= 0.20f)
    }

    @Test
    fun glassAppearanceFollowsBackdropLuminance() {
        assertTrue(liquidGlassUsesDarkAppearance(Color(0xFF1B1B1F)))
        assertTrue(liquidGlassUsesDarkAppearance(Color.Black))
        assertTrue(!liquidGlassUsesDarkAppearance(Color(0xFFF2F2F3)))
        assertTrue(!liquidGlassUsesDarkAppearance(Color.White))
    }
}
