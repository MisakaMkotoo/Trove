package com.exodidio.tune.netease

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeaturedCardFaceCacheTest {
    @Test
    fun `faces roundtrip through encode and parse`() {
        val faces = mapOf(
            "dynamic:daily" to "/data/user/0/com.mashiro.favmusic/files/netease-playlist-covers/a.img",
            "dynamic:radar" to "netease-playlist-covers/b.img",
        )
        assertEquals(faces, parseFeaturedCardFaces(encodeFeaturedCardFaces(faces)))
    }

    @Test
    fun `blank and malformed payloads parse to empty`() {
        assertTrue(parseFeaturedCardFaces(null).isEmpty())
        assertTrue(parseFeaturedCardFaces("").isEmpty())
        assertTrue(parseFeaturedCardFaces("not json").isEmpty())
    }

    @Test
    fun `write then read keeps entries`() {
        val dir = createTempDir()
        try {
            val file = File(dir, "faces.json")
            val faces = mapOf("dynamic:daily" to "/tmp/a.img")
            writeFeaturedCardFaces(file, faces)
            assertTrue(file.isFile)
            assertEquals(faces, readFeaturedCardFaces(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `missing file reads as empty`() {
        val dir = createTempDir()
        try {
            assertTrue(readFeaturedCardFaces(File(dir, "missing.json")).isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createTempDir(): File =
        File.createTempFile("featured-faces", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }
}
