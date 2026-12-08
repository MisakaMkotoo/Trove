package com.exodidio.tune

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneAppContainerTest {

    private class TestContext(private val root: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = root
    }

    private fun newTempDir(): File = File.createTempFile("tune-container-test", "").apply {
        delete()
        mkdirs()
    }

    @After
    fun tearDown() {
        TuneAppContainer.installForTesting(null)
        TuneAppContainer.clearFallbackForTesting()
    }

    @Test
    fun `from returns installed test container override`() {
        val dir = newTempDir()
        val ctx = TestContext(dir)
        val container = TuneAppContainer(ctx, bindLegacyFacades = false)
        try {
            TuneAppContainer.installForTesting(container)
            assertSame(container, TuneAppContainer.from(ctx))
        } finally {
            container.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `resetUserSession cancels previous session coroutines without stopping appScope`() {
        val dir = newTempDir()
        val container = TuneAppContainer(TestContext(dir), bindLegacyFacades = false)
        try {
            val oldScope = container.sessionScope
            val oldStarted = CountDownLatch(1)
            val oldCancelled = CountDownLatch(1)
            val appStarted = CountDownLatch(1)

            val appJob = container.appScope.launch {
                appStarted.countDown()
                delay(60_000L)
            }
            oldScope.launch {
                oldStarted.countDown()
                try {
                    delay(60_000L)
                } catch (e: CancellationException) {
                    oldCancelled.countDown()
                    throw e
                }
            }

            assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
            assertTrue(appStarted.await(2, TimeUnit.SECONDS))

            container.resetUserSession()

            assertTrue(oldCancelled.await(2, TimeUnit.SECONDS))
            assertFalse(oldScope.isActive)
            assertTrue(container.sessionScope.isActive)
            assertTrue(container.appScope.isActive)
            assertTrue(appJob.isActive)
        } finally {
            container.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `shutdown cancels both appScope and sessionScope`() {
        val dir = newTempDir()
        val container = TuneAppContainer(TestContext(dir), bindLegacyFacades = false)
        val sessionScope = container.sessionScope
        try {
            container.shutdown()
            assertFalse(container.appScope.isActive)
            assertFalse(sessionScope.isActive)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `registerServiceCleanup serializes teardown jobs and awaitServiceCleanup waits for completion`() {
        val dir = newTempDir()
        val container = TuneAppContainer(TestContext(dir), bindLegacyFacades = false)
        try {
            val firstStarted = CountDownLatch(1)
            val allowFirstFinish = CountDownLatch(1)
            val events = java.util.Collections.synchronizedList(mutableListOf<String>())

            container.registerServiceCleanup {
                events += "first-start"
                firstStarted.countDown()
                allowFirstFinish.await(2, TimeUnit.SECONDS)
                events += "first-end"
            }
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

            container.registerServiceCleanup {
                events += "second-start"
                events += "second-end"
            }

            val waiterDone = CountDownLatch(1)
            val waiterThread = kotlin.concurrent.thread {
                runBlocking {
                    container.awaitServiceCleanup()
                    waiterDone.countDown()
                }
            }
            assertFalse("awaitServiceCleanup must wait until cleanup finishes", waiterDone.await(50, TimeUnit.MILLISECONDS))

            allowFirstFinish.countDown()
            assertTrue(waiterDone.await(2, TimeUnit.SECONDS))
            waiterThread.join(2_000)

            assertEquals(listOf("first-start", "first-end", "second-start", "second-end"), events)
        } finally {
            container.shutdown()
            dir.deleteRecursively()
        }
    }
}
