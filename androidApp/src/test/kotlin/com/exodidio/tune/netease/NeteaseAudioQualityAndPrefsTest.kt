package com.exodidio.tune.netease

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.exodidio.tune.player.NeteaseAudioLevel
import com.exodidio.tune.settings.DownloadPreferences
import com.exodidio.tune.settings.DownloadQuality
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseAudioQualityAndPrefsTest {

    private class InMemorySharedPreferences(
        initial: Map<String, Any?> = emptyMap(),
    ) : SharedPreferences {
        private val data = initial.toMutableMap()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }

    private class FakePrefsContext(
        private val prefs: SharedPreferences,
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @After
    fun tearDown() {
        DownloadPreferences.resetForTesting()
    }

    @Test
    fun `buildPlayerUrlParams sets encodeType and immerseType accurately for all 7 levels`() {
        val standard = NeteaseMediaClient.buildPlayerUrlParams(123L, "standard")
        assertEquals("mp3", standard["encodeType"])
        assertNull(standard["immerseType"])

        val exhigh = NeteaseMediaClient.buildPlayerUrlParams(123L, "exhigh")
        assertEquals("mp3", exhigh["encodeType"])
        assertNull(exhigh["immerseType"])

        val lossless = NeteaseMediaClient.buildPlayerUrlParams(123L, "lossless")
        assertEquals("flac", lossless["encodeType"])
        assertNull(lossless["immerseType"])

        val hires = NeteaseMediaClient.buildPlayerUrlParams(123L, "hires")
        assertEquals("flac", hires["encodeType"])
        assertNull(hires["immerseType"])

        val jyeffect = NeteaseMediaClient.buildPlayerUrlParams(123L, "jyeffect")
        assertEquals("flac", jyeffect["encodeType"])
        assertNull(jyeffect["immerseType"])

        val sky = NeteaseMediaClient.buildPlayerUrlParams(123L, "sky")
        assertEquals("flac", sky["encodeType"])
        assertEquals("c51", sky["immerseType"])

        val jymaster = NeteaseMediaClient.buildPlayerUrlParams(123L, "jymaster")
        assertEquals("flac", jymaster["encodeType"])
        assertNull(jymaster["immerseType"])
    }

    @Test
    fun `DownloadQuality maps 1-to-1 to NeteaseAudioLevel`() {
        assertEquals(NeteaseAudioLevel.entries.size, DownloadQuality.entries.size)
        DownloadQuality.entries.forEach { quality ->
            assertEquals(quality.level.apiLevel, quality.apiLevel)
            assertEquals(quality.level.immerseType != null, quality.requiresImmersiveType)
            assertEquals(
                quality.level.fallbackLevels,
                quality.downloadFallbacks.map { it.level },
            )
        }
    }

    @Test
    fun `DownloadPreferences awaitLoaded reads persisted quality and SAF folder on cold start`() = runTest {
        DownloadPreferences.resetForTesting()
        assertFalse(DownloadPreferences.isLoaded)
        assertEquals(DownloadQuality.Standard, DownloadPreferences.snapshotFlow.value.quality)

        val prefs = InMemorySharedPreferences(
            mapOf(
                DownloadPreferences.KEY_QUALITY to "jymaster",
                DownloadPreferences.KEY_USE_PRIVATE to false,
                DownloadPreferences.KEY_CUSTOM_FOLDER_URI to "content://com.android.externalstorage.documents/tree/primary%3AMusic",
            ),
        )
        val ctx = FakePrefsContext(prefs)
        val loaded = DownloadPreferences.awaitLoaded(ctx)

        assertTrue(DownloadPreferences.isLoaded)
        assertEquals(DownloadQuality.UltraClearMaster, loaded.quality)
        assertFalse(loaded.usePrivateFolder)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary%3AMusic",
            loaded.customFolderUri,
        )
        assertEquals(loaded, DownloadPreferences.snapshotFlow.value)
    }
}
