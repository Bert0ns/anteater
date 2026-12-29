package io.github.bert0ns.anteater.pipeline

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Clock
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.NotificationTap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.assertOpensApp
import io.github.bert0ns.anteater.detectors.AnalysisContext
import io.github.bert0ns.anteater.detectors.GroupDetector
import io.github.bert0ns.anteater.detectors.YuNet
import io.github.bert0ns.anteater.detectors.faceRuntime
import io.github.bert0ns.anteater.metadata.UnreadableImage
import io.github.bert0ns.anteater.metadata.UnreadableVideo
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pecore.PeCore
import io.github.bert0ns.anteater.runtime.ModelRuntime
import io.github.bert0ns.anteater.runtime.Tensor
import io.github.bert0ns.anteater.runtime.floatBuffer
import io.github.bert0ns.anteater.text.textRuntime
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.ExpiredPurge
import io.github.bert0ns.anteater.ui.TilePreparing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Stands in for the scan itself: counts the scans that start, reports progress and waits for [gate]. */
class FakeScan(
    context: Context,
    parameters: WorkerParameters,
    private val scans: AtomicInteger,
    private val gate: CompletableDeferred<Unit>,
    private val steps: List<Triple<String, Int, Int>> = emptyList(),
    private val leftMs: Long? = null,
) : IndexWorker(context, parameters) {
    init {
        isForeground = true
    }

    override suspend fun scan(): Result {
        scans.incrementAndGet()
        steps.forEach { (step, done, total) -> report(step, done, total) }
        setProgress(workDataOf(Indexing.STEP to "detectors", Indexing.DONE to 1, Indexing.TOTAL to 2, Indexing.LEFT_MS to (leftMs ?: -1L)))
        gate.await()
        return Result.success()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Same as the other Robolectric tests: SDK 37 needs more than the default setup
class IndexingWorkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val zone = ZoneId.of("Europe/Rome")
    private val defaultZone = TimeZone.getDefault()
    private var now = at(21, 12)
    private val clock = Clock { now.toInstant().toEpochMilli() }
    private val scans = AtomicInteger()
    private val gate = CompletableDeferred<Unit>()
    private val steps = mutableListOf<Triple<String, Int, Int>>()
    private var workerFactory: (Context, WorkerParameters) -> ListenableWorker = { ctx, params ->
        FakeScan(ctx, params, scans, gate, steps)
    }

    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 10, day, hour, minute, 0, 0, zone)

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        (app as AnteaterApp).lastScan.firstScanStarted = true
        val configuration = Configuration.Builder()
            .setClock(clock)
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker = workerFactory(appContext, workerParameters)
            })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, configuration)
    }

    /** A scan left waiting would keep the process-wide lock for the next test. */
    @After
    fun tearDown() {
        gate.complete(Unit)
        runBlocking { withTimeout(10_000) { while (scheduled().any { it.state == WorkInfo.State.RUNNING }) kotlinx.coroutines.yield() } }
        TimeZone.setDefault(defaultZone)
    }

    private fun scheduled() = WorkManager.getInstance(app).getWorkInfosByTag(Indexing.TAG).get()

    /** The tile preparing job a finished scan enqueues. Its battery constraint keeps it waiting in the test WorkManager. */
    private fun preparing() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(TilePreparing.WORK).get().filterNot { it.state.isFinished }

    private fun nightly() = scheduled().single { it.tags.contains(Indexing.NIGHTLY_TAG) }

    private fun millis(time: ZonedDateTime) = time.toInstant().toEpochMilli()

    /** Lets the daily request start at [time], as if charging and the delay, or the pinned time, were met then. */
    private fun startNightlyAt(time: ZonedDateTime) {
        now = time
        val id = nightly().id
        WorkManagerTestInitHelper.getTestDriver(app)!!.apply {
            setAllConstraintsMet(id)
            setInitialDelayMet(id)
            // A run that has started already must not be armed for the next period.
            nightly().let { if (it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis <= millis(time)) setPeriodDelayMet(id) }
        }
    }

    @Test
    fun `the daily job waits for a user-requested scan on a fresh install`() {
        (app as AnteaterApp).lastScan.firstScanStarted = false
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2))
        runBlocking { withTimeout(10_000) { while (nightly().nextScheduleTimeMillis != millis(at(23, 2))) yield() } }
        assertEquals(0, scans.get())

        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first { !it.waiting } } }
        gate.complete(Unit)
        runBlocking { withTimeout(10_000) { while (scheduled().any { Indexing.NIGHTLY_TAG !in it.tags && !it.state.isFinished }) yield() } }
        assertEquals(1, scans.get())

        startNightlyAt(at(23, 2))
        runBlocking { withTimeout(10_000) { while (nightly().nextScheduleTimeMillis != millis(at(24, 2))) yield() } }
        assertEquals(2, scans.get())
    }

    @Test
    fun `opening the app again keeps the first night, however late it is`() {
        Indexing.schedulePeriodic(app, now)
        now = at(21, 20)
        Indexing.schedulePeriodic(app, now)

        assertEquals(millis(at(22, 2)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `the stored scan costs of an older version are removed`() {
        val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        settings.edit().putString("scan_costs", "{}").putBoolean("other", true).commit()

        Indexing.schedulePeriodic(app, now)

        assertFalse(settings.contains("scan_costs"))
        assertTrue(settings.getBoolean("other", false))
    }

    @Test
    fun `the old daily request is cancelled`() {
        val manager = WorkManager.getInstance(app)
        manager.enqueueUniquePeriodicWork("index-daily", ExistingPeriodicWorkPolicy.KEEP, Indexing.dailyRequest(now))

        Indexing.schedulePeriodic(app, now)

        assertEquals(WorkInfo.State.CANCELLED, manager.getWorkInfosForUniqueWork("index-daily").get().single().state)
        assertEquals(1, scheduled().count { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun `no scan is shown while none runs`() {
        Indexing.schedulePeriodic(app, now)

        assertNull(runBlocking { withTimeout(10_000) { Indexing.progress(app).first() } })
    }

    @Test
    fun `the progress of the nightly scan shows`() {
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))

        val progress = runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals(ScanProgress("detectors", 1, 2), progress)
    }

    @Test
    fun `the progress carries the time left`() {
        workerFactory = { ctx, params -> FakeScan(ctx, params, scans, gate, leftMs = 720_000) }
        Indexing.scanNow(app)

        val progress = runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals(ScanProgress("detectors", 1, 2, leftMs = 720_000), progress)
    }

    @Test
    fun `a run in the night scans and pins the next one to the following night`() {
        Indexing.schedulePeriodic(app, now)
        gate.complete(Unit)

        startNightlyAt(at(22, 2, 30))

        assertEquals(1, scans.get())
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `a run in the daytime skips the scan and pins the next one to the coming night`() {
        Indexing.schedulePeriodic(app, now)
        gate.complete(Unit)

        startNightlyAt(at(22, 14))

        assertEquals(0, scans.get())
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
    }

    private fun dailyNow() = runBlocking { withTimeout(10_000) { Indexing.daily(app).first() } }

    private fun dailyRequests() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("index-nightly").get().filterNot { it.state.isFinished }

    @Test
    fun `a fresh install shows its daily scan at 02 00 while charging`() {
        Indexing.schedulePeriodic(app, now)

        assertEquals(DailyScan(LocalTime.of(2, 0), charging = true), dailyNow())
        assertTrue(nightly().constraints.requiresCharging())
    }

    @Test
    fun `changing the daily scan moves its next run to the new time, and the line follows`() {
        Indexing.schedulePeriodic(app, now)

        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)

        val info = dailyRequests().single()
        assertEquals(millis(at(21, 23)), info.nextScheduleTimeMillis)
        assertFalse(info.constraints.requiresCharging())
        assertTrue(info.constraints.requiresBatteryNotLow())
        assertEquals(DailyScan(LocalTime.of(23, 0), charging = false), dailyNow())
    }

    @Test
    fun `the daily run scans in the 4 hours after its time, past midnight too, and pins the next one to that time`() {
        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)
        gate.complete(Unit)

        startNightlyAt(at(22, 1, 30))

        assertEquals(1, scans.get())
        assertEquals(millis(at(22, 23)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `a daily run more than 4 hours after its time skips the scan`() {
        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)
        gate.complete(Unit)

        startNightlyAt(at(22, 3, 30))

        assertEquals(0, scans.get())
        assertEquals(millis(at(22, 23)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `turning the daily scan off removes it, and opening the app does not bring it back`() {
        Indexing.schedulePeriodic(app, now)

        Indexing.turnOffDaily(app)
        Indexing.schedulePeriodic(app, now)

        assertEquals(emptyList<WorkInfo>(), dailyRequests())
        assertNull(dailyNow())
    }

    @Test
    fun `turning the daily scan back on brings it back at the time last picked`() {
        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)
        Indexing.turnOffDaily(app)

        Indexing.turnOnDaily(app, now)

        assertEquals(DailyScan(LocalTime.of(23, 0), charging = false), dailyNow())
        assertEquals(millis(at(21, 23)), dailyRequests().single().nextScheduleTimeMillis)
    }

    @Test
    fun `turning the daily scan off while it runs stops it for good`() {
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        Indexing.turnOffDaily(app)

        runBlocking { withTimeout(10_000) { while (IndexWorker.running.isLocked) yield() } }
        assertEquals(emptyList<WorkInfo>(), dailyRequests())
    }

    @Test
    fun `the request of an install from before shows at 02 00, and its next run keeps the time on it`() {
        val legacy = PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build())
            .setInitialDelay(Duration.between(now, at(22, 2)))
            .addTag(Indexing.TAG)
            .addTag(Indexing.NIGHTLY_TAG)
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork("index-nightly", ExistingPeriodicWorkPolicy.KEEP, legacy)
        Indexing.schedulePeriodic(app, now)
        assertEquals(legacy.id, nightly().id)
        assertEquals(DailyScan(LocalTime.of(2, 0), charging = true), dailyNow())
        gate.complete(Unit)

        startNightlyAt(at(22, 2, 30))

        assertTrue(nightly().tags.any { it.endsWith("02:00") })
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `with the daily scan off the app start empties the expired trash, and with it on it does not`() {
        val purges = AtomicInteger()
        val purge: suspend () -> ExpiredPurge = {
            purges.incrementAndGet()
            ExpiredPurge.NONE
        }
        Indexing.schedulePeriodic(app, now)
        runBlocking { Indexing.purgeWithoutDaily(app, purge) }
        assertEquals(0, purges.get())

        Indexing.turnOffDaily(app)
        runBlocking { Indexing.purgeWithoutDaily(app, purge) }

        assertEquals(1, purges.get())
    }

    @Test
    fun `opening the app with the daily scan off cancels a request left behind`() {
        Indexing.schedulePeriodic(app, now)
        (app as AnteaterApp).dailyScan.save(enabled = false, at = LocalTime.of(2, 0), charging = true)

        Indexing.schedulePeriodic(app, now)

        assertEquals(emptyList<WorkInfo>(), dailyRequests())
    }

    @Test
    fun `a daily run keeps to the window of its own request, which the line shows`() {
        Indexing.schedulePeriodic(app, now)
        (app as AnteaterApp).dailyScan.save(enabled = true, at = LocalTime.of(10, 0), charging = true)
        gate.complete(Unit)

        startNightlyAt(at(22, 2, 30))

        assertEquals(1, scans.get())
    }

    @Test
    fun `the window keeps to the wall clock when the clock goes back or forward`() {
        val rome = ZoneId.of("Europe/Rome")
        val fallBack = ZonedDateTime.of(2026, 10, 25, 5, 30, 0, 0, rome)
        assertEquals(ZoneOffset.ofHours(1), fallBack.offset)
        assertTrue(Indexing.inDailyWindow(fallBack, LocalTime.of(2, 0)))

        val springForward = ZonedDateTime.of(2026, 3, 29, 6, 30, 0, 0, rome)
        assertFalse(Indexing.inDailyWindow(springForward, LocalTime.of(2, 0)))
        assertTrue(Indexing.inDailyWindow(springForward.minusMinutes(45), LocalTime.of(2, 0)))
    }

    @Test
    fun `the next daily run skips the hour a clock change repeats, and moves to 03 00 when 02 00 does not exist`() {
        val rome = ZoneId.of("Europe/Rome")
        // The first 02:30 of 2026-10-25, before the clock goes back to 02:00.
        val repeated = ZonedDateTime.of(2026, 10, 25, 2, 30, 0, 0, rome)
        Indexing.scheduleDaily(app, LocalTime.of(2, 0), charging = true, repeated)
        assertEquals(millis(ZonedDateTime.of(2026, 10, 26, 2, 0, 0, 0, rome)), dailyRequests().single().nextScheduleTimeMillis)

        Indexing.scheduleDaily(app, LocalTime.of(2, 0), charging = true, ZonedDateTime.of(2026, 3, 29, 0, 30, 0, 0, rome))
        assertEquals(millis(ZonedDateTime.of(2026, 3, 29, 3, 0, 0, 0, rome)), dailyRequests().single().nextScheduleTimeMillis)
    }

    @Test
    fun `Change while the daily scan runs leaves it running, and its next run keeps the new time and charger`() {
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)

        assertEquals(WorkInfo.State.RUNNING, nightly().state)
        assertEquals(1, scans.get())
        gate.complete(Unit)
        runBlocking { withTimeout(10_000) { while (nightly().state == WorkInfo.State.RUNNING || nightly().nextScheduleTimeMillis != millis(at(22, 23))) yield() } }
        assertEquals(DailyScan(LocalTime.of(23, 0), charging = false), dailyNow())
    }

    @Test
    fun `a daily scan stopped after a Change comes back with the new time and charger`() {
        Indexing.scheduleDaily(app, LocalTime.of(23, 0), charging = false, now)
        val stopped = nightly().id
        startNightlyAt(at(21, 23, 30))
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        runBlocking { Indexing.stop(app) }

        runBlocking {
            withTimeout(10_000) {
                while (dailyRequests().none { it.id != stopped && it.state == WorkInfo.State.ENQUEUED }) yield()
                while (IndexWorker.running.isLocked) yield()
            }
        }
        assertEquals(DailyScan(LocalTime.of(23, 0), charging = false), dailyNow())
        assertEquals(millis(at(22, 23)), dailyRequests().single().nextScheduleTimeMillis)
    }

    @Test
    fun `the app start leaves the trash to a scan that holds the lock`() {
        val purges = AtomicInteger()
        Indexing.turnOffDaily(app)
        runBlocking { IndexWorker.running.lock() }
        try {
            runBlocking {
                Indexing.purgeWithoutDaily(app) {
                    purges.incrementAndGet()
                    ExpiredPurge.NONE
                }
            }
        } finally {
            IndexWorker.running.unlock()
        }

        assertEquals(0, purges.get())
    }

    @Test
    fun `stopping a scan frees the lock for a waiting batch and keeps the previous report`() {
        val appInstance = app as AnteaterApp
        appInstance.lastScan.record(Stats(), finishedAt = 100)
        val before = appInstance.lastScan.report
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }
        assertTrue(IndexWorker.running.isLocked)

        WorkManager.getInstance(app).cancelWorkById(scheduled().single().id)

        runBlocking { withTimeout(10_000) { while (IndexWorker.running.isLocked) yield() } }
        assertEquals(before, appInstance.lastScan.report)
        assertFalse(appInstance.lastScan.failed)
    }

    @Test
    fun `stopping the nightly scan brings its request back`() {
        Indexing.schedulePeriodic(app, now)
        val stopped = nightly().id
        startNightlyAt(at(22, 2, 30))
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        WorkManager.getInstance(app).cancelWorkById(stopped)

        runBlocking {
            withTimeout(10_000) {
                while (scheduled().none { Indexing.NIGHTLY_TAG in it.tags && it.id != stopped && it.state == WorkInfo.State.ENQUEUED }) yield()
            }
        }
    }

    @Test
    fun `the app's stop cancels the nightly scan, as the notification's does, and the night comes back`() {
        Indexing.schedulePeriodic(app, now)
        val stopped = nightly().id
        startNightlyAt(at(22, 2, 30))
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        runBlocking { Indexing.stop(app) }

        // A new nightly request, which the stopped run adds back only when its own was cancelled.
        runBlocking {
            withTimeout(10_000) {
                while (scheduled().none { Indexing.NIGHTLY_TAG in it.tags && it.id != stopped && it.state == WorkInfo.State.ENQUEUED }) yield()
                while (IndexWorker.running.isLocked) yield()
            }
        }
    }

    @Test
    fun `the app's stop cancels a Scan now and leaves the nightly request as it was`() {
        Indexing.schedulePeriodic(app, now)
        val night = nightly().id
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        runBlocking { Indexing.stop(app) }

        runBlocking {
            withTimeout(10_000) {
                Indexing.progress(app).first { it == null }
                while (IndexWorker.running.isLocked) yield()
            }
        }
        assertEquals(WorkInfo.State.ENQUEUED, scheduled().single { it.id == night }.state)
        assertEquals(1, scheduled().count { Indexing.NIGHTLY_TAG in it.tags })
    }

    @Test
    fun `Scan now waits for a scan that still holds the lock, and then scans`() {
        runBlocking { IndexWorker.running.lock() }
        Indexing.scanNow(app)
        Thread.sleep(300)
        assertEquals(0, scans.get())

        IndexWorker.running.unlock()

        runBlocking { withTimeout(10_000) { while (scans.get() == 0) yield() } }
    }

    @Test
    fun `the nightly run does not start a second scan on top of one started with Scan now`() {
        Indexing.scanNow(app)
        Indexing.schedulePeriodic(app, now)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        startNightlyAt(at(22, 2, 30))

        assertEquals(1, scans.get())
    }

    @Test
    fun `Scan videos asked for while Scan now runs adds nothing, and the progress says it is the photo scan`() {
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        Indexing.scanVideos(app)

        assertEquals(1, scans.get())
        assertEquals(1, scheduled().size)
        assertFalse(Indexing.VIDEO_TAG in scheduled().single().tags)
        assertEquals(ScanKind.IMAGES, runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }.kind)
        assertFalse((app as AnteaterApp).videoScans.ran)
    }

    @Test
    fun `Scan now asked for while Scan videos runs adds nothing, and the progress says it is the video scan`() {
        Indexing.scanVideos(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        Indexing.scanNow(app)

        assertEquals(1, scans.get())
        assertTrue(Indexing.VIDEO_TAG in scheduled().single().tags)
        assertEquals(ScanKind.VIDEOS, runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }.kind)
    }

    /** A request WorkManager put back after its process was killed, which waits to start again, held by its delay. */
    private fun waiting(videos: Boolean): UUID {
        val builder = OneTimeWorkRequestBuilder<IndexWorker>().addTag(Indexing.TAG).setInitialDelay(Duration.ofHours(1))
        val request = (if (videos) builder.addTag(Indexing.VIDEO_TAG) else builder).build()
        WorkManager.getInstance(app).enqueueUniqueWork(Indexing.WORK, ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    private fun progressNow() = runBlocking { withTimeout(10_000) { Indexing.progress(app).first() } }

    @Test
    fun `a Scan videos that waits to start shows as starting, Scan now adds nothing, and the video scan runs`() {
        val request = waiting(videos = true)

        assertEquals(ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true), progressNow())

        Indexing.scanNow(app)

        assertEquals(0, scans.get())
        assertEquals(listOf(request), scheduled().map { it.id })

        WorkManagerTestInitHelper.getTestDriver(app)!!.setInitialDelayMet(request)

        assertEquals(1, scans.get())
        assertEquals(ScanProgress("detectors", 1, 2, kind = ScanKind.VIDEOS), progressNow())
    }

    @Test
    fun `a Scan now that waits to start shows as starting, Scan videos adds nothing, and the photo scan runs`() {
        val request = waiting(videos = false)

        assertEquals(ScanProgress("", 0, 0, kind = ScanKind.IMAGES, waiting = true), progressNow())

        Indexing.scanVideos(app)

        assertEquals(0, scans.get())
        assertEquals(listOf(request), scheduled().map { it.id })

        WorkManagerTestInitHelper.getTestDriver(app)!!.setInitialDelayMet(request)

        assertEquals(1, scans.get())
        assertEquals(ScanProgress("detectors", 1, 2), progressNow())
        assertFalse((app as AnteaterApp).videoScans.ran)
    }

    @Test
    fun `the app's stop cancels a scan that waits to start, and leaves the nightly request as it was`() {
        Indexing.schedulePeriodic(app, now)
        val night = nightly().id
        val request = waiting(videos = true)

        runBlocking { Indexing.stop(app) }

        assertEquals(WorkInfo.State.CANCELLED, scheduled().single { it.id == request }.state)
        assertEquals(WorkInfo.State.ENQUEUED, scheduled().single { it.id == night }.state)
        assertNull(progressNow())
    }

    @Test
    fun `the nightly run does not start a second scan on top of Scan videos`() {
        Indexing.scanVideos(app)
        Indexing.schedulePeriodic(app, now)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        startNightlyAt(at(22, 2, 30))

        assertEquals(1, scans.get())
    }

    @Test
    fun `stopping Scan videos frees the lock, keeps the previous report, and the night still takes the videos`() {
        val appInstance = app as AnteaterApp
        appInstance.lastScan.record(Stats(), finishedAt = 100)
        val before = appInstance.lastScan.report
        Indexing.scanVideos(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        runBlocking { Indexing.stop(app) }

        runBlocking {
            withTimeout(10_000) {
                Indexing.progress(app).first { it == null }
                while (IndexWorker.running.isLocked) yield()
            }
        }
        assertEquals(before, appInstance.lastScan.report)
        assertTrue(appInstance.videoScans.nightly)
    }

    /** The real scan, with a pipeline whose readers say which of an image and a video it read. */
    private class ReadingScan(
        context: Context,
        parameters: WorkerParameters,
        private val reads: MutableCollection<String>,
        private val done: CompletableDeferred<Unit>,
        private val readingVideo: () -> Unit = {},
        private val purges: AtomicInteger = AtomicInteger(),
        private val foregrounds: AtomicInteger = AtomicInteger(),
        private val purge: () -> ExpiredPurge = { ExpiredPurge.NONE },
    ) : IndexWorker(context, parameters) {
        override fun hasStorageAccess() = true

        override suspend fun setForegroundInfo(info: ForegroundInfo) {
            foregrounds.incrementAndGet()
        }

        override suspend fun purgeExpired(app: AnteaterApp): ExpiredPurge {
            purges.incrementAndGet()
            return purge()
        }

        override fun pipeline(app: AnteaterApp, embedder: PeCore) = Pipeline(
            app.index,
            detectors = emptyList(),
            groupDetectors = emptyList(),
            metadataReader = {
                reads += "image"
                throw UnreadableImage(it)
            },
            videoMetadataReader = {
                reads += "video"
                readingVideo()
                throw UnreadableVideo(it)
            },
        )

        override suspend fun scan(): Result {
            try {
                return super.scan()
            } finally {
                done.complete(Unit)
            }
        }
    }

    /** Runs as a video is read. */
    private var readingVideo: () -> Unit = {}

    /** The purges of the expired trash that the scans of [reads] ran. */
    private val purges = AtomicInteger()

    /** The foreground starts of the scans of [reads]. */
    private val foregrounds = AtomicInteger()

    /** What the scans of [reads] get from the purge of the expired trash. */
    private var purge: () -> ExpiredPurge = { ExpiredPurge.NONE }

    /** What a scan that [start] asks for reads, of an image and a video the index holds without their metadata. */
    private fun reads(start: () -> Unit): List<String> {
        val image = File(folder.root, "a.jpg").apply { writeText("a") }.toMediaRef()
        val video = File(folder.root, "v.mp4").apply { writeText("v") }.toMediaRef(MediaType.VIDEO)
        runBlocking { (app as AnteaterApp).index.recordAll(listOf(image, video)) }
        val reads = ConcurrentLinkedQueue<String>()
        val done = CompletableDeferred<Unit>()
        workerFactory = { ctx, params -> ReadingScan(ctx, params, reads, done, readingVideo, purges, foregrounds, purge) }
        start()
        runBlocking { withTimeout(10_000) { done.await() } }
        return reads.toList()
    }

    private fun nightPass() {
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
    }

    @Test
    fun `the night pass reads no video before Scan videos has run`() {
        assertEquals(listOf("image"), reads(::nightPass))
    }

    @Test
    fun `the daily worker records an empty completed scan, with no video scan to do when it finds no video`() {
        val figures = (app as AnteaterApp).widgetFigures
        figures.isWidgetPlaced = { true }

        reads(::nightPass)

        val byType = figures.read()!!.byType
        for (type in MediaType.entries) {
            val media = byType.getValue(type)
            assertTrue(media.hasFinishedScan)
            assertFalse(media.scanUnfinished)
            assertEquals(0L, media.freeableBytes)
        }
    }

    @Test
    fun `once Scan videos has run, the night pass reads the videos after the images`() {
        (app as AnteaterApp).videoScans.ran = true

        assertEquals(listOf("image", "video"), reads(::nightPass))
    }

    @Test
    fun `a night pass stopped in its video part records that the photos were scanned, and keeps the time of the videos`() {
        val appInstance = app as AnteaterApp
        appInstance.videoScans.ran = true
        // A "Scan videos" ran before, and no photo scan has finished yet.
        appInstance.lastScan.record(Stats(), finishedAt = 100, images = false, videos = true)
        assertNull(appInstance.lastScan.report!!.imagesAt)
        appInstance.widgetFigures.isWidgetPlaced = { true }
        runBlocking { appInstance.widgetFigures.refreshForFirstWidget() }

        // The stop comes while the video is read, and the read ends after it, so the pipeline sees the cancel.
        readingVideo = { runBlocking { Indexing.stop(app) } }

        assertEquals(listOf("image", "video"), reads(::nightPass))

        runBlocking { withTimeout(10_000) { while (IndexWorker.running.isLocked) yield() } }
        val report = appInstance.lastScan.report!!
        assertTrue(report.imagesAt!! > 100)
        assertEquals(100L, report.videosAt)
        assertFalse(report.videos)
        val byType = appInstance.widgetFigures.read()!!.byType
        assertTrue(byType.getValue(MediaType.VIDEO).hasFinishedScan)
        assertTrue(byType.getValue(MediaType.VIDEO).scanUnfinished)
        for (type in listOf(MediaType.IMAGE, MediaType.AUDIO, MediaType.FILE)) {
            assertTrue(byType.getValue(type).hasFinishedScan)
            assertFalse(byType.getValue(type).scanUnfinished)
        }
    }

    @Test
    fun `the switch in Settings keeps the videos out of the night pass`() {
        (app as AnteaterApp).videoScans.apply {
            ran = true
            atNight = false
        }

        assertEquals(listOf("image"), reads(::nightPass))
    }

    @Test
    fun `the images switch in Settings keeps the images out of the night pass, and the videos still come`() {
        (app as AnteaterApp).videoScans.ran = true
        app.imageScans.atNight = false

        assertEquals(listOf("video"), reads(::nightPass))
    }

    @Test
    fun `with both switches off the night pass reads nothing and records no scan, but still empties the trash`() {
        val appInstance = app as AnteaterApp
        appInstance.imageScans.atNight = false

        assertEquals(emptyList<String>(), reads(::nightPass))
        assertEquals(1, purges.get())
        assertEquals(0, foregrounds.get())
        assertNull(appInstance.lastScan.report)
        assertFalse(appInstance.lastScan.failed)
    }

    @Test
    fun `with both switches off a failed purge sets the failed flag, and still records no scan`() {
        val appInstance = app as AnteaterApp
        appInstance.imageScans.atNight = false
        purge = { throw IOException("trash unreadable") }

        assertEquals(emptyList<String>(), reads(::nightPass))
        assertTrue(appInstance.lastScan.failed)
        assertNull(appInstance.lastScan.report)
    }

    @Test
    fun `with both switches off a good purge the next night clears the failed flag`() {
        val appInstance = app as AnteaterApp
        appInstance.imageScans.atNight = false
        purge = { throw IOException("trash unreadable") }
        reads(::nightPass)
        assertTrue(appInstance.lastScan.failed)
        runBlocking { withTimeout(10_000) { while (nightly().nextScheduleTimeMillis != millis(at(23, 2))) yield() } }

        purge = { ExpiredPurge.NONE }
        reads { startNightlyAt(at(23, 2, 30)) }

        assertEquals(2, purges.get())
        assertFalse(appInstance.lastScan.failed)
        assertNull(appInstance.lastScan.report)
    }

    @Test
    fun `Scan now reads the images with the images switch off`() {
        (app as AnteaterApp).imageScans.atNight = false

        assertEquals(listOf("image"), reads { Indexing.scanNow(app) })
    }

    @Test
    fun `Scan videos reads only the videos, and turns the night's videos on`() {
        assertEquals(listOf("video"), reads { Indexing.scanVideos(app) })
        assertTrue((app as AnteaterApp).videoScans.nightly)
    }

    @Test
    fun `Scan now never reads a video, even once Scan videos has run`() {
        (app as AnteaterApp).videoScans.ran = true

        assertEquals(listOf("image"), reads { Indexing.scanNow(app) })
    }

    private fun notificationTitle() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last().extras.getString("android.title")

    private fun notificationSubText() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last().extras.getString("android.subText")

    private fun notificationText() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last().extras.getString("android.text")

    @Test
    fun `the notification shows no total while the scan does not know one`() {
        steps += Triple("scan", 300, 0)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("300 so far", notificationText())
    }

    @Test
    fun `the scan's notification offers to stop it, which cancels the scan's work`() {
        steps += Triple("scan", 300, 0)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        val action = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last().actions.single()
        assertEquals("Stop scanning", action.title)
        val running = WorkManager.getInstance(app).getWorkInfosByTag(Indexing.TAG).get().single()
        // WorkManager's own cancel intent, as the compression batch uses: it names the scan's work.
        assertTrue(shadowOf(action.actionIntent).savedIntent.toUri(0).contains(running.id.toString()))
    }

    @Test
    fun `tapping the scan's notification opens the app on Clean`() {
        steps += Triple("scan", 300, 0)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        val notification = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last()
        assertOpensApp(NotificationTap.Clean, notification.contentIntent)
    }

    @Test
    fun `the notification shows the total once the phase knows it`() {
        steps += Triple("embedded_detectors", 3, 10)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("3 of 10", notificationText())
    }

    @Test
    fun `each phase of the pipeline has a title of its own`() {
        assertEquals(R.string.scan_phase_scan, Indexing.phaseTitle("scan"))
        assertEquals(R.string.scan_phase_metadata, Indexing.phaseTitle("metadata"))
        assertEquals(R.string.scan_phase_analysis, Indexing.phaseTitle("detectors"))
        assertEquals(R.string.scan_phase_classification, Indexing.phaseTitle("embedded_detectors"))
        assertEquals(R.string.scan_phase_groups, Indexing.phaseTitle("near_duplicate"))
    }

    @Test
    fun `each phase has its number out of five, and every group detector is the last`() {
        val steps = listOf("scan", "metadata", "detectors", "embedded_detectors", "near_duplicate")
        assertEquals(listOf(1, 2, 3, 4, 5), steps.map(Indexing::phaseNumber))
        assertEquals(5, Indexing.PHASES)
        assertEquals(5, Indexing.phaseNumber("burst"))
        assertEquals(5, Indexing.phaseNumber("exact_duplicate"))
    }

    @Test
    fun `a scan with no step yet is in the first phase`() {
        assertEquals(1, Indexing.phaseNumber(""))
        assertEquals(R.string.scan_phase_scan, Indexing.phaseTitle(""))
    }

    @Test
    fun `the notification title follows the phase, even right after the last update`() {
        steps += Triple("scan", 100, 0)
        steps += Triple("embedded_detectors", 1, 10)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("Phase 4 of 5 · " + app.getString(R.string.scan_phase_classification), notificationTitle())
    }

    @Test
    fun `the video scan numbers its own phases from 1`() {
        assertEquals(listOf(1, 1, 2, 3, 4), listOf("", "scan", VIDEO_METADATA_STEP, VIDEO_FRAMES_STEP, VIDEO_GROUPS_STEP).map { Indexing.phaseNumber(it, ScanKind.VIDEOS) })
        assertEquals(4, Indexing.phases(ScanKind.VIDEOS))
        assertEquals(R.string.scan_phase_video_scan, Indexing.phaseTitle("scan", ScanKind.VIDEOS))
        assertEquals(R.string.scan_phase_video_metadata, Indexing.phaseTitle(VIDEO_METADATA_STEP, ScanKind.VIDEOS))
        assertEquals(R.string.scan_phase_video_frames, Indexing.phaseTitle(VIDEO_FRAMES_STEP, ScanKind.VIDEOS))
        assertEquals(R.string.scan_phase_video_groups, Indexing.phaseTitle(VIDEO_GROUPS_STEP, ScanKind.VIDEOS))
    }

    @Test
    fun `the notification of Scan videos shows its own phases and says it is the video scan`() {
        steps += Triple("scan", 300, 0)
        Indexing.scanVideos(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("Phase 1 of 4 · Looking for videos", notificationTitle())
        assertEquals("Video scan", notificationSubText())
    }

    @Test
    fun `a pass that does both shows the video phases after the image ones, as the video scan`() {
        steps += Triple("near_duplicate", 1, 1)
        steps += Triple(VIDEO_METADATA_STEP, 1, 10)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("Phase 2 of 4 · Reading the videos", notificationTitle())
        assertEquals("Video scan", notificationSubText())
    }

    @Test
    fun `the video groups are the last phase of the video scan, even in a pass that does both`() {
        steps += Triple("near_duplicate", 1, 1)
        steps += Triple(VIDEO_GROUPS_STEP, 0, 1)
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }

        assertEquals("Phase 4 of 4 · Finding copies and takes", notificationTitle())
        assertEquals("Video scan", notificationSubText())
    }

    private fun waitForScan(done: CompletableDeferred<Unit>, expectedNextNight: ZonedDateTime = at(23, 2)) = runBlocking {
        withTimeout(10_000) {
            done.await()
            while (nightly().nextScheduleTimeMillis != millis(expectedNextNight)) yield()
        }
    }

    /** Has a widget show "All done", so a test can tell that a scan failing before its first step reaches it. */
    private fun placeWidget(app: AnteaterApp) {
        app.widgetFigures.isWidgetPlaced = { true }
        runBlocking { app.widgetFigures.refreshForFirstWidget() }
        assertTrue(app.widgetFigures.read()!!.byType.values.none { it.scanUnfinished })
    }

    @Test
    fun `a crashing scan records failure and pins the next night`() {
        val appInstance = app as AnteaterApp
        appInstance.lastScan.record(Stats(), finishedAt = 100)
        placeWidget(appInstance)
        assertFalse(appInstance.lastScan.failed)
        val done = CompletableDeferred<Unit>()

        workerFactory = { ctx, params ->
            object : IndexWorker(ctx, params) {
                override suspend fun scan(): Result {
                    try {
                        scans.incrementAndGet()
                        throw OutOfMemoryError("crash in scan")
                    } finally {
                        done.complete(Unit)
                    }
                }
            }
        }
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        waitForScan(done)

        assertEquals(1, scans.get())
        assertTrue(appInstance.lastScan.failed)
        assertTrue(appInstance.widgetFigures.read()!!.byType.values.all { it.scanUnfinished })
        assertEquals(listOf("java.lang.OutOfMemoryError"), appInstance.crashes.recent().filter { it.failedJob }.map { it.trace.lines().first() })
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
        assertFalse(IndexWorker.running.isLocked)
    }

    @Test
    fun `missing storage permission fails the scan, records failure and pins the next night`() {
        val appInstance = app as AnteaterApp
        appInstance.lastScan.record(Stats(), finishedAt = 100)
        placeWidget(appInstance)
        assertFalse(appInstance.lastScan.failed)
        val done = CompletableDeferred<Unit>()

        workerFactory = { ctx, params ->
            object : IndexWorker(ctx, params) {
                override fun hasStorageAccess() = false
                override suspend fun scan(): Result {
                    try {
                        return super.scan()
                    } finally {
                        done.complete(Unit)
                    }
                }
            }
        }
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        waitForScan(done)

        assertTrue(appInstance.lastScan.failed)
        assertTrue(appInstance.widgetFigures.read()!!.byType.values.all { it.scanUnfinished })
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
    }

    @Test
    fun `foreground service start refusal does not abort the scan and pins the next night`() {
        var completedScan = false
        var foregroundAttempted = false
        val done = CompletableDeferred<Unit>()
        workerFactory = { ctx, params ->
            object : IndexWorker(ctx, params) {
                override fun hasStorageAccess() = true
                override suspend fun setForegroundInfo(info: ForegroundInfo) {
                    foregroundAttempted = true
                    throw IllegalStateException("ForegroundServiceStartNotAllowedException")
                }
                override suspend fun purgeExpired(app: AnteaterApp) = ExpiredPurge.NONE
                override fun pipeline(app: AnteaterApp, embedder: PeCore) = Pipeline(app.index, detectors = emptyList(), groupDetectors = emptyList())
                override suspend fun scan(): Result {
                    try {
                        return super.scan()
                    } finally {
                        completedScan = true
                        done.complete(Unit)
                    }
                }
            }
        }
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        waitForScan(done)

        assertTrue(foregroundAttempted)
        assertTrue(completedScan)
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
        assertNull(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(IndexWorker.NOTIFICATION_ID))
    }

    @Test
    fun `purgeExpired failure is recorded in failures and scan continues to completion`() {
        val appInstance = app as AnteaterApp
        var completedScan = false
        val done = CompletableDeferred<Unit>()
        workerFactory = { ctx, params ->
            object : IndexWorker(ctx, params) {
                override fun hasStorageAccess() = true
                override suspend fun setForegroundInfo(info: ForegroundInfo) {}
                override suspend fun purgeExpired(app: AnteaterApp): ExpiredPurge = throw IllegalStateException("disk error during purge")
                override fun pipeline(app: AnteaterApp, embedder: PeCore) = Pipeline(app.index, detectors = emptyList(), groupDetectors = emptyList())
                override suspend fun scan(): Result {
                    try {
                        return super.scan()
                    } finally {
                        completedScan = true
                        done.complete(Unit)
                    }
                }
            }
        }
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        waitForScan(done)

        assertTrue(completedScan)
        assertEquals(millis(at(23, 2)), nightly().nextScheduleTimeMillis)
        assertTrue(appInstance.lastScan.failed)
        assertEquals(1, appInstance.lastScan.report?.failures?.get("trash"))
    }

    @Test
    fun `the scan forgets the rows of what the real trash purged, and keeps the row of an item it could not delete`() {
        val appInstance = app as AnteaterApp
        val volume = folder.newFolder("storage")
        val trash = AppTrash({ listOf(volume) }, retention = { Duration.ZERO })
        val purged = File(volume, "purged.jpg").apply { writeText("purged") }.toMediaRef()
        val stuck = File(volume, "stuck.jpg").apply { writeText("stuck") }.toMediaRef()
        runBlocking {
            listOf(purged, stuck).forEach {
                appInstance.index.record(it)
                appInstance.index.setReviewState(it.path, ReviewState.TRASHED)
            }
            trash.moveToTrash(listOf(purged, stuck))
        }
        val stuckFolder = runBlocking { trash.trashed() }.single { it.original == stuck }.file.parentFile!!
        assumeTrue("the folder is still deletable (running as root?)", stuckFolder.setWritable(false) && !stuckFolder.canWrite())
        val done = CompletableDeferred<Unit>()
        workerFactory = { ctx, params ->
            object : IndexWorker(ctx, params) {
                override fun hasStorageAccess() = true
                override suspend fun setForegroundInfo(info: ForegroundInfo) {}
                override suspend fun purgeExpired(app: AnteaterApp) = trash.purgeExpired()
                override fun pipeline(app: AnteaterApp, embedder: PeCore) = Pipeline(app.index, detectors = emptyList(), groupDetectors = emptyList())
                override suspend fun scan(): Result {
                    try {
                        return super.scan()
                    } finally {
                        done.complete(Unit)
                    }
                }
            }
        }
        try {
            Indexing.schedulePeriodic(app, now)
            startNightlyAt(at(22, 2, 30))
            waitForScan(done)
        } finally {
            stuckFolder.setWritable(true)
        }

        assertEquals(listOf(stuck), runBlocking { appInstance.index.images() })
    }

    /** A model that counts how often it is closed. */
    private class CountingRuntime : ModelRuntime {
        var closed = 0

        override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = emptyMap()

        override fun close() {
            closed++
        }
    }

    /** The real [IndexWorker.scan] with its outside calls replaced: they are counted and nothing touches the device. */
    private class CountingScan(context: Context, parameters: WorkerParameters, private val runtime: CountingRuntime, private val done: CompletableDeferred<Unit>, private val loadModel: Boolean, private val stopWith: GroupDetector? = null, private val fail: Boolean = false) : IndexWorker(context, parameters) {
        var foreground = 0
        var purged = 0
        var models = 0

        override fun hasStorageAccess() = true

        override suspend fun setForegroundInfo(info: ForegroundInfo) {
            foreground++
        }

        override suspend fun purgeExpired(app: AnteaterApp): ExpiredPurge {
            purged++
            return ExpiredPurge.NONE
        }

        override fun loadVision(): ModelRuntime {
            models++
            return runtime
        }

        override fun pipeline(app: AnteaterApp, embedder: PeCore): Pipeline {
            if (loadModel) {
                embedder.load()
                textRuntime.run(mapOf("x" to blank(32)))
                faceRuntime.run(mapOf("input" to blank(YuNet.INPUT_SIDE)))
                assertTrue(textRuntime.isOpen && faceRuntime.isOpen)
            }
            check(!fail) { "pipeline exploded" }
            return Pipeline(app.index, detectors = emptyList(), groupDetectors = listOfNotNull(stopWith), embedder = embedder)
        }

        private fun blank(side: Int) = Tensor(longArrayOf(1, 3, side.toLong(), side.toLong()), floatBuffer(3 * side * side))

        override suspend fun scan(): Result {
            try {
                return super.scan()
            } finally {
                done.complete(Unit)
            }
        }
    }

    /** Left open, the two hold hundreds of megabytes until the process ends (#699). */
    private fun assertDetectorModelsClosed() = assertFalse(textRuntime.isOpen || faceRuntime.isOpen)

    private fun schedule(hour: Int, kind: ScanKind = ScanKind.IMAGES, charging: Boolean = false) = Indexing.schedule(app, LocalTime.of(hour, 0), kind, charging, now)

    private fun scheduledScans() = WorkManager.getInstance(app).getWorkInfosByTag(Indexing.SCHEDULED_TAG).get().filterNot { it.state.isFinished }

    private fun scheduleNow() = runBlocking { withTimeout(10_000) { Indexing.scheduled(app).first() } }.singleOrNull()

    private fun schedulesNow() = runBlocking { withTimeout(10_000) { Indexing.scheduled(app).first() } }

    /** Lets the scheduled request start, as if its time had come and its constraints were met. */
    private fun startScheduled() {
        val id = scheduledScans().single().id
        WorkManagerTestInitHelper.getTestDriver(app)!!.apply {
            setAllConstraintsMet(id)
            setInitialDelayMet(id)
        }
    }

    @Test
    fun `a scan scheduled for a time still ahead today runs then, with a battery that is not low and no idle device`() {
        schedule(23)

        val info = scheduledScans().single()
        assertEquals(millis(at(21, 23)), info.nextScheduleTimeMillis)
        assertTrue(info.constraints.requiresBatteryNotLow())
        assertFalse(info.constraints.requiresCharging())
        assertFalse(info.constraints.requiresDeviceIdle())
        assertEquals(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false), scheduleNow())
    }

    @Test
    fun `a scan scheduled for a time already gone today runs tomorrow, and a new schedule of the same kind replaces the first`() {
        schedule(23, ScanKind.VIDEOS)
        schedule(9, ScanKind.VIDEOS, charging = true)

        val info = scheduledScans().single()
        assertEquals(millis(at(22, 9)), info.nextScheduleTimeMillis)
        assertTrue(info.constraints.requiresCharging())
        assertEquals(ScheduledScan(LocalTime.of(9, 0), ScanKind.VIDEOS, charging = true), scheduleNow())
    }

    @Test
    fun `a photo scan and a video scan can be scheduled at once, and cancelling one leaves the other`() {
        schedule(9, ScanKind.VIDEOS, charging = true)
        schedule(23)

        assertEquals(
            listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false), ScheduledScan(LocalTime.of(9, 0), ScanKind.VIDEOS, charging = true)),
            schedulesNow(),
        )

        Indexing.cancelSchedule(app, ScanKind.IMAGES)

        assertEquals(listOf(ScheduledScan(LocalTime.of(9, 0), ScanKind.VIDEOS, charging = true)), schedulesNow())
        assertEquals(1, scheduledScans().size)
    }

    @Test
    fun `a schedule made before there was one per kind shows, and the Cancel of its kind removes it`() {
        val legacy = OneTimeWorkRequestBuilder<IndexWorker>()
            .setInitialDelay(Duration.ofHours(1))
            .addTag(Indexing.TAG)
            .addTag(Indexing.SCHEDULED_TAG)
            .addTag("index-scheduled-at:07:30")
            .addTag(Indexing.VIDEO_TAG)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork("scan-scheduled", ExistingWorkPolicy.REPLACE, legacy).result.get()
        assertEquals(ScheduledScan(LocalTime.of(7, 30), ScanKind.VIDEOS, charging = false), scheduleNow())

        Indexing.cancelSchedule(app, ScanKind.IMAGES)
        assertEquals(1, scheduledScans().size)

        Indexing.cancelSchedule(app, ScanKind.VIDEOS)
        assertEquals(emptyList<WorkInfo>(), scheduledScans())
    }

    @Test
    fun `a new schedule replaces one of its kind made before there was one per kind`() {
        val legacy = OneTimeWorkRequestBuilder<IndexWorker>()
            .setInitialDelay(Duration.ofHours(1))
            .addTag(Indexing.TAG)
            .addTag(Indexing.SCHEDULED_TAG)
            .addTag("index-scheduled-at:07:30")
            .addTag(Indexing.VIDEO_TAG)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork("scan-scheduled", ExistingWorkPolicy.REPLACE, legacy).result.get()

        schedule(23, ScanKind.VIDEOS)

        assertEquals(listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.VIDEOS, charging = false)), schedulesNow())
        assertEquals(1, scheduledScans().size)
    }

    @Test
    fun `cancelling the schedule removes it`() {
        schedule(23)

        Indexing.cancelSchedule(app, ScanKind.IMAGES)

        assertEquals(emptyList<WorkInfo>(), scheduledScans())
        assertNull(scheduleNow())
    }

    @Test
    fun `a pending schedule is no scan, Scan now runs, and the app's stop leaves the schedule`() {
        schedule(23)
        assertNull(progressNow())

        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }
        assertEquals(1, scans.get())

        runBlocking { Indexing.stop(app) }

        runBlocking { withTimeout(10_000) { while (IndexWorker.running.isLocked) yield() } }
        assertEquals(WorkInfo.State.ENQUEUED, scheduledScans().single().state)
        assertEquals(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false), scheduleNow())
    }

    @Test
    fun `a scheduled Scan videos runs the video scan, counts as Scan videos, and the app's stop stops it`() {
        schedule(23, ScanKind.VIDEOS)

        startScheduled()

        assertEquals(1, scans.get())
        assertEquals(ScanProgress("detectors", 1, 2, kind = ScanKind.VIDEOS), progressNow())
        assertTrue((app as AnteaterApp).videoScans.ran)
        assertNull(scheduleNow())

        runBlocking { Indexing.stop(app) }

        runBlocking { withTimeout(10_000) { while (IndexWorker.running.isLocked) yield() } }
        assertEquals(emptyList<WorkInfo>(), scheduledScans())
    }

    @Test
    fun `while a scheduled scan runs, the next one of its kind can be scheduled and cancelled without stopping it`() {
        schedule(23)
        val running = scheduledScans().single().id
        startScheduled()
        assertEquals(1, scans.get())

        schedule(9)

        assertEquals(ScheduledScan(LocalTime.of(9, 0), ScanKind.IMAGES, charging = false), scheduleNow())
        assertEquals(WorkInfo.State.RUNNING, WorkManager.getInstance(app).getWorkInfoById(running).get()!!.state)

        Indexing.cancelSchedule(app, ScanKind.IMAGES)

        assertNull(scheduleNow())
        assertEquals(WorkInfo.State.RUNNING, WorkManager.getInstance(app).getWorkInfoById(running).get()!!.state)
    }

    @Test
    fun `a scheduled scan waits for a scan that holds the lock, and then scans`() {
        schedule(23)
        runBlocking { IndexWorker.running.lock() }
        startScheduled()
        Thread.sleep(300)
        assertEquals(0, scans.get())

        IndexWorker.running.unlock()

        runBlocking { withTimeout(10_000) { while (scans.get() == 0) yield() } }
    }

    @Test
    fun `a scheduled scan that fires while another scan runs does not hide its progress, and scans after it`() {
        Indexing.scanNow(app)
        runBlocking { withTimeout(10_000) { Indexing.progress(app).filterNotNull().first() } }
        schedule(23, ScanKind.VIDEOS)

        startScheduled()

        // The scheduled request is RUNNING too, waiting for the lock with nothing reported.
        assertEquals(WorkInfo.State.RUNNING, WorkManager.getInstance(app).getWorkInfoById(scheduledScans().single().id).get()!!.state)
        assertEquals(1, scans.get())
        assertEquals(ScanProgress("detectors", 1, 2, kind = ScanKind.IMAGES), progressNow())

        gate.complete(Unit)

        runBlocking { withTimeout(10_000) { while (scans.get() < 2) yield() } }
    }

    @Test
    fun `the next time today is read on the later offset when a clock change repeats the hour`() {
        val rome = ZoneId.of("Europe/Rome")
        // 2026-10-25 02:50 +02:00 and 02:50 +01:00 are the same wall time, and the first 02:30 is behind the first 02:50.
        val first = ZonedDateTime.of(2026, 10, 25, 2, 50, 0, 0, rome)
        assertEquals(ZoneOffset.ofHours(2), first.offset)

        val next = Indexing.nextAt(first, LocalTime.of(2, 55))
        assertEquals(first.plusMinutes(5), next)

        val behind = Indexing.nextAt(first, LocalTime.of(2, 30))
        assertEquals(ZoneOffset.ofHours(1), behind.offset)
        assertEquals(first.plusMinutes(40), behind)
    }

    private fun runCountingScan(loadModel: Boolean, stopWith: GroupDetector? = null, fail: Boolean = false): Pair<CountingScan, CountingRuntime> {
        val runtime = CountingRuntime()
        val done = CompletableDeferred<Unit>()
        lateinit var worker: CountingScan
        workerFactory = { ctx, params -> CountingScan(ctx, params, runtime, done, loadModel, stopWith, fail).also { worker = it } }
        Indexing.schedulePeriodic(app, now)
        startNightlyAt(at(22, 2, 30))
        waitForScan(done)
        return worker to runtime
    }

    @Test
    fun `the real scan goes foreground, purges the trash and closes the models it loaded`() {
        val (worker, runtime) = runCountingScan(loadModel = true)

        assertEquals(1, worker.foreground)
        assertEquals(1, worker.purged)
        assertEquals(1, worker.models)
        assertEquals(1, runtime.closed)
        assertDetectorModelsClosed()
        assertFalse(IndexWorker.running.isLocked)
        assertEquals(1, preparing().size)
    }

    @Test
    fun `the real scan loads no model when it has nothing to embed`() {
        val (worker, runtime) = runCountingScan(loadModel = false)

        assertEquals(1, worker.purged)
        assertEquals(0, worker.models)
        assertEquals(0, runtime.closed)
    }

    @Test
    fun `the real scan closes the models when the pipeline throws`() {
        val (_, runtime) = runCountingScan(loadModel = true, fail = true)

        assertEquals(1, runtime.closed)
        assertDetectorModelsClosed()
        assertFalse(IndexWorker.running.isLocked)
        assertEquals(0, preparing().size)
    }

    @Test
    fun `the real scan closes the models when it is stopped`() {
        // The device has no images here, so the group detector runs on an empty list and stops the scan.
        val stop = object : GroupDetector {
            override val id = "stop"
            override val version = 1

            override suspend fun analyze(images: List<MediaRef>, context: AnalysisContext): Map<MediaRef, List<Signal>> = throw CancellationException("stopped")
        }

        val (_, runtime) = runCountingScan(loadModel = true, stopWith = stop)

        assertEquals(1, runtime.closed)
        assertDetectorModelsClosed()
        assertFalse(IndexWorker.running.isLocked)
        assertEquals(0, preparing().size)
    }
}
