package io.github.bert0ns.anteater.pipeline

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class FirstScanTest {
    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() = WorkManagerTestInitHelper.initializeTestWorkManager(app)

    /** How many scans have been asked for and not pruned yet. */
    private fun requests(): List<WorkInfo> {
        shadowOf(Looper.getMainLooper()).idle()
        return WorkManager.getInstance(app).getWorkInfosForUniqueWork(Indexing.WORK).get()
    }

    private fun forget() {
        WorkManager.getInstance(app).cancelUniqueWork(Indexing.WORK).result.get()
        WorkManager.getInstance(app).pruneWork().result.get()
        assertEquals(0, requests().size)
    }

    @Test
    fun `the first scan starts on a new install, and never again by itself`() = runBlocking {
        Indexing.startFirstScan(app)
        assertEquals(1, requests().size)

        // Stopped, or ended and pruned: a rotation or a new process asks again and nothing starts.
        forget()
        Indexing.startFirstScan(app)

        assertEquals(0, requests().size)
    }

    @Test
    fun `an install that was scanned before, as one updated from 5_x, starts none`() = runBlocking {
        app.lastScan.record(Stats(), finishedAt = 1)

        Indexing.startFirstScan(app)

        assertEquals(0, requests().size)
    }

    @Test
    fun `an index left by a scan that never finished starts none either`() = runBlocking {
        app.index.record(MediaRef("/sdcard/a.mp3", 1, 1, MediaType.AUDIO))

        org.junit.Assert.assertFalse(Indexing.firstScanAhead(app))
        Indexing.startFirstScan(app)

        assertEquals(0, requests().size)
    }

    @Test
    fun `an install updated from 5_x with an empty index and no scan report starts none`() = runBlocking {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        info.firstInstallTime = 1_000L
        info.lastUpdateTime = 2_000L
        shadowOf(app.packageManager).installPackage(info)

        org.junit.Assert.assertFalse(Indexing.firstScanAhead(app))
        Indexing.startFirstScan(app)

        assertEquals(0, requests().size)
    }
}
