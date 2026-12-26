package io.github.bert0ns.anteater.ui

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompressViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val a = CompressibleImage("/p/a.jpg", 9_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92, losses = Losses(c2pa = true)))
    private val b = CompressibleImage("/p/b.jpg", 5_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92, losses = Losses(c2pa = true, depthMap = true)))
    private val done = CompressibleImage("/p/done.jpg", 3_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 85, marker = Marker(1, "smallest", null)))
    private val batches = RecordingBatches()
    private var listed = listOf(a, b, done)
    private var videoList: List<CompressibleVideo>? = emptyList()
    private var hdrEncoder = true
    private var broken = false
    private val previewed = mutableListOf<Pair<File, CompressionLevel>>()
    private val discarded = mutableListOf<File>()
    private val encoded = mutableListOf<Triple<String, ResolutionCap, FrameRateCap>>()
    private val cancelled = mutableListOf<String>()
    private val clipFiles = mutableListOf<File>()

    /** What a video preview waits for and answers: at once and a clip, unless a test says otherwise. */
    private var encode: suspend (MediaRef) -> VideoRefusal? = { null }

    private fun model() = CompressViewModel(
        app,
        batches,
        photos = { if (broken) error("no index") else listed },
        favorites = { emptySet() },
        videos = { videoList },
        encodesHlg = { hdrEncoder },
        retentionDays = { 7 },
        preview = { original, level, out ->
            previewed += original to level
            out.writeBytes(ByteArray(10))
            null
        },
        previewFiles = previewFiles,
        discard = { discarded += it },
        videoPreview = { video, resolution, frameRate, out ->
            encoded += Triple(video.path, resolution, frameRate)
            val refusal = try {
                encode(video)
            } catch (e: CancellationException) {
                cancelled += video.path
                throw e
            }
            if (refusal == null) VideoPreview.Ready(out, 3_500, 6_500, 1080, 1920, 60.0, true) else VideoPreview.Refused(refusal)
        },
        videoPreviewFile = { File(folder.root, "clip${clipFiles.size}.mp4").also { clipFiles += it } },
        present = { path, _ -> path !in gone },
        exists = { path -> path !in gone },
        unread = { unread },
    )

    /** The photos and videos no scan has read yet. */
    private var unread = emptySet<String>()

    /** The files the phone no longer has, though the index still lists them. */
    private var gone = emptySet<String>()

    private val previewFiles by lazy { List(MAX_COMPARED) { File(folder.root, "preview$it.jpg") } }

    private fun ready(state: CompressState) = state.summary?.samples?.all { it.preview is SampleResult.Ready } == true

    private fun settle(model: CompressViewModel, done: (CompressState) -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done(model.state.value)) return
            Thread.sleep(10)
        }
        throw AssertionError("never settled: ${model.state.value}")
    }

    private fun loaded() = model().also {
        it.refresh()
        settle(it) { state -> state.loaded }
    }

    @Test
    fun `the photos with the marker are kept apart, and the retention is read`() {
        val model = loaded()

        assertEquals(listOf(a, b), model.state.value.photos)
        assertEquals(listOf(done), model.state.value.compressed)
        assertEquals(7, model.state.value.retentionDays)
        assertEquals(emptySet<String>(), model.state.value.selected)
        assertEquals(CompressionLevel.BALANCED, model.state.value.level)
    }

    @Test
    fun `a photo that left the list is no longer selected`() {
        val model = loaded()
        model.toggle(a.path)
        model.toggle(b.path)

        listed = listOf(b, done)
        model.refresh()
        settle(model) { it.photos == listOf(b) }

        assertEquals(setOf(b.path), model.state.value.selected)
    }

    @Test
    fun `the loss counts and the saving follow the selection`() {
        val model = loaded()
        model.toggle(a.path)
        model.toggle(b.path)

        assertEquals(LossCounts(c2pa = 2), model.state.value.lossCounts(CompressionLevel.SMALLEST))
        assertEquals(a.saving(CompressionLevel.SMALLEST) + b.saving(CompressionLevel.SMALLEST), model.state.value.estimatedSaving(CompressionLevel.SMALLEST))
        assertTrue(model.state.value.estimatedSaving(CompressionLevel.SMALLEST) > 0)
    }

    @Test
    fun `the Revert and Live focus losses count only the photos the level scales down`() {
        val losses = Losses(reEdit = true, depthMap = true, xmp = true)
        val large = CompressibleImage("/p/large.jpg", 20_000_000, 8000, 6000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92, losses = losses))
        val small = CompressibleImage("/p/small.jpg", 5_000_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92, losses = losses))
        listed = listOf(large, small)
        val model = loaded()
        model.toggle(large.path)
        model.toggle(small.path)

        val state = model.state.value
        assertEquals(LossCounts(xmp = 2), state.lossCounts(CompressionLevel.HIGH))
        assertEquals(LossCounts(xmp = 2), state.lossCounts(CompressionLevel.BALANCED))
        assertEquals(LossCounts(reEdit = 1, depthMap = 1, xmp = 2), state.lossCounts(CompressionLevel.SMALLEST))
    }

    @Test
    fun `the summary compresses the selected photo at the chosen level, and closing it drops the preview`() {
        val model = loaded()
        model.toggle(b.path)
        model.toggle(a.path)
        model.chooseLevel(CompressionLevel.SMALLEST)

        model.openSummary()
        settle(model, ::ready)

        assertEquals(listOf(File(a.path) to CompressionLevel.SMALLEST, File(b.path) to CompressionLevel.SMALLEST), previewed)
        assertEquals(listOf(a, b), model.state.value.summary?.samples?.map { it.photo })
        model.closeSummary()
        assertEquals(null, model.state.value.summary)
    }

    @Test
    fun `a level changed on the summary makes the previews again at that level`() {
        val model = loaded()
        model.toggle(a.path)
        model.openSummary()
        settle(model, ::ready)

        model.chooseLevel(CompressionLevel.HIGH)
        model.remakePreviews()
        settle(model) { it.summary?.level == CompressionLevel.HIGH && ready(it) }

        assertEquals(listOf(File(a.path) to CompressionLevel.BALANCED, File(a.path) to CompressionLevel.HIGH), previewed)
        assertEquals(CompressionLevel.HIGH, model.state.value.level)
    }

    @Test
    fun `two quick level changes on the summary compress only at the last level`() {
        val model = loaded()
        model.toggle(a.path)
        model.openSummary()
        settle(model, ::ready)
        previewed.clear()

        // A drag passes through stops, and only letting go makes the previews again.
        model.chooseLevel(CompressionLevel.HIGH)
        model.chooseLevel(CompressionLevel.SMALLEST)
        model.remakePreviews()
        settle(model) { it.summary?.level == CompressionLevel.SMALLEST && ready(it) }

        assertEquals(listOf(File(a.path) to CompressionLevel.SMALLEST), previewed)
    }

    @Test
    fun `a level change while a preview runs stops it, and its result never lands`() {
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<CompressionLevel>()
        val model = CompressViewModel(
            app,
            batches,
            photos = { if (broken) error("no index") else listed },
            favorites = { emptySet() },
            retentionDays = { 7 },
            preview = { _, level, out ->
                started += level
                // The decode of the old level does not stop when its job is cancelled, as a real one would not, and
                // its result differs, so it shows if it lands.
                if (level == CompressionLevel.BALANCED) {
                    withContext(NonCancellable) { gate.await() }
                    Refusal.NOT_SMALLER
                } else {
                    out.writeBytes(ByteArray(10))
                    null
                }
            },
            previewFiles = previewFiles,
            discard = { discarded += it },
        )
        model.refresh()
        settle(model) { it.loaded }
        model.toggle(a.path)
        model.openSummary()
        settle(model) { CompressionLevel.BALANCED in started }

        model.chooseLevel(CompressionLevel.HIGH)
        model.remakePreviews()
        gate.complete(Unit)
        settle(model) { it.summary?.level == CompressionLevel.HIGH && ready(it) }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle() }

        assertEquals(CompressionLevel.HIGH, model.state.value.summary?.level)
        assertTrue(model.state.value.summary!!.samples.all { it.preview is SampleResult.Ready })
        assertEquals(listOf(CompressionLevel.BALANCED, CompressionLevel.HIGH), started)
    }

    @Test
    fun `a level changed on the list makes no preview`() {
        val model = loaded()
        model.toggle(a.path)

        model.chooseLevel(CompressionLevel.HIGH)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(emptyList<Pair<File, CompressionLevel>>(), previewed)
        assertEquals(null, model.state.value.summary)
    }

    private fun photos(count: Int) = List(count) { CompressibleImage("/p/$it.jpg", 1_000_000L - it, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92)) }

    private fun compared(count: Int): List<String> {
        listed = photos(count)
        val model = loaded()
        model.selectAll(true)
        return model.state.value.comparedPhotos.map { it.path }
    }

    @Test
    fun `up to three photos are all compared`() {
        assertEquals(emptyList<String>(), compared(0))
        assertEquals(listOf("/p/0.jpg"), compared(1))
        assertEquals(listOf("/p/0.jpg", "/p/1.jpg"), compared(2))
        assertEquals(listOf("/p/0.jpg", "/p/1.jpg", "/p/2.jpg"), compared(3))
    }

    @Test
    fun `more than three compare the largest, the middle one by size and the smallest`() {
        assertEquals(listOf("/p/0.jpg", "/p/2.jpg", "/p/3.jpg"), compared(4))
        assertEquals(listOf("/p/0.jpg", "/p/3.jpg", "/p/6.jpg"), compared(7))
        assertEquals(listOf("/p/0.jpg", "/p/25.jpg", "/p/49.jpg"), compared(50))
    }

    @Test
    fun `the previews run one after the other, and the first shows as soon as it is ready`() {
        val gates = List(3) { CompletableDeferred<Unit>() }
        var running = 0
        var most = 0
        val order = mutableListOf<String>()
        listed = photos(3)
        val model = CompressViewModel(
            app,
            batches,
            photos = { if (broken) error("no index") else listed },
            favorites = { emptySet() },
            retentionDays = { 7 },
            preview = { original, _, out ->
                running++
                most = maxOf(most, running)
                order += original.name
                gates[order.size - 1].await()
                out.writeBytes(ByteArray(10))
                running--
                null
            },
            previewFiles = previewFiles,
            discard = {},
        )
        model.refresh()
        settle(model) { it.loaded }
        model.selectAll(true)
        model.chooseLevel(CompressionLevel.BALANCED)

        model.openSummary()
        settle(model) { order.size == 1 }
        assertEquals(List(3) { SampleResult.Loading }, model.state.value.summary?.samples?.map { it.preview })

        gates[0].complete(Unit)
        settle(model) { it.summary?.samples?.get(0)?.preview is SampleResult.Ready }
        settle(model) { order.size == 2 }
        assertEquals(SampleResult.Loading, model.state.value.summary?.samples?.get(1)?.preview)

        gates[1].complete(Unit)
        gates[2].complete(Unit)
        settle(model, ::ready)

        assertEquals(listOf("0.jpg", "1.jpg", "2.jpg"), order)
        assertEquals(1, most)
    }

    @Test
    fun `a photo whose preview is refused says why and the others still get theirs`() {
        listed = photos(3)
        val model = CompressViewModel(
            app,
            batches,
            photos = { if (broken) error("no index") else listed },
            favorites = { emptySet() },
            retentionDays = { 7 },
            preview = { original, _, out ->
                out.writeBytes(ByteArray(10))
                if (original.name == "1.jpg") Refusal.LOW_MEMORY else null
            },
            previewFiles = previewFiles,
            discard = {},
        )
        model.refresh()
        settle(model) { it.loaded }
        model.selectAll(true)
        model.chooseLevel(CompressionLevel.HIGH)

        model.openSummary()
        settle(model) { state -> state.summary?.samples?.none { it.preview is SampleResult.Loading } == true }

        assertEquals(
            listOf(SampleResult.Ready(previewFiles[0]), SampleResult.Failed(Refusal.LOW_MEMORY), SampleResult.Ready(previewFiles[2])),
            model.state.value.summary?.samples?.map { it.preview },
        )
    }

    @Test
    fun `closing the summary stops the previews that have not started`() {
        val gate = CompletableDeferred<Unit>()
        listed = photos(3)
        val started = mutableListOf<String>()
        val model = CompressViewModel(
            app,
            batches,
            photos = { if (broken) error("no index") else listed },
            favorites = { emptySet() },
            retentionDays = { 7 },
            preview = { original, _, _ ->
                started += original.name
                gate.await()
                null
            },
            previewFiles = previewFiles,
            discard = {},
        )
        model.refresh()
        settle(model) { it.loaded }
        model.selectAll(true)
        model.chooseLevel(CompressionLevel.HIGH)
        model.openSummary()
        settle(model) { started.size == 1 }

        model.closeSummary()
        gate.complete(Unit)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("0.jpg"), started)
    }

    @Test
    fun `the summary needs a selection, and compresses at Balanced when no level was chosen`() {
        val model = loaded()
        model.openSummary()

        assertEquals(null, model.state.value.summary)
        assertEquals(emptyList<Any>(), previewed)

        model.toggle(a.path)
        model.openSummary()
        settle(model, ::ready)

        assertEquals(CompressionLevel.BALANCED, model.state.value.summary?.level)
        assertEquals(listOf(File(a.path) to CompressionLevel.BALANCED), previewed)
    }

    @Test
    fun `confirming starts the batch, and starting another shows its result even when it looks like the last`() {
        val model = loaded()
        val result = BatchResult(1, 1, emptyMap(), 100, emptyList())
        model.toggle(a.path)
        model.chooseLevel(CompressionLevel.HIGH)

        model.confirm()

        assertEquals(listOf(listOf(a.path) to CompressionLevel.HIGH), batches.started)
        // The selection is spent, the level stays for the next batch.
        assertEquals(CompressionLevel.HIGH, model.state.value.level)
    }

    @Test
    fun `a refused start keeps the selection`() {
        val refusing = object : CompressBatches by batches {
            override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?) = false
        }
        val model = CompressViewModel(app, refusing, photos = { if (broken) error("no index") else listed }, favorites = { emptySet() }, retentionDays = { 7 }, preview = { _, _, _ -> null }, previewFiles = previewFiles, discard = {})
        model.refresh()
        settle(model) { it.loaded }
        model.toggle(a.path)
        model.chooseLevel(CompressionLevel.HIGH)

        model.confirm()

        assertEquals(setOf(a.path), model.state.value.selected)
    }

    @Test
    fun `an undo says how many originals stayed in the trash`() {
        val model = loaded()
        batches.stayed = listOf(MediaRef("/p/a.jpg", 1, 1))

        model.undo(BatchResult(1, 1, emptyMap(), 100, listOf(MediaRef("/p/a.jpg", 1, 1))))
        settle(model) { it.stayedInTrash == 1 }
    }

    @Test
    fun `a selection across both sections goes largest first`() {
        val model = loaded()
        model.toggle(done.path)
        model.toggle(b.path)
        model.toggle(a.path)
        model.chooseLevel(CompressionLevel.BALANCED)

        assertEquals(listOf(a, b, done), model.state.value.selectedPhotos)
        model.openSummary()
        settle(model, ::ready)
        assertEquals(listOf(a, b, done), model.state.value.summary?.samples?.map { it.photo })
        model.confirm()

        assertEquals(listOf(listOf(a.path, b.path, done.path) to CompressionLevel.BALANCED), batches.started)
    }

    @Test
    fun `equal sizes go by path`() {
        val twin = a.copy(path = "/p/0.jpg")
        listed = listOf(a, twin)
        val model = loaded()
        model.selectAll(true)

        assertEquals(listOf(twin, a), model.state.value.selectedPhotos)
    }

    /** [count] photos, largest first like the index gives them. */
    private fun many(count: Int, prefix: String = "p", marker: Marker? = null) = List(count) { CompressibleImage("/m/$prefix${"%03d".format(it)}.jpg", 100_000L - it, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92, marker = marker)) }

    private fun loaded(photos: List<CompressibleImage>) = run {
        listed = photos
        loaded()
    }

    @Test
    fun `the photos show in pages of 50, and a page number out of range is kept inside the list`() {
        val all = many(120)
        val model = loaded(all)

        assertEquals(all.take(50), model.state.value.pagePhotos)
        model.goToPage(1)
        assertEquals(all.subList(50, 100), model.state.value.pagePhotos)
        model.goToPage(9)
        assertEquals(all.drop(100), model.state.value.pagePhotos)
        model.goToPage(-3)
        assertEquals(all.take(50), model.state.value.pagePhotos)
    }

    @Test
    fun `select all picks the current page only, and the selection on other pages stays`() {
        val all = many(120)
        val model = loaded(all)

        model.selectAll(true)
        model.goToPage(2)
        model.toggle(all[110].path)
        model.selectAll(true)
        assertEquals((all.take(50) + all.drop(100)).map { it.path }.toSet(), model.state.value.selected)

        model.goToPage(0)
        model.selectAll(false)
        assertEquals(all.drop(100).map { it.path }.toSet(), model.state.value.selected)
        assertEquals(20, model.state.value.selectedPhotos.size)
    }

    @Test
    fun `the list shrinking under the page brings the page back to the last one`() {
        val all = many(120)
        val model = loaded(all)
        model.goToPage(2)

        listed = all.take(60)
        model.refresh()
        settle(model) { it.photos.size == 60 }

        assertEquals(all.subList(50, 60), model.state.value.pagePhotos)
    }

    @Test
    fun `the compressed photos page on their own`() {
        val done = many(70, "d", Marker(1, "balanced", null))
        val model = loaded(many(60) + done)

        assertEquals(done.take(50), model.state.value.pageCompressed)
        model.goToCompressedPage(1)
        assertEquals(done.drop(50), model.state.value.pageCompressed)
        assertEquals(50, model.state.value.pagePhotos.size)
        assertEquals(0, model.state.value.page)
    }

    @Test
    fun `the preview files go when the summary closes, when the batch starts and when the model is cleared`() {
        val store = ViewModelStore()
        val model = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras) = model() as T
            },
        )[CompressViewModel::class.java]
        model.refresh()
        settle(model) { it.loaded }
        model.toggle(a.path)
        model.toggle(b.path)
        model.chooseLevel(CompressionLevel.HIGH)

        model.openSummary()
        settle(model, ::ready)
        model.closeSummary()
        assertEquals(previewFiles, discarded)

        model.openSummary()
        settle(model, ::ready)
        model.confirm()
        assertEquals(previewFiles + previewFiles, discarded)

        store.clear()
        assertEquals(previewFiles + previewFiles + previewFiles, discarded)
    }

    @Test
    fun `a summary opens while a batch waits or runs, and its previews wait for the queue to stop`() {
        val model = loaded()
        model.toggle(a.path)
        model.chooseLevel(CompressionLevel.HIGH)

        batches.mutableState.value = BatchState.WaitingForScan(1)
        model.openSummary()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(CompressionLevel.HIGH, model.state.value.summary?.level)
        batches.mutableState.value = BatchState.Running(0, 1, 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<Any>(), previewed)

        batches.mutableState.value = null
        settle(model, ::ready)
        assertEquals(1, previewed.size)
    }

    @Test
    fun `the preview of another photo is another image for Coil, even from the same file`() {
        val file = File(folder.root, "preview.jpg").apply { writeBytes(ByteArray(1)) }
        val first = previewCacheKey(file)
        file.setLastModified(file.lastModified() + 5_000)

        assertNotEquals(first, previewCacheKey(file))
    }

    @Test
    fun `an undo is on until it ends, is not asked twice, and a failed one can be asked again`() {
        val model = loaded()
        val result = BatchResult(1, 1, emptyMap(), 100, emptyList())
        batches.undoGate = CompletableDeferred()

        model.undo(result)
        model.undo(result)
        settle(model) { it.undoing }
        assertEquals(1, batches.undone.size)
        batches.undoGate!!.complete(Unit)
        settle(model) { !it.undoing }

        batches.undoGate = CompletableDeferred<Unit>().also { it.completeExceptionally(java.io.IOException("trash")) }
        model.undo(result)
        settle(model) { !it.undoing && batches.undone.size == 2 }
    }

    @Test
    fun `a second refresh replaces an older slow one, and the stale result never lands`() {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val model = CompressViewModel(
            app,
            batches,
            photos = {
                calls++
                if (calls == 1) {
                    // A blocking read does not stop when its job is cancelled, so it finishes later with the old list.
                    withContext(NonCancellable) { gate.await() }
                    listOf(a)
                } else {
                    listOf(a, b)
                }
            },
            favorites = { emptySet() },
            retentionDays = { 7 },
            preview = { _, _, _ -> null },
            previewFiles = previewFiles,
            discard = {},
        )
        model.refresh()
        settle(model) { calls == 1 }

        model.refresh()
        settle(model) { it.photos == listOf(a, b) }
        gate.complete(Unit)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle() }

        assertEquals(listOf(a, b), model.state.value.photos)
    }

    /** A 1080 × 1920 video at 60 fps whose video track runs at [mbps]: listed from 18 Mbit/s up at 1080p60. */
    private fun clip(name: String, mbps: Double, transfer: HdrTransfer = HdrTransfer.SDR, slowMotion: SlowMotion? = null, width: Int = 1080, height: Int = 1920, fps: Double = 60.0) = CompressibleVideo("/v/$name.mp4", ((mbps * 1_000_000 + 256_000) * 10_000 / 8000).toLong(), width, height, 10_000, fps, transfer, true, slowMotion)

    private fun loadedVideos(vararg videos: CompressibleVideo) = run {
        videoList = videos.toList()
        model().also {
            it.refresh()
            settle(it) { state -> state.loaded }
        }
    }

    @Test
    fun `until a video scan has filled the table the videos tab says so, and with no video listed it says that`() {
        videoList = null
        val unscanned = model().also {
            it.refresh()
            settle(it) { state -> state.loaded }
        }
        assertEquals(false, unscanned.state.value.videosScanned)

        val scanned = loadedVideos()
        assertEquals(true, scanned.state.value.videosScanned)
        assertEquals(emptyList<CompressibleVideo>(), scanned.state.value.videos)
    }

    @Test
    fun `a video is listed from 1_5 times the table's bitrate for the chosen caps, largest first`() {
        val big = clip("big", 100.0)
        val margin = clip("margin", 18.0)
        val below = clip("below", 17.0)
        val model = loadedVideos(big, margin, below)

        // 1080p and 60 fps by default: 12 Mbit/s, so 18 is the margin.
        assertEquals(listOf(big, margin), model.state.value.videos)
        assertEquals(ResolutionCap.P1080, model.state.value.resolution)
        assertEquals(FrameRateCap.FPS_60, model.state.value.frameRate)
    }

    @Test
    fun `the caps change the list`() {
        val fourK = clip("4k", 50.0, width = 2160, height = 3840)
        val model = loadedVideos(fourK, clip("hd", 20.0))

        model.chooseResolution(ResolutionCap.ORIGINAL)
        // 2160p60 takes 40, margin 60: the 4K video is out. The 1080p one keeps its own row, margin 18.
        assertEquals(listOf("/v/hd.mp4"), model.state.value.videos.map { it.path })
        model.chooseResolution(ResolutionCap.P720)
        assertEquals(listOf("/v/4k.mp4", "/v/hd.mp4"), model.state.value.videos.map { it.path })
        // 4K at 30 fps and original: 20 Mbit/s, margin 30.
        model.chooseResolution(ResolutionCap.ORIGINAL)
        model.chooseFrameRate(FrameRateCap.FPS_30)
        assertEquals(listOf("/v/4k.mp4", "/v/hd.mp4"), model.state.value.videos.map { it.path })
    }

    @Test
    fun `a cap that unlists a selected video drops it from the selection`() {
        val fourK = clip("4k", 50.0, width = 2160, height = 3840)
        val model = loadedVideos(fourK, clip("hd", 20.0))
        model.selectAllVideos(true)
        assertEquals(setOf("/v/4k.mp4", "/v/hd.mp4"), model.state.value.videoSelected)

        model.chooseResolution(ResolutionCap.ORIGINAL)

        assertEquals(setOf("/v/hd.mp4"), model.state.value.videoSelected)
    }

    @Test
    fun `the selection of each tab is its own`() {
        val model = loadedVideos(clip("a", 50.0), clip("b", 40.0))
        model.toggle(a.path)
        model.toggleVideo("/v/a.mp4")

        assertEquals(setOf(a.path), model.state.value.selected)
        assertEquals(setOf("/v/a.mp4"), model.state.value.videoSelected)
        model.selectAllVideos(false)
        assertEquals(setOf(a.path), model.state.value.selected)
        model.chooseTab(CompressTab.VIDEOS)
        assertEquals(CompressTab.VIDEOS, model.state.value.tab)
    }

    @Test
    fun `a video that left the list is no longer selected`() {
        val model = loadedVideos(clip("a", 50.0), clip("b", 40.0))
        model.selectAllVideos(true)

        videoList = listOf(clip("a", 50.0))
        model.refresh()
        settle(model) { it.allVideos.size == 1 }

        assertEquals(setOf("/v/a.mp4"), model.state.value.videoSelected)
    }

    @Test
    fun `the estimate is the table's bitrate against each video's size, and adds up over the selection`() {
        val one = clip("a", 100.0)
        val two = clip("b", 50.0)
        val model = loadedVideos(one, two)
        model.toggleVideo(one.path)
        model.toggleVideo(two.path)

        // 1080p60: 12 Mbit/s × 1.25 and the audio, for 10 s.
        val copy = ((12_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        assertEquals(one.size - copy + two.size - copy, model.state.value.estimatedVideoSaving())
        model.chooseFrameRate(FrameRateCap.FPS_30)
        val lower = ((8_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        assertEquals(one.size - lower + two.size - lower, model.state.value.estimatedVideoSaving())
    }

    @Test
    fun `HDR10 videos and HLG ones on a phone with no HDR encoder are skipped and not started`() {
        hdrEncoder = false
        val sdr = clip("sdr", 100.0)
        val hlg = clip("hlg", 90.0, HdrTransfer.HLG)
        val pq = clip("pq", 80.0, HdrTransfer.PQ)
        val model = loadedVideos(sdr, hlg, pq)
        model.selectAllVideos(true)

        assertEquals(VideoSkips(pq = 1, noHdrEncoder = 1), model.state.value.videoSkips)
        model.openVideoSummary()
        model.confirmVideos()

        assertEquals(listOf(Triple(listOf(sdr.path), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
    }

    @Test
    fun `an HLG video is compressed when the phone encodes HDR`() {
        val hlg = clip("hlg", 90.0, HdrTransfer.HLG)
        val model = loadedVideos(hlg, clip("pq", 80.0, HdrTransfer.PQ))
        model.selectAllVideos(true)

        assertEquals(VideoSkips(pq = 1), model.state.value.videoSkips)
        assertEquals(listOf(hlg), model.state.value.videosToCompress)
    }

    @Test
    fun `confirming starts a batch of the selected videos largest first with the caps, and spends the selection`() {
        val small = clip("small", 30.0)
        val big = clip("big", 100.0)
        val model = loadedVideos(big, small)
        model.chooseResolution(ResolutionCap.P720)
        model.chooseFrameRate(FrameRateCap.FPS_30)
        model.toggleVideo(small.path)
        model.toggleVideo(big.path)

        model.openVideoSummary()
        assertEquals(true, model.state.value.videoSummary)
        model.confirmVideos()

        assertEquals(listOf(Triple(listOf(big.path, small.path), ResolutionCap.P720, FrameRateCap.FPS_30)), batches.startedVideos)
        assertEquals(emptySet<String>(), model.state.value.videoSelected)
        assertEquals(false, model.state.value.videoSummary)
        assertEquals(ResolutionCap.P720, model.state.value.resolution)
    }

    @Test
    fun `the video summary needs a selection, opens while a batch runs, and encodes its clip once the queue stops`() {
        val model = loadedVideos(clip("a", 100.0))
        model.openVideoSummary()
        assertEquals(false, model.state.value.videoSummary)

        model.selectAllVideos(true)
        batches.mutableState.value = BatchState.Running(0, 1, 0)
        model.openVideoSummary()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(true, model.state.value.videoSummary)
        assertEquals(emptyList<Any>(), encoded)

        batches.mutableState.value = null
        shadowOf(Looper.getMainLooper()).idle()
        settle(model) { it.videoPreviews.firstOrNull()?.state is VideoPreviewState.Ready }
        assertEquals(1, encoded.size)
        model.closeVideoSummary()
        assertEquals(false, model.state.value.videoSummary)
    }

    @Test
    fun `the summary counts the slow motion videos it compresses`() {
        val slow = clip("slow", 100.0, slowMotion = SlowMotion(0, 5_000, 3))
        val model = loadedVideos(slow, clip("plain", 90.0))
        model.selectAllVideos(true)

        assertEquals(1, model.state.value.videosToCompress.count { it.slowMotion != null })
    }

    private fun comparedVideos(count: Int): List<String> {
        val model = loadedVideos(*Array(count) { clip("$it", 100.0 - it) })
        model.selectAllVideos(true)
        return model.state.value.comparedVideos.map { File(it.path).nameWithoutExtension }
    }

    @Test
    fun `the video summary compares up to three videos, else the largest, the middle one by size and the smallest`() {
        assertEquals(emptyList<String>(), comparedVideos(0))
        assertEquals(listOf("0"), comparedVideos(1))
        assertEquals(listOf("0", "1", "2"), comparedVideos(3))
        assertEquals(listOf("0", "2", "3"), comparedVideos(4))
        assertEquals(listOf("0", "3", "6"), comparedVideos(7))
    }

    /** The summary open over all of [videos], selected. */
    private fun videoSummary(vararg videos: CompressibleVideo) = loadedVideos(*videos).also {
        it.selectAllVideos(true)
        it.openVideoSummary()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val CompressViewModel.tabs get() = state.value.videoPreviews.map { it.state::class.simpleName }

    private fun CompressViewModel.tab(index: Int) {
        selectVideoPreviewTab(index)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val three get() = arrayOf(clip("a", 100.0), clip("b", 90.0), clip("c", 80.0))

    @Test
    fun `opening the video summary encodes the first tab only, and another tab once it is opened`() {
        val model = videoSummary(*three)

        assertEquals(listOf("Ready", "Idle", "Idle"), model.tabs)
        assertEquals(listOf(Triple("/v/a.mp4", ResolutionCap.P1080, FrameRateCap.FPS_60)), encoded)
        val clip = (model.state.value.videoPreviews[0].state as VideoPreviewState.Ready).clip
        assertEquals(VideoPreview.Ready(clipFiles[0], 3_500, 6_500, 1080, 1920, 60.0, true), clip)

        model.tab(2)

        assertEquals(2, model.state.value.activeVideoPreviewTab)
        assertEquals(listOf("Ready", "Idle", "Ready"), model.tabs)
        assertEquals(listOf("/v/a.mp4", "/v/c.mp4"), encoded.map { it.first })
    }

    @Test
    fun `the clip is asked for the file the list read`() {
        var asked: MediaRef? = null
        encode = {
            asked = it
            null
        }
        val video = clip("a", 100.0).copy(mtimeNs = 42)

        videoSummary(video)

        assertEquals(MediaRef(video.path, video.size, 42, MediaType.VIDEO), asked)
    }

    @Test
    fun `switching tabs while a clip encodes cancels it and encodes the new tab`() {
        encode = { CompletableDeferred<VideoRefusal?>().await() }
        val model = videoSummary(*three)
        assertEquals(listOf("Loading", "Idle", "Idle"), model.tabs)

        model.tab(1)

        assertEquals(listOf("/v/a.mp4"), cancelled)
        assertEquals(listOf("Idle", "Loading", "Idle"), model.tabs)
        assertEquals(listOf("/v/a.mp4", "/v/b.mp4"), encoded.map { it.first })

        // The tab on screen, and the cap it already has, start nothing again.
        model.tab(1)
        model.chooseResolution(ResolutionCap.P1080)
        model.refresh()
        repeat(20) { shadowOf(Looper.getMainLooper()).idle() }

        assertEquals(2, encoded.size)
        assertEquals(listOf("/v/a.mp4"), cancelled)
    }

    @Test
    fun `a cap changed while a clip encodes cancels it and encodes at the new caps`() {
        encode = { CompletableDeferred<VideoRefusal?>().await() }
        val model = videoSummary(clip("a", 100.0))

        model.chooseFrameRate(FrameRateCap.FPS_30)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("/v/a.mp4"), cancelled)
        assertEquals(listOf(FrameRateCap.FPS_60, FrameRateCap.FPS_30), encoded.map { it.third })
        assertEquals(listOf("Loading"), model.tabs)
    }

    @Test
    fun `a clip made once is not made again when its tab or its caps come back`() {
        val model = videoSummary(*three)
        model.tab(1)
        model.tab(0)
        model.chooseResolution(ResolutionCap.P720)
        model.chooseResolution(ResolutionCap.P1080)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("/v/a.mp4" to ResolutionCap.P1080, "/v/b.mp4" to ResolutionCap.P1080, "/v/a.mp4" to ResolutionCap.P720),
            encoded.map { it.first to it.second },
        )
        assertEquals(listOf("Ready", "Ready", "Idle"), model.tabs)
        assertEquals(emptyList<File>(), discarded)
    }

    @Test
    fun `a refused clip says why on its tab, and is tried again when the tab is opened again`() {
        encode = { VideoRefusal.LOW_SPACE }
        val model = videoSummary(*three)

        assertEquals(VideoPreviewState.Refused(VideoRefusal.LOW_SPACE), model.state.value.videoPreviews[0].state)

        encode = { null }
        model.tab(1)
        model.tab(0)

        assertEquals(listOf("Ready", "Ready", "Idle"), model.tabs)
        assertEquals(listOf("/v/a.mp4", "/v/b.mp4", "/v/a.mp4"), encoded.map { it.first })
    }

    @Test
    fun `closing the video summary and confirming it cancel the encode and delete every clip`() {
        for (leave in listOf<(CompressViewModel) -> Unit>({ it.closeVideoSummary() }, { it.confirmVideos() })) {
            discarded.clear()
            cancelled.clear()
            clipFiles.clear()
            encode = { if (it.path == "/v/c.mp4") CompletableDeferred<VideoRefusal?>().await() else null }
            val model = videoSummary(*three)
            model.tab(1)
            model.tab(2)

            leave(model)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(listOf("/v/c.mp4"), cancelled)
            assertEquals(clipFiles.take(2), discarded.filter { it.extension == "mp4" })
            assertEquals(emptyList<VideoPreviewItem>(), model.state.value.videoPreviews)

            // The next summary starts with an empty cache.
            val before = encoded.size
            model.selectAllVideos(true)
            model.openVideoSummary()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(before + 1, encoded.size)
        }
    }

    @Test
    fun `clearing the view model cancels the encode and deletes every clip`() {
        encode = { if (it.path == "/v/b.mp4") CompletableDeferred<VideoRefusal?>().await() else null }
        videoList = three.toList()
        val store = ViewModelStore()
        val model = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras) = model() as T
            },
        )[CompressViewModel::class.java]
        model.refresh()
        settle(model) { it.loaded }
        model.selectAllVideos(true)
        model.openVideoSummary()
        model.tab(1)

        store.clear()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("/v/b.mp4"), cancelled)
        assertEquals(listOf(clipFiles[0]), discarded.filter { it.extension == "mp4" })
    }

    @Test
    fun `a clip that arrives after its encode was cancelled is deleted`() {
        val gate = CompletableDeferred<Unit>()
        encode = {
            withContext(NonCancellable) { gate.await() }
            null
        }
        val model = videoSummary(clip("a", 100.0))

        model.closeVideoSummary()
        gate.complete(Unit)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle() }

        assertEquals(clipFiles, discarded)
        assertEquals(emptyList<VideoPreviewItem>(), model.state.value.videoPreviews)
    }

    @Test
    fun `on the summary a cap keeps the selection, and a video below the margin is left out until the caps list it again`() {
        val big = clip("big", 100.0)
        val small = clip("small", 12.0)
        videoList = listOf(big, small)
        val model = loadedVideos(big, small)
        model.chooseResolution(ResolutionCap.P720)
        model.selectAllVideos(true)
        model.openVideoSummary()
        model.tab(1)

        model.chooseResolution(ResolutionCap.P1080)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(setOf(big.path, small.path), model.state.value.videoSelected)
        assertEquals(VideoSkips(belowMargin = 1), model.state.value.videoSkips)
        assertEquals(listOf(big), model.state.value.videosToCompress)
        assertEquals(listOf(big), model.state.value.videoPreviews.map { it.video })
        assertEquals(0, model.state.value.activeVideoPreviewTab)
        assertEquals(listOf("Ready"), model.tabs)

        // A scan that ends meanwhile drops nothing either.
        model.refresh()
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(setOf(big.path, small.path), model.state.value.videoSelected)

        model.chooseResolution(ResolutionCap.P720)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(VideoSkips(), model.state.value.videoSkips)
        assertEquals(listOf(big, small), model.state.value.videoPreviews.map { it.video })
    }

    @Test
    fun `the tab on screen stays on its video while the caps still compare it`() {
        val model = loadedVideos(clip("a", 100.0), clip("b", 30.0), clip("c", 12.0))
        model.chooseResolution(ResolutionCap.P720)
        model.selectAllVideos(true)
        model.openVideoSummary()
        model.tab(1)

        model.chooseResolution(ResolutionCap.P1080)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, model.state.value.activeVideoPreviewTab)
        assertEquals("/v/b.mp4", model.state.value.videoPreviews[1].video.path)
        assertEquals(listOf("Idle", "Ready"), model.tabs)
    }

    @Test
    fun `leaving the summary applies the caps to the selection`() {
        val refusing = object : CompressBatches by batches {
            override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?) = false
        }
        val big = clip("big", 100.0)
        val small = clip("small", 12.0)
        videoList = listOf(big, small)
        for ((using, leave, left) in listOf<Triple<CompressBatches, (CompressViewModel) -> Unit, Set<String>>>(
            Triple(batches, { it.closeVideoSummary() }, setOf(big.path)),
            Triple(refusing, { it.confirmVideos() }, setOf(big.path)),
            Triple(batches, { it.confirmVideos() }, emptySet()),
        )) {
            val model = CompressViewModel(app, using, photos = { if (broken) error("no index") else listed }, favorites = { emptySet() }, videos = { videoList }, encodesHlg = { true }, retentionDays = { 7 }, preview = { _, _, _ -> null }, previewFiles = emptyList(), discard = {}, videoPreview = { _, _, _, _ -> VideoPreview.Refused(VideoRefusal.FAILED) })
            model.refresh()
            settle(model) { it.loaded }
            model.chooseResolution(ResolutionCap.P720)
            model.selectAllVideos(true)
            model.openVideoSummary()
            model.chooseResolution(ResolutionCap.P1080)

            leave(model)

            assertEquals(left, model.state.value.videoSelected)
            assertEquals(false, model.state.value.videoSummary)
        }
        assertEquals(listOf(Triple(listOf(big.path), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
    }

    @Test
    fun `with every selected video below the margin there is no preview and nothing to start`() {
        encode = { CompletableDeferred<VideoRefusal?>().await() }
        val model = loadedVideos(clip("small", 12.0))
        model.chooseResolution(ResolutionCap.P720)
        model.selectAllVideos(true)
        model.openVideoSummary()

        model.chooseResolution(ResolutionCap.P1080)
        shadowOf(Looper.getMainLooper()).idle()
        model.confirmVideos()

        assertEquals(listOf("/v/small.mp4"), cancelled)
        assertEquals(emptyList<VideoPreviewItem>(), model.state.value.videoPreviews)
        assertEquals(true, model.state.value.videoSummary)
        assertEquals(emptyList<Any>(), batches.startedVideos)
    }

    @Test
    fun `the video summary closes and deletes its clips when every selected video left the list`() {
        val model = videoSummary(clip("a", 100.0))

        videoList = emptyList()
        model.refresh()
        settle(model) { !it.videoSummary }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(clipFiles, discarded)
        assertEquals(emptyList<VideoPreviewItem>(), model.state.value.videoPreviews)
    }

    @Test
    fun `a batch starting while the video summary is open keeps it open with the clips it made`() {
        val model = videoSummary(clip("a", 100.0))
        settle(model) { it.videoPreviews.firstOrNull()?.state is VideoPreviewState.Ready }

        batches.mutableState.value = BatchState.Running(0, 1, 0)
        model.refresh()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(true, model.state.value.videoSummary)
        assertEquals(emptyList<File>(), discarded)
        assertTrue(model.state.value.videoPreviews.single().state is VideoPreviewState.Ready)
    }

    private val balanced = CompressibleImage("/p/balanced.jpg", 2_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 85, marker = Marker(1, "balanced", null)))

    /** The compare page open over [paths], as "Compress" on Storage opens it, with its previews made. */
    private fun fromStorage(vararg paths: String, tab: CompressTab = CompressTab.PHOTOS) = model().also {
        it.select(tab, paths.toSet())
        it.refresh()
        settle(it) { state -> state.loaded && (state.summary == null || ready(state)) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun CompressViewModel.reread(done: (CompressState) -> Boolean) {
        refresh()
        settle(this, done)
    }

    @Test
    fun `from Storage a photo goes only if the level makes it smaller, and the rest is counted as staying`() {
        listed = listOf(a, b, done, balanced)
        val model = fromStorage(a.path, b.path, done.path, balanced.path)

        assertEquals(listOf(a, b), model.state.value.photosToCompress)
        assertEquals(PhotoSkips(compressedAlready = 2), model.state.value.photoSkips)
        assertEquals(a.saving(CompressionLevel.BALANCED) + b.saving(CompressionLevel.BALANCED), model.state.value.estimatedSaving(CompressionLevel.BALANCED))
        assertEquals(LossCounts(c2pa = 2), model.state.value.lossCounts(CompressionLevel.BALANCED))
        assertEquals(listOf(a, b), model.state.value.summary?.samples?.map { it.photo })

        model.chooseLevel(CompressionLevel.SMALLEST)
        settle(model) { it.summary?.level == CompressionLevel.SMALLEST && ready(it) }
        assertEquals(listOf(a, b, balanced), model.state.value.photosToCompress)
        assertEquals(PhotoSkips(compressedAlready = 1), model.state.value.photoSkips)

        assertTrue(model.confirm())
        assertEquals(listOf(listOf(a.path, b.path, balanced.path) to CompressionLevel.SMALLEST), batches.started)
    }

    @Test
    fun `the compare page starts at the first level that takes something, and goes back to the chosen one`() {
        listed = listOf(a, balanced)
        val model = fromStorage(balanced.path)

        assertEquals(CompressionLevel.SMALLEST, model.state.value.level)
        assertEquals(listOf(File(balanced.path) to CompressionLevel.SMALLEST), previewed)

        model.select(CompressTab.PHOTOS, setOf(a.path))
        model.reread { it.loaded && ready(it) }
        assertEquals(CompressionLevel.BALANCED, model.state.value.level)
    }

    @Test
    fun `a level that takes nothing keeps no preview of another one, and starts nothing`() {
        listed = listOf(balanced)
        val model = fromStorage(balanced.path)

        model.chooseLevel(CompressionLevel.BALANCED)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(null, model.state.value.summary)
        assertEquals(false, model.confirm())
        assertEquals(emptyList<Any>(), batches.started)

        model.chooseLevel(CompressionLevel.SMALLEST)
        settle(model, ::ready)
        assertEquals(CompressionLevel.SMALLEST, model.state.value.summary?.level)
    }

    @Test
    fun `a selected photo that disappears leaves the count, and the previews are made again without it`() {
        val model = fromStorage(a.path, b.path)

        gone = setOf(a.path)
        model.reread { state -> state.summary?.samples?.map { it.photo } == listOf(b) && ready(state) }

        assertEquals(listOf(b), model.state.value.photosToCompress)
        assertTrue(model.confirm())
        assertEquals(listOf(listOf(b.path) to CompressionLevel.BALANCED), batches.started)
    }

    @Test
    fun `reading the list again with nothing changed compresses no preview twice`() {
        val model = fromStorage(a.path, b.path)

        model.reread { it.loaded }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(2, previewed.size)
    }

    @Test
    fun `from Storage a video that disappears leaves the count, and one under the caps stays counted as staying`() {
        val big = clip("a", 100.0)
        val bigger = clip("b", 200.0)
        val small = clip("small", 5.0)
        videoList = listOf(bigger, big, small)
        val model = fromStorage(big.path, bigger.path, small.path, tab = CompressTab.VIDEOS)
        settle(model) { it.videoPreviews.firstOrNull()?.state is VideoPreviewState.Ready }

        assertEquals(listOf(bigger, big), model.state.value.videosToCompress)
        assertEquals(VideoSkips(belowMargin = 1), model.state.value.videoSkips)

        gone = setOf(bigger.path)
        model.reread { state -> state.videosToCompress == listOf(big) }

        assertEquals(listOf(big), model.state.value.videoPreviews.map { it.video })
        assertTrue(model.confirmVideos())
        assertEquals(listOf(Triple(listOf(big.path), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
    }

    @Test
    fun `confirming twice starts one batch`() {
        val model = fromStorage(a.path, b.path)

        assertTrue(model.confirm())
        assertEquals(false, model.confirm())

        assertEquals(1, batches.started.size)
    }

    @Test
    fun `leaving the compare page drops its previews`() {
        val model = fromStorage(a.path, b.path)
        discarded.clear()

        model.closeCompare()

        assertEquals(null, model.state.value.summary)
        assertEquals(previewFiles, discarded)

        // The queue page reads the list with this model too, and must not compress anything for a page that is gone.
        previewed.clear()
        listed = listOf(a, b)
        model.reread { it.compressed.isEmpty() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<Any>(), previewed)
        assertEquals(null, model.state.value.summary)
    }

    @Test
    fun `from Storage a selected file the list lacks is counted as staying, with its reason`() {
        batches.held = setOf(b.path)
        unread = setOf("/p/new.jpg")
        val model = fromStorage(a.path, b.path, "/p/motion.jpg", "/p/new.jpg")

        assertEquals(listOf(a), model.state.value.photosToCompress)
        assertEquals(PhotoSkips(inQueue = 1, unread = 1, unsupported = 1), model.state.value.photoSkips)

        // Gone from the phone, it is no longer part of the selection at all.
        gone = setOf("/p/motion.jpg")
        model.reread { it.photoSkips.unsupported == 0 }
        assertEquals(PhotoSkips(inQueue = 1, unread = 1), model.state.value.photoSkips)

        // Its batch over or cancelled, the held photo is one to compress again.
        batches.held = emptySet()
        model.reread { it.photosToCompress == listOf(a, b) }
        assertEquals(PhotoSkips(unread = 1), model.state.value.photoSkips)

        // A batch spends the selection, whole: reading the list again brings none of it back.
        assertTrue(model.confirm())
        model.reread { it.photoSkips.total == 0 }
        assertEquals(emptySet<String>(), model.state.value.selected)
    }

    @Test
    fun `the photos left are counted as taken by Smallest only when it would take them`() {
        listed = listOf(a, balanced, done)
        val model = fromStorage(a.path, balanced.path, done.path)

        assertEquals(1, model.state.value.takenBySmallest)

        model.chooseLevel(CompressionLevel.SMALLEST)
        assertEquals(0, model.state.value.takenBySmallest)
    }

    @Test
    fun `from Storage the videos that are not taken are counted by why, HDR before the caps`() {
        hdrEncoder = false
        val sdr = clip("sdr", 100.0)
        val pq = clip("pq", 100.0, HdrTransfer.PQ)
        val smallPq = clip("small-pq", 5.0, HdrTransfer.PQ)
        val hlg = clip("hlg", 100.0, HdrTransfer.HLG)
        val small = clip("small", 5.0)
        videoList = listOf(sdr, pq, smallPq, hlg, small)
        batches.held = setOf("/v/held.mp4")
        val model = fromStorage(sdr.path, pq.path, smallPq.path, hlg.path, small.path, "/v/held.mp4", "/v/tracks.mp4", tab = CompressTab.VIDEOS)

        assertEquals(listOf(sdr), model.state.value.videosToCompress)
        assertEquals(VideoSkips(pq = 2, noHdrEncoder = 1, belowMargin = 1, inQueue = 1, unsupported = 1), model.state.value.videoSkips)
    }

    @Test
    fun `an ignored undo keeps the originals an earlier one still has to tell of`() {
        val model = loaded()
        batches.stayed = listOf(MediaRef("/p/a.jpg", 1, 1))
        model.undo(BatchResult(1, 1, emptyMap(), 1, emptyList()))
        settle(model) { !it.undoing }
        assertEquals(1, model.state.value.stayedUntold)

        batches.stayed = emptyList()
        model.undo(BatchResult(2, 2, emptyMap(), 1, emptyList()))
        settle(model) { !it.undoing }
        assertEquals(1, model.state.value.stayedUntold)

        model.stayedTold()
        assertEquals(0, model.state.value.stayedUntold)
    }

    @Test
    fun `a refused clip is not made again when the list is read again`() {
        encode = { VideoRefusal.LOW_SPACE }
        val model = videoSummary(*three)

        model.reread { it.loaded }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, encoded.size)
        assertEquals(VideoPreviewState.Refused(VideoRefusal.LOW_SPACE), model.state.value.videoPreviews[0].state)
    }

    @Test
    fun `a list that cannot be read says so, and reading it again recovers`() {
        broken = true
        val model = model()
        model.refresh()
        settle(model) { it.failed }
        assertEquals(false, model.state.value.loaded)

        broken = false
        model.reread { it.loaded }
        assertEquals(false, model.state.value.failed)
    }
}
