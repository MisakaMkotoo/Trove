package com.exodidio.tune.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLyricsParserTest {
    @Test
    fun entersLyricsBrowseModeOnlyForUserDragging() {
        assertTrue(shouldEnterLyricsBrowseMode(isUserDragging = true))
        assertFalse(shouldEnterLyricsBrowseMode(isUserDragging = false))
        assertFalse(shouldEnterLyricsBrowseMode(isUserDragging = true, isFollowingSelectedLine = true))
    }

    @Test
    fun derivesLyricsAnimationDirectionFromTheSeekTarget() {
        assertEquals(LyricsSeekDirection.Backward, lyricsSeekDirection(targetIndex = 4, firstVisibleIndex = 12))
        assertEquals(LyricsSeekDirection.Forward, lyricsSeekDirection(targetIndex = 18, firstVisibleIndex = 12))
    }

    @Test
    fun treatsSmallFingerDriftOnALyricAsATap() {
        assertTrue(shouldSeekFromLyricTap(dragDistancePx = 12f, tapSlopPx = 20f))
        assertFalse(shouldSeekFromLyricTap(dragDistancePx = 24f, tapSlopPx = 20f))
    }

    @Test
    fun keepsBlurTargetsContinuousWhenTheActiveLineChanges() {
        assertEquals(0.dp, syncedLyricBlurRadius(0))
        assertEquals(0.35.dp, syncedLyricBlurRadius(1))
        assertEquals(1.25.dp, syncedLyricBlurRadius(2))
    }

    @Test
    fun resetsLyricsForRepeatOrReplayAtTrackStart() {
        assertTrue(shouldResetLyricsForReplay(previousPositionMs = 84_000L, currentPositionMs = 0L))
        assertFalse(shouldResetLyricsForReplay(previousPositionMs = 84_000L, currentPositionMs = 4_000L))
    }

    @Test
    fun displaysThePendingSliderSeekUntilPlaybackConfirmsIt() {
        assertEquals(72_000L, displayedLyricsPositionMs(playbackPositionMs = 12_000L, pendingSeekPositionMs = 72_000L))
        assertEquals(12_000L, displayedLyricsPositionMs(playbackPositionMs = 12_000L, pendingSeekPositionMs = null))
    }

    @Test
    fun parsesTtmlParagraphsWithBeginTimestamps() {
        val ttml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>" +
            "<p begin=\"00:00:01.000\" end=\"00:00:04.000\">First line</p>" +
            "<p begin=\"00:00:05.500\" end=\"00:00:08.000\">Second <span>line</span></p>" +
            "</div></body></tt>"
        val lines = parsePlayerLyrics(ttml)
        assertEquals(2, lines.size)
        assertEquals("First line", lines[0].primary)
        assertEquals(1.0f, lines[0].timestampSeconds)
        assertEquals("Second line", lines[1].primary)
        assertEquals(5.5f, lines[1].timestampSeconds)
    }

    @Test
    fun parsesTtmlMinuteSecondTimestamps() {
        val ttml = "<tt><body><div><p begin=\"01:02.500\">Hello</p></div></body></tt>"
        val lines = parsePlayerLyrics(ttml)
        assertEquals(1, lines.size)
        assertEquals(62.5f, lines[0].timestampSeconds)
    }

    @Test
    fun lrcContentStillParsesAfterTtmlSupport() {
        val lines = parsePlayerLyrics("[00:01.00]Hello\n[00:02.00]World")
        assertEquals(2, lines.size)
        assertEquals("Hello", lines[0].primary)
    }

    @Test
    fun followsActiveLineAgainAfterReturningFromBackground() {
        assertTrue(
            shouldFollowLyricsActiveLine(
                previousActiveLineInViewport = false,
                returnedToForeground = true,
            ),
        )
        assertFalse(
            shouldFollowLyricsActiveLine(
                previousActiveLineInViewport = false,
                returnedToForeground = false,
            ),
        )
    }

    @Test
    fun resumesAutoScrollWhenPlaybackSkipsPastATappedCloselyTimedLine() {
        assertTrue(
            shouldResumeLyricsAutoScroll(
                selectedLineIndex = 2,
                activeIndex = 3,
                activeIndexWhenLineSelected = 1,
                selectedLineAnimationComplete = true,
            ),
        )
    }

    @Test
    fun parsesTimedBilingualLines() {
        val lines = parsePlayerLyrics("[01:02.50]Primary ^ Translation\n[01:04.00]Next")

        assertEquals(2, lines.size)
        assertEquals(62.5f, lines[0].timestampSeconds)
        assertEquals("Primary", lines[0].primary)
        assertEquals("Translation", lines[0].secondary)
        assertTrue(hasSyncedPlayerLyrics("[01:02.50]Primary"))
    }

    @Test
    fun treatsUntimedLyricsAsPlainAndSupportsSlashBilingualText() {
        val lines = parsePlayerLyrics("Primary / Translation\nSecond line")

        assertFalse(hasSyncedPlayerLyrics("Primary / Translation"))
        assertEquals("Primary", lines[0].primary)
        assertEquals("Translation", lines[0].secondary)
        assertEquals(null, lines[0].timestampSeconds)
    }

    @Test
    fun parsesYrcWordsContainingParenthesesAndMatchesCentisecondTlyric() {
        val json = """
            {
              "tuneLyrics": 1,
              "yrc": "[8133,2000](8133,600,0)Hey (woo) (8733,600,0)now",
              "tlyric": "[00:08.13]嘿 现 在"
            }
        """.trimIndent()
        val parsed = parsePlayerLyricsDocument(json)
        assertEquals(1, parsed.lines.size)
        assertEquals("Hey (woo) now", parsed.lines[0].primary)
        assertEquals(2, parsed.lines[0].words.size)
        assertEquals("Hey (woo) ", parsed.lines[0].words[0].text)
        assertEquals("嘿 现 在", parsed.lines[0].secondary)
    }

    @Test
    fun attachesEnvelopeBackgroundAndAgentSideByExactMilliseconds() {
        val json = """
            {"tuneLyrics":1,
             "yrc":"[8133,2000](8133,1000,0)主(9133,1000,0)句\n",
             "bg":[{"line":8133,"start":8500,"end":9000,"text":"和声"}],
             "agents":[{"line":8133}]}
        """.trimIndent()
        val line = parsePlayerLyricsDocument(json).lines.single()
        assertEquals(1, line.accompaniments.size)
        assertEquals("和声", line.accompaniments.single().text)
        assertTrue(line.alignEnd)
    }

    @Test
    fun sortsUnsortedYrcLinesAndKeepsZeroDurationLines() {
        val json = """
            {"tuneLyrics":1,
             "yrc":"[2000,500](2000,500,0)晚\n[1000,0](1000,200,0)早\n"}
        """.trimIndent()
        val lines = parsePlayerLyricsDocument(json).lines
        assertEquals(listOf("早", "晚"), lines.map { it.primary })
        assertEquals(1000L, lines[0].startMs())
        // dur=0 用逐字尾兜底，不再整行消失。
        assertEquals(1200L, lines[0].endMs())
    }

    @Test
    fun parsesLrcTimestampsWithExactMillis() {
        val lines = parsePlayerLyrics("[00:12.3]A\n[00:12.30]B")
        assertEquals(12_300L, lines[0].startMs())
        assertEquals(12_300L, lines[1].startMs())
    }
}
