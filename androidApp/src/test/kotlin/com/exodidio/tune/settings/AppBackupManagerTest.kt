package com.exodidio.tune.settings

import com.exodidio.tune.serialization.TuneJson
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AppBackupManagerTest {
    @Test
    fun `isSafeBackupZipPath blocks traversal and accepts valid archive paths`() {
        assertFalse(isSafeBackupZipPath(""))
        assertFalse(isSafeBackupZipPath("../evil.txt"))
        assertFalse(isSafeBackupZipPath("artwork/../../evil.txt"))
        assertFalse(isSafeBackupZipPath("/etc/passwd"))
        assertFalse(isSafeBackupZipPath("\\windows\\system.ini"))
        assertFalse(isSafeBackupZipPath("artwork\\..\\evil.jpg"))

        assertTrue(isSafeBackupZipPath("manifest.json"))
        assertTrue(isSafeBackupZipPath("preferences.json"))
        assertTrue(isSafeBackupZipPath("artwork/playlist_artwork/cover.jpg"))
        assertTrue(isSafeBackupZipPath("artwork/artist_artwork/artist.png"))
    }

    @Test
    fun `validateBackupTargetFile constrains extracted files inside root directory`() {
        val tempDir = Files.createTempDirectory("tune-backup-test").toFile()
        try {
            assertNull(validateBackupTargetFile(tempDir, "../outside.jpg"))
            assertNull(validateBackupTargetFile(tempDir, "/abs/path.jpg"))
            val safe = validateBackupTargetFile(tempDir, "playlist_artwork/cover.jpg")
            assertNotNull(safe)
            assertTrue(safe!!.canonicalPath.startsWith(tempDir.canonicalPath))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `sharedPreferences backup whitelist includes user prefs and drops schema or secret keys`() {
        val dlExported = serializeSharedPreferencesForBackup(
            DownloadPreferences.PREFS_NAME,
            mapOf(
                DownloadPreferences.KEY_QUALITY to "hires",
                DownloadPreferences.KEY_USE_PRIVATE to false,
                DownloadPreferences.KEY_CUSTOM_FOLDER_URI to "content://tree/Music",
                "unexpected_key" to "ignored",
            ),
        )
        assertEquals(
            setOf(
                DownloadPreferences.KEY_QUALITY,
                DownloadPreferences.KEY_USE_PRIVATE,
                DownloadPreferences.KEY_CUSTOM_FOLDER_URI,
            ),
            dlExported.keys,
        )

        val streamExported = serializeSharedPreferencesForBackup(
            "netease_stream_cache",
            mapOf(
                "size_mb" to 1024,
                "cache_schema_version" to 2,
            ),
        )
        assertEquals(setOf("size_mb"), streamExported.keys)
        assertEquals("1024", streamExported["size_mb"]?.value)

        assertTrue(serializeSharedPreferencesForBackup("netease", mapOf("cookie" to "secret")).isEmpty())
        assertTrue(serializeSharedPreferencesForBackup("remote_music_library", mapOf("token" to "abc")).isEmpty())

        val filteredRestore = filterRestorableSharedPrefEntries(
            "netease_stream_cache",
            mapOf(
                "size_mb" to BackupPreferenceEntry("int", "512"),
                "cache_schema_version" to BackupPreferenceEntry("int", "99"),
            ),
        )
        assertEquals(setOf("size_mb"), filteredRestore.keys)
    }

    @Test
    fun `BackupPreferencesSnapshot preserves backward compatibility and roundtrips sharedPreferences`() {
        val legacyJson = """{"stores":{"appearance":{"theme":{"type":"string","value":"dark"}}}}"""
        val decodedLegacy = TuneJson.Pretty.decodeFromString<BackupPreferencesSnapshot>(legacyJson)
        assertTrue(decodedLegacy.sharedPreferences.isEmpty())

        val snapshot = BackupPreferencesSnapshot(
            stores = decodedLegacy.stores,
            sharedPreferences = mapOf(
                "download_preferences" to mapOf(
                    "download_quality" to BackupPreferenceEntry("string", "jymaster"),
                ),
                "netease_stream_cache" to mapOf(
                    "size_mb" to BackupPreferenceEntry("int", "1200"),
                ),
            ),
        )
        val encoded = TuneJson.Pretty.encodeToString(snapshot)
        val decoded = TuneJson.Pretty.decodeFromString<BackupPreferencesSnapshot>(encoded)
        assertEquals(snapshot, decoded)
    }

    @Test
    fun `auto backup and data extraction rules exclude all secrets and large caches`() {
        val expectedSharedPrefs = setOf(
            "netease.xml",
            "netease_cookie.xml",
            "remote_music_library.xml",
            "netease_wire.xml",
            "netease_stream_variants.xml",
            "netease-image-cache.xml",
            "remote_audio_cache.xml",
        )
        val expectedFiles = setOf(
            "netease-account.json",
            "netease-playlists.json",
            "netease-cached-playlists.json",
            "netease-liked.json",
            "netease-liked-ids.json",
            "netease-mine.json",
            "netease-radars.json",
            "netease-artist-detail.json",
            "netease-featured-card-faces.json",
            "netease-stream-cache-dir",
            "netease-home-feed",
            "netease-detail-payloads",
            "netease-cloud-disk",
            "netease-covers",
            "netease-covers-hires",
            "netease-images",
            "netease-playlist-covers",
            "netease-audio",
            "remote-audio-cache",
            "remote-audio",
            "remote-library-cache.json",
            "remote-artwork",
            "imported-ncm",
            "artwork-local",
            "artwork-colors.json",
            "featured-blur",
            "autosync",
            "local-scanned-library.json",
            "imported-library.json",
            "playback-queue-tracks.json",
            "track-analyses.json",
        )

        val backupFile = resolveResXml("backup_rules.xml")
        val extractionFile = resolveResXml("data_extraction_rules.xml")

        val backupDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(backupFile)
        val backupExcludes = collectExcludes(backupDoc.documentElement)
        assertTrue(backupExcludes.sharedPrefs.containsAll(expectedSharedPrefs))
        assertTrue(backupExcludes.files.containsAll(expectedFiles))

        val extractionDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(extractionFile)
        val cloudBackup = extractionDoc.getElementsByTagName("cloud-backup").item(0) as Element
        val deviceTransfer = extractionDoc.getElementsByTagName("device-transfer").item(0) as Element
        val cloudExcludes = collectExcludes(cloudBackup)
        val transferExcludes = collectExcludes(deviceTransfer)
        assertTrue(cloudExcludes.sharedPrefs.containsAll(expectedSharedPrefs))
        assertTrue(cloudExcludes.files.containsAll(expectedFiles))
        assertTrue(transferExcludes.sharedPrefs.containsAll(expectedSharedPrefs))
        assertTrue(transferExcludes.files.containsAll(expectedFiles))
    }

    private data class Excludes(val sharedPrefs: Set<String>, val files: Set<String>)

    private fun collectExcludes(parent: Element): Excludes {
        val sharedPrefs = mutableSetOf<String>()
        val files = mutableSetOf<String>()
        val nodes = parent.getElementsByTagName("exclude")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            when (el.getAttribute("domain")) {
                "sharedpref" -> sharedPrefs.add(el.getAttribute("path"))
                "file" -> files.add(el.getAttribute("path"))
            }
        }
        return Excludes(sharedPrefs, files)
    }

    private fun resolveResXml(name: String): File {
        val candidates = listOf(
            File("src/main/res/xml/$name"),
            File("androidApp/src/main/res/xml/$name"),
        )
        return candidates.first { it.isFile }
    }
}
