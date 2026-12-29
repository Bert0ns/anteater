package io.github.bert0ns.anteater.widget

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.Stats
import io.github.bert0ns.anteater.review.Overview
import io.github.bert0ns.anteater.review.Review
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetFiguresStoreTest {
    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val preferences = app.getSharedPreferences("widget_figures_test", Context.MODE_PRIVATE)

    private fun store(read: suspend () -> Map<MediaType, Overview>) = WidgetFiguresStore({ preferences }, { app.lastScan }, read)

    private fun overviews(bytes: Long) = MediaType.entries.associateWith { Overview(emptyList(), bytes) }

    private fun WidgetFiguresStore.photos() = read()!!.byType.getValue(MediaType.IMAGE)

    @Test
    fun `first placement rebuilds figures with ordered rows and each file counted once`() = runBlocking {
        suspend fun flag(ref: MediaRef, detector: String, category: Category) {
            app.index.record(ref)
            app.index.setSignals(ref.path, detector, 1, listOf(Signal(detector, 1, category, 0.95f)))
        }
        val photo = MediaRef("/sdcard/private.jpg", 1_000, 1)
        flag(photo, "blur", Category.BLURRY)
        flag(photo, "screenshot", Category.SCREENSHOT)
        flag(MediaRef("/sdcard/document.jpg", 20, 1), "document", Category.DOCUMENT)
        flag(MediaRef("/sdcard/private.mp4", 2_000, 1, MediaType.VIDEO), "short_clips", Category.SHORT_CLIPS)
        flag(MediaRef("/sdcard/private.opus", 30, 1, MediaType.AUDIO), "short_audio", Category.SHORT_AUDIO)
        flag(MediaRef("/sdcard/private.apk", 40, 1, MediaType.FILE), "installed_apk", Category.INSTALLED_APK)

        val review = Review(app.index, app.trash)
        val store = store(review::cleanOverviews)
        assertNull(store.read())
        preferences.edit { putString("figures", "truncated record") }
        assertNull(store.read())

        val notifications = mutableListOf<WidgetFigures?>()
        store.onFiguresChanged = { notifications += store.read() }
        store.refreshForFirstWidget()
        val record = store(review::cleanOverviews).read()!!
        assertEquals(
            listOf(
                WidgetCategoryFigures(Category.DOCUMENT, 1, 20),
                WidgetCategoryFigures(Category.BLURRY, 1, 1_000),
                WidgetCategoryFigures(Category.SCREENSHOT, 1, 1_000),
            ),
            record.byType.getValue(MediaType.IMAGE).categories,
        )
        assertEquals(listOf(1_020L, 2_000L, 30L, 40L), MediaType.entries.map { record.byType.getValue(it).freeableBytes })
        assertFalse(preferences.getString("figures", "")!!.contains("/sdcard"))
        assertFalse(preferences.getString("figures", "")!!.contains("private"))
        store.refreshForFirstWidget()
        assertEquals(listOf(record), notifications)
    }

    @Test
    fun `a background refresh skips the index when the launcher has no widgets`() = runBlocking {
        val store = store { throw AssertionError("read the index without a widget") }
        store.refreshForPlacedWidget()
        assertNull(store.read())
    }

    @Test
    fun `a scan that read before a review cannot put the old figures back`() = runBlocking {
        withTimeout(10_000) {
            val path = "/sdcard/blurry.jpg"
            app.index.record(MediaRef(path, 1_000, 1))
            app.index.setSignals(path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            val captured = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val scan = Review(app.index, app.trash).apply {
                readImages = {
                    app.index.indexedMedia().also {
                        captured.complete(Unit)
                        resume.await()
                    }
                }
            }
            val store = store(scan::cleanOverviews)
            store.isWidgetPlaced = { true }
            val notifications = AtomicInteger()
            store.onFiguresChanged = { notifications.incrementAndGet() }

            val finishingScan = async { store.refreshForPlacedWidget() }
            captured.await()
            app.index.setReviewState(path, ReviewState.KEPT)
            val review = Review(app.index, app.trash)
            withContext(Dispatchers.IO) {
                val finishingReview = async(start = CoroutineStart.UNDISPATCHED) {
                    store.record {
                        // This read cannot get to the index before the scan has published its earlier snapshot.
                        assertEquals(1_000L, store.read()?.byType?.getValue(MediaType.IMAGE)?.freeableBytes)
                        review.cleanOverviews()
                    }
                }
                resume.complete(Unit)
                finishingReview.await()
            }
            finishingScan.await()
            assertEquals(0L, store.read()!!.byType.getValue(MediaType.IMAGE).freeableBytes)
            // Clean does not wait for its call to the widgets.
            while (notifications.get() < 2) yield()
            assertEquals(2, notifications.get())
        }
    }

    /** Runs [write] with figures of 1 byte, and starts a scan after it has begun and before it has read them. */
    private fun scanStartsDuring(store: WidgetFiguresStore, write: suspend (read: suspend () -> Map<MediaType, Overview>) -> Unit) = runBlocking {
        withTimeout(10_000) {
            store.isWidgetPlaced = { true }
            val told = CompletableDeferred<Unit>()
            val end = CompletableDeferred<Unit>()
            val scan = async(Dispatchers.IO, CoroutineStart.LAZY) {
                app.lastScan.run {
                    store.refreshScanStateForPlacedWidget()
                    told.complete(Unit)
                    end.await()
                    Stats()
                }
            }
            write {
                scan.start()
                while (!app.lastScan.unfinished(ScanKind.IMAGES)) yield()
                overviews(1)
            }
            told.await()
            assertEquals(1L, store.photos().freeableBytes)
            assertTrue(store.photos().scanUnfinished)
            end.complete(Unit)
            scan.await()
        }
    }

    @Test
    fun `a scan that starts while Clean reads its figures keeps the new ones`() {
        val store = store { overviews(5) }
        runBlocking { store.refreshForFirstWidget() }
        scanStartsDuring(store) { read -> store.record(read) }
    }

    @Test
    fun `a scan that starts while the first widget gets its figures leaves them there`() {
        var read: suspend () -> Map<MediaType, Overview> = { throw AssertionError("no reader yet") }
        val store = store { read() }
        scanStartsDuring(store) {
            read = it
            store.refreshForFirstWidget()
        }
    }

    @Test
    fun `a failed scan shows as unfinished, and the next good one clears it`() = runBlocking {
        val store = store { overviews(0) }
        store.isWidgetPlaced = { true }
        app.lastScan.record(Stats(), finishedAt = 1)
        store.refreshForFirstWidget()
        assertTrue(store.read()!!.byType.values.none { it.scanUnfinished })

        app.lastScan.recordFailure()
        store.refreshScanStateForPlacedWidget()
        assertTrue(store.read()!!.byType.values.all { it.scanUnfinished })

        app.lastScan.record(Stats(), finishedAt = 2)
        store.refreshScanStateForPlacedWidget()
        assertTrue(store.read()!!.byType.values.none { it.scanUnfinished })
    }

    @Test
    fun `Clean does not wait for the widgets, and a worker does`() = runBlocking {
        withTimeout(10_000) {
            val store = store { overviews(2) }
            store.isWidgetPlaced = { true }
            val drawn = CompletableDeferred<Unit>()
            val drawing = CompletableDeferred<Unit>()
            val drawnForClean = CompletableDeferred<Unit>()
            store.onFiguresChanged = { drawnForClean.await() }
            assertEquals(1L, store.record { overviews(1) }.getValue(MediaType.IMAGE).freeableBytes)
            drawnForClean.complete(Unit)

            store.onFiguresChanged = {
                drawing.complete(Unit)
                drawn.await()
            }
            val worker = async { store.refreshForPlacedWidget() }
            drawing.await()
            repeat(10) { yield() }
            assertFalse(worker.isCompleted)
            drawn.complete(Unit)
            worker.await()
        }
    }

    @Test
    fun `a slow drawing of older figures ends before the newer ones are drawn`() = runBlocking {
        withTimeout(10_000) {
            val store = store { overviews(2) }
            store.isWidgetPlaced = { true }
            val drawing = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val drawn = CopyOnWriteArrayList<Long>()
            store.onFiguresChanged = {
                val bytes = store.photos().freeableBytes
                if (bytes == 1L) {
                    drawing.complete(Unit)
                    resume.await()
                }
                drawn += bytes
            }
            store.record { overviews(1) }
            drawing.await()
            val worker = async { store.refreshForPlacedWidget() }
            while (store.photos().freeableBytes != 2L) yield()
            delay(100)
            assertEquals(emptyList<Long>(), drawn)
            resume.complete(Unit)
            worker.await()
            assertEquals(listOf(1L, 2L), drawn)
        }
    }

    @Test
    fun `a request that runs out of memory leaves the next one working`() = runBlocking {
        withTimeout(10_000) {
            val store = store { overviews(0) }
            store.isWidgetPlaced = { true }
            val told = CompletableDeferred<Unit>()
            store.onFiguresChanged = { told.complete(Unit) }
            val failing = CompletableDeferred<Unit>()
            store.requestRefresh {
                failing.complete(Unit)
                throw OutOfMemoryError()
            }
            failing.await()
            store.requestRefresh { overviews(7) }
            told.await()
            assertEquals(7L, store.photos().freeableBytes)
        }
    }

    @Test
    fun `requests that come during a ranking become one, with the last change`() = runBlocking {
        withTimeout(10_000) {
            val reads = AtomicInteger()
            val reading = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val told = CompletableDeferred<Unit>()
            val store = store { overviews(0) }
            store.isWidgetPlaced = { true }
            store.onFiguresChanged = { if (store.photos().freeableBytes == 20L) told.complete(Unit) }
            store.requestRefresh {
                reads.incrementAndGet()
                reading.complete(Unit)
                resume.await()
                overviews(100)
            }
            reading.await()
            for (step in 1L..20L) {
                store.requestRefresh {
                    reads.incrementAndGet()
                    overviews(step)
                }
            }
            resume.complete(Unit)
            told.await()
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun `a worker stopped during the last refresh leaves at once, and the refresh still ends`() = runBlocking {
        withTimeout(10_000) {
            val reading = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val told = CompletableDeferred<Unit>()
            val store = store {
                reading.complete(Unit)
                resume.await()
                overviews(3)
            }
            store.isWidgetPlaced = { true }
            store.onFiguresChanged = { told.complete(Unit) }
            val worker = launch { store.refreshForPlacedWidget() }
            reading.await()
            worker.cancelAndJoin()
            assertNull(store.read())
            resume.complete(Unit)
            told.await()
            assertEquals(3L, store.photos().freeableBytes)
        }
    }
}
