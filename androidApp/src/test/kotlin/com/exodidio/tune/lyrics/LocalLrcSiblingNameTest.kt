package com.exodidio.tune.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalLrcSiblingNameTest {
    @Test
    fun derivesLrcNameFromAudioFileName() {
        assertEquals("Song.lrc", siblingLrcDisplayName("Song.flac"))
        assertEquals("Song (Live).lrc", siblingLrcDisplayName("Song (Live).m4a"))
    }

    @Test
    fun ignoresNamesWithoutExtensionOrAlreadyLrc() {
        assertNull(siblingLrcDisplayName("Song"))
        assertNull(siblingLrcDisplayName("Song."))
        assertNull(siblingLrcDisplayName("Song.lrc"))
    }
}
