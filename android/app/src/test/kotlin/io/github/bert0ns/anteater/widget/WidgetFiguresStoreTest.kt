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
import io.github.bert0ns.anteater.review.Review
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetFiguresStoreTest {
    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val preferences = app.getSharedPreferences("widget_figures_test", Context.MODE_PRIVATE)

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
        val store = WidgetFiguresStore(preferences, app.lastScan, review::cleanOverviews)
        assertNull(store.read())
        preferences.edit { putString("figures", "truncated record") }
        assertNull(store.read())

        val notifications = mutableListOf<WidgetFigures?>()
        store.onFiguresChanged = { notifications += store.read() }
        store.refreshForFirstWidget()
        val record = WidgetFiguresStore(preferences, app.lastScan, review::cleanOverviews).read()!!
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
        val store = WidgetFiguresStore(preferences, app.lastScan) { throw AssertionError("read the index without a widget") }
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
            val store = WidgetFiguresStore(preferences, app.lastScan, scan::cleanOverviews)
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
            assertEquals(2, notifications.get())
        }
    }
}
