package com.exodidio.tune.sync

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteAudioCacheTest {
    @Test
    fun cachedMatchesSameTrackAcrossHostAndSignatureChanges() {
        val filesDir = createTempDirectory("tune-remote-cache").toFile()
        val p = Base64.getUrlEncoder().withoutPadding().encodeToString("Albums/Track.flac".toByteArray())
        val lanUrl = "http://192.168.1.10:27185/remote/media?p=$p&s=sig1"
        val publicUrl = "https://[2001:db8::1]:27186/remote/media?p=$p&s=sig2"

        val target = RemoteAudioCache.targetForFilesDir(filesDir, lanUrl).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(128) { 1 })
        }

        val hit = RemoteAudioCache.findCachedInFilesDir(filesDir, publicUrl, touchHit = false)
        assertNotNull(hit)
        assertEquals(target.absolutePath, hit?.absolutePath)
        assertTrue(hit?.extension == "flac")
        filesDir.deleteRecursively()
    }

    @Test
    fun cachedMigratesLegacyRemoteAudioFileToNewCacheDir() {
        val filesDir = createTempDirectory("tune-remote-legacy").toFile()
        val p = Base64.getUrlEncoder().withoutPadding().encodeToString("Albums/Track.mp3".toByteArray())
        val path = "/remote/media?p=$p&s=legacy"
        val url = "http://192.168.1.10:27185$path"
        val legacyKey = MessageDigest.getInstance("SHA-256").digest(path.toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        val legacyFile = File(filesDir, "remote-audio/$legacyKey.bin").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(256) { 2 })
        }

        val hit = RemoteAudioCache.findCachedInFilesDir(filesDir, url, touchHit = false)
        assertNotNull(hit)
        assertEquals(RemoteAudioCache.targetForFilesDir(filesDir, url).absolutePath, hit?.absolutePath)
        assertTrue(hit?.isFile == true)
        assertTrue(!legacyFile.exists())
        filesDir.deleteRecursively()
    }

    @Test
    fun unlimitedLimitNeverEvictsCachedRemoteAudio() {
        val filesDir = createTempDirectory("tune-remote-unlimited").toFile()
        val cacheDir = File(filesDir, "remote-audio-cache").apply { mkdirs() }
        val file1 = File(cacheDir, "a.flac").apply { writeBytes(ByteArray(2048)) }
        val file2 = File(cacheDir, "b.flac").apply { writeBytes(ByteArray(2048)) }

        RemoteAudioCache.trimFilesDir(filesDir, RemoteAudioCache.UNLIMITED_SIZE_MB)

        assertTrue(file1.isFile)
        assertTrue(file2.isFile)
        filesDir.deleteRecursively()
    }

    @Test
    fun missingFileReturnsNull() {
        val filesDir = createTempDirectory("tune-remote-miss").toFile()
        assertNull(
            RemoteAudioCache.findCachedInFilesDir(
                filesDir,
                "http://192.168.1.10:27185/remote/media?p=YWJjLmZsYWM&s=1",
                touchHit = false,
            ),
        )
        filesDir.deleteRecursively()
    }
}
