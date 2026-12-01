package com.exodidio.tune.ui.components

import androidx.compose.ui.graphics.Color
import com.exodidio.tune.ui.theme.TuneColors
import com.exodidio.tune.ui.theme.adaptiveTuneColors
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ArtworkColorCacheTest {

    private val baseColors = TuneColors(
        background = Color.White,
        playerBackdrop = Color(0xFF18181B),
        card = Color.White,
        glass = Color.White.copy(alpha = 0.4f),
        glassOpaque = Color(0xFFF2F2F3),
        glassElevated = Color.White.copy(alpha = 0.90f),
        sliderInactive = Color.White.copy(alpha = 0.10f),
        buttonSecondary = Color(0xFFE4E4E7),
        textFieldClear = Color(0xFFD4D4D8),
        borderGlass = Color.Black.copy(alpha = 0.05f),
        textMain = Color(0xFF0A0A0A),
        textMuted = Color(0xFF52525B),
        primary = Color(0xFFE11D48),
        onPrimary = Color.White,
        foregroundSubtle = Color.White.copy(alpha = 0.46f),
        success = Color(0xFF16A34A),
        navigationActive = Color.Black.copy(alpha = 0.08f),
    )

    @After
    fun tearDown() {
        DominantColorCache.clear()
    }

    @Test
    fun normalizeArtworkColorKey_normalizesUrlsFilesAndRelativePaths() {
        val filesDir = File("/data/user/0/com.mashiro.favmusic/files")
        assertNull(normalizeArtworkColorKey(null, filesDir))
        assertNull(normalizeArtworkColorKey("   ", filesDir))

        assertEquals(
            "https://p1.music.126.net/abc/123.jpg",
            normalizeArtworkColorKey("https://p1.music.126.net/abc/123.jpg?param=400y400", filesDir),
        )
        assertEquals(
            "https://p1.music.126.net/abc/123.jpg?type=cover",
            normalizeArtworkColorKey("https://p1.music.126.net/abc/123.jpg?type=cover&param=800y800", filesDir),
        )
        assertEquals(
            File("/storage/emulated/0/Music/cover.jpg").absolutePath,
            normalizeArtworkColorKey("file:///storage/emulated/0/Music/cover.jpg", filesDir),
        )
        assertEquals(
            "content://media/external/audio/albumart/42",
            normalizeArtworkColorKey("content://media/external/audio/albumart/42", filesDir),
        )
        assertEquals(
            File(filesDir, "artwork/album_1.jpg").absolutePath,
            normalizeArtworkColorKey("artwork/album_1.jpg", filesDir),
        )
    }

    @Test
    fun cachedArtworkDominantColor_hitsAcrossUrlSizesAndRelativeOrAbsolutePaths() {
        val filesDir = File("/data/user/0/com.mashiro.favmusic/files")
        val rawUrl = "https://p2.music.126.net/xyz/cover.jpg"
        val urlKey = normalizeArtworkColorKey(tuneSizedUrl(rawUrl, 400), filesDir)
        val expectedUrlColor = Color(0xFF336699)
        DominantColorCache.put(urlKey, expectedUrlColor)

        assertEquals(
            expectedUrlColor,
            cachedArtworkDominantColor(artworkPath = null, artworkUrl = tuneSizedUrl(rawUrl, 800), filesDir = filesDir),
        )
        assertEquals(
            expectedUrlColor,
            cachedArtworkDominantColor(artworkPath = null, artworkUrl = rawUrl, filesDir = filesDir),
        )

        val relPath = "artwork/pl_9.jpg"
        val absPath = File(filesDir, relPath).absolutePath
        val expectedPathColor = Color(0xFF994422)
        DominantColorCache.put(absPath, expectedPathColor)

        assertEquals(
            expectedPathColor,
            cachedArtworkDominantColor(artworkPath = relPath, artworkUrl = null, filesDir = filesDir),
        )
        assertEquals(
            expectedPathColor,
            cachedArtworkDominantColor(
                artworkPaths = listOf("/nonexistent/other.jpg", relPath),
                artworkUrl = rawUrl,
                filesDir = filesDir,
            ),
        )
        assertEquals(
            expectedUrlColor,
            cachedArtworkDominantColor(
                artworkPaths = listOf("/nonexistent/other.jpg"),
                artworkUrl = rawUrl,
                filesDir = filesDir,
            ),
        )

        DominantColorCache.put("transparent-key", Color.Transparent)
        assertNull(DominantColorCache.get("transparent-key"))
    }

    @Test
    fun adaptiveTuneColors_switchesContrastAndIgnoresUnsetTints() {
        assertSame(baseColors, adaptiveTuneColors(baseColors, null))
        assertSame(baseColors, adaptiveTuneColors(baseColors, Color.Unspecified))
        assertSame(baseColors, adaptiveTuneColors(baseColors, Color.Transparent))

        val darkTint = Color(0xFF182230).copy(alpha = 0.5f)
        val darkAdapted = adaptiveTuneColors(baseColors, darkTint)
        assertEquals(Color(0xFF182230), darkAdapted.background)
        assertEquals(Color.White, darkAdapted.textMain)

        val lightTint = Color(0xFFE8EEF5)
        val lightAdapted = adaptiveTuneColors(baseColors, lightTint)
        assertEquals(lightTint, lightAdapted.background)
        assertEquals(Color.Black, lightAdapted.textMain)
    }
}
