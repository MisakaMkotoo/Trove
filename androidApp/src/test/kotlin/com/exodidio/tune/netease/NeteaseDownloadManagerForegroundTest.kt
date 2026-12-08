package com.exodidio.tune.netease

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseDownloadManagerForegroundTest {

    private class FakeFgsContext(
        private val root: File,
        private val allowForegroundService: Boolean,
    ) : ContextWrapper(null) {
        var fgsStartAttempts = 0

        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = root

        override fun startForegroundService(service: Intent?): ComponentName {
            fgsStartAttempts += 1
            if (!allowForegroundService) {
                throw IllegalStateException("ForegroundServiceStartNotAllowedException")
            }
            return ComponentName("com.mashiro.favmusic", "NeteaseDownloadService")
        }
    }

    @After
    fun tearDown() {
        NeteaseDownloadManager.cancelAll()
        NeteaseDownloadManager.clearFailed()
        NeteaseDownloadManager.bindScope(null)
    }

    @Test
    fun `background auto-cache enqueue skips foreground service even when FGS is blocked`() {
        val dir = File.createTempFile("dl-fgs-test", "").apply { delete(); mkdirs() }
        val scheduler = StandardTestDispatcher()
        NeteaseDownloadManager.bindScope(CoroutineScope(SupervisorJob() + scheduler))
        val entry = NeteaseEntryRecord(songId = 9001L, title = "Song", artists = "Artist", album = "Album")
        try {
            val blockedCtx = FakeFgsContext(dir, allowForegroundService = false)
            val deferred = NeteaseDownloadManager.enqueue(
                context = blockedCtx,
                playlistId = "pl-1",
                entry = entry,
                requireForegroundService = false,
            )

            assertEquals(0, blockedCtx.fgsStartAttempts)
            assertFalse(deferred.isCompleted)
            val queued = NeteaseDownloadManager.tasks.value[9001L]
            assertNotNull(queued)
            assertEquals(DownloadTaskStatus.Queued, queued?.status)
            assertFalse(queued?.requireForegroundService ?: true)

            // User-triggered enqueue upgrades an active background task to foreground.
            val allowedCtx = FakeFgsContext(dir, allowForegroundService = true)
            val upgraded = NeteaseDownloadManager.enqueue(
                context = allowedCtx,
                playlistId = "pl-1",
                entry = entry,
                requireForegroundService = true,
            )
            assertEquals(1, allowedCtx.fgsStartAttempts)
            assertEquals(deferred, upgraded)
            assertTrue(NeteaseDownloadManager.tasks.value[9001L]?.requireForegroundService == true)
        } finally {
            NeteaseDownloadManager.cancel(9001L)
            dir.deleteRecursively()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `user-initiated enqueue fails explicitly when foreground service is denied`() {
        val dir = File.createTempFile("dl-fgs-fail", "").apply { delete(); mkdirs() }
        val scheduler = StandardTestDispatcher()
        NeteaseDownloadManager.bindScope(CoroutineScope(SupervisorJob() + scheduler))
        val entry = NeteaseEntryRecord(songId = 9002L, title = "Song 2", artists = "Artist", album = "Album")
        try {
            val blockedCtx = FakeFgsContext(dir, allowForegroundService = false)
            val deferred = NeteaseDownloadManager.enqueue(
                context = blockedCtx,
                playlistId = "pl-1",
                entry = entry,
                requireForegroundService = true,
            )

            assertEquals(1, blockedCtx.fgsStartAttempts)
            assertTrue(deferred.isCompleted)
            assertTrue(deferred.getCompleted().isFailure)
            assertEquals(DownloadTaskStatus.Failed, NeteaseDownloadManager.tasks.value[9002L]?.status)
        } finally {
            NeteaseDownloadManager.clearFailed()
            dir.deleteRecursively()
        }
    }
}
