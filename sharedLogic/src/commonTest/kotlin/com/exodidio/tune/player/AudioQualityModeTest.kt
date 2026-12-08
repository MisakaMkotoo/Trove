package com.exodidio.tune.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioQualityModeTest {
    @Test
    fun neteaseAudioLevelEncodeAndImmerseTypesMatchProtocol() {
        assertEquals("mp3", NeteaseAudioLevel.encodeTypeFor("standard"))
        assertEquals("mp3", NeteaseAudioLevel.encodeTypeFor("exhigh"))
        assertEquals("mp3", NeteaseAudioLevel.encodeTypeFor("higher"))
        assertEquals("flac", NeteaseAudioLevel.encodeTypeFor("lossless"))
        assertEquals("flac", NeteaseAudioLevel.encodeTypeFor("hires"))
        assertEquals("flac", NeteaseAudioLevel.encodeTypeFor("jyeffect"))
        assertEquals("flac", NeteaseAudioLevel.encodeTypeFor("sky"))
        assertEquals("flac", NeteaseAudioLevel.encodeTypeFor("jymaster"))

        assertEquals("c51", NeteaseAudioLevel.immerseTypeFor("sky"))
        assertNull(NeteaseAudioLevel.immerseTypeFor("jyeffect"))
        assertNull(NeteaseAudioLevel.immerseTypeFor("jymaster"))
        assertNull(NeteaseAudioLevel.immerseTypeFor("lossless"))
    }

    @Test
    fun storageCompatibilityAndFallbackChains() {
        assertEquals(AudioQualityMode.Auto, AudioQualityMode.fromStorage(null))
        assertEquals(AudioQualityMode.Mp3Only, AudioQualityMode.fromStorage("mp3"))
        assertEquals(AudioQualityMode.Mp3Only, AudioQualityMode.fromStorage("exhigh"))
        assertEquals(AudioQualityMode.HighDefinitionSurround, AudioQualityMode.fromStorage("jyeffect"))
        assertEquals(AudioQualityMode.ImmersiveSurround, AudioQualityMode.fromStorage("sky"))
        assertEquals(AudioQualityMode.UltraClearMaster, AudioQualityMode.fromStorage("jymaster"))

        assertEquals(listOf("lossless", "exhigh", "standard"), AudioQualityMode.Auto.streamLevels(isWifi = true))
        assertEquals(listOf("exhigh", "standard"), AudioQualityMode.Auto.streamLevels(isWifi = false))
        assertTrue(AudioQualityMode.Auto.resolveLevel(isWifi = true).isLosslessOrAbove)
        assertFalse(AudioQualityMode.Auto.resolveLevel(isWifi = false).isLosslessOrAbove)

        assertEquals(
            listOf("sky", "jyeffect", "lossless", "exhigh", "standard"),
            AudioQualityMode.ImmersiveSurround.streamLevels(isWifi = false),
        )
        assertEquals(
            listOf("jymaster", "hires", "lossless", "exhigh", "standard"),
            AudioQualityMode.UltraClearMaster.streamLevels(isWifi = true),
        )
    }
}
