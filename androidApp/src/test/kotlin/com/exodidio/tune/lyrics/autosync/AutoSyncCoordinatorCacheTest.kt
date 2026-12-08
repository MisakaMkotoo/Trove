package com.exodidio.tune.lyrics.autosync

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncCoordinatorCacheTest {

    private class TestContext(private val root: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = root
    }

    @Test
    fun `align short-circuits immediately when lyrics already have word timing`() = runTest {
        val dir = File.createTempFile("autosync-word-test", "").apply { delete(); mkdirs() }
        try {
            val ctx = TestContext(dir)
            val alreadyWordTimed = """
                {"tuneLyrics":1,"lrc":"[00:01.00]Hello","yrc":"[1000,500](1000,500,0)Hello"}
            """.trimIndent()
            assertTrue(AutoSyncCoordinator.hasWordTiming(alreadyWordTimed))
            val result = AutoSyncCoordinator.align(
                context = ctx,
                trackId = "local:word-timed",
                content = alreadyWordTimed,
                audioSource = "/nonexistent/should-not-decode.flac",
            )
            assertNull(result)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `align short-circuits immediately when no models are installed without decoding`() = runTest {
        val dir = File.createTempFile("autosync-nomodel-test", "").apply { delete(); mkdirs() }
        try {
            val ctx = TestContext(dir)
            val lineLyrics = "[00:01.00]Hello world\n[00:03.00]Second line"
            assertFalse(AutoSyncCoordinator.hasWordTiming(lineLyrics))
            val result = AutoSyncCoordinator.align(
                context = ctx,
                trackId = "local:no-models",
                content = lineLyrics,
                audioSource = null,
            )
            assertNull(result)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `normalizeAutoSyncUnits enforces cross-line monotonicity and budget clamping`() {
        val units = listOf(
            AutoSyncUnit("Hello", 900L, 1_400L),
            AutoSyncUnit("world", 1_300L, 2_500L),
        )
        val normalized = normalizeAutoSyncUnits(
            units = units,
            lineStartMs = 1_000L,
            nextLineStartMs = 1_800L,
            previousWordEndMs = 1_100L,
        )
        assertEquals(2, normalized.size)
        assertTrue(normalized.first().startMs >= 1_100L)
        assertTrue(normalized.last().endMs <= 1_800L)
        assertTrue(normalized[0].endMs <= normalized[1].startMs)
    }
}
