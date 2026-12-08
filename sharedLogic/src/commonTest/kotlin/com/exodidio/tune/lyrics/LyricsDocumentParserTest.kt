package com.exodidio.tune.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LyricsDocumentParserTest {
    @Test
    fun parsesLrcTtmlAndTuneEnvelope() {
        val ttml = "<tt><body><div><p begin=\"01:02.500\">Hello</p></div></body></tt>"
        val ttmlLines = parsePlayerLyrics(ttml)
        assertEquals(1, ttmlLines.size)
        assertEquals(62.5f, ttmlLines[0].timestampSeconds)

        val envelope = """{"tuneLyrics":1,"yrc":"[8133,1000](8133,500,0)Word","ytlrc":"[00:08.133]翻译"}"""
        val doc = parsePlayerLyricsDocument(envelope)
        assertEquals(1, doc.lines.size)
        assertEquals("Word", doc.lines[0].primary)
        assertEquals("翻译", doc.lines[0].secondary)
        assertEquals(8133L, doc.lines[0].startMs())
        assertTrue(hasSyncedPlayerLyrics("[00:01.00]Line"))
    }
}
