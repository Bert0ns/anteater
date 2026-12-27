package io.github.bert0ns.anteater.pipeline

import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FirstScanTest {
    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Test
    fun `a scan report means this library has already been scanned`() = runBlocking {
        app.lastScan.record(Stats(), finishedAt = 1)

        assertFalse(Indexing.firstScanAhead(app))
    }

    @Test
    fun `a partial index means a scan has already started`() = runBlocking {
        app.index.record(MediaRef("/sdcard/a.mp3", 1, 1, MediaType.AUDIO))

        assertFalse(Indexing.firstScanAhead(app))
    }
}
