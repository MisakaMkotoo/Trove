package com.exodidio.tune.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LrcExporterTest {
    @Test
    fun formatsTimestampAndBuildsLrc() {
        assertEquals("01:02.34", LrcExporter.formatLrcTimestamp(62_340L))
        assertEquals("Artist - Song.lrc", LrcExporter.suggestedFileName("Song", "Artist"))

        val lrc = LrcExporter.buildExportableLrc(
            title = "Title",
            artist = "Artist",
            rawLyrics = "[00:05.00]Hello / 你好",
            offsetMs = 500L,
        )
        assertTrue(lrc.contains("[ti:Title]"))
        assertTrue(lrc.contains("[ar:Artist]"))
        assertTrue(lrc.contains("[00:05.50]Hello"))
        assertTrue(lrc.contains("[00:05.50]你好"))
    }
}
