package io.github.bert0ns.anteater.pipeline

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class LastScanTest {
    private val preferences = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("last-scan-test", Context.MODE_PRIVATE)

    @Test
    fun `before any scan there is no report`() {
        assertNull(LastScan(preferences).report)
    }

    @Test
    fun `a report keeps counts and file names, and a new instance reads it back`() {
        val stats = Stats(unreadable = 2).apply {
            failures += Failure("/storage/emulated/0/DCIM/a.jpg", "embedding", "OutOfMemoryError: x")
            failures += Failure("/storage/emulated/0/WhatsApp/b.jpg", "embedding", "IOException: y")
            failures += Failure("/storage/emulated/0/WhatsApp/b.jpg", "blur", "IOException: y")
        }

        LastScan(preferences).record(stats, finishedAt = 1_700_000_000_000)

        val report = LastScan(preferences).report!!
        assertEquals(1_700_000_000_000, report.finishedAt)
        assertEquals(2, report.unreadable)
        assertEquals(mapOf("embedding" to 2, "blur" to 1), report.failures)
        assertEquals(listOf(FailedFile("embedding", "a.jpg"), FailedFile("embedding", "b.jpg"), FailedFile("blur", "b.jpg")), report.files)
        assertFalse("/storage" in preferences.all.values.joinToString())
    }

    @Test
    fun `the names of the unreadable files are kept, without their paths, up to the same limit`() {
        val stats = Stats(unreadable = LastScan.MAX_FILES + 5, unreadablePaths = List(LastScan.MAX_FILES + 5) { "/storage/emulated/0/DCIM/$it.heic" })

        LastScan(preferences).record(stats, finishedAt = 1)

        val report = LastScan(preferences).report!!
        assertEquals(LastScan.MAX_FILES + 5, report.unreadable)
        assertEquals(List(LastScan.MAX_FILES) { "$it.heic" }, report.unreadableFiles)
        assertFalse("/storage" in preferences.all.values.joinToString())
    }

    @Test
    fun `a finished scan keeps how long it took in total and per phase`() {
        val elapsed = ArrayDeque(listOf(5_000L, 65_500L))
        val stats = Stats(images = 12, files = 7, audio = 3, newOrChanged = 2).apply {
            phaseMs += linkedMapOf("walk" to 40_000L, "metadata" to 1_500L)
            ranGroupDetectors += "exact_duplicate"
            skippedGroupDetectors += listOf("near_duplicate", "burst")
        }

        runBlocking { LastScan(preferences).run(now = { 1 }, elapsed = elapsed::removeFirst) { stats } }

        val report = LastScan(preferences).report!!
        assertEquals(60_500L, report.durationMs)
        assertEquals(mapOf("walk" to 40_000L, "metadata" to 1_500L), report.phaseMs)
        assertEquals(listOf("walk", "metadata"), report.phaseMs.keys.toList())
        val log = listOf(
            "images 12",
            "videos 0",
            "audio 3",
            "files 7",
            "new or changed 2",
            "walk 40000 ms",
            "metadata 1500 ms",
            "group detectors ran: exact_duplicate; skipped: near_duplicate, burst",
            "total 60500 ms",
        )
        assertEquals(log, ShadowLog.getLogsForTag(LastScan.TIME_TAG).map { it.msg })
    }

    @Test
    fun `a scan logs its counts after the new files and the thermal status of each phase after the times`() {
        val stats = Stats(images = 12).apply {
            counts += linkedMapOf("walk folders" to 3, "trash items" to 4, "detectors tasks" to 12)
            phaseMs += linkedMapOf("walk" to 40L, "detectors" to 90L)
            thermal += linkedMapOf("walk" to 0, "detectors" to 2)
        }

        runBlocking { LastScan(preferences).run(now = { 1 }, elapsed = { 0 }) { stats } }

        val log = listOf(
            "images 12",
            "videos 0",
            "audio 0",
            "files 0",
            "new or changed 0",
            "walk folders 3",
            "trash items 4",
            "detectors tasks 12",
            "walk 40 ms",
            "detectors 90 ms",
            "thermal walk 0",
            "thermal detectors 2",
            "group detectors ran: none; skipped: none",
            "total 0 ms",
        )
        assertEquals(log, ShadowLog.getLogsForTag(LastScan.TIME_TAG).map { it.msg })
    }

    @Test
    fun `a report says which scan ran, and when the photos and the videos were last scanned`() {
        val lastScan = LastScan(preferences)

        lastScan.record(Stats(), finishedAt = 10)
        lastScan.record(Stats(videos = 3), finishedAt = 20, images = false, videos = true)

        val video = lastScan.report!!
        assertEquals(false to true, video.images to video.videos)
        assertEquals(10L to 20L, video.imagesAt to video.videosAt)
        assertEquals(3, video.videosFound)

        lastScan.record(Stats(), finishedAt = 30, images = true, videos = true)

        val night = lastScan.report!!
        assertEquals(true to true, night.images to night.videos)
        assertEquals(30L to 30L, night.imagesAt to night.videosAt)
    }

    @Test
    fun `a report saved before the video scan reads as a normal scan that counted no video`() {
        preferences.edit().putString("last_scan", """{"finished_at":7,"unreadable":0,"failures":{},"files":[]}""").commit()

        val report = LastScan(preferences).report!!

        assertEquals(true to false, report.images to report.videos)
        assertEquals(7L, report.imagesAt)
        assertNull(report.videosAt)
        assertNull(report.videosFound)
    }

    @Test
    fun `a report saved before the times were kept reads them as unknown`() {
        preferences.edit().putString("last_scan", """{"finished_at":1,"unreadable":0,"failures":{},"files":[],"unreadable_files":[]}""").commit()

        val report = LastScan(preferences).report!!
        assertNull(report.durationMs)
        assertEquals(emptyMap<String, Long>(), report.phaseMs)
    }

    @Test
    fun `a report saved before the names were kept still reads`() {
        preferences.edit().putString("last_scan", """{"finished_at":1,"unreadable":2,"failures":{},"files":[]}""").commit()

        assertEquals(ScanReport(finishedAt = 1, unreadable = 2, failures = emptyMap(), files = emptyList()), LastScan(preferences).report)
    }

    @Test
    fun `only the first names are kept, but every failure is counted`() {
        val stats = Stats().apply { repeat(LastScan.MAX_FILES + 5) { failures += Failure("/d/$it.jpg", "embedding", "x") } }

        LastScan(preferences).record(stats, finishedAt = 1)

        val report = LastScan(preferences).report!!
        assertEquals(LastScan.MAX_FILES + 5, report.failures.getValue("embedding"))
        assertEquals(LastScan.MAX_FILES, report.files.size)
    }

    @Test
    fun `a later scan replaces the report`() {
        val scan = LastScan(preferences)
        scan.record(Stats().apply { failures += Failure("/d/a.jpg", "blur", "x") }, finishedAt = 1)

        scan.record(Stats(), finishedAt = 2)

        assertEquals(ScanReport(finishedAt = 2, unreadable = 0, failures = emptyMap(), files = emptyList(), videosFound = 0, audioFound = 0, filesFound = 0), scan.report)
    }

    @Test
    fun `a scan that finishes is recorded, one that throws or is cancelled leaves the previous report`() {
        val scan = LastScan(preferences)
        runBlocking { scan.run(now = { 1 }, elapsed = { 0 }) { Stats(unreadable = 1, phaseMs = mutableMapOf("walk" to 7L)) } }

        assertThrows(IllegalStateException::class.java) { runBlocking { scan.run(now = { 2 }) { error("disk gone") } } }
        assertThrows(CancellationException::class.java) { runBlocking { scan.run(now = { 3 }) { throw CancellationException("stopped") } } }

        assertEquals(ScanReport(finishedAt = 1, unreadable = 1, failures = emptyMap(), files = emptyList(), durationMs = 0, phaseMs = mapOf("walk" to 7L), videosFound = 0, audioFound = 0, filesFound = 0), scan.report)
        runBlocking { scan.run(now = { 4 }) { Stats() } }
        assertEquals(4, scan.report!!.finishedAt)
    }

    @Test
    fun `failed reflects whether the last scan had critical failures or aborted`() {
        val scan = LastScan(preferences)
        assertFalse(scan.failed)

        // Scan abort sets the failed flag
        scan.recordFailure()
        assertTrue(scan.failed)

        // Clean scan clears the failed flag
        scan.record(Stats(), finishedAt = 1)
        assertFalse(scan.failed)

        // Per-image failure does not mark whole scan as failed
        val perImageStats = Stats().apply { failures += Failure("/d/a.jpg", "blur", "error") }
        scan.record(perImageStats, finishedAt = 2)
        assertFalse(scan.failed)

        // Group detector failure marks the scan as failed
        val groupDetectorStats = Stats().apply { failures += Failure("", "exact_duplicate", "error") }
        scan.record(groupDetectorStats, finishedAt = 3)
        assertTrue(scan.failed)

        // Clean run clears failed flag
        runBlocking { scan.run(now = { 4 }) { Stats() } }
        assertFalse(scan.failed)

        // Trash failure marks the scan as failed
        val trashStats = Stats().apply { failures += Failure("", "trash", "error") }
        scan.record(trashStats, finishedAt = 5)
        assertTrue(scan.failed)
    }

    @Test
    fun `a scan that did not reach its end leaves its kind unfinished until one does`() {
        val scans = LastScan(preferences)

        assertThrows(CancellationException::class.java) { runBlocking { scans.run { throw CancellationException() } } }

        assertTrue(LastScan(preferences).unfinished(ScanKind.IMAGES))
        assertFalse(LastScan(preferences).unfinished(ScanKind.VIDEOS))

        runBlocking { scans.run { Stats() } }
        assertFalse(scans.unfinished(ScanKind.IMAGES))
    }

    @Test
    fun `a night pass stopped in its video steps leaves only the videos unfinished`() {
        val scans = LastScan(preferences)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                scans.run(videos = true) { imagesDone ->
                    imagesDone(Stats())
                    throw CancellationException()
                }
            }
        }

        assertFalse(scans.unfinished(ScanKind.IMAGES))
        assertTrue(scans.unfinished(ScanKind.VIDEOS))
    }

    @Test
    fun `a report keeps how many audio and files the walk found, and an older one does not know`() {
        LastScan(preferences).record(Stats(audio = 3, files = 0), finishedAt = 1)

        assertEquals(3, LastScan(preferences).report!!.audioFound)
        assertEquals(0, LastScan(preferences).report!!.filesFound)

        preferences.edit().putString("last_scan", """{"finished_at":1,"unreadable":0,"failures":{},"files":[]}""").commit()
        assertNull(LastScan(preferences).report!!.audioFound)
        assertNull(LastScan(preferences).report!!.filesFound)
    }

    @Test
    fun `a photo scan that finds no video leaves no video scan to do`() {
        val scans = LastScan(preferences)

        scans.record(Stats(videos = 2), finishedAt = 1)
        assertEquals(ScanOutcome(finished = false, unfinished = false), scans.outcomes().getValue(ScanKind.VIDEOS))

        scans.record(Stats(videos = 0), finishedAt = 2)
        assertEquals(ScanOutcome(finished = true, unfinished = false), scans.outcomes().getValue(ScanKind.VIDEOS))
    }
}
