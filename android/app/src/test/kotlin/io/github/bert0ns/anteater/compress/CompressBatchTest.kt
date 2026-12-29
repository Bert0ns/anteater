package io.github.bert0ns.anteater.compress

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.NotificationTap
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.assertOpensApp
import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.metadata.readMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pipeline.FakeScan
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScheduledScan
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.FreedKind
import io.github.bert0ns.anteater.trash.SpaceFreed
import io.github.bert0ns.anteater.trash.bytesByKind
import io.github.bert0ns.anteater.trash.copyFileFor
import io.github.bert0ns.anteater.trash.totalBytes
import io.github.bert0ns.anteater.ui.HeatLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalTime
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CompressBatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val volume by lazy { folder.newFolder("storage") }
    private val camera by lazy { File(volume, "DCIM/Camera").apply { mkdirs() } }
    private var index = memoryIndex()
    private var flagged = emptySet<String>()
    private val history by lazy { SpaceFreed.forDevice(app) }
    private val trash by lazy { AppTrash({ listOf(volume) }, favorites = { it intersect flagged }, freed = history::add) }

    /** What the worker asked the activity to mark again, and the callback that tells the batch the answer. */
    private val asked: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    @Volatile
    private var answer: (Int) -> Unit = {}

    @Volatile
    private var wanted: () -> Boolean = { true }
    private val scans = AtomicInteger()
    private val scanGate = CompletableDeferred<Unit>()

    /** The gates the tests made: teardown opens them, so a test that fails before it opens one does not leave a worker blocked. */
    private val gates: MutableList<CompletableDeferred<Unit>> = Collections.synchronizedList(mutableListOf())

    private fun gate() = CompletableDeferred<Unit>().also { gates += it }

    /** The paths the worker started compressing, in order. */
    private val started: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Runs as a photo starts, before the compressor. Like the compressor, a cancel does not stop it. */
    private var onPhoto: suspend (MediaRef) -> Unit = {}

    @Volatile
    private var heat: HeatLevel? = null

    private val foregrounds: MutableList<ForegroundInfo> = Collections.synchronizedList(mutableListOf())

    /** Runs as a worker starts, before it takes its request. */
    private var onWork: suspend (UUID) -> Unit = {}

    /** Runs as a worker asks for the foreground, before it waits for the scan's lock. */
    private var onForeground: suspend () -> Unit = {}

    /** The workers whose doWork returned or threw. */
    private val ended: MutableList<UUID> = Collections.synchronizedList(mutableListOf())

    private val codec = FakeVideoCodec()

    /** The job of the worker compressing a video, for a test that waits for its cancel. */
    @Volatile
    private var videoJob: Job? = null

    private inner class TestCompress(context: Context, parameters: WorkerParameters) : CompressWorker(context, parameters) {
        override val index get() = this@CompressBatchTest.index
        override val trash get() = this@CompressBatchTest.trash
        override val coolDownMs = 10L

        override fun heat() = this@CompressBatchTest.heat

        override fun askFavorites(result: BatchResult) {
            answer = { lost -> CompressBatch.favoritesLost(result, lost) }
            wanted = { CompressBatch.isFinished(result) }
            // Last: a test waits for this, then calls the two above.
            asked += result.favorites
        }

        override suspend fun doWork(): Result {
            onWork(id)
            try {
                return super.doWork()
            } finally {
                ended += id
            }
        }

        override suspend fun setForegroundInfo(info: ForegroundInfo) {
            onForeground()
            foregrounds += info
        }

        // Another dispatcher, as the real compressor's: coming back from it is where a cancel can throw the outcome away.
        override suspend fun compress(image: MediaRef, level: CompressionLevel): Compression = withContext(Dispatchers.IO + NonCancellable) {
            started += image.path
            onPhoto(image)
            // Robolectric's ActivityManager reports no free memory.
            Compressor(trash, index, { Long.MAX_VALUE }).compress(image, level)
        }

        override suspend fun compressVideo(video: MediaRef, resolution: ResolutionCap, frameRate: FrameRateCap, onSwap: (VideoCompression) -> Unit): VideoCompression {
            started += video.path
            videoJob = currentCoroutineContext()[Job]
            return VideoCompressor(trash, index, codec) { Long.MAX_VALUE }.compress(video, resolution, frameRate, onSwap)
        }
    }

    @Before
    fun setUp() {
        CompressBatch.reset()
        val configuration = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker = when (workerClassName) {
                    CompressWorker::class.java.name -> TestCompress(appContext, workerParameters)
                    CompressAlarm::class.java.name -> CompressAlarm(appContext, workerParameters)
                    else -> FakeScan(appContext, workerParameters, scans, scanGate)
                }
            })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, configuration)
    }

    /** Work left running would keep the process-wide lock for the next test. */
    @After
    fun tearDown() {
        scanGate.complete(Unit)
        synchronized(gates) { gates.forEach { it.complete(Unit) } }
        heat = null
        // A test that failed with a job still enqueued or waiting for its cancel would otherwise hold teardown until the hang guard.
        WorkManager.getInstance(app).cancelAllWork()
        waitFor { !running() }
        CompressBatch.reset()
    }

    private fun works() = WorkManager.getInstance(app).run { getWorkInfosForUniqueWork(CompressBatch.WORK).get() + getWorkInfosByTag(Indexing.TAG).get() }

    /** The jobs of the queue, the wake-ups of its scheduled batches left out. */
    private fun jobs() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(CompressBatch.WORK).get()

    private fun running() = works().any { !it.state.isFinished }

    private fun scanEnded() = waitFor { WorkManager.getInstance(app).getWorkInfosByTag(Indexing.TAG).get().all { it.state.isFinished } }

    private fun photo(name: String, quality: Int = 100): MediaRef {
        val image = File(camera, name).apply { writeBytes(encodedJpeg(800, 600, quality)) }.toMediaRef()
        runBlocking { index.record(image) }
        return image
    }

    private fun video(name: String, folder: File = camera, bytes: ByteArray = mp4()): MediaRef {
        val video = File(folder, name).apply { writeBytes(bytes) }.toMediaRef(MediaType.VIDEO)
        runBlocking { index.record(video) }
        return video
    }

    private fun start(vararg images: MediaRef) = assertTrue(CompressBatch.start(app, images.map { it.path }, BatchKind.Photos(CompressionLevel.HIGH)))

    private fun startVideos(vararg videos: MediaRef) = assertTrue(CompressBatch.start(app, videos.map { it.path }, BatchKind.Videos(ResolutionCap.P1080, FrameRateCap.FPS_30)))

    private fun assertNoCopies(folder: File = camera) = assertEquals(emptyList<String>(), folder.list()!!.filter { it.startsWith(".pending-") })

    /** The state of the last batch asked for, once it matches [predicate]: most tests run one batch at a time. */
    private fun state(predicate: (BatchState) -> Boolean): BatchState = runBlocking { withTimeout(HANG_MS) { CompressBatch.state.first { it.lastOrNull()?.state?.let(predicate) == true } } }.last().state

    /** The state of the last batch asked for, or null when there is none. */
    private fun current(): BatchState? = CompressBatch.state.value.lastOrNull()?.state

    /** The id of the last batch asked for. */
    private fun id() = CompressBatch.state.value.last().id

    /** The last request saved, or null. */
    private fun saved() = CompressBatch.saved(app).lastOrNull()

    /** Saves [request] as a killed process would have left it. */
    private fun leave(request: CompressBatch.Request) = CompressBatch.leave(app, listOf(request))

    private fun finished() = (state { it is BatchState.Finished } as BatchState.Finished).result

    /** Polls [condition] without spinning the CPU the worker needs. */
    private fun waitFor(condition: () -> Boolean) = runBlocking { withTimeout(HANG_MS) { while (!condition()) delay(POLL_MS) } }

    /** The title and text of the batch's notification, once its title is [title]: the worker posts it after the state. */
    private fun notification(title: String): String? {
        val manager = shadowOf(app.getSystemService(NotificationManager::class.java))
        waitFor { manager.getNotification(CompressWorker.NOTIFICATION_ID)?.extras?.getString("android.title") == title }
        return manager.getNotification(CompressWorker.NOTIFICATION_ID).extras.getString("android.text")
    }

    @Test
    fun `the result counts the photos compressed, those refused and why, and the real saving`() {
        val small = photo("a.jpg")
        val notSmaller = photo("b.jpg", quality = 40)
        val notIndexed = File(camera, "c.jpg").apply { writeBytes(encodedJpeg(800, 600, 100)) }.toMediaRef()

        start(small, notSmaller, notIndexed)
        val result = finished()

        assertEquals(listOf(small.path, notSmaller.path), started)
        assertEquals(3, result.total)
        assertEquals(1, result.compressed)
        assertEquals(mapOf(Refusal.NOT_SMALLER to 1, Refusal.FAILED to 1), result.refused)
        assertEquals(small.size - File(small.path).length(), result.savedBytes)
        assertEquals(listOf(small), result.originals)
        assertEquals(0, result.notReached)
        assertEquals(listOf(small), runBlocking { trash.trashed() }.map { it.original })
    }

    @Test
    fun `the compressed photos that were favourites are asked for once, after the batch, and no others`() {
        val heart = photo("heart.jpg")
        val plain = photo("plain.jpg")
        val notSmaller = photo("low.jpg", quality = 40)
        flagged = setOf(heart.path, notSmaller.path)

        start(heart, plain, notSmaller)
        val result = finished()

        assertEquals(listOf(heart.path), result.favorites)
        waitFor { asked.isNotEmpty() }
        assertEquals(listOf(listOf(heart.path)), asked)
        assertEquals(0, (current() as BatchState.Finished).favoritesLost)
    }

    @Test
    fun `a batch without a favourite asks for nothing`() {
        start(photo("a.jpg"))

        assertEquals(emptyList<String>(), finished().favorites)
        waitFor { !running() }
        assertEquals(emptyList<List<String>>(), asked)
    }

    @Test
    fun `a declined request is on the finished batch, and undo still ends it`() {
        val heart = photo("heart.jpg")
        flagged = setOf(heart.path)
        start(heart)
        val result = finished()
        waitFor { asked.isNotEmpty() }

        answer(1)

        assertEquals(BatchState.Finished(result, favoritesLost = 1), current())
        runBlocking { CompressBatch.undo(Review(index, trash), result) }
        assertNull(current())
    }

    /** Counts the changes a widget on the launcher is told of, with the index and the trash of the app behind the batches. */
    private fun placeWidget(): AtomicInteger {
        val anteater = app as AnteaterApp
        val card = StorageVolumeBuilder("card", volume, "card", Process.myUserHandle(), Environment.MEDIA_MOUNTED).build()
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(card)
        index = anteater.index
        anteater.widgetFigures.isWidgetPlaced = { true }
        return AtomicInteger().also { changes -> anteater.widgetFigures.onFiguresChanged = { changes.incrementAndGet() } }
    }

    private fun widgetBytes(type: MediaType) = (app as AnteaterApp).widgetFigures.read()!!.byType.getValue(type).freeableBytes

    private fun flag(ref: MediaRef) = runBlocking { index.setSignals(ref.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f))) }

    @Test
    fun `a batch refreshes the widgets once when it ends, and its undo refreshes them again`() {
        val changes = placeWidget()
        val photos = listOf(photo("a.jpg"), photo("b.jpg")).onEach(::flag)
        runBlocking { (app as AnteaterApp).widgetFigures.refreshForFirstWidget() }
        val before = photos.sumOf { it.size }
        assertEquals(before, widgetBytes(MediaType.IMAGE))

        start(*photos.toTypedArray())
        val result = finished()
        waitFor { !running() }
        assertEquals(2, result.compressed)
        assertEquals(2, changes.get())
        assertEquals(0L, widgetBytes(MediaType.IMAGE))

        // The next scan flags the copies. Their undo changes the files again, which clears the flags until another scan.
        photos.forEach(::flag)
        runBlocking { (app as AnteaterApp).widgetFigures.refreshForFirstWidget() }
        assertEquals(before - result.savedBytes, widgetBytes(MediaType.IMAGE))
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(app, result) })
        waitFor { changes.get() == 4 }
        assertEquals(0L, widgetBytes(MediaType.IMAGE))
    }

    @Test
    fun `a batch paused after a file refreshes the widgets`() {
        val changes = placeWidget()
        val photos = listOf(photo("a.jpg"), photo("b.jpg")).onEach(::flag)
        runBlocking { (app as AnteaterApp).widgetFigures.refreshForFirstWidget() }
        onPhoto = { CompressBatch.pause(app, id()) }

        start(*photos.toTypedArray())
        paused()
        waitFor { changes.get() == 2 }

        assertEquals(1, started.size)
        assertTrue(widgetBytes(MediaType.IMAGE) < photos.sumOf { it.size })
    }

    @Test
    fun `a second undo of a batch restores nothing and reports nothing as stayed`() {
        start(photo("a.jpg"))
        val result = finished()
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })

        // The other page's button, tapped while the first undo waited for a scan.
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
    }

    @Test
    fun `a file compressed again after an undo can be undone again, though its batch reads like the first`() {
        val image = photo("a.jpg")
        val bytes = File(image.path).readBytes()
        start(image)
        val first = finished()
        runBlocking { CompressBatch.undo(Review(index, trash), first) }
        runBlocking { index.record(image) }
        start(image)

        runBlocking { CompressBatch.undo(Review(index, trash), finished()) }

        assertArrayEquals(bytes, File(image.path).readBytes())
        assertNull(current())
    }

    @Test
    fun `a request for a batch the user undid is no longer wanted`() {
        val heart = photo("heart.jpg")
        flagged = setOf(heart.path)
        start(heart)
        val result = finished()
        waitFor { asked.isNotEmpty() }
        assertTrue(wanted())

        runBlocking { CompressBatch.undo(Review(index, trash), result) }

        assertFalse(wanted())
    }

    @Test
    fun `an answer for a batch that is gone changes nothing`() {
        val heart = photo("heart.jpg")
        flagged = setOf(heart.path)
        start(heart)
        waitFor { asked.isNotEmpty() }
        val late = answer
        runBlocking { CompressBatch.undo(Review(index, trash), finished()) }

        late(1)

        assertNull(current())
    }

    @Test
    fun `a second batch waits its turn behind the one that runs, and the same job runs it after`() {
        val gate = gate()
        onPhoto = { if (started.size == 1) gate.await() }
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        start(first)
        waitFor { started.isNotEmpty() }

        start(second)
        assertFalse(CompressBatch.start(app, listOf(first.path, second.path), BatchKind.Photos(CompressionLevel.SMALLEST)))
        assertEquals(listOf(BatchState.Running(0, 1, 0), BatchState.Queued(0, 1, 0)), CompressBatch.state.value.map { it.state })
        assertTrue(CompressBatch.busy(app))

        gate.complete(Unit)
        waitFor { CompressBatch.state.value.all { it.state is BatchState.Finished } }
        assertEquals(listOf(first.path, second.path), started)
        waitFor { !running() }
        assertFalse(IndexWorker.running.isLocked)
    }

    @Test
    fun `pausing a batch that waits its turn keeps it out of the job, and the one before it goes on`() {
        val gate = gate()
        onPhoto = { if (started.size == 1) gate.await() }
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        val third = photo("c.jpg")
        start(first)
        waitFor { started.isNotEmpty() }
        start(second)
        start(third)
        val waiting = CompressBatch.state.value[1].id

        CompressBatch.pause(app, waiting)
        gate.complete(Unit)

        waitFor { CompressBatch.state.value.count { it.state is BatchState.Finished } == 2 }
        assertEquals(listOf(first.path, third.path), started)
        assertEquals(BatchState.Paused(0, 1, 0), CompressBatch.state.value[1].state)
        waitFor { !running() }

        CompressBatch.resume(app, waiting)
        waitFor { CompressBatch.state.value.all { it.state is BatchState.Finished } }
        assertEquals(listOf(first.path, third.path, second.path), started)
    }

    @Test
    fun `pausing the batch that runs lets the job go on with the next one`() {
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        onPhoto = {
            if (started.size == 1) {
                inFirst.complete(Unit)
                gate.await()
            }
        }
        val first = listOf(photo("a.jpg"), photo("b.jpg"))
        val second = photo("c.jpg")
        start(*first.toTypedArray())
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }
        start(second)
        val running = CompressBatch.state.value[0].id

        CompressBatch.pause(app, running)
        gate.complete(Unit)

        waitFor { CompressBatch.state.value[1].state is BatchState.Finished }
        assertEquals(BatchState.Paused(1, 2, first[0].size - File(first[0].path).length()), CompressBatch.state.value[0].state)
        assertEquals(listOf(first[0].path, second.path), started)
    }

    @Test
    fun `a pause from the notification pauses every batch the job would run`() {
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        onPhoto = {
            if (started.size == 1) {
                inFirst.complete(Unit)
                gate.await()
            }
        }
        start(photo("a.jpg"), photo("b.jpg"))
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }
        start(photo("c.jpg"))

        // The notification's Pause is WorkManager's cancel of the job.
        WorkManager.getInstance(app).cancelUniqueWork(CompressBatch.WORK)
        gate.complete(Unit)

        waitFor { CompressBatch.state.value.all { it.state is BatchState.Paused } }
        waitFor { !running() }
        assertEquals(1, started.size)
    }

    @Test
    fun `a batch of videos can wait behind a batch of photos`() {
        val gate = gate()
        onPhoto = { gate.await() }
        start(photo("a.jpg"))
        waitFor { started.isNotEmpty() }
        startVideos(video("v.mp4"))

        assertEquals(listOf(MediaType.IMAGE, MediaType.VIDEO), CompressBatch.state.value.map { it.mediaType })
        gate.complete(Unit)
        waitFor { CompressBatch.state.value.all { it.state is BatchState.Finished } }
        assertEquals(2, started.size)
    }

    @Test
    fun `a request saved before the queue becomes its first batch`() {
        val image = photo("a.jpg")
        val legacy = JSONObject()
            .put("level", "HIGH")
            .put("left", JSONArray(listOf(image.path)))
            .put("total", 1)
            .put("compressed", 0)
            .put("refused", JSONObject())
            .put("saved_bytes", 0)
            .put("originals", JSONArray())
            .put("favorites", JSONArray())
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("compress_batch", legacy.toString()).commit()

        CompressBatch.restore(app)

        assertEquals(BatchState.Paused(0, 1, 0), paused())
        assertEquals(1L, id())
        CompressBatch.resume(app, id())
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `a scheduled request saved before the queue keeps its time, with a wake-up in place of its delayed job`() {
        val image = photo("a.jpg")
        val legacy = JSONObject()
            .put("level", "HIGH")
            .put("left", JSONArray(listOf(image.path)))
            .put("total", 1)
            .put("compressed", 0)
            .put("refused", JSONObject())
            .put("saved_bytes", 0)
            .put("originals", JSONArray())
            .put("favorites", JSONArray())
            .put("schedule_at", "23:00")
            .put("schedule_charging", true)
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("compress_batch", legacy.toString()).commit()
        val old = OneTimeWorkRequestBuilder<CompressWorker>().setInitialDelay(java.time.Duration.ofHours(5)).addTag(CompressBatch.WORK).build()
        WorkManager.getInstance(app).enqueueUniqueWork(CompressBatch.WORK, ExistingWorkPolicy.REPLACE, old)

        CompressBatch.restore(app)

        assertEquals(BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 1, savedBytes = 0), state { it is BatchState.Scheduled })
        assertEquals(WorkInfo.State.CANCELLED, WorkManager.getInstance(app).getWorkInfoById(old.id).get()!!.state)
        comeRound(job().id)
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `a batch asked for during a scan waits for it, and runs when it ends`() {
        val image = photo("a.jpg")
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }

        start(image)
        state { it is BatchState.WaitingForScan }

        assertEquals(BatchState.WaitingForScan(1), current())
        val waiting = app.getString(R.string.compress_waiting)
        notification(waiting)
        assertEquals(waiting, foregrounds.single().notification.extras.getString("android.title"))
        assertEquals(emptyList<String>(), started)
        assertEquals(image, File(image.path).toMediaRef())
        scanGate.complete(Unit)
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `a scan asked for while a batch runs does not start, and one asked for after it does`() {
        val gate = gate()
        onPhoto = { gate.await() }
        start(photo("a.jpg"))
        waitFor { started.isNotEmpty() }

        Indexing.scanNow(app)
        scanEnded()

        assertEquals(0, scans.get())
        gate.complete(Unit)
        assertEquals(1, finished().compressed)
        waitFor { !running() }
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
    }

    @Test
    fun `a scheduled scan that a batch would put back gives way to a newer schedule of its kind`() {
        val work = WorkManager.getInstance(app)
        runBlocking { IndexWorker.running.lock() }
        Indexing.schedule(app, LocalTime.of(23, 0), ScanKind.VIDEOS, charging = false)
        val first = work.getWorkInfosByTag(Indexing.SCHEDULED_TAG).get().single().id
        WorkManagerTestInitHelper.getTestDriver(app)!!.apply {
            setAllConstraintsMet(first)
            setInitialDelayMet(first)
        }
        waitFor { work.getWorkInfoById(first).get()!!.state == WorkInfo.State.RUNNING }
        Indexing.schedule(app, LocalTime.of(9, 0), ScanKind.VIDEOS, charging = false)
        start(photo("a.jpg"))

        IndexWorker.running.unlock()

        waitFor { work.getWorkInfoById(first).get()!!.state != WorkInfo.State.RUNNING }
        assertEquals(WorkInfo.State.SUCCEEDED, work.getWorkInfoById(first).get()!!.state)
        assertEquals(0, scans.get())
        val left = work.getWorkInfosByTag(Indexing.SCHEDULED_TAG).get().filterNot { it.state.isFinished }
        assertTrue("index-scheduled-at:09:00" in left.single().tags)
    }

    @Test
    fun `a scheduled scan that comes while a batch runs is put back for later, not dropped`() {
        val gate = gate()
        onPhoto = { gate.await() }
        start(photo("a.jpg"))
        waitFor { started.isNotEmpty() }
        Indexing.schedule(app, LocalTime.of(23, 0), ScanKind.IMAGES, charging = false)
        val request = WorkManager.getInstance(app).getWorkInfosByTag(Indexing.SCHEDULED_TAG).get().single().id

        WorkManagerTestInitHelper.getTestDriver(app)!!.apply {
            setAllConstraintsMet(request)
            setInitialDelayMet(request)
        }

        val info = WorkManager.getInstance(app).getWorkInfoById(request).get()!!
        assertEquals(0, scans.get())
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(1, info.runAttemptCount)
        assertEquals(listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false)), runBlocking { withTimeout(HANG_MS) { Indexing.scheduled(app).first() } })
        assertFalse((app as AnteaterApp).lastScan.failed)
        gate.complete(Unit)
        assertEquals(1, finished().compressed)
        WorkManager.getInstance(app).cancelWorkById(request)
    }

    @Test
    fun `when a batch and a scan are asked for at once, the batch goes first`() {
        // Held, so the batch cannot end before the scan worker has run: a scan asked for after the batch does start.
        val gate = gate()
        onPhoto = { gate.await() }

        start(photo("a.jpg"))
        Indexing.scanNow(app)
        scanEnded()

        assertEquals(0, scans.get())
        gate.complete(Unit)
        assertEquals(1, finished().compressed)
        waitFor { !running() }
        assertFalse(IndexWorker.running.isLocked)
    }

    private fun paused() = state { it is BatchState.Paused } as BatchState.Paused

    @Test
    fun `pausing stops after the current photo, keeps the rest, and resume goes on with the photos left`() {
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        onPhoto = {
            if (started.size == 1) {
                inFirst.complete(Unit)
                gate.await()
            }
        }
        val first = photo("a.jpg")
        val others = listOf(photo("b.jpg"), photo("c.jpg"))
        start(first, *others.toTypedArray())
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }

        CompressBatch.pause(app, id())
        gate.complete(Unit)

        val paused = paused()
        assertEquals(BatchState.Paused(1, 3, first.size - File(first.path).length()), paused)
        assertEquals(listOf(first.path), started)
        others.forEach { assertEquals(it, File(it.path).toMediaRef()) }
        assertEquals(others.map { it.path }, saved()!!.left)
        waitFor { !running() }
        assertFalse(IndexWorker.running.isLocked)

        CompressBatch.resume(app, id())
        val result = finished()

        assertEquals(listOf(first.path) + others.map { it.path }, started)
        assertEquals(3, result.total)
        assertEquals(3, result.compressed)
        assertEquals(listOf(first) + others, result.originals)
        waitFor { !running() }
        assertEquals(null, saved())
    }

    @Test
    fun `pausing a batch that waits for a scan pauses it, and compresses nothing`() {
        val image = photo("a.jpg")
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        start(image)

        CompressBatch.pause(app, id())

        assertEquals(BatchState.Paused(0, 1, 0), paused())
        scanGate.complete(Unit)
        scanEnded()
        waitFor { !running() }
        assertEquals(BatchState.Paused(0, 1, 0), current())
        assertEquals(emptyList<String>(), started)
        assertEquals(image, File(image.path).toMediaRef())
        assertEquals(listOf(image.path), saved()!!.left)
    }

    @Test
    fun `pausing the only batch ends the job that waits for a scan, and a resume right after still runs it once`() {
        val image = photo("a.jpg")
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        start(image)
        state { it is BatchState.WaitingForScan }
        val waitingJob = jobs().single().id

        CompressBatch.pause(app, id())
        paused()
        CompressBatch.resume(app, id())
        waitFor { waitingJob in ended }

        assertTrue(CompressBatch.busy(app))
        scanGate.complete(Unit)
        assertEquals(1, finished().compressed)
        assertEquals(listOf(image.path), started)
    }

    @Test
    fun `pausing the batch that runs leaves the job running for a batch asked for after it`() {
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        onPhoto = {
            if (started.size == 1) {
                inFirst.complete(Unit)
                gate.await()
            }
        }
        start(photo("a.jpg"), photo("b.jpg"))
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }
        val job = jobs().single { it.state == WorkInfo.State.RUNNING }.id

        CompressBatch.pause(app, id())
        start(photo("c.jpg"))
        gate.complete(Unit)

        waitFor { CompressBatch.state.value[1].state is BatchState.Finished }
        assertTrue(CompressBatch.state.value[0].state is BatchState.Paused)
        waitFor { !running() }
        assertEquals(WorkInfo.State.SUCCEEDED, WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state)
    }

    @Test
    fun `a job that fails ends the batch it was on, and a new job runs the one after it`() {
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        onPhoto = {
            if (started.size == 1) {
                inFirst.complete(Unit)
                gate.await()
                throw IOException("disk")
            }
        }
        start(first)
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }
        start(second)

        gate.complete(Unit)

        waitFor { CompressBatch.state.value.all { it.state is BatchState.Finished } }
        assertEquals(1, ((CompressBatch.state.value[0].state) as BatchState.Finished).result.notReached)
        assertEquals(1, ((CompressBatch.state.value[1].state) as BatchState.Finished).result.compressed)
        waitFor { !running() }
        assertTrue(jobs().none { it.state == WorkInfo.State.FAILED })
        assertEquals(listOf("java.io.IOException"), (app as AnteaterApp).crashes.recent().filter { it.failedJob }.map { it.trace.lines().first() })
    }

    @Test
    fun `a resume before WorkManager answers the app start's query keeps the batch running`() {
        val image = photo("a.jpg")
        leave(CompressBatch.Request(1, BatchKind.Photos(CompressionLevel.HIGH), listOf(image.path), BatchResult(2, 1, emptyMap(), 500, emptyList())))
        val answers = mutableListOf<Runnable>()
        val gate = gate()
        onWork = { gate.await() }
        CompressBatch.restore(app) { answers += it }
        CompressBatch.pause(app, id())
        paused()

        try {
            CompressBatch.resume(app, id())
            answers.forEach(Runnable::run)

            assertEquals(BatchState.Running(1, 2, 500), current())
            assertTrue(CompressBatch.busy(app))
        } finally {
            gate.complete(Unit)
        }
        assertEquals(2, finished().compressed)
    }

    @Test
    fun `a paused batch lets a scan run, and refuses a new batch until it ends`() {
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        onPhoto = { CompressBatch.pause(app, id()) }
        start(first, second)
        paused()
        waitFor { !running() }

        assertFalse(CompressBatch.busy(app))
        assertFalse(CompressBatch.start(app, listOf(second.path), BatchKind.Photos(CompressionLevel.SMALLEST)))
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        scanGate.complete(Unit)
        scanEnded()
        assertTrue(current() is BatchState.Paused)

        CompressBatch.end(app, id())
        val result = finished()
        assertEquals(1, result.compressed)
        assertEquals(1, result.notReached)
        assertEquals(listOf(first), result.originals)
        assertEquals(null, saved())
        onPhoto = {}
        assertTrue(CompressBatch.start(app, listOf(second.path), BatchKind.Photos(CompressionLevel.SMALLEST)))
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `ending a batch paused across two runs shows the files of both, and undo restores every original`() {
        val images = listOf(photo("a.jpg"), photo("b.jpg"), photo("c.jpg"))
        val bytes = images.map { File(it.path).readBytes() }
        onPhoto = { if (started.size == 1 || started.size == 2) CompressBatch.pause(app, id()) }
        start(*images.toTypedArray())
        assertEquals(1, paused().done)
        waitFor { !running() }
        CompressBatch.resume(app, id())
        waitFor { current().let { it is BatchState.Paused && it.done == 2 } }
        waitFor { !running() }

        CompressBatch.end(app, id())
        val result = finished()

        assertEquals(2, result.compressed)
        assertEquals(1, result.notReached)
        assertEquals(images.take(2), result.originals)
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
        images.zip(bytes).forEach { (image, original) -> assertArrayEquals(original, File(image.path).readBytes()) }
    }

    @Test
    fun `at app start a request with no job is a paused batch, which does not run and does not hold off a scan`() {
        val image = photo("a.jpg")
        leave(CompressBatch.Request(1, BatchKind.Photos(CompressionLevel.HIGH), listOf(image.path), BatchResult(2, 1, emptyMap(), 500, emptyList())))

        CompressBatch.restore(app)

        assertEquals(BatchState.Paused(1, 2, 500), paused())
        assertFalse(running())
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        assertEquals(emptyList<String>(), started)
    }

    private val elevenPm = BatchSchedule(LocalTime.of(23, 0), charging = true)

    /** The wake-up of the last scheduled batch. */
    private fun job() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(CompressBatch.WAKE + id()).get().single { !it.state.isFinished }

    /** What the test scheduler needs to run a delayed job that waits for the charger: its time and its constraints. */
    private fun comeRound(job: UUID) = WorkManagerTestInitHelper.getTestDriver(app)!!.run {
        setAllConstraintsMet(job)
        setInitialDelayMet(job)
    }

    @Test
    fun `a scheduled batch waits for its time and the charger, lets a scan run, and refuses a new batch until it runs`() {
        val image = photo("a.jpg")

        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH), elevenPm))

        assertEquals(BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 1, savedBytes = 0), current())
        val job = job()
        assertEquals(WorkInfo.State.ENQUEUED, job.state)
        assertTrue(job.initialDelayMillis > 0)
        assertTrue(job.constraints.requiresCharging())
        assertTrue(job.constraints.requiresBatteryNotLow())
        assertEquals(elevenPm, saved()!!.schedule)
        assertFalse(CompressBatch.busy(app))
        assertFalse(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.SMALLEST)))
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        scanGate.complete(Unit)
        scanEnded()
        assertEquals(emptyList<String>(), started)
        assertNull(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(CompressWorker.NOTIFICATION_ID))

        comeRound(job.id)

        assertEquals(1, finished().compressed)
        assertEquals(listOf(image.path), started)
    }

    @Test
    fun `a scheduled batch whose time comes counts as busy and clears its schedule`() {
        val image = photo("a.jpg")
        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH), elevenPm))
        val gate = gate()
        onForeground = { gate.await() }
        try {
            comeRound(job().id)
            waitFor { jobs().any { it.state == WorkInfo.State.RUNNING } }

            assertEquals(BatchState.Running(0, 1, 0), current())
            assertTrue(CompressBatch.busy(app))
            assertNull(saved()!!.schedule)
        } finally {
            gate.complete(Unit)
        }
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `start now runs a scheduled batch at once`() {
        val image = photo("a.jpg")
        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH), elevenPm))

        CompressBatch.startNow(app, id())

        assertEquals(1, finished().compressed)
        assertEquals(listOf(image.path), started)
    }

    @Test
    fun `cancelling a scheduled batch that never started deletes its request and its job, and goes back to idle`() {
        val image = photo("a.jpg")
        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH), elevenPm))
        val job = job().id

        CompressBatch.cancelSchedule(app, id())

        assertNull(current())
        assertNull(saved())
        assertEquals(WorkInfo.State.CANCELLED, WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state)
        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH)))
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `a paused batch scheduled to resume goes on with the files left when its time comes`() {
        val images = listOf(photo("a.jpg"), photo("b.jpg"))
        onPhoto = { if (started.size == 1) CompressBatch.pause(app, id()) }
        start(*images.toTypedArray())
        val paused = paused()
        waitFor { !running() }

        CompressBatch.schedule(app, id(), elevenPm)

        assertEquals(BatchState.Scheduled(LocalTime.of(23, 0), true, 1, 2, paused.savedBytes), current())
        assertFalse(CompressBatch.busy(app))
        comeRound(job().id)
        val result = finished()
        assertEquals(2, result.compressed)
        assertEquals(images, result.originals)
    }

    @Test
    fun `cancelling a scheduled resume ends the batch with the files done, which undo restores`() {
        val images = listOf(photo("a.jpg"), photo("b.jpg"))
        val bytes = images.map { File(it.path).readBytes() }
        onPhoto = { if (started.size == 1) CompressBatch.pause(app, id()) }
        start(*images.toTypedArray())
        paused()
        waitFor { !running() }
        CompressBatch.schedule(app, id(), elevenPm)

        CompressBatch.cancelSchedule(app, id())

        val result = finished()
        assertEquals(1, result.compressed)
        assertEquals(1, result.notReached)
        assertNull(saved())
        assertFalse(running())
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
        images.zip(bytes).forEach { (image, original) -> assertArrayEquals(original, File(image.path).readBytes()) }
    }

    @Test
    fun `at app start a scheduled batch shows as scheduled, with its time and charger, and does not hold off a scan`() {
        val image = photo("a.jpg")
        assertTrue(CompressBatch.start(app, listOf(image.path), BatchKind.Photos(CompressionLevel.HIGH), elevenPm))
        // A killed process keeps the request and the delayed job, and forgets the state.
        CompressBatch.reset()

        CompressBatch.restore(app)

        assertEquals(BatchState.Scheduled(LocalTime.of(23, 0), true, 0, 1, 0), current())
        assertFalse(CompressBatch.busy(app))
        assertEquals(BatchState.Scheduled(LocalTime.of(23, 0), true, 0, 1, 0), current())
        comeRound(job().id)
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `at app start a scheduled batch whose job is gone is paused, and resume runs it at once`() {
        val image = photo("a.jpg")
        leave(CompressBatch.Request(1, BatchKind.Photos(CompressionLevel.HIGH), listOf(image.path), BatchResult(1, 0, emptyMap(), 0, emptyList()), schedule = elevenPm))

        CompressBatch.restore(app)

        assertEquals(BatchState.Paused(0, 1, 0), paused())
        CompressBatch.resume(app, id())
        assertEquals(1, finished().compressed)
    }

    @Test
    fun `undo puts every original back and its copy in the trash`() {
        val images = listOf(photo("a.jpg"), photo("b.jpg"))
        val bytes = images.map { File(it.path).readBytes() }
        start(*images.toTypedArray())
        val result = finished()
        assertEquals(2, result.compressed)

        val stayed = runBlocking { CompressBatch.undo(Review(index, trash), result) }

        assertEquals(emptyList<MediaRef>(), stayed)
        images.zip(bytes).forEach { (image, original) -> assertArrayEquals(original, File(image.path).readBytes()) }
        val items = runBlocking { trash.trashed() }
        assertEquals(images.map { it.path }.toSet(), items.map { it.original.path }.toSet())
        assertTrue(items.none { it.original in images })
        assertNull(current())
    }

    @Test
    fun `a batch adds what it saved to the history of freed space, and undo takes it back`() {
        val images = listOf(photo("a.jpg"), photo("b.jpg"))
        val clip = video("c.mp4")
        start(*images.toTypedArray())
        val photos = finished()
        CompressBatch.dismiss(id())
        startVideos(clip)
        val videos = finished()

        val saved = history.records().bytesByKind()
        assertEquals(photos.savedBytes, saved[FreedKind.COMPRESSED_PHOTOS])
        assertEquals(videos.savedBytes, saved[FreedKind.COMPRESSED_VIDEOS])
        assertEquals(photos.savedBytes + videos.savedBytes, history.records().totalBytes())

        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), photos) })

        assertEquals(videos.savedBytes, history.records().totalBytes())
    }

    /** The photos the compress page lists, with the level a marker names, as the scan would leave them. */
    private fun listed() = runBlocking { index.compressible(36) }.map { it.size to it.info.marker?.level }

    @Test
    fun `a compressed photo shows as compressed with its level at once, with no scan, and undo shows it as compressible again`() {
        val image = photo("a.jpg")
        runBlocking {
            index.setMetadata(image.path, readMetadata(File(image.path)))
            index.setJpeg(image.path, readJpeg(File(image.path)))
        }
        assertEquals(listOf(image.size to null), listed())

        start(image)
        val result = finished()
        assertEquals(listOf(File(image.path).length() to "high"), listed())

        runBlocking { CompressBatch.undo(Review(index, trash), result) }
        assertEquals(listOf(image.size to null), listed())
        assertEquals(0, scans.get())
    }

    @Test
    fun `a severe heat pauses the batch between photos, and the notification says so`() {
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        onPhoto = { if (it == first) heat = HeatLevel.SEVERE }
        start(first, second)

        val paused = state { it is BatchState.Running && it.paused } as BatchState.Running

        assertEquals(1, paused.done)
        assertEquals(listOf(first.path), started)
        assertTrue(notification("Compressing 2 of 2")!!.startsWith("Paused while the phone cools down · "))
        heat = HeatLevel.MODERATE
        assertEquals(2, finished().compressed)
    }

    @Test
    fun `a batch first discards the copies a killed compression left`() {
        val image = photo("a.jpg")
        val orphan = copyFileFor(File(image.path)).apply { writeText("left by a killed compression") }

        // A path the index does not hold: the batch only refuses it.
        assertTrue(CompressBatch.start(app, listOf(File(camera, "gone.jpg").path), BatchKind.Photos(CompressionLevel.HIGH)))
        finished()

        assertFalse(orphan.exists())
        assertEquals(listOf("a.jpg"), camera.list()!!.toList())
    }

    @Test
    fun `a second run of the job finds the batch ended and does nothing`() {
        val stray = OneTimeWorkRequestBuilder<CompressWorker>().build()
        val gate = gate()
        onWork = { if (it == stray.id) gate.await() }
        val image = photo("a.jpg")

        // As WorkManager's rerun of a job from an earlier process, which starts with the batch's own.
        WorkManager.getInstance(app).enqueue(stray)
        start(image)
        val result = finished()
        gate.complete(Unit)
        waitFor { WorkManager.getInstance(app).getWorkInfoById(stray.id).get()!!.state.isFinished }

        assertEquals(listOf(image.path), started)
        assertEquals(BatchState.Finished(result), current())
    }

    /** Stops the running job as the system does, for a constraint, and returns its id: WorkManager enqueues it again. */
    private fun stopBySystem(): UUID {
        val job = WorkManager.getInstance(app).getWorkInfosForUniqueWork(CompressBatch.WORK).get().single { it.state == WorkInfo.State.RUNNING }
        WorkManagerImpl.getInstance(app).processor.stopAndCancelWork(job.id.toString(), WorkInfo.STOP_REASON_CONSTRAINT_CHARGING)
        return job.id
    }

    @Test
    fun `a stop by the system keeps the batch, and the job run again goes on with the photos left`() {
        val inFirst = CompletableDeferred<Unit>()
        val gate = gate()
        val runs = AtomicInteger()
        onWork = { runs.incrementAndGet() }
        val images = listOf(photo("a.jpg"), photo("b.jpg"), photo("c.jpg"))
        onPhoto = {
            if (it == images[0]) {
                inFirst.complete(Unit)
                gate.await()
            }
        }
        start(*images.toTypedArray())
        runBlocking { withTimeout(HANG_MS) { inFirst.await() } }

        val job = stopBySystem()
        gate.complete(Unit)
        waitFor { WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state == WorkInfo.State.ENQUEUED && !IndexWorker.running.isLocked }
        assertEquals(BatchState.Running(1, 3, images[0].size - File(images[0].path).length()), current())
        assertEquals(listOf(images[1].path, images[2].path), saved()!!.left)
        // The test scheduler holds a job run again as it holds a delayed one.
        WorkManagerTestInitHelper.getTestDriver(app)!!.setInitialDelayMet(job)
        val result = finished()

        assertEquals(2, runs.get())
        assertEquals(images.map { it.path }, started)
        assertEquals(3, result.total)
        assertEquals(3, result.compressed)
        assertEquals(images, result.originals)
        assertEquals(images.sumOf { it.size - File(it.path).length() }, result.savedBytes)
        waitFor { !running() }
        assertEquals(null, saved())
    }

    @Test
    fun `a stop by the system during the last photo ends the batch, since nothing is left for a run again`() {
        val inLast = CompletableDeferred<Unit>()
        val gate = gate()
        val image = photo("a.jpg")
        onPhoto = {
            inLast.complete(Unit)
            gate.await()
        }
        start(image)
        runBlocking { withTimeout(HANG_MS) { inLast.await() } }

        val job = stopBySystem()
        gate.complete(Unit)
        val result = finished()

        assertEquals(1, result.compressed)
        assertEquals(listOf(image), result.originals)
        assertEquals(null, saved())
        // WorkManager still runs the job again, which finds no batch and does nothing.
        waitFor {
            val state = WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state
            state == WorkInfo.State.ENQUEUED || state.isFinished
        }
        if (WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state == WorkInfo.State.ENQUEUED) {
            WorkManagerTestInitHelper.getTestDriver(app)!!.setInitialDelayMet(job)
        }
        waitFor { WorkManager.getInstance(app).getWorkInfoById(job).get()!!.state.isFinished }
        assertEquals(listOf(image.path), started)
        assertEquals(BatchState.Finished(result), current())
    }

    @Test
    fun `a batch a killed process left shows as running at app start, holds off a scan, and goes on with the photos left`() {
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        val firstBytes = File(first.path).readBytes()
        val secondBytes = File(second.path).readBytes()
        start(first)
        val before = finished()
        waitFor { !running() }
        // What a process killed after the first of two photos leaves: the request, and its job, which WorkManager runs again.
        CompressBatch.reset()
        val kind = BatchKind.Photos(CompressionLevel.HIGH)
        leave(CompressBatch.Request(1, kind, listOf(second.path), before.copy(total = 2)))
        val rerun = OneTimeWorkRequestBuilder<CompressWorker>().build()
        val workGate = gate()
        onWork = { workGate.await() }
        WorkManager.getInstance(app).enqueueUniqueWork(CompressBatch.WORK, ExistingWorkPolicy.KEEP, rerun)
        val gate = gate()
        onPhoto = { gate.await() }

        CompressBatch.restore(app)

        assertEquals(BatchState.Running(1, 2, before.savedBytes), current())
        workGate.complete(Unit)
        waitFor { started.size == 2 }
        Indexing.scanNow(app)
        scanEnded()
        assertEquals(0, scans.get())
        gate.complete(Unit)
        val result = finished()
        assertEquals(2, result.total)
        assertEquals(2, result.compressed)
        assertEquals(listOf(first, second), result.originals)
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
        assertArrayEquals(firstBytes, File(first.path).readBytes())
        assertArrayEquals(secondBytes, File(second.path).readBytes())
    }

    @Test
    fun `a run after a process killed right after a swap counts that photo as compressed and does not compress the copy again`() {
        val image = photo("a.jpg")
        val bytes = File(image.path).readBytes()
        start(image)
        finished()
        waitFor { !running() }
        // What a process killed between the swap and the save of the request leaves: the copy at the path, its row in
        // the index, the original in the trash, and a request that still has the photo, begun.
        CompressBatch.reset()
        val copySize = File(image.path).length()
        started.clear()
        val kind = BatchKind.Photos(CompressionLevel.HIGH)
        leave(CompressBatch.Request(1, kind, listOf(image.path), BatchResult(1, 0, emptyMap(), 0, emptyList()), current = image))

        // A job the killed process left, which WorkManager runs again.
        WorkManager.getInstance(app).enqueueUniqueWork(CompressBatch.WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CompressWorker>().build())
        val result = finished()

        assertEquals(emptyList<String>(), started)
        assertEquals(1, result.compressed)
        assertEquals(listOf(image), result.originals)
        assertEquals(image.size - copySize, result.savedBytes)
        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
        assertArrayEquals(bytes, File(image.path).readBytes())
    }

    @Test
    fun `a run after a kill during a file that another app made larger meanwhile refuses it, and does not count it compressed`() {
        val image = photo("a.jpg")
        // What a stop during the file leaves, with the file grown since by another app: no swap happened.
        File(image.path).appendBytes(ByteArray(1024))
        val kind = BatchKind.Photos(CompressionLevel.HIGH)
        leave(CompressBatch.Request(1, kind, listOf(image.path), BatchResult(1, 0, emptyMap(), 0, emptyList()), current = image))

        // A job the killed process left, which WorkManager runs again.
        WorkManager.getInstance(app).enqueueUniqueWork(CompressBatch.WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CompressWorker>().build())
        CompressBatch.restore(app)
        val result = finished()

        assertEquals(0, result.compressed)
        assertEquals(mapOf<CompressRefusal, Int>(Refusal.FAILED to 1), result.refused)
        assertEquals(emptyList<MediaRef>(), result.originals)
    }

    @Test
    fun `a run after a kill during a file that is gone refuses it without an original, and marks its row trashed`() {
        val image = photo("a.jpg")
        // What a swap that stopped halfway leaves at the path, or a file deleted since: nothing.
        File(image.path).delete()
        val kind = BatchKind.Photos(CompressionLevel.HIGH)
        leave(CompressBatch.Request(1, kind, listOf(image.path), BatchResult(1, 0, emptyMap(), 0, emptyList()), current = image))

        // A job the killed process left, which WorkManager runs again.
        WorkManager.getInstance(app).enqueueUniqueWork(CompressBatch.WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CompressWorker>().build())
        CompressBatch.restore(app)
        val result = finished()

        assertEquals(mapOf<CompressRefusal, Int>(Refusal.FAILED to 1), result.refused)
        assertEquals(emptyList<MediaRef>(), result.originals)
        assertEquals(ReviewState.TRASHED, runBlocking { index.reviewState(image.path) })
    }

    @Test
    fun `pausing the job from its notification while it waits for a scan pauses the batch`() {
        val image = photo("a.jpg")
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }
        start(image)
        state { it is BatchState.WaitingForScan }

        WorkManager.getInstance(app).cancelUniqueWork(CompressBatch.WORK)

        assertEquals(BatchState.Paused(0, 1, 0), paused())
        scanGate.complete(Unit)
        scanEnded()
        assertEquals(emptyList<String>(), started)
        assertEquals(listOf(image.path), saved()!!.left)
    }

    @Test
    fun `the notification's one action is Pause`() {
        val gate = gate()
        onPhoto = { gate.await() }
        start(photo("a.jpg"))
        notification("Compressing 1 of 1")

        val actions = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(CompressWorker.NOTIFICATION_ID).actions
        assertEquals(listOf("Pause"), actions.map { it.title.toString() })
        gate.complete(Unit)
        finished()
    }

    @Test
    fun `tapping the batch's notification opens the app on Compress`() {
        val gate = gate()
        onPhoto = { gate.await() }
        start(photo("a.jpg"))
        notification("Compressing 1 of 1")

        val notification = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(CompressWorker.NOTIFICATION_ID)
        // Released first: a failed assertion must not leave the batch holding the scan's lock for the other tests.
        gate.complete(Unit)
        finished()

        assertOpensApp(NotificationTap.Compressions, notification.contentIntent)
    }

    @Test
    fun `a request reads back as it was saved`() {
        val clip = MediaRef("/v/a.mp4", 10, 20, MediaType.VIDEO)
        val result = BatchResult(4, 1, mapOf(VideoRefusal.PQ to 1, VideoRefusal.LEFT_IN_TRASH to 1), 5, listOf(clip, clip.copy(path = "/v/b.mp4")), listOf(clip.path), MediaType.VIDEO)
        val request = CompressBatch.Request(1, BatchKind.Videos(ResolutionCap.P720, FrameRateCap.FPS_60), listOf("/v/c.mp4"), result, clip.copy(path = "/v/c.mp4"))

        leave(request)

        assertEquals(request, saved())
        val scheduled = request.copy(schedule = BatchSchedule(LocalTime.of(7, 30), charging = false))
        leave(scheduled)
        assertEquals(scheduled, saved())
        val paused = request.copy(paused = true)
        leave(paused)
        assertEquals(paused, saved())
    }

    @Test
    fun `a request saved before the schedule existed reads back with none`() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(
            "compress_batch",
            """{"level":"HIGH","left":["/a.jpg"],"total":1,"compressed":0,"refused":{},"saved_bytes":0,"originals":[],"favorites":[]}""",
        ).commit()

        assertEquals(CompressBatch.Request(1, BatchKind.Photos(CompressionLevel.HIGH), listOf("/a.jpg"), BatchResult(1, 0, emptyMap(), 0, emptyList())), saved())
    }

    @Test
    fun `from API 35 the batch runs as media processing, apart from the scan's dataSync budget`() {
        start(photo("a.jpg"))
        finished()

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, foregrounds.single().foregroundServiceType)
    }

    @Test
    @Config(sdk = [34])
    fun `below API 35 the batch runs as dataSync`() {
        start(photo("a.jpg"))
        finished()

        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, foregrounds.single().foregroundServiceType)
    }

    @Test
    fun `undo waits for a running scan`() {
        val image = photo("a.jpg")
        val bytes = File(image.path).readBytes()
        start(image)
        val result = finished()
        waitFor { !running() }
        Indexing.scanNow(app)
        waitFor { scans.get() == 1 }

        // Undispatched, it runs until it suspends on the scan's lock before async returns.
        val undo = CoroutineScope(Dispatchers.Default).async(start = CoroutineStart.UNDISPATCHED) { CompressBatch.undo(Review(index, trash), result) }

        // Waits a little more, for an undo that did not wait for the scan's lock but went on on another thread.
        assertNull(runBlocking { withTimeoutOrNull(200) { undo.await() } })
        assertFalse(bytes.contentEquals(File(image.path).readBytes()))
        scanGate.complete(Unit)
        assertEquals(emptyList<MediaRef>(), runBlocking { withTimeout(HANG_MS) { undo.await() } })
        assertArrayEquals(bytes, File(image.path).readBytes())
    }

    @Test
    fun `a path asked for twice is compressed once`() {
        val image = photo("a.jpg")

        assertTrue(CompressBatch.start(app, listOf(image.path, image.path), BatchKind.Photos(CompressionLevel.HIGH)))
        val result = finished()

        assertEquals(listOf(image.path), started)
        assertEquals(1, result.total)
        assertEquals(1, result.compressed)
    }

    @Test
    fun `undo also restores an original a swap left in the trash`() {
        val image = photo("a.jpg")
        val bytes = File(image.path).readBytes()
        trash.mover = { _, _ -> throw IOException("simulated") }
        start(image)
        val result = finished()
        assertEquals(mapOf(Refusal.LEFT_IN_TRASH to 1), result.refused)
        assertEquals(listOf(image), result.originals)
        assertFalse(File(image.path).exists())
        trash.mover = { from, to -> Files.move(from.toPath(), to.toPath()) }

        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })

        assertArrayEquals(bytes, File(image.path).readBytes())
        assertEquals(emptyList<MediaRef>(), runBlocking { trash.trashed() }.map { it.original })
    }

    @Test
    fun `pausing during a pause for the heat stops before the next photo`() {
        val first = photo("a.jpg")
        val second = photo("b.jpg")
        onPhoto = { if (it == first) heat = HeatLevel.SEVERE }
        start(first, second)
        state { it is BatchState.Running && it.paused }

        CompressBatch.pause(app, id())

        assertEquals(1, paused().done)
        assertEquals(listOf(first.path), started)
        assertEquals(second, File(second.path).toMediaRef())
        waitFor { !running() }
        assertFalse(IndexWorker.running.isLocked)
    }

    @Test
    fun `a video batch encodes each video at its caps, and counts its refusals by their own reasons and the real saving`() {
        val good = video("a.mp4")
        val pq = video("b.mp4", bytes = mp4(PQ))
        val notIndexed = File(camera, "c.mp4").apply { writeBytes(mp4()) }.toMediaRef(MediaType.VIDEO)

        startVideos(good, pq, notIndexed)
        val result = finished()

        assertEquals(MediaType.VIDEO, result.mediaType)
        assertEquals(listOf(good.path, pq.path), started)
        assertEquals(planFor(codec.source, null, ResolutionCap.P1080, FrameRateCap.FPS_30), codec.plans.single())
        assertEquals(1, result.compressed)
        assertEquals(mapOf(VideoRefusal.PQ to 1, VideoRefusal.CHANGED to 1), result.refused)
        assertEquals(good.size - File(good.path).length(), result.savedBytes)
        assertEquals(listOf(good), result.originals)
        assertEquals(0, result.notReached)
    }

    @Test
    fun `a video batch counts its videos and the saving in the notification`() {
        val first = video("a.mp4")
        val second = video("b.mp4")
        val gate = gate()
        codec.encode = { copy ->
            if (started.size == 2) gate.await()
            copy.writeBytes(codec.copyBytes)
        }
        startVideos(first, second)

        assertEquals(BatchState.Running(1, 2, first.size - 100), state { it is BatchState.Running && it.done == 1 })
        assertTrue(notification("Compressing 2 of 2")!!.endsWith(" saved so far"))
        gate.complete(Unit)
        assertEquals(2, finished().compressed)
    }

    @Test
    fun `a video batch does not pause for the heat`() {
        heat = HeatLevel.SEVERE
        startVideos(video("a.mp4"), video("b.mp4"))

        assertEquals(2, finished().compressed)
    }

    @Test
    fun `pausing stops a video in the middle of its encode, and resume encodes it again from the start`() {
        val inEncode = CompletableDeferred<Unit>()
        codec.encode = { copy ->
            copy.writeBytes(ByteArray(10))
            if (started.size == 1) {
                inEncode.complete(Unit)
                awaitCancellation()
            }
            copy.writeBytes(codec.copyBytes)
        }
        val first = video("a.mp4")
        val second = video("b.mp4")
        startVideos(first, second)
        runBlocking { withTimeout(HANG_MS) { inEncode.await() } }

        CompressBatch.pause(app, id())

        assertEquals(BatchState.Paused(0, 2, 0), paused())
        assertEquals(listOf(first.path), started)
        listOf(first, second).forEach { assertEquals(it, File(it.path).toMediaRef(MediaType.VIDEO)) }
        waitFor { !running() }
        assertNoCopies()
        assertTrue(runBlocking { trash.trashed() }.isEmpty())
        assertFalse(IndexWorker.running.isLocked)

        CompressBatch.resume(app, id())
        val result = finished()

        assertEquals(listOf(first.path, first.path, second.path), started)
        assertEquals(2, result.compressed)
        assertEquals(listOf(first, second), result.originals)
    }

    @Test
    fun `a video whose swap a pause came during counts as compressed, and undo restores it`() {
        val clip = video("a.mp4")
        val bytes = File(clip.path).readBytes()
        val other = video("b.mp4")
        trash.mover = { from, to ->
            if (from.name.startsWith(".pending-")) {
                CompressBatch.pause(app, id())
                waitFor { videoJob!!.isCancelled }
            }
            Files.move(from.toPath(), to.toPath())
        }
        startVideos(clip, other)
        assertEquals(BatchState.Paused(1, 2, clip.size - 100), paused())
        waitFor { !running() }
        CompressBatch.end(app, id())
        val result = finished()

        assertEquals(1, result.compressed)
        assertEquals(1, result.notReached)
        assertEquals(listOf(clip), result.originals)
        assertEquals(clip.size - 100, result.savedBytes)
        assertEquals(listOf(clip.path), started)

        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })
        assertArrayEquals(bytes, File(clip.path).readBytes())
    }

    @Test
    fun `undo puts a video's original back, and its row stays a video`() {
        val clip = video("a.mp4")
        val bytes = File(clip.path).readBytes()
        startVideos(clip)
        val result = finished()
        assertEquals(1, result.compressed)

        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })

        assertArrayEquals(bytes, File(clip.path).readBytes())
        assertEquals(listOf(clip), runBlocking { index.images() })
        assertEquals(MediaType.VIDEO, runBlocking { trash.trashed() }.single().original.mediaType)
    }

    @Test
    fun `undo also restores a video's original a swap left in the trash`() {
        val clip = video("a.mp4")
        val bytes = File(clip.path).readBytes()
        trash.mover = { _, _ -> throw IOException("simulated") }
        startVideos(clip)
        val result = finished()
        assertEquals(mapOf(VideoRefusal.LEFT_IN_TRASH to 1), result.refused)
        assertEquals(listOf(clip), result.originals)
        trash.mover = { from, to -> Files.move(from.toPath(), to.toPath()) }

        assertEquals(emptyList<MediaRef>(), runBlocking { CompressBatch.undo(Review(index, trash), result) })

        assertArrayEquals(bytes, File(clip.path).readBytes())
        assertEquals(clip, File(clip.path).toMediaRef(MediaType.VIDEO))
    }

    @Test
    fun `a batch discards the mp4 copies a killed compression left in a folder of videos`() {
        val movies = File(volume, "Movies").apply { mkdirs() }
        val clip = video("a.mp4", movies)
        val orphan = copyFileFor(File(clip.path), MediaType.VIDEO).apply { writeText("left by a killed compression") }

        assertTrue(CompressBatch.start(app, listOf(File(movies, "gone.mp4").path), BatchKind.Videos(ResolutionCap.P1080, FrameRateCap.FPS_30)))
        finished()

        assertFalse(orphan.exists())
        assertEquals(listOf("a.mp4"), movies.list()!!.toList())
    }

    private companion object {
        /** Only stops a test that hangs: a slow machine waits as long as it needs. */
        const val HANG_MS = 120_000L
        const val POLL_MS = 10L
    }
}
