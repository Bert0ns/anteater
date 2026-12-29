package io.github.bert0ns.anteater.ui

import android.content.Context
import android.os.Looper
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.BatchKind
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.Stats
import io.github.bert0ns.anteater.ranker.Preset
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.review.PAGE_SIZE
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.sources.FakeMediaStore
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.ExpiredPurge
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun blurry(path: String, score: Float) = runBlocking {
        app.index.record(MediaRef(path, 1_000, 1L))
        app.index.setSignals(path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, score)))
    }

    private fun paths(model: ReviewViewModel) = model.state.value.page.flatMap { group -> group.images.map { it.image.path } }

    private fun widgetPhotoBytes() = app.widgetFigures.read()?.byType?.getValue(MediaType.IMAGE)?.freeableBytes

    /** The view model changes state on its own scope: run the main looper until the change is done. */
    private fun settle(model: ReviewViewModel, done: (ReviewViewModel) -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!model.state.value.loading && done(model)) return
            Thread.sleep(10)
        }
        throw AssertionError("never settled: ${model.state.value}")
    }

    @Test
    fun `skipping a page shows the next candidates, reviews nothing, and the skipped come back when reopened`() {
        repeat(PAGE_SIZE) { blurry("/sdcard/a$it.jpg", 0.9f) }
        blurry("/sdcard/b.jpg", 0.5f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }

        model.skip(shownIds(model))
        settle(model) { paths(it) == listOf("/sdcard/b.jpg") }

        assertEquals(1, model.state.value.remaining)
        assertNull(model.state.value.lastDecision)
        runBlocking {
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState("/sdcard/a0.jpg"))
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState("/sdcard/b.jpg"))
        }

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        // Reopening within the same process keeps skips and page (#723).
        model.open(Category.BLURRY)
        settle(model) { paths(it) == listOf("/sdcard/b.jpg") }
        assertEquals(1, model.state.value.remaining)

        // Leaving the end page clears the category's session so skipped candidates return on reopen.
        model.skip(shownIds(model))
        settle(model) { it.state.value.end != null }
        model.leaveEnd(CleanTab.PHOTOS)
        settle(model) { it.state.value.screen == Screen.Home }
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        assertEquals(PAGE_SIZE + 1, model.state.value.remaining)
    }

    @Test
    fun `a second skip of the page already skipped does not skip the next one unseen`() {
        repeat(PAGE_SIZE) { blurry("/sdcard/a$it.jpg", 0.9f) }
        blurry("/sdcard/b.jpg", 0.5f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        val shown = shownIds(model)

        model.skip(shown)
        model.skip(shown)
        settle(model) { paths(it) == listOf("/sdcard/b.jpg") }

        assertEquals(1, model.state.value.remaining)
    }

    @Test
    fun `the page number counts the pages applied or skipped, and an undo goes back to the page it undoes`() {
        twoPages(more = PAGE_SIZE + 1)
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash()))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        val all = PAGE_SIZE * 2 + 1
        fun position() = model.state.value.run { listOf(pageNumber, pageCount, categoryTotal) }
        assertEquals(listOf(1, 3, all), position())

        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        assertEquals(listOf(2, 3, all), position())
        val turn = model.state.value.pageTurn

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf(1, 3, all), position())
        assertEquals(turn + 1, model.state.value.pageTurn) // the page that comes back opens at its top

        model.skip(shownIds(model))
        settle(model) { it.state.value.skipped.isNotEmpty() && !it.state.value.loading }
        assertEquals(listOf(2, 3, all), position())

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        // Reopening preserves the page and skipped groups (#723).
        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && !it.state.value.loading }
        assertEquals(listOf(2, 3, all), position())
    }

    @Test
    fun `keeping a group takes the marks off its photos and leaves the others, however often it is asked`() {
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { it.state.value.marked.size == 2 }

        model.keep(setOf("/sdcard/a.jpg"))
        model.keep(setOf("/sdcard/a.jpg"))
        settle(model) { it.state.value.marked == setOf("/sdcard/b.jpg") }
    }

    @Test
    fun `applying or undoing after a skip keeps the skipped images out`() {
        repeat(PAGE_SIZE) { blurry("/sdcard/a$it.jpg", 0.9f) }
        blurry("/sdcard/b.jpg", 0.5f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        model.skip(shownIds(model))
        settle(model) { paths(it) == listOf("/sdcard/b.jpg") }

        // The file is not on disk, so nothing moves, but the page is rebuilt and the decision can be undone.
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        assertEquals(listOf("/sdcard/b.jpg"), paths(model))
        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf("/sdcard/b.jpg"), paths(model))
    }

    @Test
    fun `applyPage on a near-duplicate group does not mark sticker or blurry candidates as kept`() {
        val best = "/sdcard/best.jpg"
        val blurry = "/sdcard/blurry.jpg"
        val sticker = "/sdcard/sticker.jpg"
        val plain = "/sdcard/plain.jpg"

        runBlocking {
            app.index.record(MediaRef(best, 1_000, 1L))
            app.index.setSignals(
                best,
                "near_duplicate",
                2,
                listOf(Signal("near_duplicate", 2, Category.NEAR_DUPLICATE, 0f, mapOf(GROUP_KEY to "g", ROLE_KEY to Role.BEST.value))),
            )

            app.index.record(MediaRef(plain, 1_000, 1L))
            app.index.setSignals(
                plain,
                "near_duplicate",
                2,
                listOf(Signal("near_duplicate", 2, Category.NEAR_DUPLICATE, 0.8f, mapOf(GROUP_KEY to "g", ROLE_KEY to Role.INFERIOR.value))),
            )

            app.index.record(MediaRef(blurry, 1_000, 1L))
            app.index.setSignals(
                blurry,
                "near_duplicate",
                2,
                listOf(Signal("near_duplicate", 2, Category.NEAR_DUPLICATE, 0.8f, mapOf(GROUP_KEY to "g", ROLE_KEY to Role.INFERIOR.value))),
            )
            app.index.setSignals(blurry, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))

            app.index.record(MediaRef(sticker, 1_000, 1L))
            app.index.setSignals(
                sticker,
                "near_duplicate",
                2,
                listOf(Signal("near_duplicate", 2, Category.NEAR_DUPLICATE, 0.8f, mapOf(GROUP_KEY to "g", ROLE_KEY to Role.INFERIOR.value))),
            )
            app.index.setSignals(sticker, "sticker", 1, listOf(Signal("sticker", 1, Category.STICKER, 1f)))
        }

        val model = ReviewViewModel(app)
        model.open(Category.NEAR_DUPLICATE)
        settle(model) { paths(it).isNotEmpty() }

        assertEquals(listOf(best, plain, blurry).sorted(), paths(model).sorted())

        if (plain in model.state.value.marked) model.toggle(MediaRef(plain, 1_000, 1L))
        if (blurry in model.state.value.marked) model.toggle(MediaRef(blurry, 1_000, 1L))
        settle(model) { model.state.value.marked.isEmpty() }

        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }

        runBlocking {
            assertEquals(ReviewState.KEPT, app.index.reviewState(best))
            assertEquals(ReviewState.KEPT, app.index.reviewState(plain))
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState(blurry))
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState(sticker))
        }
    }

    @Test
    fun `grouping a category by date reorders its page, keeps the user's marks, and is remembered for that category`() {
        blurry("/sdcard/old.jpg", 0.9f)
        blurry("/sdcard/new.jpg", 0.5f)
        runBlocking {
            app.index.setMetadata("/sdcard/old.jpg", ImageMetadata(10, 10, "image/jpeg", capturedAt = LocalDateTime.of(2020, 1, 1, 12, 0)))
            app.index.setMetadata("/sdcard/new.jpg", ImageMetadata(10, 10, "image/jpeg", capturedAt = LocalDateTime.of(2026, 1, 1, 12, 0)))
        }
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }
        assertEquals(ReviewOrder.OFF, model.state.value.reviewOrder)
        assertEquals(listOf("/sdcard/old.jpg", "/sdcard/new.jpg"), paths(model))
        model.toggle(model.state.value.page.first().images.single().image) // keep old.jpg

        model.setReviewOrder(ReviewOrder.MONTH)
        settle(model) { it.state.value.reviewOrder == ReviewOrder.MONTH }

        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/old.jpg"), paths(model))
        assertEquals(setOf("/sdcard/new.jpg"), model.state.value.marked)
        val next = ReviewViewModel(app)
        next.open(Category.BLURRY)
        settle(next) { paths(it).size == 2 }
        assertEquals(ReviewOrder.MONTH, next.state.value.reviewOrder)
        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/old.jpg"), paths(next))
        next.open(Category.SCREENSHOT)
        settle(next) { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }
        assertEquals(ReviewOrder.OFF, next.state.value.reviewOrder)
    }

    @Test
    fun `the date order holds after skipping, applying and undoing`() {
        listOf("old" to (0.9f to 2020), "mid" to (0.7f to 2024), "new" to (0.5f to 2026)).forEach { (name, found) ->
            val (score, year) = found
            blurry("/sdcard/$name.jpg", score)
            runBlocking { app.index.setMetadata("/sdcard/$name.jpg", ImageMetadata(10, 10, "image/jpeg", capturedAt = LocalDateTime.of(year, 1, 1, 12, 0))) }
        }
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }
        model.setReviewOrder(ReviewOrder.MONTH)
        settle(model) { it.state.value.reviewOrder == ReviewOrder.MONTH }
        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/mid.jpg", "/sdcard/old.jpg"), paths(model))

        model.skip(setOf("/sdcard/mid.jpg"))
        settle(model) { paths(it).size == 2 }
        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/old.jpg"), paths(model))

        // The files are not on disk, so nothing moves, but the page is rebuilt and the decision can be undone.
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/old.jpg"), paths(model))

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf("/sdcard/new.jpg", "/sdcard/old.jpg"), paths(model))
    }

    @Test
    fun `a category without the control ignores a date order`() {
        val model = ReviewViewModel(app)
        model.open(Category.STICKER)
        settle(model) { it.state.value.screen == Screen.Category(Category.STICKER) }

        model.setReviewOrder(ReviewOrder.DAY)
        settle(model) { true }

        assertEquals(ReviewOrder.OFF, model.state.value.reviewOrder)
    }

    @Test
    fun `sorting a category by size is remembered, and the home total counts each image once`() {
        blurry("/sdcard/small.jpg", 0.9f) // the index says 1,000 bytes
        runBlocking { app.index.record(MediaRef("/sdcard/large.jpg", 5_000, 1L)) }
        runBlocking {
            app.index.setSignals("/sdcard/large.jpg", "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.5f)))
            app.index.setSignals("/sdcard/large.jpg", "shot", 1, listOf(Signal("shot", 1, Category.SCREENSHOT, 0.9f)))
        }
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.categories.isNotEmpty() }
        assertEquals(6_000L, model.state.value.freeableBytes)

        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }
        model.setReviewOrder(ReviewOrder.SIZE)
        settle(model) { it.state.value.reviewOrder == ReviewOrder.SIZE }

        assertEquals(listOf("/sdcard/large.jpg", "/sdcard/small.jpg"), paths(model))
        model.open(Category.STICKER)
        settle(model) { it.state.value.screen == Screen.Category(Category.STICKER) }
        model.setReviewOrder(ReviewOrder.SIZE)
        settle(model) { it.state.value.reviewOrder == ReviewOrder.SIZE }
        val next = ReviewViewModel(app)
        next.open(Category.STICKER)
        settle(next) { it.state.value.screen == Screen.Category(Category.STICKER) }
        assertEquals(ReviewOrder.SIZE, next.state.value.reviewOrder)
    }

    /** A file in a trash of its own, trashed [daysAgo] days ago (the trash reads its time from origin.properties). */
    private fun trashed(trash: AppTrash, volume: File, name: String, daysAgo: Long) = runBlocking {
        val image = File(volume, name).apply { writeText(name) }.toMediaRef()
        trash.moveToTrash(listOf(image))
        val origin = trash.trashed().single { it.original == image }.file.parentFile!!.resolve("origin.properties")
        val trashedAt = Instant.now() - Duration.ofDays(daysAgo)
        origin.writeText(
            origin.readLines().joinToString("\n") { line ->
                when {
                    line.startsWith("trashed_at=") -> "trashed_at=$trashedAt"
                    line.startsWith("seen_at=") -> "seen_at=$trashedAt"
                    else -> line
                }
            },
        )
    }

    private fun modelWithTrash(vararg daysAgo: Long): ReviewViewModel {
        val volume = folder.newFolder("storage")
        val trash = AppTrash({ listOf(volume) })
        daysAgo.forEach { trashed(trash, volume, "$it.jpg", it) }
        return ReviewViewModel(app, Review(app.index, trash))
    }

    @Test
    fun `lowering the retention asks first when images would be purged, and cancel keeps the setting`() {
        app.trashRetention.days = 90
        val model = modelWithTrash(20, 2)
        settle(model) { it.state.value.retentionDays == 90 }

        model.chooseRetention(7)
        settle(model) { it.state.value.pendingRetention != null }
        assertEquals(RetentionChange(days = 7, expiring = 1), model.state.value.pendingRetention)
        assertEquals(90, model.state.value.retentionDays)

        model.cancelRetention()
        assertNull(model.state.value.pendingRetention)
        assertEquals(90, model.state.value.retentionDays)
        assertEquals(90, app.trashRetention.days)

        model.chooseRetention(7)
        settle(model) { it.state.value.pendingRetention != null }
        model.confirmRetention()
        settle(model) { it.state.value.retentionDays == 7 }
        assertNull(model.state.value.pendingRetention)
        assertEquals(7, app.trashRetention.days)
    }

    @Test
    fun `raising the retention, or lowering it when nothing would expire, needs no confirmation`() {
        app.trashRetention.days = 30
        val model = modelWithTrash(2)
        settle(model) { it.state.value.retentionDays == 30 }

        model.chooseRetention(90)
        settle(model) { it.state.value.retentionDays == 90 }
        model.chooseRetention(14)
        settle(model) { it.state.value.retentionDays == 14 }

        assertNull(model.state.value.pendingRetention)
        assertEquals(14, app.trashRetention.days)
    }

    @Test
    fun `excluding a folder hides its images, and removing the exclusion from settings brings them back`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/Family/2020/b.jpg", 0.9f)
        blurry("/sdcard/Other/c.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }

        model.excludeFolder(MediaRef("/sdcard/Family/a.jpg", 1_000, 1L))
        settle(model) { paths(it) == listOf("/sdcard/Other/c.jpg") }
        assertEquals(1, model.state.value.remaining)

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        model.openSettings()
        settle(model) { it.state.value.excludedFolders == listOf("/sdcard/Family") }
        model.removeExcludedFolder("/sdcard/Family")
        settle(model) { it.state.value.excludedFolders.isEmpty() }

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }
    }

    @Test
    fun `excluding a folder keeps the marks the user changed on the page`() {
        blurry("/sdcard/A/a.jpg", 0.9f)
        blurry("/sdcard/A/b.jpg", 0.8f)
        blurry("/sdcard/B/c.jpg", 0.7f)
        blurry("/sdcard/C/d.jpg", 0.6f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 4 }
        model.toggle(MediaRef("/sdcard/A/a.jpg", 1_000, 1L))

        model.excludeFolder(MediaRef("/sdcard/C/d.jpg", 1_000, 1L))
        settle(model) { paths(it).size == 3 }

        assertEquals(setOf("/sdcard/A/b.jpg", "/sdcard/B/c.jpg"), model.state.value.marked)
    }

    @Test
    fun `undoing an exclusion brings the images back and keeps the marks`() {
        blurry("/sdcard/A/a.jpg", 0.9f)
        blurry("/sdcard/B/b.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }
        model.toggle(MediaRef("/sdcard/A/a.jpg", 1_000, 1L))

        model.excludeFolder(MediaRef("/sdcard/B/b.jpg", 1_000, 1L))
        settle(model) { it.state.value.lastExclusion == "/sdcard/B" }
        assertEquals(listOf("/sdcard/A/a.jpg"), paths(model))

        model.undoExclusion()
        settle(model) { paths(it).size == 2 }

        assertNull(model.state.value.lastExclusion)
        assertEquals(setOf("/sdcard/B/b.jpg"), model.state.value.marked)
        assertEquals(emptyList<String>(), runBlocking { app.index.excludedFolders() })
    }

    @Test
    fun `excluding a folder from the storage map takes it off the map and out of the review`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/Family/2020/b.jpg", 0.9f)
        blurry("/sdcard/Other/c.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        assertEquals(3, model.state.value.storageMap.single().count)

        model.excludeFolder("/sdcard/Family")
        settle(model) { it.state.value.lastExclusion == "/sdcard/Family" }

        assertEquals(listOf("/sdcard/Other"), model.state.value.storageMap.map { it.path })
        assertEquals(listOf("/sdcard/Family"), runBlocking { app.index.excludedFolders() })
        model.open(Category.BLURRY)
        settle(model) { paths(it) == listOf("/sdcard/Other/c.jpg") }
    }

    @Test
    fun `the storage map counts a video, and excluding its folder takes it off the map`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        runBlocking { app.index.record(MediaRef("/sdcard/Family/v.mp4", 9_000, 1L, MediaType.VIDEO)) }
        val model = ReviewViewModel(app)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        val root = model.state.value.storageMap.single()
        assertEquals(2, root.count)
        assertEquals(1, root.videoCount)
        assertEquals(9_000L, root.videoSize)

        model.excludeFolder("/sdcard/Family")
        settle(model) { it.state.value.lastExclusion != null }
        assertEquals(Folder.EMPTY, model.state.value.storageMap.single())

        model.undoExclusion()
        settle(model) { it.state.value.lastExclusion == null }
        val back = model.state.value.storageMap.single()
        assertEquals(1, back.videoCount)
        assertEquals(9_000L, back.videoSize)
    }

    @Test
    fun `settings counts the indexed images and videos, the ones in an excluded folder too`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        runBlocking {
            app.index.record(MediaRef("/sdcard/Family/v.mp4", 9_000, 1L, MediaType.VIDEO))
            app.index.record(MediaRef("/sdcard/Other/w.mp4", 4_000, 1L, MediaType.VIDEO))
        }
        val model = ReviewViewModel(app)
        model.openSettings()
        settle(model) { it.state.value.storage != null }
        assertEquals(MediaTotal(1, 1_000L), model.state.value.storage?.images)
        assertEquals(MediaTotal(2, 13_000L), model.state.value.storage?.videos)

        model.excludeFolder("/sdcard/Family")
        settle(model) { it.state.value.lastExclusion != null }
        model.openSettings()
        settle(model) { it.state.value.storage != null }
        assertEquals(MediaTotal(1, 1_000L), model.state.value.storage?.images)
        assertEquals(MediaTotal(2, 13_000L), model.state.value.storage?.videos)
    }

    @Test
    fun `undoing an exclusion made on the storage map puts the folder back on the map`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/Other/c.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        model.zoomStorageMap(model.state.value.storageMap.single().children.first())
        settle(model) { it.state.value.storageMap.size == 2 }
        model.excludeFolder("/sdcard/Family")
        settle(model) { it.state.value.lastExclusion != null }
        assertEquals(1, model.state.value.storageMap.size)

        model.undoExclusion()
        settle(model) { it.state.value.lastExclusion == null }

        assertEquals(2, model.state.value.storageMap.single().count)
        assertEquals(emptyList<String>(), runBlocking { app.index.excludedFolders() })
    }

    @Test
    fun `leaving the storage map after an exclusion shows the folder in settings`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/Other/c.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        model.excludeFolder("/sdcard/Family")
        settle(model) { it.state.value.lastExclusion != null }

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }

        assertEquals(listOf("/sdcard/Family"), model.state.value.excludedFolders)
    }

    @Test
    fun `the map opens from Storage, belongs to it, and Back at its root returns there`() {
        val model = ReviewViewModel(app)
        model.selectDestination(Destination.Storage)
        settle(model) { it.state.value.screen == Screen.Storage }

        model.openStorageMap()
        settle(model) { it.state.value.screen == Screen.StorageMap }
        assertEquals(Destination.Storage, model.state.value.destination)

        model.back()
        settle(model) { it.state.value.screen == Screen.Storage }
    }

    @Test
    fun `back from a page of Settings reads the list again, the analysis data included`() {
        val model = ReviewViewModel(app)
        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings && it.state.value.embeddingCount == 0 }
        model.openSettingsPage(Screen.About)
        settle(model) { it.state.value.screen == Screen.About }
        runBlocking {
            app.index.record(MediaRef("/sdcard/a.jpg", 1, 1L))
            app.index.setEmbeddings("clip", 1, mapOf("/sdcard/a.jpg" to floatArrayOf(1f)))
        }

        model.back()

        settle(model) { it.state.value.screen == Screen.Settings && it.state.value.embeddingCount == 1 }
    }

    @Test
    fun `Back from the root of a destination goes to clean`() {
        val model = ReviewViewModel(app)
        for (destination in listOf(Destination.Storage, Destination.Trash, Destination.Settings)) {
            model.selectDestination(destination)
            settle(model) { it.state.value.destination == destination }

            model.back()
            settle(model) { it.state.value.screen == Screen.Home }
        }
    }

    @Test
    fun `the bar switches between destinations`() {
        val model = ReviewViewModel(app)
        for (destination in Destination.entries) {
            model.selectDestination(destination)
            settle(model) { it.state.value.destination == destination }
        }
        assertEquals(Screen.Settings, model.state.value.screen)
    }

    @Test
    fun `a page opened over a destination belongs to it, and Back returns there`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val model = ReviewViewModel(app)

        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        assertEquals(Destination.Clean, model.state.value.destination)
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds }
        assertEquals(Destination.Settings, model.state.value.destination)
        model.back()
        settle(model) { it.state.value.screen == Screen.Settings }
    }

    @Test
    fun `Organize Downloads opened from settings belongs to it, and Back returns to settings`() {
        val model = ReviewViewModel(app)
        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }

        model.openOrganizeDownloads()
        settle(model) { it.state.value.screen == Screen.OrganizeDownloads }
        assertEquals(Destination.Settings, model.state.value.destination)

        model.back()
        settle(model) { it.state.value.screen == Screen.Settings }
    }

    @Test
    fun `the map keeps its zoom while the user is on another destination`() {
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/Other/c.jpg", 0.8f)
        val model = ReviewViewModel(app)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        val family = model.state.value.storageMap.single().children.single { it.path == "/sdcard/Family" }
        model.zoomStorageMap(family)
        settle(model) { it.state.value.storageMap.size == 2 }

        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Home }
        model.openStorageMap()
        settle(model) { it.state.value.screen == Screen.StorageMap }

        assertEquals(2, model.state.value.storageMap.size)
        assertEquals("/sdcard/Family", model.state.value.storageMap.last().path)
    }

    @Test
    fun `the widgets have the rows, the order and the totals of each tab of Clean`() {
        fun file(name: String, size: Long, type: MediaType, category: Category, evidence: Map<String, String> = emptyMap()) = runBlocking {
            app.index.record(MediaRef("/sdcard/$name", size, 1, type))
            app.index.setSignals("/sdcard/$name", category.value, 1, listOf(Signal(category.value, 1, category, 0.95f, evidence)))
        }
        fun copies(name: String, size: Long, type: MediaType) {
            file("1-$name", size, type, Category.EXACT_DUPLICATE, mapOf(GROUP_KEY to name, ROLE_KEY to Role.BEST.value))
            file("2-$name", size, type, Category.EXACT_DUPLICATE, mapOf(GROUP_KEY to name, ROLE_KEY to Role.INFERIOR.value))
        }
        copies("a.jpg", 10, MediaType.IMAGE)
        file("b.jpg", 500, MediaType.IMAGE, Category.BLURRY)
        file("c.jpg", 900, MediaType.IMAGE, Category.SCREENSHOT)
        copies("a.mp4", 20, MediaType.VIDEO)
        file("b.mp4", 700, MediaType.VIDEO, Category.SHORT_CLIPS)
        copies("a.opus", 30, MediaType.AUDIO)
        file("b.opus", 5, MediaType.AUDIO, Category.SHORT_AUDIO)
        copies("a.bin", 40, MediaType.FILE)
        file("b.apk", 50, MediaType.FILE, Category.INSTALLED_APK)
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanLoaded }

        val state = model.state.value
        val figures = app.widgetFigures.read()!!
        for (tab in CleanTab.entries) {
            val media = figures.byType.getValue(tab.mediaType)
            assertTrue("$tab has one row", media.categories.size > 1)
            assertEquals(state.cleanCategoriesFor(tab).map { Triple(it.category, it.count, it.bytes) }, media.categories.map { Triple(it.category, it.count, it.bytes) })
            assertEquals(state.freeableBytesFor(tab), media.freeableBytes)
        }
    }

    @Test
    fun `trashing and keeping on a phone updates widget figures before leaving the category, and Undo brings them back`() {
        app.widgetFigures.isWidgetPlaced = { true }
        val kept = MediaRef("/sdcard/keep.jpg", 1_000, 1)
        blurry(kept.path, 0.9f)
        blurry("/sdcard/trash.jpg", 0.9f)
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash()))
        model.refresh()
        settle(model) { it.state.value.freeableBytes == 2_000L }
        assertEquals(2_000L, widgetPhotoBytes())
        model.showPanel(false)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }

        model.toggle(kept)
        settle(model) { it.state.value.marked == setOf("/sdcard/trash.jpg") }
        model.applyPage(model.state.value.marked, setOf(kept.path))
        settle(model) { it.state.value.lastDecision != null && widgetPhotoBytes() == 0L }

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.page.isNotEmpty() && widgetPhotoBytes() == 2_000L }
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        assertEquals(2_000L, widgetPhotoBytes())
        assertEquals(model.state.value.freeableBytes, widgetPhotoBytes())
    }

    @Test
    fun `a threshold set in settings changes the lists at once, is stored, and reset restores the defaults`() {
        app.widgetFigures.isWidgetPlaced = { true }
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.6f)
        blurry("/sdcard/c.jpg", 0.45f)
        val model = ReviewViewModel(app)
        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds && it.state.value.thresholdCounts.isNotEmpty() }
        assertEquals(3, model.state.value.thresholdCounts[Category.BLURRY])

        model.setThreshold(Category.BLURRY, 0.7f)
        settle(model) { it.state.value.thresholds[Category.BLURRY] == 0.7f && widgetPhotoBytes() == 1_000L }

        assertEquals(1, model.state.value.thresholdCounts[Category.BLURRY])
        assertEquals(3, model.state.value.defaultCounts[Category.BLURRY])
        assertEquals(0.7f, app.thresholds.values[Category.BLURRY])
        model.back()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.back()
        settle(model) { it.state.value.screen == Screen.Home && it.state.value.categories.isNotEmpty() }
        assertEquals(1, model.state.value.categories.single { it.category == Category.BLURRY }.count)

        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds }
        model.resetThresholds()
        settle(model) { it.state.value.thresholds == THRESHOLDS && widgetPhotoBytes() == 3_000L }

        assertEquals(3, model.state.value.thresholdCounts[Category.BLURRY])
        assertEquals(THRESHOLDS, app.thresholds.values)
    }

    @Test
    fun `a preset picked in settings sets both sections and counts the lists again`() {
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.45f)
        val model = ReviewViewModel(app)
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds && it.state.value.thresholdCounts.isNotEmpty() }

        model.applyPreset(Preset.CONSERVATIVE)
        settle(model) { it.state.value.thresholds == Preset.CONSERVATIVE.thresholds }

        assertEquals(Preset.CONSERVATIVE.videoThresholds, model.state.value.videoThresholds)
        assertEquals(1, model.state.value.thresholdCounts[Category.BLURRY])
        assertEquals(2, model.state.value.defaultCounts[Category.BLURRY])
    }

    @Test
    fun `back from the thresholds returns to settings`() {
        val model = ReviewViewModel(app)
        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds }

        model.back()
        settle(model) { it.state.value.screen == Screen.Settings }
    }

    @Test
    fun `thresholdCounts and defaultCounts update when index changes while on Thresholds screen`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val model = ReviewViewModel(app)
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds && it.state.value.thresholdCounts.isNotEmpty() }
        assertEquals(1, model.state.value.thresholdCounts[Category.BLURRY])
        assertEquals(1, model.state.value.defaultCounts[Category.BLURRY])

        blurry("/sdcard/b.jpg", 0.9f)
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.thresholdCounts[Category.BLURRY] == 2 }

        assertEquals(2, model.state.value.thresholdCounts[Category.BLURRY])
        assertEquals(2, model.state.value.defaultCounts[Category.BLURRY])
    }

    private fun shownIds(model: ReviewViewModel) = model.state.value.page.map { it.id }.toSet()

    @Test
    fun `deleting the embeddings updates the count and keeps the candidates`() {
        blurry("/sdcard/a.jpg", 0.9f)
        runBlocking { app.index.setEmbeddings("clip", 1, mapOf("/sdcard/a.jpg" to floatArrayOf(1f))) }
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { paths(it) == listOf("/sdcard/a.jpg") }
        model.openSettings()
        settle(model) { it.state.value.embeddingCount == 1 }

        model.deleteEmbeddings()
        settle(model) { it.state.value.embeddingCount == 0 }
        assertEquals(emptyMap<String, FloatArray>(), runBlocking { app.index.embeddings("clip", 1) })
        assertEquals(listOf("/sdcard/a.jpg"), paths(model))
        runBlocking { assertEquals(1, app.index.signals("/sdcard/a.jpg").size) }
    }

    @Test
    fun `haptic feedback is on until the user turns it off, and the choice is kept`() {
        val model = ReviewViewModel(app)
        settle(model) { true }
        assertEquals(true, model.state.value.hapticsEnabled)

        model.setHaptics(false)
        settle(model) { !it.state.value.hapticsEnabled }

        val next = ReviewViewModel(app)
        settle(next) { true }
        assertEquals(false, next.state.value.hapticsEnabled)
    }

    @Test
    fun `the home screen knows whether anything is indexed`() {
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.categories.isNotEmpty() }
        assertTrue(model.state.value.indexEmpty)

        blurry("/sdcard/a.jpg", 0.9f)
        model.refresh()
        settle(model) { !it.state.value.indexEmpty }
    }

    @Test
    fun `the photos read as unscanned after a first Scan videos, though it recorded them, until the image steps finish`() {
        blurry("/sdcard/a.jpg", 0.9f)
        app.videoScans.ran = true
        app.lastScan.record(Stats(videos = 1), finishedAt = 5, images = false, videos = true)
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.lastScan != null }
        assertTrue(model.state.value.indexEmpty)

        app.lastScan.record(Stats(), finishedAt = 6)
        model.refresh()
        settle(model) { !it.state.value.indexEmpty }
    }

    @Test
    fun `a report from a build before Scan videos reads as a photo scan, so the photos stay scanned`() {
        blurry("/sdcard/a.jpg", 0.9f)
        app.videoScans.ran = true
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("last_scan", """{"finished_at":5,"unreadable":0,"failures":{},"files":[]}""").commit()
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.lastScan != null }

        assertFalse(model.state.value.indexEmpty)
    }

    @Test
    fun `back on the home reads the empty index and the last scan again, which a scan left while another screen showed`() {
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.categories.isNotEmpty() }
        assertTrue(model.state.value.indexEmpty)
        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }

        blurry("/sdcard/a.jpg", 0.9f)
        app.lastScan.record(Stats(unreadable = 3), finishedAt = 5)
        model.back()
        settle(model) { it.state.value.screen == Screen.Home && !it.state.value.indexEmpty }
        assertEquals(3, model.state.value.lastScan!!.unreadable)
    }

    /** A view model whose [Review] counts the overview loads: each one reads the thresholds once. */
    private fun modelCountingLoads(): Pair<ReviewViewModel, AtomicInteger> {
        val loads = AtomicInteger()
        val review = Review(app.index, app.trash, thresholds = {
            loads.incrementAndGet()
            THRESHOLDS
        })
        return ReviewViewModel(app, review) to loads
    }

    @Test
    fun `a cold start loads the overview once, for the resume that sees access and the first composition together`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val (model, loads) = modelCountingLoads()

        model.refreshAfterAccessGranted() // MainActivity.onResume
        model.refresh() // the first composition of the home
        settle(model) { it.state.value.categories.isNotEmpty() }
        Thread.sleep(100)

        assertEquals(1, loads.get())
    }

    @Test
    fun `access granted while another screen is open refreshes the overview`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val (model, loads) = modelCountingLoads()
        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        val before = loads.get()

        model.refreshAfterAccessGranted()
        settle(model) { it.state.value.categories.isNotEmpty() }

        assertEquals(before + 1, loads.get())
    }

    @Test
    fun `refreshes asked one after another are not merged`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val (model, loads) = modelCountingLoads()

        repeat(4) {
            // the start, two steps, the end
            model.refresh()
            settle(model) { true }
        }

        assertEquals(4, loads.get())
    }

    @Test
    fun `a refresh replaces the one before it, so overlapping refreshes load once, and the queue is left alone`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val (model, loads) = modelCountingLoads()
        model.setHaptics(false)

        model.refresh() // replaced by the next
        model.refresh() // replaced by the last
        model.setHaptics(true) // not a read: must not be cancelled
        model.refresh()
        settle(model) { it.state.value.categories.isNotEmpty() }
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, loads.get())
        assertEquals(true, model.state.value.hapticsEnabled)
        assertEquals(false, model.state.value.loading)
        assertEquals(1, model.state.value.categories.first { it.category == Category.BLURRY }.count)
    }

    @Test
    fun `a category the running scan finds goes after the rows on screen, however heavy`() {
        blurry("/sdcard/small.jpg", 0.9f)
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.categories.isNotEmpty() }

        runBlocking {
            app.index.record(MediaRef("/sdcard/Screenshots/big.png", 9_000_000, 1L))
            app.index.setSignals("/sdcard/Screenshots/big.png", "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 1f)))
        }
        model.refresh() // a step of the scan is over
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).size == 2 }

        assertEquals(listOf(Category.BLURRY, Category.SCREENSHOT), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })
    }

    @Test
    fun `settings shows what each detector analysed and the last finished scan`() {
        blurry("/sdcard/a.jpg", 0.9f)
        app.lastScan.record(Stats(unreadable = 3), finishedAt = 5)
        val model = ReviewViewModel(app)

        model.openSettings()
        settle(model) { it.state.value.coverage != null }

        assertEquals(Coverage("blur", 1, analysed = 1, needed = 1), model.state.value.coverage!!.single { it.id == "blur" })
        assertEquals(3, model.state.value.lastScan!!.unreadable)
    }

    @Test
    fun `settings measures the trash and the embeddings, and measures again after a delete`() {
        val volume = folder.newFolder()
        val trash = AppTrash({ listOf(volume) })
        val image = File(volume, "a.jpg").apply { writeText("0123456789") }.toMediaRef()
        runBlocking {
            app.index.record(image)
            trash.moveToTrash(listOf(image))
            app.index.setEmbeddings("clip", 1, mapOf(image.path to FloatArray(4)))
        }
        val model = ReviewViewModel(app, Review(app.index, trash))

        model.openSettings()
        settle(model) { it.state.value.storage != null }
        val storage = model.state.value.storage!!
        assertEquals(10L, storage.trash)
        assertEquals(true, storage.embeddings > 0)
        assertEquals(true, storage.index > 0)

        model.deleteEmbeddings()
        settle(model) { it.state.value.storage?.embeddings == 0L }
        assertEquals(10L, model.state.value.storage?.trash)
    }

    /** A trash whose listing waits for [release], like a big one on a slow phone. */
    private class SlowTrash(private val release: CompletableDeferred<Unit>, private val items: List<TrashedImage> = emptyList()) : Trash {
        override suspend fun moveToTrash(images: List<MediaRef>) = images.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>) = images

        override suspend fun trashed(): List<TrashedImage> {
            release.await()
            return items
        }

        override suspend fun purge(images: List<MediaRef>) = images

        override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    @Test
    fun `leaving settings does not wait for the storage measure, and its late sizes are dropped`() {
        val release = CompletableDeferred<Unit>()
        val model = ReviewViewModel(app, Review(app.index, SlowTrash(release)))

        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.back()
        settle(model) { it.state.value.screen == Screen.Home } // while the measure is still stuck
        assertNull(model.state.value.storage)

        release.complete(Unit)
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(model.state.value.storage)
    }

    @Test
    fun `the trash screen opens at once, empty and loading, and fills when the list is read`() {
        val release = CompletableDeferred<Unit>()
        val items = listOf(TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 1, 0), Instant.EPOCH, File("/trash/0/a.jpg"), Instant.EPOCH))
        val model = ReviewViewModel(app, Review(app.index, SlowTrash(release, items)))
        settle(model) { true }

        model.openTrash()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(Screen.Trash, model.state.value.screen)
        assertTrue(model.state.value.loading)
        assertTrue(model.state.value.trashed.isEmpty())

        release.complete(Unit)
        settle(model) { !it.state.value.loading }
        assertEquals(Screen.Trash, model.state.value.screen)
        assertEquals(items, model.state.value.trashed)
    }

    /** A trash that records what it was asked and can hold the moves, like a slow volume. */
    private class RecordingTrash(private val gate: CompletableDeferred<Unit>? = null) : Trash {
        val moves = mutableListOf<List<MediaRef>>()
        val restores = mutableListOf<List<MediaRef>>()

        override suspend fun moveToTrash(images: List<MediaRef>): List<TrashedImage> {
            gate?.await()
            moves += images
            return images.asItems()
        }

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>): List<MediaRef> {
            restores += images
            return images
        }

        override suspend fun trashed() = emptyList<TrashedImage>()

        override suspend fun purge(images: List<MediaRef>) = images

        override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    /** What the screen hands over when the user confirms: the marked paths to trash, and the others on the page to keep. */
    private fun confirm(model: ReviewViewModel): Pair<Set<String>, Set<String>> {
        val marked = model.state.value.marked
        return marked to (paths(model).toSet() - marked)
    }

    private fun applyShown(model: ReviewViewModel) {
        val (trash, keep) = confirm(model)
        model.applyPage(trash, keep)
    }

    /** A page of [PAGE_SIZE] blurry images, and [more] on the next one. */
    private fun twoPages(more: Int = 1) {
        repeat(PAGE_SIZE) { blurry("/sdcard/a$it.jpg", 0.9f) }
        repeat(more) { blurry("/sdcard/b$it.jpg", 0.5f) }
    }

    @Test
    fun `confirming the same page twice while the first apply runs trashes the next page for no one`() {
        twoPages()
        val gate = CompletableDeferred<Unit>()
        val trash = RecordingTrash(gate)
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        val (toTrash, toKeep) = confirm(model)

        model.applyPage(toTrash, toKeep)
        model.applyPage(toTrash, toKeep) // a second tap, while the first still moves files
        gate.complete(Unit)
        settle(model) { paths(it) == listOf("/sdcard/b0.jpg") && it.state.value.lastDecision != null }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, trash.moves.size)
        assertEquals(1, model.state.value.pageTurn) // the screen goes to the top once
        assertEquals(PAGE_SIZE, model.state.value.lastDecision!!.trashed.size)
        assertEquals(listOf("/sdcard/b0.jpg"), paths(model))
        runBlocking { assertEquals(ReviewState.UNREVIEWED, app.index.reviewState("/sdcard/b0.jpg")) }
    }

    @Test
    fun `a widget's link keeps the Undo of a trashed page, in the list and in another category`() {
        twoPages()
        runBlocking { app.index.setSignals("/sdcard/b0.jpg", "exposure", 1, listOf(Signal("exposure", 1, Category.BAD_EXPOSURE, 0.9f))) }
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.showPanel(false)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        val decision = checkNotNull(model.state.value.lastDecision)

        for ((category, screen) in listOf(null to Screen.Home, Category.BAD_EXPOSURE to Screen.Category(Category.BAD_EXPOSURE))) {
            model.openFromLink(CleanTab.PHOTOS, category)
            settle(model) { it.state.value.screen == screen }
            assertEquals(decision, model.state.value.lastDecision)
            model.back()
            settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
            assertEquals(decision, model.state.value.lastDecision)
            assertEquals(listOf("/sdcard/b0.jpg"), paths(model))
        }

        // Undone from the other category, it is undone in its own.
        model.openFromLink(CleanTab.PHOTOS, Category.BAD_EXPOSURE)
        settle(model) { it.state.value.screen == Screen.Category(Category.BAD_EXPOSURE) }
        model.undo(decision)
        settle(model) { it.state.value.lastDecision == null }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && paths(it).size == PAGE_SIZE }
    }

    @Test
    fun `a favourite the gallery marked after the page loaded is not trashed until the user has seen and confirmed it`() {
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.8f)
        var favorites = emptySet<String>()
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash, favorites = { favorites }))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }
        favorites = setOf("/sdcard/a.jpg") // the user hearted it in the gallery meanwhile
        val (toTrash, toKeep) = confirm(model)

        model.applyPage(toTrash, toKeep) // the dialog on screen did not mention a favourite
        settle(model) { true }

        assertEquals(emptyList<List<MediaRef>>(), trash.moves)
        assertNull(model.state.value.lastDecision)
        assertEquals(setOf("/sdcard/a.jpg"), model.state.value.page.flatMap { it.images }.filter { it.isFavorite }.map { it.image.path }.toSet())
        assertEquals(toTrash, model.state.value.marked) // the page is back as it was, with its marks
        assertTrue(model.state.value.favoriteAppeared) // and a snackbar says why
        val saved = model.state.value.categorySessions.getValue(Screen.Category(Category.BLURRY))
        assertEquals(model.state.value.page, saved.page) // the category keeps the heart too
        model.dismissFavoriteAppeared()
        settle(model) { !it.state.value.favoriteAppeared }

        model.applyPage(toTrash, toKeep) // now the page, and so the dialog, shows the heart
        settle(model) { it.state.value.lastDecision != null }

        assertEquals(setOf("/sdcard/a.jpg", "/sdcard/b.jpg"), trash.moves.single().map { it.path }.toSet())
    }

    private fun clip(path: String, size: Long, unreadable: Boolean = false) = runBlocking {
        app.index.record(MediaRef(path, size, 1L, MediaType.VIDEO))
        if (unreadable) app.index.setUnreadable(path)
    }

    @Test
    fun `a page of takes opens with no take marked`() {
        val takes = listOf("/sdcard/DCIM/Camera/1.mp4", "/sdcard/DCIM/Camera/2.mp4")
        for (path in takes) {
            clip(path, 300)
            runBlocking { app.index.setSignals(path, "takes", 1, listOf(Signal("takes", 1, Category.TAKES, 1f, mapOf(GROUP_KEY to "t", ROLE_KEY to "take", "takes" to "2")))) }
        }
        val model = ReviewViewModel(app)

        model.open(Category.TAKES, MediaType.VIDEO)
        settle(model) { paths(it).size == 2 }

        assertEquals(emptySet<String>(), model.state.value.marked)
        assertEquals(2, model.state.value.remaining)
    }

    @Test
    fun `the home records whether any unreviewed video exists`() {
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanLoaded }
        assertFalse(model.state.value.hasUnreviewedVideos)

        clip("/sdcard/big.mp4", 300)
        model.refresh()
        settle(model) { it.state.value.hasUnreviewedVideos }
        assertTrue(model.state.value.hasUnreviewedVideos)
    }

    /** A view model on Storage, open on [tab] with its files read. */
    private fun onStorage(tab: StorageTab, count: Int, model: ReviewViewModel = ReviewViewModel(app)): ReviewViewModel {
        model.openStorage(tab)
        settle(model) { listed(it).size == count }
        return model
    }

    private fun listed(model: ReviewViewModel) = model.storagePage.state.value.listed.map { it.file.path }

    private fun selected(model: ReviewViewModel) = model.storagePage.state.value.selected

    private fun hearts(model: ReviewViewModel, tab: StorageTab) = model.storagePage.state.value.let { page -> page.of(tab).filter { page.hearts[it.file.path] ?: it.favorite }.map { it.file.path } }

    @Test
    fun `Storage opens on the tab asked for with every file, largest first, and nothing selected`() {
        clip("/sdcard/a.mp4", 10)
        clip("/sdcard/b.mp4", 20)
        runBlocking { app.index.setReviewState("/sdcard/a.mp4", ReviewState.KEPT) }

        val model = onStorage(StorageTab.VIDEOS, 2)

        assertEquals(Screen.Storage, model.state.value.screen)
        assertEquals(listOf("/sdcard/b.mp4", "/sdcard/a.mp4"), listed(model))
        assertEquals(emptySet<String>(), selected(model))
    }

    @Test
    fun `trashing the selected files moves them through the trash, takes them off Storage and offers Undo, which brings them back`() {
        clip("/sdcard/a.mp4", 10)
        clip("/sdcard/b.mp4", 20)
        val trash = RecordingTrash()
        val model = onStorage(StorageTab.VIDEOS, 2, ReviewViewModel(app, Review(app.index, trash)))
        model.storagePage.toggle("/sdcard/b.mp4")

        model.applyStorage(setOf("/sdcard/b.mp4"), trash = true)
        model.applyStorage(setOf("/sdcard/b.mp4"), trash = true) // a double tap
        settle(model) { it.state.value.lastDecision != null }

        assertEquals(listOf("/sdcard/b.mp4"), trash.moves.single().map { it.path })
        assertEquals(listOf("/sdcard/a.mp4"), listed(model))
        assertEquals(emptySet<String>(), selected(model))

        model.undo(model.state.value.lastDecision!!)
        settle(model) { listed(it).size == 2 }

        assertEquals(listOf("/sdcard/b.mp4", "/sdcard/a.mp4"), listed(model))
        assertEquals(emptySet<String>(), selected(model))
    }

    @Test
    fun `keeping the selected files marks them kept, trashing nothing, and they stay on Storage`() {
        recordFile("/sdcard/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val trash = RecordingTrash()
        val model = onStorage(StorageTab.FILES, 2, ReviewViewModel(app, Review(app.index, trash)))
        model.storagePage.toggle("/sdcard/b.zip")

        model.applyStorage(setOf("/sdcard/b.zip"), trash = false)
        settle(model) { it.state.value.lastDecision != null }

        assertEquals(emptyList<MediaRef>(), trash.moves.flatten())
        assertEquals(listOf("/sdcard/b.zip", "/sdcard/a.pdf"), listed(model))
        assertEquals(listOf(true, false), model.storagePage.state.value.listed.map { it.kept })
        assertEquals(emptySet<String>(), selected(model))

        model.undo(model.state.value.lastDecision!!)
        settle(model) { m -> m.storagePage.state.value.listed.none { it.kept } }
    }

    @Test
    fun `a selection the user did not see does nothing`() {
        clip("/sdcard/a.mp4", 10)
        clip("/sdcard/b.mp4", 20)
        val trash = RecordingTrash()
        val model = onStorage(StorageTab.VIDEOS, 2, ReviewViewModel(app, Review(app.index, trash)))

        model.applyStorage(setOf("/sdcard/a.mp4"), trash = true) // nothing is selected
        model.storagePage.toggle("/sdcard/a.mp4")
        model.applyStorage(setOf("/sdcard/a.mp4", "/sdcard/b.mp4"), trash = true) // more than is selected

        settle(model) { true }
        assertEquals(emptyList<List<MediaRef>>(), trash.moves)
    }

    @Test
    fun `a file that left the phone leaves the selection, so it is not in what gets trashed`() {
        clip("/sdcard/a.mp4", 10)
        clip("/sdcard/b.mp4", 20)
        val trash = RecordingTrash()
        val model = onStorage(StorageTab.VIDEOS, 2, ReviewViewModel(app, Review(app.index, trash)))
        model.storagePage.toggle("/sdcard/a.mp4")
        model.storagePage.toggle("/sdcard/b.mp4")

        runBlocking { app.index.forget(listOf("/sdcard/a.mp4")) }
        model.reloadStorage()
        settle(model) { listed(it).size == 1 }

        assertEquals(setOf("/sdcard/b.mp4"), selected(model))
    }

    @Test
    fun `a file that became a favourite since the list was read is not trashed until the user has seen it`() {
        clip("/sdcard/a.mp4", 10)
        var favorites = emptySet<String>()
        val trash = RecordingTrash()
        val model = onStorage(StorageTab.VIDEOS, 1, ReviewViewModel(app, Review(app.index, trash, favorites = { favorites })))
        model.storagePage.toggle("/sdcard/a.mp4")
        favorites = setOf("/sdcard/a.mp4") // hearted in the gallery meanwhile

        model.applyStorage(setOf("/sdcard/a.mp4"), trash = true)
        settle(model) { it.state.value.favoriteAppeared }

        assertEquals(emptyList<List<MediaRef>>(), trash.moves)
        assertEquals(listOf("/sdcard/a.mp4"), hearts(model, StorageTab.VIDEOS))
        assertEquals(setOf("/sdcard/a.mp4"), selected(model)) // the selection stays, so the next tap asks

        model.applyStorage(setOf("/sdcard/a.mp4"), trash = true) // now the screen's dialog has asked about the heart
        settle(model) { it.state.value.lastDecision != null }

        assertEquals(listOf("/sdcard/a.mp4"), trash.moves.single().map { it.path })
    }

    /** A view model on the videos of Storage, whose favourite requests the user answers with [granted] and the gallery records. */
    private fun withVideoFavorites(clips: List<String>, favorites: MutableSet<String>, asked: MutableList<Pair<String, Boolean>>, granted: Boolean = true): ReviewViewModel {
        clips.forEachIndexed { i, path -> clip(path, 100L - i) }
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash(), favorites = { favorites.toSet() })) { path, favorite ->
            asked += path to favorite
            if (granted) if (favorite) favorites += path else favorites -= path
            granted
        }
        return onStorage(StorageTab.VIDEOS, clips.size, model)
    }

    private fun video(model: ReviewViewModel, index: Int) = model.storagePage.state.value.listed[index].file

    @Test
    fun `hearting a video of Storage shows the heart and keeps the list and the selection`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withVideoFavorites(listOf("/sdcard/a.mp4", "/sdcard/b.mp4"), mutableSetOf(), asked)
        model.storagePage.toggle("/sdcard/b.mp4")

        model.setFavorite(video(model, 0), true)
        settle(model) { hearts(it, StorageTab.VIDEOS).isNotEmpty() }

        assertEquals(listOf("/sdcard/a.mp4" to true), asked)
        assertEquals(listOf("/sdcard/a.mp4"), hearts(model, StorageTab.VIDEOS))
        assertEquals(listOf("/sdcard/a.mp4", "/sdcard/b.mp4"), listed(model))
        assertEquals(setOf("/sdcard/b.mp4"), selected(model))
    }

    @Test
    fun `a favourite video of Storage loses its heart when the user takes it off`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withVideoFavorites(listOf("/sdcard/a.mp4"), mutableSetOf("/sdcard/a.mp4"), asked)
        assertEquals(listOf("/sdcard/a.mp4"), hearts(model, StorageTab.VIDEOS))

        model.setFavorite(video(model, 0), false)
        settle(model) { hearts(it, StorageTab.VIDEOS).isEmpty() }

        assertEquals(listOf("/sdcard/a.mp4" to false), asked)
    }

    @Test
    fun `a file selected on Storage is not asked about, and a declined request changes nothing`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withVideoFavorites(listOf("/sdcard/a.mp4", "/sdcard/b.mp4"), mutableSetOf(), asked, granted = false)
        model.storagePage.toggle("/sdcard/a.mp4")

        model.setFavorite(video(model, 0), true)
        settle(model) { true }
        assertEquals(emptyList<Pair<String, Boolean>>(), asked)

        val before = model.storagePage.state.value
        model.setFavorite(video(model, 1), true)
        settle(model) { asked.isNotEmpty() }
        assertEquals(before, model.storagePage.state.value)
    }

    /** A file that exists, for a group of copies: a best copy that is not on the phone has nothing suggested beside it. */
    private fun onPhone(name: String): String = File(folder.root, name).apply {
        parentFile!!.mkdirs()
        createNewFile()
    }.path

    private fun duplicateClips(best: String, copy: String) = runBlocking {
        for ((path, role) in listOf(best to Role.BEST, copy to Role.INFERIOR)) {
            app.index.record(MediaRef(path, 100, 1L, MediaType.VIDEO))
            app.index.setSignals(path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(GROUP_KEY to "g", ROLE_KEY to role.value))))
        }
    }

    @Test
    fun `a video marked on a page the user left can be hearted on Storage`() {
        val copy = onPhone("Download/clip.mp4")
        duplicateClips(onPhone("DCIM/clip.mp4"), copy)
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash())) { path, favorite ->
            asked += path to favorite
            true
        }
        model.open(Category.EXACT_DUPLICATE, MediaType.VIDEO)
        settle(model) { paths(it).size == 2 }
        assertEquals(setOf(copy), model.state.value.marked) // the copy starts marked
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        onStorage(StorageTab.VIDEOS, 2, model)

        model.setFavorite(model.storagePage.state.value.listed.first { it.file.path == copy }.file, true)
        settle(model) { hearts(it, StorageTab.VIDEOS).isNotEmpty() }

        assertEquals(listOf(copy to true), asked)
        assertEquals(listOf(copy), hearts(model, StorageTab.VIDEOS))
    }

    @Test
    fun `a video hearted on a page of videos is no surprise at the apply, and the copy is trashed`() {
        val original = onPhone("DCIM/clip.mp4")
        val copy = onPhone("Download/clip.mp4")
        duplicateClips(original, copy)
        val favorites = mutableSetOf<String>()
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash, favorites = { favorites.toSet() })) { path, favorite ->
            if (favorite) favorites += path else favorites -= path
            true
        }
        model.open(Category.EXACT_DUPLICATE, MediaType.VIDEO)
        settle(model) { paths(it).size == 2 }
        val best = model.state.value.page.single().images.first { it.image.path == original }.image

        model.setFavorite(best, true)
        settle(model) { hearts(it).isNotEmpty() }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }

        assertFalse(model.state.value.favoriteAppeared)
        assertEquals(listOf(copy), trash.moves.single().map { it.path })
    }

    @Test
    fun `a favourite made on Storage is no surprise at the apply`() {
        val trash = RecordingTrash()
        clip("/sdcard/a.mp4", 10)
        val favorites = mutableSetOf<String>()
        val model = onStorage(
            StorageTab.VIDEOS,
            1,
            ReviewViewModel(app, Review(app.index, trash, favorites = { favorites.toSet() })) { path, favorite ->
                if (favorite) favorites += path else favorites -= path
                true
            },
        )
        model.setFavorite(video(model, 0), true)
        settle(model) { hearts(it, StorageTab.VIDEOS).isNotEmpty() }
        model.storagePage.toggle("/sdcard/a.mp4") // the user selects it after hearting it, and the dialog asks about the heart

        model.applyStorage(setOf("/sdcard/a.mp4"), trash = true)
        settle(model) { it.state.value.lastDecision != null }

        assertFalse(model.state.value.favoriteAppeared)
        assertEquals(listOf("/sdcard/a.mp4"), trash.moves.single().map { it.path })
    }

    private fun recordFile(path: String, size: Long) = runBlocking { app.index.record(MediaRef(path, size, 1L, MediaType.FILE)) }

    @Test
    fun `the home records that files are indexed without loading a Clean file summary`() {
        recordFile("/sdcard/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val model = ReviewViewModel(app)
        model.selectCleanTab(CleanTab.PHOTOS)
        model.refresh()
        settle(model) { it.state.value.cleanTab == CleanTab.PHOTOS && it.state.value.cleanLoaded }
        assertTrue(model.state.value.filesIndexed)

        model.selectCleanTab(CleanTab.FILES)
        assertEquals(CleanTab.FILES, model.state.value.cleanTab)
        assertFalse(model.state.value.loading)
    }

    @Test
    fun `excluding a folder from Storage takes its files off the list, and Undo brings them back`() {
        recordFile("/sdcard/Family/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val model = onStorage(StorageTab.FILES, 2)
        model.storagePage.toggle("/sdcard/b.zip")

        model.excludeFolder(MediaRef("/sdcard/Family/a.pdf", 10, 1L, MediaType.FILE))
        settle(model) { it.state.value.lastExclusion != null && listed(it) == listOf("/sdcard/b.zip") }
        assertEquals("/sdcard/Family", model.state.value.lastExclusion)
        assertEquals(setOf("/sdcard/b.zip"), selected(model))

        model.undoExclusion()
        settle(model) { listed(it).size == 2 }
        assertEquals(setOf("/sdcard/b.zip"), selected(model))
    }

    @Test
    fun `the Files tab shows the copies among the files, and its review comes back to it`() {
        val best = onPhone("Download/a.pdf")
        val copy = onPhone("Download/Old/a.pdf")
        recordFile(best, 10)
        recordFile(copy, 10)
        runBlocking {
            for ((path, role) in listOf(best to Role.BEST, copy to Role.INFERIOR)) {
                val score = if (role == Role.BEST) 0f else 1f
                app.index.setSignals(path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, score, mapOf(GROUP_KEY to "g", ROLE_KEY to role.value))))
            }
        }
        val model = ReviewViewModel(app)
        model.selectCleanTab(CleanTab.FILES)
        settle(model) { state -> state.state.value.fileCategories.any { it.count == 1 } }

        model.open(Category.EXACT_DUPLICATE, MediaType.FILE)
        settle(model) { it.state.value.page.isNotEmpty() }
        assertEquals(setOf(copy), model.state.value.marked)

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        assertEquals(1, model.state.value.fileCategories.single { it.category == Category.EXACT_DUPLICATE }.count)
    }

    private fun recordAudio(path: String, size: Long) = runBlocking { app.index.record(MediaRef(path, size, 1L, MediaType.AUDIO)) }

    @Test
    fun `the home records that audio is indexed and switches to Audio immediately`() {
        recordAudio("/sdcard/Music/a.mp3", 10)
        val model = ReviewViewModel(app)
        model.selectCleanTab(CleanTab.PHOTOS)
        model.refresh()
        settle(model) { it.state.value.cleanTab == CleanTab.PHOTOS && it.state.value.cleanLoaded }
        assertTrue(model.state.value.audioIndexed)

        model.selectCleanTab(CleanTab.AUDIO)
        assertEquals(CleanTab.AUDIO, model.state.value.cleanTab)
        assertFalse(model.state.value.loading)
    }

    @Test
    fun `the Audio tab shows the copies among the audio, and its review comes back to it`() {
        val best = onPhone("Recordings/a.opus")
        val copy = onPhone("WhatsApp/Media/WhatsApp Voice Notes/a.opus")
        recordAudio(best, 10)
        recordAudio(copy, 10)
        runBlocking {
            for ((path, role) in listOf(best to Role.BEST, copy to Role.INFERIOR)) {
                val score = if (role == Role.BEST) 0f else 1f
                app.index.setSignals(path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, score, mapOf(GROUP_KEY to "audio:g", ROLE_KEY to role.value))))
            }
        }
        val model = ReviewViewModel(app)
        model.selectCleanTab(CleanTab.AUDIO)
        settle(model) { state -> state.state.value.audioCategories.any { it.count == 1 } }

        model.open(Category.EXACT_DUPLICATE, MediaType.AUDIO)
        settle(model) { it.state.value.page.isNotEmpty() }
        assertEquals(setOf(copy), model.state.value.marked)

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        assertEquals(1, model.state.value.audioCategories.single { it.category == Category.EXACT_DUPLICATE }.count)
    }

    @Test
    fun `the order of the audio on Storage is remembered`() {
        recordAudio("/sdcard/Music/song.mp3", 10)
        val model = onStorage(StorageTab.AUDIO, 1)
        assertEquals(ReviewOrder.SIZE, model.storagePage.state.value.order)

        model.setStorageOrder(ReviewOrder.MONTH)
        assertEquals(ReviewOrder.MONTH, model.storagePage.state.value.order)

        val reopened = onStorage(StorageTab.AUDIO, 1)
        assertEquals(ReviewOrder.MONTH, reopened.storagePage.state.value.order)
    }

    @Test
    fun `two quick Backs from a folder of the map opened from Storage end on Storage`() {
        recordFile("/sdcard/Family/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val model = onStorage(StorageTab.FILES, 2)
        model.openStorageMap()
        settle(model) { it.state.value.storageMap.size == 1 }
        model.zoomStorageMap(model.state.value.storageMap.single().children.first())
        settle(model) { it.state.value.storageMap.size == 2 }

        model.refresh() // a change in flight, so both taps wait for it
        model.back()
        model.back()
        settle(model) { it.state.value.screen != Screen.StorageMap }

        assertEquals(Screen.Storage, model.state.value.screen)
    }

    @Test
    fun `a scan that ends after the user left Storage does not read its files`() {
        recordFile("/sdcard/a.pdf", 10)
        val model = onStorage(StorageTab.FILES, 1)
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        recordFile("/sdcard/b.zip", 20)

        model.reloadStorage()
        settle(model) { true }

        assertEquals(listOf("/sdcard/a.pdf"), listed(model))
    }

    @Test
    fun `Storage comes back as it was left, and Back from it returns to Clean`() {
        recordFile("/sdcard/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val model = onStorage(StorageTab.FILES, 2)
        model.storagePage.setKind(FileKind.DOCUMENT)
        model.storagePage.toggle("/sdcard/a.pdf")

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        assertEquals(Destination.Clean, model.state.value.destination)
        model.selectDestination(Destination.Storage)
        settle(model) { it.state.value.screen == Screen.Storage && listed(it) == listOf("/sdcard/a.pdf") }

        assertEquals(FileKind.DOCUMENT, model.storagePage.state.value.kind)
        assertEquals(setOf("/sdcard/a.pdf"), selected(model))
    }

    @Test
    fun `Back from the folders and from Organize Downloads returns to Storage`() {
        recordFile("/sdcard/a.pdf", 10)
        val model = onStorage(StorageTab.FILES, 1)

        model.openStorageMap()
        settle(model) { it.state.value.screen == Screen.StorageMap }
        model.back()
        settle(model) { it.state.value.screen == Screen.Storage }

        model.openOrganizeDownloads()
        settle(model) { it.state.value.screen == Screen.OrganizeDownloads }
        model.back()
        settle(model) { it.state.value.screen == Screen.Storage }
    }

    @Test
    fun `an exclusion undone on Clean brings the folder back into the rows`() {
        app.widgetFigures.isWidgetPlaced = { true }
        blurry("/sdcard/Family/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.8f)
        val model = onStorage(StorageTab.PHOTOS, 2)
        model.excludeFolder(MediaRef("/sdcard/Family/a.jpg", 1_000, 1L))
        settle(model) { it.state.value.lastExclusion != null && widgetPhotoBytes() == 1_000L }
        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Home && it.state.value.categories.sumOf { row -> row.count } == 1 }

        model.undoExclusion()
        settle(model) { it.state.value.lastExclusion == null }

        assertEquals(2, model.state.value.categories.sumOf { it.count })
    }

    /** Storage with one video trashed from it, on Clean with that Undo still pending, and a photo waiting in a category. */
    private fun trashedOnStorage(trash: RecordingTrash, before: (ReviewViewModel) -> Unit = {}): ReviewViewModel {
        blurry("/sdcard/a.jpg", 0.9f)
        clip("/sdcard/b.mp4", 20)
        val model = ReviewViewModel(app, Review(app.index, trash))
        before(model)
        onStorage(StorageTab.VIDEOS, 1, model)
        model.storagePage.toggle("/sdcard/b.mp4")
        model.applyStorage(setOf("/sdcard/b.mp4"), trash = true)
        settle(model) { it.state.value.lastDecision != null }
        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.destination == Destination.Clean }
        return model
    }

    /** The Undo of Storage's undoes what was trashed there, and is nothing of the category on screen. */
    private fun assertUndoesStorage(model: ReviewViewModel, trash: RecordingTrash, decision: Decision?) {
        assertNotNull(decision)
        assertEquals(decision, model.state.value.lastDecision)
        val marked = model.state.value.marked
        model.undo(decision!!)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf("/sdcard/b.mp4"), trash.restores.single().map { it.path })
        assertEquals(marked, model.state.value.marked)
    }

    @Test
    fun `a pending Undo of Storage survives the category the open Fold opens by itself`() {
        val trash = RecordingTrash()
        val model = trashedOnStorage(trash)
        val decision = model.state.value.lastDecision

        model.ensureFoldCategory()
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && paths(it).isNotEmpty() }

        assertEquals(emptyList<Decision>(), model.state.value.visit)
        assertNull(model.state.value.categorySessions.getValue(Screen.Category(Category.BLURRY)).lastDecision)
        assertUndoesStorage(model, trash, decision)
        assertEquals(0, model.state.value.pagesDone)
        assertEquals(0, model.state.value.handled)
        assertEquals(listOf("/sdcard/a.jpg"), paths(model))
    }

    @Test
    fun `a pending Undo of Storage survives closing the Fold on an untouched category`() {
        val trash = RecordingTrash()
        val model = trashedOnStorage(trash) {
            it.refresh()
            settle(it) { model -> model.state.value.categories.isNotEmpty() }
            it.ensureFoldCategory()
            settle(it) { model -> model.state.value.screen is Screen.Category }
        }
        val decision = model.state.value.lastDecision

        model.collapseFromFold()
        settle(model) { it.state.value.screen == Screen.Home }

        assertUndoesStorage(model, trash, decision)
    }

    /** Settings picked in the open Fold's bar, or a page reached another way, then other entries of the list beside it. */
    private fun chooseBesideList(model: ReviewViewModel, vararg pages: Screen) = pages.forEach { page ->
        model.openSettingsPage(page)
        settle(model) { it.state.value.screen == page }
    }

    private fun backBesideList(model: ReviewViewModel, to: Screen) {
        model.back(besideList = true)
        settle(model) { it.state.value.screen != Screen.Settings && it.state.value.screen == to }
    }

    @Test
    fun `beside the list an entry takes the place of Organize Downloads, and one Back leaves Settings`() {
        val model = ReviewViewModel(app)
        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }

        chooseBesideList(model, Screen.OrganizeDownloads, Screen.Language)

        backBesideList(model, Screen.Home)
    }

    @Test
    fun `beside the list an entry takes the place of the daily scan opened from the scan sheet`() {
        blurry("/sdcard/a.jpg", 0.9f)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        chooseBesideList(model, Screen.DailyScan, Screen.Thresholds, Screen.About)

        // A step below About is still a step, and an entry chosen there takes the place of both.
        model.openLicenses()
        settle(model) { it.state.value.screen == Screen.Licenses }
        model.back()
        settle(model) { it.state.value.screen == Screen.About }
        model.openLicenses()
        settle(model) { it.state.value.screen == Screen.Licenses }
        chooseBesideList(model, Screen.Retention)

        backBesideList(model, Screen.Category(Category.BLURRY))
    }

    @Test
    fun `beside the list an entry takes the place of the space freed opened from an empty trash`() {
        val model = ReviewViewModel(app)
        model.openTrash()
        settle(model) { it.state.value.screen == Screen.Trash }

        chooseBesideList(model, Screen.SpaceFreed, Screen.Language)

        backBesideList(model, Screen.Trash)
    }

    @Test
    fun `the figures of Settings arrive when Organize Downloads was tapped before them`() {
        val model = ReviewViewModel(app)

        model.selectDestination(Destination.Settings)
        model.openOrganizeDownloads()

        settle(model) { it.state.value.screen == Screen.OrganizeDownloads && it.state.value.coverage != null && it.state.value.storage != null }
    }

    @Test
    fun `a video in a batch cannot be compressed again, and can once its batch is cancelled`() {
        val path = "/sdcard/a.mp4"
        clip(path, 100_000_000)
        runBlocking {
            app.index.setVideoMetadata(path, VideoMetadata(3840, 2160, 10_000, 30.0, 80_000_000L, true, "video/hevc", false))
            app.index.setVideo(path, VideoInfo(VideoStatus.ELIGIBLE))
        }
        CompressBatch.reset()
        try {
            val model = onStorage(StorageTab.VIDEOS, 1)
            fun saving() = model.storagePage.state.value.listed.single().saving
            assertTrue(saving() > 0)

            // Scheduled, so no job runs it here. Nothing asks for the files to be read again.
            CompressBatch.start(app, listOf(path), BatchKind.Videos(ResolutionCap.P1080, FrameRateCap.FPS_60), BatchSchedule(LocalTime.NOON, charging = false))
            settle(model) { saving() == 0L }

            CompressBatch.cancelSchedule(app, CompressBatch.state.value.single().id)
            model.openStorage()
            settle(model) { saving() > 0 }
        } finally {
            CompressBatch.reset()
        }
    }

    @Test
    fun `no way out of Storage waits for its files to be read`() {
        recordFile("/sdcard/a.pdf", 10)
        val ways: List<Pair<Screen, (ReviewViewModel) -> Unit>> = listOf(
            Screen.Home to { it.selectDestination(Destination.Clean) },
            Screen.Trash to { it.selectDestination(Destination.Trash) },
            Screen.Settings to { it.selectDestination(Destination.Settings) },
            Screen.Settings to { it.openSettings() },
            Screen.OrganizeDownloads to { it.openOrganizeDownloads() },
            Screen.StorageMap to { it.openStorageMap() },
            Screen.Compressions to { it.openOverStorage(Screen.Compressions) },
            Screen.Compressions to { it.openFromNotification(compressions = true) },
            Screen.Home to { it.openFromNotification(compressions = false) },
        )
        ways.forEach { (screen, leave) ->
            val release = CompletableDeferred<Unit>()
            val slow = AtomicBoolean(false)
            // The read of Storage asks for the favourites: the first one to ask is held.
            val model = ReviewViewModel(
                app,
                Review(app.index, RecordingTrash(), favorites = {
                    if (slow.getAndSet(false)) release.await()
                    emptySet()
                }),
            )
            slow.set(true)
            model.openStorage()
            val asked = System.currentTimeMillis()
            while (slow.get() && System.currentTimeMillis() - asked < 5_000) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }

            leave(model)
            settle(model) { it.state.value.screen == screen }
            release.complete(Unit)
        }
    }

    @Test
    fun `an exclusion's Undo is still there after the gear and Back`() {
        recordFile("/sdcard/Family/a.pdf", 10)
        recordFile("/sdcard/b.zip", 20)
        val model = onStorage(StorageTab.FILES, 2)
        model.excludeFolder(MediaRef("/sdcard/Family/a.pdf", 10, 1L, MediaType.FILE))
        settle(model) { it.state.value.lastExclusion != null }

        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        model.back()
        settle(model) { it.state.value.screen == Screen.Storage }

        assertEquals("/sdcard/Family", model.state.value.lastExclusion)
    }

    @Test
    fun `a file category opens from the Files tab with its APKs marked, and Back shows the tab's new count`() {
        recordFile("/sdcard/Download/app.apk", 30)
        runBlocking { app.index.setSignals("/sdcard/Download/app.apk", "installed_apk", 1, listOf(Signal("installed_apk", 1, Category.INSTALLED_APK, 1f))) }
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.selectCleanTab(CleanTab.FILES)
        settle(model) { it.state.value.fileCategories.find { c -> c.category == Category.INSTALLED_APK }?.count == 1 }

        model.open(Category.INSTALLED_APK, MediaType.FILE)
        settle(model) { it.state.value.marked == setOf("/sdcard/Download/app.apk") }

        model.applyPage(model.state.value.marked, emptySet())
        settle(model) { it.state.value.lastDecision != null }
        assertEquals(listOf("/sdcard/Download/app.apk"), trash.moves.single().map { it.path })
        assertEquals(emptyList<ReviewGroup>(), model.state.value.page)

        model.back()
        settle(model) { it.state.value.screen == Screen.Home && it.state.value.fileCategories.single { c -> c.category == Category.INSTALLED_APK }.count == 0 }
    }

    @Test
    fun `a file category applies without asking the gallery about favourites`() {
        recordFile("/sdcard/Download/app.apk", 30)
        runBlocking { app.index.setSignals("/sdcard/Download/app.apk", "installed_apk", 1, listOf(Signal("installed_apk", 1, Category.INSTALLED_APK, 1f))) }
        val trash = RecordingTrash()
        // A gallery that would call the file a favourite: files have none, so it is never asked.
        val model = ReviewViewModel(app, Review(app.index, trash, favorites = { setOf("/sdcard/Download/app.apk") }))
        model.open(Category.INSTALLED_APK, MediaType.FILE)
        settle(model) { it.state.value.marked.size == 1 }

        model.applyPage(model.state.value.marked, emptySet())
        settle(model) { it.state.value.lastDecision != null || it.state.value.favoriteAppeared }

        assertFalse(model.state.value.favoriteAppeared)
        assertEquals(listOf("/sdcard/Download/app.apk"), trash.moves.single().map { it.path })
    }

    @Test
    fun `each tab shows immediately once Clean has loaded`() {
        recordAudio("/sdcard/Music/song.mp3", 10)
        recordFile("/sdcard/a.pdf", 20)
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanLoaded }

        for (tab in listOf(CleanTab.VIDEOS, CleanTab.AUDIO, CleanTab.FILES, CleanTab.PHOTOS)) {
            model.selectCleanTab(tab)
            assertEquals(tab, model.state.value.cleanTab)
            assertFalse(model.state.value.loading)
            settle(model) { it.state.value.cleanTab == tab }
        }
        assertTrue(model.state.value.audioIndexed)
        assertTrue(model.state.value.filesIndexed)
    }

    @Test
    fun `returning to Clean shows the list while it refreshes`() {
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanLoaded }
        model.openTrash()
        settle(model) { it.state.value.screen == Screen.Trash }
        blurry("/sdcard/new.jpg", 0.9f)

        model.selectDestination(Destination.Clean)
        assertEquals(Screen.Home, model.state.value.screen)
        settle(model) { it.state.value.categories.any { row -> row.category == Category.BLURRY && row.count == 1 } }
    }

    @Test
    fun `Clean opens on the tab the user used last`() {
        val model = ReviewViewModel(app)
        model.selectCleanTab(CleanTab.VIDEOS)
        settle(model) { it.state.value.cleanTab == CleanTab.VIDEOS }

        val reopened = ReviewViewModel(app)
        settle(reopened) { it.state.value.cleanTab == CleanTab.VIDEOS }
    }

    /** A view model on a page of [count] blurry images, whose favourite requests the user answers with [granted] and the gallery records. */
    private fun withFavorites(count: Int, favorites: MutableSet<String>, asked: MutableList<Pair<String, Boolean>>, granted: Boolean = true, trash: RecordingTrash = RecordingTrash()): ReviewViewModel {
        repeat(count) { blurry("/sdcard/a$it.jpg", 0.9f - it * 0.1f) }
        val review = Review(app.index, trash, favorites = { favorites.toSet() })
        val model = ReviewViewModel(app, review) { path, favorite ->
            asked += path to favorite
            if (granted) if (favorite) favorites += path else favorites -= path
            granted
        }
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == count }
        return model
    }

    private fun hearts(model: ReviewViewModel) = model.state.value.page.flatMap { it.images }.filter { it.isFavorite }.map { it.image.path }

    @Test
    fun `hearting a kept image keeps the page, its order and its marks, and shows the heart`() {
        val favorites = mutableSetOf<String>()
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withFavorites(4, favorites, asked)
        val image = model.state.value.page[1].images.single().image
        model.toggle(image) // the user keeps it
        settle(model) { image.path !in it.state.value.marked }
        val before = model.state.value

        model.setFavorite(image, true)
        settle(model) { hearts(it).isNotEmpty() }

        assertEquals(listOf(image.path to true), asked)
        assertEquals(listOf(image.path), hearts(model))
        assertEquals(paths(model), before.page.flatMap { g -> g.images.map { it.image.path } })
        assertEquals(before.marked, model.state.value.marked)
        assertEquals(before.remaining, model.state.value.remaining)
        assertFalse(model.state.value.favoriteAppeared)
    }

    @Test
    fun `hearting an image that is not in MediaStore shows the reason and changes nothing`() {
        FakeMediaStore.rows = emptyList()
        FakeMediaStore.failing = false
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
        repeat(2) { blurry("/sdcard/a$it.jpg", 0.9f - it * 0.1f) }
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash(), favorites = { emptySet() }))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }
        val image = model.state.value.page[0].images.single().image
        model.toggle(image) // the user keeps it, so the heart is on offer
        settle(model) { image.path !in it.state.value.marked }
        val before = model.state.value

        model.setFavorite(image, true)
        settle(model) { ShadowToast.getTextOfLatestToast() != null }

        assertEquals("Not in your gallery, so it can't be added to favourites.", ShadowToast.getTextOfLatestToast())
        assertEquals(emptyList<String>(), hearts(model))
        assertEquals(before, model.state.value)
    }

    @Test
    fun `a favourite made in the review is no surprise at the apply, and trashing the rest asks nothing`() {
        val favorites = mutableSetOf<String>()
        val trash = RecordingTrash()
        val model = withFavorites(3, favorites, mutableListOf(), trash = trash)
        val image = model.state.value.page[0].images.single().image
        model.toggle(image)
        settle(model) { image.path !in it.state.value.marked }
        model.setFavorite(image, true)
        settle(model) { hearts(it).isNotEmpty() }

        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }

        assertFalse(model.state.value.favoriteAppeared)
        assertEquals(2, trash.moves.single().size)
    }

    @Test
    fun `a favourite removed in the review loses its heart on the page and nothing else changes`() {
        val image = "/sdcard/a0.jpg"
        val favorites = mutableSetOf(image)
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withFavorites(3, favorites, asked)
        val marked = model.state.value.marked
        assertEquals(listOf(image), hearts(model))

        model.setFavorite(MediaRef(image, 1_000, 1L), false)
        settle(model) { hearts(it).isEmpty() }

        assertEquals(listOf(image to false), asked)
        assertEquals(marked, model.state.value.marked)
        assertEquals(3, paths(model).size)
    }

    @Test
    fun `a declined request changes nothing`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withFavorites(3, mutableSetOf(), asked, granted = false)
        val image = model.state.value.page[0].images.single().image
        model.toggle(image)
        settle(model) { image.path !in it.state.value.marked }
        val before = model.state.value

        model.setFavorite(image, true)
        settle(model) { asked.isNotEmpty() }

        assertEquals(before, model.state.value)
    }

    @Test
    fun `an image marked for the trash is not asked about`() {
        val asked = mutableListOf<Pair<String, Boolean>>()
        val model = withFavorites(2, mutableSetOf(), asked)
        val image = model.state.value.page[0].images.single().image
        assertTrue(image.path in model.state.value.marked)

        model.setFavorite(image, true)
        settle(model) { true }

        assertEquals(emptyList<Pair<String, Boolean>>(), asked)
        assertEquals(emptyList<String>(), hearts(model))
    }

    @Test
    fun `an image that became a favourite elsewhere while it is marked still asks at the apply`() {
        val favorites = mutableSetOf<String>()
        val trash = RecordingTrash()
        val model = withFavorites(2, favorites, mutableListOf(), trash = trash)
        favorites += "/sdcard/a0.jpg" // hearted in the gallery, not through the heart
        val (toTrash, toKeep) = confirm(model)

        model.applyPage(toTrash, toKeep)
        settle(model) { it.state.value.favoriteAppeared }

        assertEquals(emptyList<List<MediaRef>>(), trash.moves)
    }

    @Test
    fun `a favourite starts kept, so trashing the rest of the page needs no confirmation`() {
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.8f)
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash, favorites = { setOf("/sdcard/a.jpg") }))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 2 }

        assertEquals(setOf("/sdcard/b.jpg"), model.state.value.marked)
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }

        assertEquals(listOf("/sdcard/b.jpg"), trash.moves.single().map { it.path })
    }

    @Test
    fun `an apply for a page that is no longer shown does nothing`() {
        twoPages()
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }

        model.applyPage(setOf("/sdcard/a0.jpg"), emptySet()) // not what the page holds
        settle(model) { true }

        assertEquals(emptyList<List<MediaRef>>(), trash.moves)
        assertNull(model.state.value.lastDecision)
        assertEquals(PAGE_SIZE, paths(model).size)
    }

    @Test
    fun `undo of a decision that is no longer the last one does nothing`() {
        twoPages()
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        val first = model.state.value.lastDecision!!
        applyShown(model)
        settle(model) { it.state.value.lastDecision != first }
        val second = model.state.value.lastDecision!!

        model.undo(first) // the snackbar of the first page, still on screen
        settle(model) { true }

        assertEquals(emptyList<List<MediaRef>>(), trash.restores)
        assertEquals(second, model.state.value.lastDecision)
        model.undo(second)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf(second.trashed), trash.restores)
    }

    @Test
    fun `a tap made while a page loads is kept`() {
        repeat(3) { blurry("/sdcard/a$it.jpg", 0.9f - it / 10f) }
        val slow = AtomicBoolean(false)
        val held = CountDownLatch(1)
        val review = Review(app.index, RecordingTrash(), thresholds = {
            if (slow.get()) held.await()
            THRESHOLDS
        })
        val model = ReviewViewModel(app, review)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }
        slow.set(true)

        model.setReviewOrder(ReviewOrder.MONTH)
        shadowOf(Looper.getMainLooper()).idle()
        model.toggle(MediaRef("/sdcard/a0.jpg", 1_000, 1L)) // the page is still the old one on screen
        held.countDown()
        settle(model) { it.state.value.reviewOrder == ReviewOrder.MONTH && "/sdcard/a0.jpg" !in it.state.value.marked }

        assertEquals(setOf("/sdcard/a1.jpg", "/sdcard/a2.jpg"), model.state.value.marked)
    }

    @Test
    fun `skipping after an apply keeps the undo of that apply`() {
        twoPages(more = 2)
        val trash = RecordingTrash()
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        val applied = model.state.value.lastDecision

        model.skip(shownIds(model))
        settle(model) { paths(it).isEmpty() }

        assertEquals(applied, model.state.value.lastDecision)
        model.undo(applied!!)
        settle(model) { it.state.value.lastDecision == null }
        assertEquals(listOf(applied.trashed), trash.restores)
    }

    /** A trash holding [held], whose restore and purge handle only the first image asked. */
    private class StubbornTrash(held: List<MediaRef>) : Trash {
        private val inside = held.toMutableList()

        override suspend fun moveToTrash(images: List<MediaRef>) = images.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>) = images.take(1).also { inside.removeAll(it) }

        override suspend fun trashed() = inside.map { TrashedImage(it, Instant.EPOCH, File(it.path), Instant.EPOCH) }

        override suspend fun purge(images: List<MediaRef>) = images.take(1).also { inside.removeAll(it) }

        override suspend fun purgeItems(files: Collection<File>) = files.take(1).mapNotNull { f -> inside.firstOrNull { it.path == f.path } }.also { inside.removeAll(it) }

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    /** A trash that remembers what it was asked to purge, and purges it. */
    private class PurgingTrash(held: List<MediaRef>) : Trash {
        private val inside = held.toMutableList()
        val purged = mutableListOf<List<MediaRef>>()

        override suspend fun moveToTrash(images: List<MediaRef>) = images.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>) = images

        override suspend fun trashed() = inside.map { TrashedImage(it, Instant.EPOCH, File(it.path), Instant.EPOCH) }

        override suspend fun purge(images: List<MediaRef>) = images.also {
            purged += it
            inside.removeAll(it)
        }

        override suspend fun purgeItems(files: Collection<File>): List<MediaRef> {
            val targets = files.mapNotNull { f -> inside.firstOrNull { it.path == f.path } }
            purged += targets
            inside.removeAll(targets)
            return targets
        }

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    @Test
    fun `restoring from the trash keeps only what came back and shows what is left`() {
        val one = MediaRef("/sdcard/one.jpg", 1_000, 1L)
        val two = MediaRef("/sdcard/two.jpg", 1_000, 1L)
        runBlocking {
            listOf(one, two).forEach {
                app.index.record(it)
                app.index.setReviewState(it.path, ReviewState.TRASHED)
            }
        }
        val model = ReviewViewModel(app, Review(app.index, StubbornTrash(listOf(one, two))))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        model.select(model.state.value.trashed[0])
        model.select(model.state.value.trashed[1])

        model.restoreTrashItems(null)
        settle(model) { it.state.value.trashed.size == 1 }

        assertEquals(listOf(two), model.state.value.trashed.map { it.original })
        assertEquals(setOf(two.path), model.state.value.selected) // what stayed in the trash stays selected
        assertEquals(listOf(two), model.state.value.stayedInTrash)
        runBlocking {
            assertEquals(ReviewState.KEPT, app.index.reviewState(one.path))
            assertEquals(ReviewState.TRASHED, app.index.reviewState(two.path))
        }
    }

    /** A trash holding [held], whose restore refuses the paths in [occupied], like a file that took the name. */
    private class OccupiedTrash(held: List<MediaRef>, var occupied: Set<String> = emptySet()) : Trash {
        private val inside = held.toMutableList()

        override suspend fun moveToTrash(images: List<MediaRef>) = images.also { inside += it }.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items.also { inside += it.map { t -> t.original } }

        override suspend fun restore(images: List<MediaRef>) = images.filter { it.path !in occupied }.also { inside.removeAll(it) }

        override suspend fun trashed() = inside.map { TrashedImage(it, Instant.EPOCH, File(it.path), Instant.EPOCH) }

        override suspend fun purge(images: List<MediaRef>) = images.also { inside.removeAll(it) }

        override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    @Test
    fun `restoring an image whose path is taken keeps it selected and says it stayed`() {
        val one = MediaRef("/sdcard/one.jpg", 1_000, 1L)
        val two = MediaRef("/sdcard/two.jpg", 1_000, 1L)
        runBlocking {
            listOf(one, two).forEach {
                app.index.record(it)
                app.index.setReviewState(it.path, ReviewState.TRASHED)
            }
        }
        val model = ReviewViewModel(app, Review(app.index, OccupiedTrash(listOf(one, two), occupied = setOf(two.path))))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        model.selectAll(model.state.value.trashed, true)
        settle(model) { it.state.value.selected.size == 2 }

        model.restoreTrashItems(null)
        settle(model) { it.state.value.trashed.size == 1 }

        assertEquals(listOf(two), model.state.value.stayedInTrash)
        assertEquals(setOf(two.path), model.state.value.selected)

        model.dismissStayedInTrash(listOf(two))
        settle(model) { it.state.value.stayedInTrash.isEmpty() }
    }

    @Test
    fun `restoring an item whose path is on another volume says so`() {
        val phone = folder.newFolder("phone")
        val card = folder.newFolder("card")
        val trash = AppTrash({ listOf(phone, card) })
        val image = File(phone, "a.jpg").apply { writeText("0123456789") }.toMediaRef()
        runBlocking { trash.moveToTrash(listOf(image)) }
        // A trash folder copied by hand from the card: its record names the card.
        val origin = File(runBlocking { trash.trashed() }.single().file.parentFile, "origin.properties")
        val props = java.util.Properties().apply { origin.inputStream().use(::load) }
        val elsewhere = image.copy(path = File(card, "a.jpg").path)
        props["path"] = elsewhere.path
        origin.outputStream().use { props.store(it, null) }
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }
        model.selectAll(model.state.value.trashed, true)
        settle(model) { it.state.value.selected.size == 1 }

        model.restoreTrashItems(null)
        settle(model) { it.state.value.stayedInTrash.isNotEmpty() }

        assertEquals(listOf(elsewhere), model.state.value.stayedInTrash)
        assertEquals(listOf(elsewhere), model.state.value.stayedElsewhere)
    }

    @Test
    fun `undo of a page whose file now has another file at its path says it stayed in the trash`() {
        twoPages(more = 0)
        val trash = OccupiedTrash(emptyList())
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        val decision = model.state.value.lastDecision!!
        val taken = decision.trashed.first()
        trash.occupied = setOf(taken.path)

        model.undo(decision)
        settle(model) { it.state.value.lastDecision == null }

        assertEquals(listOf(taken), model.state.value.stayedInTrash)
        runBlocking {
            assertEquals(ReviewState.TRASHED, app.index.reviewState(taken.path))
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState(decision.trashed.last().path))
        }
    }

    @Test
    fun `restoring from the trash with an empty index brings the file back and does not crash`() {
        val volume = folder.newFolder()
        val trash = AppTrash({ listOf(volume) })
        val image = File(volume, "a.jpg").apply { writeText("0123456789") }.toMediaRef()
        runBlocking { trash.moveToTrash(listOf(image)) } // the trash survived a reinstall, the index did not
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }
        model.select(model.state.value.trashed.single())
        settle(model) { it.state.value.selected.size == 1 }

        model.restoreTrashItems(null)
        settle(model) { it.state.value.trashed.isEmpty() }

        assertTrue(File(image.path).exists())
        assertEquals(false, model.state.value.changeFailed)
        runBlocking { assertEquals(ReviewState.UNREVIEWED, app.index.reviewState(image.path)) }
    }

    /** A trash that cannot be read, like a volume that went away. */
    private class BrokenTrash : Trash {
        override suspend fun moveToTrash(images: List<MediaRef>) = images.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>) = images

        override suspend fun trashed(): List<TrashedImage> = throw IOException("volume gone")

        override suspend fun purge(images: List<MediaRef>) = images

        override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    @Test
    fun `a change that fails stops the loading, reports an error and leaves the screen as it was`() {
        val model = ReviewViewModel(app, Review(app.index, BrokenTrash()))
        settle(model) { true }

        model.openTrash()
        settle(model) { it.state.value.changeFailed }

        assertEquals(false, model.state.value.loading)
        assertEquals(Screen.Home, model.state.value.screen)

        model.back() // later changes still run
        model.dismissChangeFailed()
        settle(model) { !it.state.value.changeFailed }
    }

    @Test
    fun `emptying the trash shows what the trash still holds`() {
        val one = MediaRef("/sdcard/one.jpg", 1_000, 1L)
        val two = MediaRef("/sdcard/two.jpg", 1_000, 1L)
        val model = ReviewViewModel(app, Review(app.index, StubbornTrash(listOf(one, two))))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        model.select(model.state.value.trashed[0])

        model.deleteFromTrash(setOf(one.path, two.path))
        settle(model) { it.state.value.trashed.size == 1 }

        assertEquals(listOf(two), model.state.value.trashed.map { it.original })
        assertTrue(model.state.value.selected.isEmpty())
    }

    /** A trash on a folder of its own, whose clock the test moves, and a page of one blurry photo, [name], ready to apply. */
    private inner class FreeNowWorld {
        val volume = folder.newFolder()
        var now: Instant = Instant.parse("2026-11-15T10:00:00Z")
        val trash = AppTrash(
            { listOf(volume) },
            clock = object : java.time.Clock() {
                override fun instant() = now
                override fun getZone() = java.time.ZoneOffset.UTC
                override fun withZone(zone: java.time.ZoneId) = this
            },
        )
        val review = Review(app.index, trash)
        val model = ReviewViewModel(app, review)

        fun file(name: String) = File(volume, name).apply {
            writeText("0123456789")
            setLastModified(1_700_000_000_000)
        }.toMediaRef()

        fun blurry(name: String): MediaRef = file(name).also {
            runBlocking {
                app.index.record(it)
                app.index.setReviewState(it.path, ReviewState.UNREVIEWED) // the same file may have been trashed before
                app.index.setSignals(it.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            }
        }

        /** Trashes [ref] outside the review, as an earlier page would have. */
        fun trashedBefore(ref: MediaRef) = runBlocking {
            app.index.record(ref)
            trash.moveToTrash(listOf(ref))
            app.index.setReviewState(ref.path, ReviewState.TRASHED)
        }

        fun applyPage(): Decision {
            model.open(Category.BLURRY)
            settle(model) { paths(it).isNotEmpty() }
            applyShown(model)
            settle(model) { it.state.value.lastDecision != null }
            return model.state.value.lastDecision!!
        }

        fun inTrash() = runBlocking { trash.trashed() }
    }

    @Test
    fun `freeing the space of a page deletes for good only what the page trashed, and ends its undo`() {
        val world = FreeNowWorld()
        val older = world.file("older.jpg").also { world.trashedBefore(it) }
        val blurred = world.blurry("blurred.jpg")
        val decision = world.applyPage()

        world.model.askFreeNow(decision)
        settle(world.model) { it.state.value.freeNow != null }
        assertEquals(decision.items, world.model.state.value.freeNow!!.items)
        world.model.confirmFreeNow()
        settle(world.model) { it.state.value.lastDecision == null && it.state.value.freeNow == null }

        assertEquals(listOf(older), world.inTrash().map { it.original })
        assertFalse(File(blurred.path).exists())
        assertEquals(mapOf(older.path to ReviewState.TRASHED), runBlocking { app.index.reviewStates() })
    }

    @Test
    fun `after the page's file was restored, free now offers nothing and never deletes an equal item trashed later`() {
        val world = FreeNowWorld()
        val photo = world.blurry("again.jpg")
        val decision = world.applyPage()
        // A sync app puts the same file back, with its size and mtime, and it is trashed again an hour later.
        world.now += Duration.ofHours(1)
        world.trashedBefore(world.file("again.jpg"))
        val later = world.inTrash().first()
        // The restore takes the page's item, the older of the two.
        runBlocking { world.review.restore(listOf(photo)) }
        assertEquals(listOf(later), world.inTrash())

        world.model.askFreeNow(decision)
        settle(world.model) { true }
        assertNull(world.model.state.value.freeNow)
        world.model.confirmFreeNow()
        settle(world.model) { true }

        assertEquals(listOf(later), world.inTrash())
    }

    @Test
    fun `a second confirm of free now deletes nothing more, not even an equal item`() {
        val world = FreeNowWorld()
        val earlier = world.file("twice.jpg").also { world.trashedBefore(it) }
        world.now += Duration.ofHours(1)
        world.blurry("twice.jpg")
        val decision = world.applyPage()

        world.model.askFreeNow(decision)
        settle(world.model) { it.state.value.freeNow != null }
        world.model.confirmFreeNow()
        world.model.confirmFreeNow() // a second tap before the dialog leaves
        settle(world.model) { it.state.value.freeNow == null }

        assertEquals(listOf(earlier), world.inTrash().map { it.original })
        assertEquals(1, world.inTrash().size)
    }

    @Test
    fun `free now confirmed on the trash screen takes the freed items out of the selection`() {
        val world = FreeNowWorld()
        world.blurry("selected.jpg")
        val decision = world.applyPage()
        world.model.openTrash()
        settle(world.model) { it.state.value.trashed.size == 1 }
        world.model.select(world.model.state.value.trashed.single())
        settle(world.model) { it.state.value.selected.isNotEmpty() }

        world.model.askFreeNow(decision)
        settle(world.model) { it.state.value.freeNow != null }
        world.model.confirmFreeNow()
        settle(world.model) { it.state.value.freeNow == null }

        assertTrue(world.model.state.value.trashed.isEmpty())
        assertTrue(world.model.state.value.selected.isEmpty())
    }

    @Test
    fun `deleting the selection purges only the selected images, through the trash`() {
        val images = listOf("one", "two", "three").map { MediaRef("/sdcard/$it.jpg", 1_000, 1L) }
        val trash = PurgingTrash(images)
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 3 }
        model.select(model.state.value.trashed[1])

        model.deleteFromTrash(setOf(images[1].path))
        settle(model) { it.state.value.trashed.size == 2 }

        assertEquals(listOf(listOf(images[1])), trash.purged)
        assertEquals(listOf(images[0], images[2]), model.state.value.trashed.map { it.original })
        assertTrue(model.state.value.selected.isEmpty())
    }

    @Test
    fun `deleting one of two items with the same path purges only that one`() {
        val original = MediaRef("/sdcard/a.jpg", 9_000, 1L)
        val copy = MediaRef("/sdcard/a.jpg", 4_000, 2L)
        val trash = ItemTrash(listOf(original, copy))
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        val first = model.state.value.trashed[0]
        model.select(first)
        settle(model) { it.state.value.selected == setOf(first.file.path) }

        model.deleteFromTrash(model.state.value.selected)
        settle(model) { it.state.value.trashed.size == 1 }

        assertEquals(listOf(listOf(original)), trash.purged)
        assertEquals(listOf(copy), model.state.value.trashed.map { it.original })
    }

    /** A trash whose items each have a file of their own, as the real one does, so two may share an original path. */
    private class ItemTrash(held: List<MediaRef>) : Trash {
        private val inside = held.mapIndexed { i, image -> TrashedImage(image, Instant.EPOCH, File("/trash/$i/${File(image.path).name}"), Instant.EPOCH) }.toMutableList()
        val purged = mutableListOf<List<MediaRef>>()

        override suspend fun moveToTrash(images: List<MediaRef>) = images.asItems()

        override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = items

        override suspend fun restore(images: List<MediaRef>) = images

        override suspend fun trashed() = inside.toList()

        override suspend fun purge(images: List<MediaRef>) = images.also {
            purged += it
            for (image in it) inside.remove(inside.first { item -> item.original == image })
        }

        override suspend fun purgeItems(files: Collection<File>): List<MediaRef> {
            val matched = files.mapNotNull { file -> inside.firstOrNull { it.file == file } }
            inside.removeAll(matched)
            return matched.map { it.original }.also { purged += it }
        }

        override suspend fun purgeExpired() = ExpiredPurge.NONE
    }

    @Test
    fun `the trash is a destination, and Back from it goes to Clean from wherever it was opened`() {
        val model = ReviewViewModel(app)
        for (destination in listOf(Destination.Settings, Destination.Storage, Destination.Clean)) {
            model.selectDestination(destination)
            settle(model) { it.state.value.destination == destination }
            model.openTrash()
            settle(model) { it.state.value.screen == Screen.Trash }
            assertEquals(Destination.Trash, model.state.value.destination)

            model.back()
            settle(model) { it.state.value.screen == Screen.Home }
        }
    }

    @Test
    fun `a settings reload queued behind Back does not pull the user back to settings`() {
        val slow = AtomicBoolean(false)
        val held = CountDownLatch(1)
        val review = Review(app.index, RecordingTrash(), thresholds = {
            if (slow.get()) held.await()
            THRESHOLDS
        })
        val model = ReviewViewModel(app, review)
        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings }
        slow.set(true)

        model.back() // waits for the overview
        shadowOf(Looper.getMainLooper()).idle()
        model.reloadSettings() // a scan changed phase meanwhile
        held.countDown()
        settle(model) { it.state.value.screen == Screen.Home }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(Screen.Home, model.state.value.screen)
    }

    @Test
    fun `the old snackbar timing out during the next apply keeps the undo of that apply`() {
        twoPages(more = PAGE_SIZE + 1)
        var gate: CompletableDeferred<Unit>? = null
        val trash = object : Trash by RecordingTrash() {
            override suspend fun moveToTrash(images: List<MediaRef>): List<TrashedImage> {
                gate?.await()
                return images.asItems()
            }
        }
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        applyShown(model)
        settle(model) { it.state.value.lastDecision != null }
        val first = model.state.value.lastDecision!!
        gate = CompletableDeferred()

        applyShown(model)
        model.dismissUndo(first) // the first snackbar times out while the second apply runs
        gate!!.complete(Unit)
        settle(model) { it.state.value.lastDecision != first }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(model.state.value.lastDecision)
    }

    @Test
    fun `the old exclusion snackbar timing out during the next exclusion keeps the undo of that one`() {
        blurry("/sdcard/A/a.jpg", 0.9f)
        blurry("/sdcard/B/b.jpg", 0.8f)
        blurry("/sdcard/C/c.jpg", 0.7f)
        val slow = AtomicBoolean(false)
        val held = CountDownLatch(1)
        val review = Review(app.index, RecordingTrash(), thresholds = {
            if (slow.get()) held.await()
            THRESHOLDS
        })
        val model = ReviewViewModel(app, review)
        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }
        model.excludeFolder(MediaRef("/sdcard/A/a.jpg", 1_000, 1L))
        settle(model) { it.state.value.lastExclusion == "/sdcard/A" }
        slow.set(true)

        model.excludeFolder(MediaRef("/sdcard/B/b.jpg", 1_000, 1L)) // waits in the page read
        shadowOf(Looper.getMainLooper()).idle()
        model.dismissExclusion("/sdcard/A") // the first snackbar times out meanwhile
        held.countDown()
        settle(model) { it.state.value.lastExclusion != "/sdcard/A" }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("/sdcard/B", model.state.value.lastExclusion)
    }

    @Test
    fun `a thresholds reload queued behind another screen does not pull the user back to thresholds`() {
        val release = CompletableDeferred<Unit>()
        val model = ReviewViewModel(app, Review(app.index, SlowTrash(release)))
        model.openSettingsPage(Screen.Thresholds)
        settle(model) { it.state.value.screen == Screen.Thresholds }

        model.openTrash() // waits for the trash listing
        shadowOf(Looper.getMainLooper()).idle()
        model.reloadThresholds() // a scan changed phase meanwhile
        release.complete(Unit)
        settle(model) { it.state.value.screen == Screen.Trash }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(Screen.Trash, model.state.value.screen)
    }

    @Test
    fun `opening settings counts hidden app folder files and toggling a switch saves it without a scan`() {
        val root = folder.newFolder("storage").path
        runBlocking {
            app.index.recordAll(
                listOf(
                    MediaRef("$root/WhatsApp/Databases/msgstore.db.crypt14", 600, 1L, MediaType.FILE),
                    MediaRef("$root/WhatsApp/Databases/.old/older.crypt14", 400, 1L, MediaType.FILE),
                    MediaRef("$root/Pictures/.thumbnails/pic.jpg", 999, 1L, MediaType.IMAGE),
                ),
            )
        }
        val review = Review(app.index, AppTrash({ listOf(File(root)) }), roots = { listOf(root) }, shownHidden = { app.hiddenFolders.shown })
        val model = ReviewViewModel(app, review)

        model.openSettings()
        settle(model) { it.state.value.screen == Screen.Settings && it.state.value.hiddenFolders.isNotEmpty() }

        assertEquals(
            listOf(
                HiddenFolderSummary("whatsapp_databases", 2, 1_000L),
                HiddenFolderSummary("dot_folders", 1, 400L),
            ),
            model.state.value.hiddenFolders,
        )
        assertEquals(emptySet<String>(), model.state.value.shownHiddenFolders)
        settle(model) { it.state.value.storage != null }
        assertEquals(2, model.state.value.storage?.hiddenFiles)

        // The older file stays hidden by the dot folder rule, so one file shows at once, with no scan.
        model.setHiddenFolder("whatsapp_databases", hidden = false)
        settle(model) { "whatsapp_databases" in it.state.value.shownHiddenFolders && it.state.value.storage?.hiddenFiles == 1 }
        assertEquals(setOf("whatsapp_databases"), app.hiddenFolders.shown)

        model.setHiddenFolder("whatsapp_databases", hidden = true)
        settle(model) { it.state.value.shownHiddenFolders.isEmpty() && it.state.value.storage?.hiddenFiles == 2 }
        assertEquals(emptySet<String>(), app.hiddenFolders.shown)
    }

    @Test
    fun `a file that cannot be deleted from the trash stays visible and reports the failure`() {
        val stuck = TrashedImage(MediaRef("/sdcard/DCIM/stuck.jpg", 500, 1L), Instant.now(), File("/sdcard/.anteater-trash/1/stuck.jpg"), Instant.now() + Duration.ofDays(30))
        val trash = object : Trash {
            override suspend fun moveToTrash(images: List<MediaRef>) = emptyList<TrashedImage>()
            override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = emptyList<TrashedImage>()
            override suspend fun restore(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun trashed() = listOf(stuck)
            override suspend fun purge(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>() // delete failed
            override suspend fun purgeExpired() = ExpiredPurge.NONE
        }
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.openTrash()
        settle(model) { it.state.value.trashed == listOf(stuck) }
        model.select(stuck)
        settle(model) { stuck.file.path in it.state.value.selected }

        model.deleteFromTrash(setOf(stuck.file.path))
        settle(model) { it.state.value.deleteFailedCount == 1 }

        assertEquals(listOf(stuck), model.state.value.trashed)
        assertEquals(setOf(stuck.file.path), model.state.value.selected)
    }

    @Test
    fun `panel folded state is remembered across view models via PanelSetting`() {
        app.panel.folded = false
        val first = ReviewViewModel(app)
        settle(first) { !it.state.value.panelFolded }

        first.togglePanelFolded()
        settle(first) { it.state.value.panelFolded }
        assertTrue(app.panel.folded)

        val second = ReviewViewModel(app)
        settle(second) { it.state.value.panelFolded }
    }

    @Test
    fun `touchTrashDay pins the day without clearing selection or resetting the tab`() {
        val day = java.time.LocalDate.of(2026, 12, 18)
        val items = listOf("a.jpg", "b.jpg").map {
            TrashedImage(MediaRef("/sdcard/DCIM/$it", 1_000, 1L), Instant.parse("2026-12-18T12:00:00Z"), File("/trash/$it"), Instant.parse("2027-01-17T12:00:00Z"))
        }
        val model = ReviewViewModel(app, Review(app.index, SlowTrash(CompletableDeferred(Unit), items)))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        assertNull(model.state.value.trashDay)

        model.selectTrashTab(TrashDayTab.VIDEOS)
        model.selectAll(items, true)
        settle(model) { it.state.value.selected.size == 2 && it.state.value.trashTab == TrashDayTab.VIDEOS }

        model.touchTrashDay(day)
        settle(model) { it.state.value.trashDay == day }

        assertEquals(TrashDayTab.VIDEOS, model.state.value.trashTab)
        assertEquals(2, model.state.value.selected.size)
    }

    @Test
    fun `a second tap on Restore for items already restored is ignored and keeps Undo`() {
        val vol = folder.newFolder("double-restore")
        val file = File(vol, "DCIM/a.jpg").apply {
            parentFile!!.mkdirs()
            writeText("bytes")
        }
        val ref = file.toMediaRef()
        runBlocking { app.index.record(ref) }
        val realTrash = AppTrash({ listOf(vol) })
        val item = runBlocking { realTrash.moveToTrash(listOf(ref)).single() }
        val model = ReviewViewModel(app, Review(app.index, realTrash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }

        model.restoreTrashItems(listOf(item))
        settle(model) { it.state.value.trashed.isEmpty() && it.state.value.lastRestore != null }
        val firstRestore = model.state.value.lastRestore

        // Second tap with the stale list must not clear lastRestore or report stayedInTrash.
        model.restoreTrashItems(listOf(item))
        settle(model) { true }

        assertEquals(firstRestore, model.state.value.lastRestore)
        assertTrue(model.state.value.stayedInTrash.isEmpty())
    }

    @Test
    fun `undoing a restore from the snackbar after leaving Trash refreshes Home figures`() {
        app.widgetFigures.isWidgetPlaced = { true }
        val vol = folder.newFolder("undo-home")
        val file = File(vol, "DCIM/blurry.jpg").apply {
            parentFile!!.mkdirs()
            writeText("blurry bytes")
        }
        val ref = file.toMediaRef()
        runBlocking {
            app.index.record(ref)
            app.index.setSignals(ref.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            app.index.setReviewState(ref.path, io.github.bert0ns.anteater.model.ReviewState.TRASHED)
        }
        val realTrash = AppTrash({ listOf(vol) })
        val item = runBlocking { realTrash.moveToTrash(listOf(ref)).single() }
        val model = ReviewViewModel(app, Review(app.index, realTrash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }

        // Restore (marks KEPT), go back to Home, then Undo (moves back to TRASHED).
        model.restoreTrashItems(listOf(item))
        settle(model) { it.state.value.lastRestore != null && widgetPhotoBytes() == 0L }
        val decision = model.state.value.lastRestore!!
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        // Make it UNREVIEWED via another candidate check: after Undo, Home reloads without error and file is back in trash.
        model.undoRestore(decision)
        settle(model) { it.state.value.lastRestore == null && it.state.value.trashed.size == 1 }
        assertEquals(Screen.Home, model.state.value.screen)
        assertEquals(0, model.state.value.categories.firstOrNull { it.category == Category.BLURRY }?.count ?: 0)
        assertEquals(model.state.value.freeableBytes, widgetPhotoBytes())
    }

    @Test
    fun `refreshTrashClock regroups items when the time zone changes while Trash is open`() {
        val instant = Instant.parse("2026-12-18T23:30:00Z")
        val item = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 1_000, 1L), instant, File("/trash/a.jpg"), instant + Duration.ofDays(30))
        val model = ReviewViewModel(app, Review(app.index, SlowTrash(CompletableDeferred(Unit), listOf(item))))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }

        model.refreshTrashClock(now = instant, zone = java.time.ZoneId.of("UTC"))
        settle(model) { it.state.value.trashZone == java.time.ZoneId.of("UTC") }
        assertEquals(listOf(java.time.LocalDate.of(2026, 12, 18)), model.state.value.trashDays.map { it.date })

        model.refreshTrashClock(now = instant, zone = java.time.ZoneId.of("Europe/Rome"))
        settle(model) { it.state.value.trashZone == java.time.ZoneId.of("Europe/Rome") }
        assertEquals(listOf(java.time.LocalDate.of(2026, 12, 19)), model.state.value.trashDays.map { it.date })
    }

    @Test
    fun `undoing a restore while an Exact Duplicates category is open reloads the page so the last copy is not trashed`() {
        val vol = folder.newFolder("undo-dup")
        val fileA = File(vol, "DCIM/a.jpg").apply {
            parentFile!!.mkdirs()
            writeText("same")
        }
        val fileB = File(vol, "DCIM/b.jpg").apply {
            parentFile!!.mkdirs()
            writeText("same")
        }
        val refA = fileA.toMediaRef()
        val refB = fileB.toMediaRef()
        runBlocking {
            app.index.recordAll(listOf(refA, refB))
            app.index.setSignals(refA.path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 0f, mapOf(GROUP_KEY to "g1", ROLE_KEY to Role.BEST.value))))
            app.index.setSignals(refB.path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(GROUP_KEY to "g1", ROLE_KEY to Role.INFERIOR.value))))
            app.index.setReviewState(refA.path, ReviewState.TRASHED)
        }
        val realTrash = AppTrash({ listOf(vol) })
        val itemA = runBlocking { realTrash.moveToTrash(listOf(refA)).single() }
        val model = ReviewViewModel(app, Review(app.index, realTrash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }

        // Restore A, then open Exact Duplicates while the Undo snackbar is active: A is best, B is marked.
        model.restoreTrashItems(listOf(itemA))
        settle(model) { it.state.value.lastRestore != null }
        val decision = model.state.value.lastRestore!!
        model.open(Category.EXACT_DUPLICATE)
        settle(model) { it.state.value.screen == Screen.Category(Category.EXACT_DUPLICATE) && refB.path in it.state.value.marked }

        // Tap Undo: A returns to the trash and the open Duplicates page reloads (group hidden, B no longer marked).
        model.undoRestore(decision)
        settle(model) { it.state.value.lastRestore == null }
        assertTrue(model.state.value.page.isEmpty())
        assertTrue(model.state.value.marked.isEmpty())
    }

    @Test
    fun `after a partial restore a second tap that restores nothing keeps lastRestore for the restored files`() {
        val vol = folder.newFolder("partial-second-tap")
        val refs = (0 until 4).map { i ->
            File(vol, "DCIM/p$i.jpg").apply {
                parentFile!!.mkdirs()
                writeText("bytes $i")
            }.toMediaRef()
        }
        runBlocking { app.index.recordAll(refs) }
        val realTrash = AppTrash({ listOf(vol) })
        val items = runBlocking { realTrash.moveToTrash(refs) }
        // Occupy p3's path so restore is partial (3 restored, 1 stays).
        File(refs[3].path).writeText("blocking file")

        val model = ReviewViewModel(app, Review(app.index, realTrash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 4 }

        model.restoreTrashItems(items)
        settle(model) { it.state.value.trashed.size == 1 && it.state.value.lastRestore != null }
        val firstRestore = model.state.value.lastRestore!!
        assertEquals(3, firstRestore.restored.size)

        // Second tap retries the 1 stayed file -> restores nothing, must keep firstRestore!
        model.restoreTrashItems(items)
        settle(model) { it.state.value.stayedInTrash == listOf(refs[3]) }
        assertEquals(firstRestore, model.state.value.lastRestore)
    }

    @Test
    fun `refreshTrashClock re-reads trashed items and drops files that left the open day on time zone change`() {
        val earlyUtc = Instant.parse("2026-12-18T22:30:00Z") // Dec 18 in both UTC and Rome
        val lateUtc = Instant.parse("2026-12-18T23:30:00Z") // Dec 18 in UTC, Dec 19 in Rome
        val keep = TrashedImage(MediaRef("/sdcard/DCIM/keep.jpg", 1_000, 1L), earlyUtc, File("/trash/keep.jpg"), earlyUtc + Duration.ofDays(30))
        val shift = TrashedImage(MediaRef("/sdcard/DCIM/shift.jpg", 1_000, 1L), lateUtc, File("/trash/shift.jpg"), lateUtc + Duration.ofDays(30))
        val purged = TrashedImage(MediaRef("/sdcard/DCIM/purged.jpg", 1_000, 1L), earlyUtc, File("/trash/purged.jpg"), earlyUtc + Duration.ofDays(30))
        var current = listOf(keep, shift, purged)
        val dynamicTrash = object : Trash {
            override suspend fun moveToTrash(images: List<MediaRef>) = emptyList<TrashedImage>()
            override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = emptyList<TrashedImage>()
            override suspend fun restore(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun trashed() = current
            override suspend fun purge(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()
            override suspend fun purgeExpired() = ExpiredPurge.NONE
        }
        val model = ReviewViewModel(app, Review(app.index, dynamicTrash))
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 3 }

        model.refreshTrashClock(now = lateUtc, zone = java.time.ZoneId.of("UTC"))
        settle(model) { it.state.value.trashZone == java.time.ZoneId.of("UTC") }
        val dec18 = java.time.LocalDate.of(2026, 12, 18)
        model.openTrashDay(dec18)
        model.selectAll(current, true)
        settle(model) { it.state.value.selected.size == 3 && it.state.value.trashDay == dec18 }

        // Overnight purge removed `purged`, and switching to Europe/Rome moves `shift` to Dec 19.
        current = listOf(keep, shift)
        model.refreshTrashClock(now = lateUtc, zone = java.time.ZoneId.of("Europe/Rome"))
        settle(model) { it.state.value.trashZone == java.time.ZoneId.of("Europe/Rome") }

        assertEquals(2, model.state.value.trashed.size)
        assertEquals(setOf(keep.file.path), model.state.value.selected)
    }

    @Test
    fun `leaving a review for another destination or category and returning keeps marks, page, skips, scroll and Undo`() {
        repeat(PAGE_SIZE) { blurry("/sdcard/b$it.jpg", 0.9f) }
        blurry("/sdcard/b_next.jpg", 0.5f)
        blurry("/sdcard/b_next2.jpg", 0.4f)
        runBlocking {
            val s = MediaRef("/sdcard/s0.jpg", 5000, 1L)
            app.index.recordAll(listOf(s))
            app.index.setSignals(s.path, "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 0.95f)))
        }
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash()))

        model.open(Category.BLURRY)
        settle(model) { paths(it).size == PAGE_SIZE }
        model.skip(shownIds(model))
        settle(model) { paths(it) == listOf("/sdcard/b_next.jpg", "/sdcard/b_next2.jpg") }
        model.toggle(MediaRef("/sdcard/b_next.jpg", 1000, 1L))
        model.saveCategoryScroll(5)
        settle(model) { "/sdcard/b_next.jpg" !in it.state.value.marked && it.state.value.categoryScrollIndex == 5 }

        // Move to another category, then to Settings, then back to Clean and Blurry.
        model.open(Category.SCREENSHOT)
        settle(model) { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }
        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }
        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }

        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && !it.state.value.loading }
        assertEquals(listOf("/sdcard/b_next.jpg", "/sdcard/b_next2.jpg"), paths(model))
        assertEquals(setOf("/sdcard/b_next2.jpg"), model.state.value.marked)
        assertEquals(2, model.state.value.pageNumber)
        assertEquals(5, model.state.value.categoryScrollIndex)
        assertEquals(PAGE_SIZE, model.state.value.skipped.size)
    }

    @Test
    fun `returning to a saved category drops files that disappeared or were trashed elsewhere`() {
        blurry("/sdcard/a.jpg", 0.9f)
        blurry("/sdcard/b.jpg", 0.8f)
        blurry("/sdcard/c.jpg", 0.7f)
        val model = ReviewViewModel(app, Review(app.index, RecordingTrash()))

        model.open(Category.BLURRY)
        settle(model) { paths(it).size == 3 }
        // Keep b.jpg, leave a.jpg and c.jpg marked.
        model.toggle(MediaRef("/sdcard/b.jpg", 1000, 1L))
        settle(model) { it.state.value.marked == setOf("/sdcard/a.jpg", "/sdcard/c.jpg") }

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }

        // While away, a.jpg is trashed elsewhere and c.jpg disappears from the index.
        runBlocking {
            app.index.setReviewState("/sdcard/a.jpg", ReviewState.TRASHED)
            app.index.forget(listOf("/sdcard/c.jpg"))
        }

        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && !it.state.value.loading }
        assertEquals(listOf("/sdcard/b.jpg"), paths(model))
        assertEquals(emptySet<String>(), model.state.value.marked)
        assertEquals(1, model.state.value.categoryLeft)
    }

    @Test
    fun `category Undo restores only that visit's files even after switching categories in the middle`() {
        val dir = folder.newFolder("DCIM", "UndoIsolation")
        val bFile = File(dir, "b1.jpg").apply { writeBytes(ByteArray(1000) { 1 }) }
        val sFile = File(dir, "s1.jpg").apply { writeBytes(ByteArray(2000) { 2 }) }
        val bRef = bFile.toMediaRef()
        val sRef = sFile.toMediaRef()
        runBlocking {
            app.index.recordAll(listOf(bRef, sRef))
            app.index.setSignals(bRef.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            app.index.setSignals(sRef.path, "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 0.95f)))
        }
        val trash = AppTrash({ listOf(folder.root) })
        val model = ReviewViewModel(app, Review(app.index, trash))

        // Trash Blurry completely -> reaches its end page.
        model.open(Category.BLURRY)
        settle(model) { paths(it) == listOf(bRef.path) }
        applyShown(model)
        settle(model) { it.state.value.end != null }

        // Switch to Screenshot and trash it too.
        model.open(Category.SCREENSHOT)
        settle(model) { paths(it) == listOf(sRef.path) }
        applyShown(model)
        settle(model) { it.state.value.end != null }

        // Switch back to finished Blurry and Undo Blurry's visit.
        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) && it.state.value.end != null }
        model.undoCategory(model.state.value.pageTurn)
        settle(model) { it.state.value.end == null && paths(it) == listOf(bRef.path) }

        // Blurry is restored; Screenshot stays in the trash.
        assertTrue(bFile.exists())
        assertFalse(sFile.exists())
        runBlocking {
            assertEquals(ReviewState.UNREVIEWED, app.index.reviewState(bRef.path))
            assertEquals(ReviewState.TRASHED, app.index.reviewState(sRef.path))
            assertEquals(listOf(sRef.path), trash.trashed().map { it.original.path })
        }
    }

    @Test
    fun `clean prioritizes photo and video categories before sorting the rest by size`() {
        fun summary(category: Category, bytes: Long) = CategorySummary(category, 1, hasDetector = true, bytes = bytes)
        val state = ReviewState(
            categories = listOf(summary(Category.SCREENSHOT, 900), summary(Category.BURST, 4), summary(Category.DOCUMENT, 3), summary(Category.NEAR_DUPLICATE, 2), summary(Category.EXACT_DUPLICATE, 1), summary(Category.BLURRY, 500)),
            videoCategories = listOf(summary(Category.FORWARDED, 900), summary(Category.BLURRY, 4), summary(Category.SHORT_CLIPS, 3), summary(Category.TAKES, 2), summary(Category.EXACT_DUPLICATE, 1)),
        )
        assertEquals(listOf(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.DOCUMENT, Category.BURST, Category.SCREENSHOT, Category.BLURRY), state.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })
        assertEquals(listOf(Category.EXACT_DUPLICATE, Category.TAKES, Category.SHORT_CLIPS, Category.BLURRY, Category.FORWARDED), state.cleanCategoriesFor(CleanTab.VIDEOS).map { it.category })
    }

    @Test
    fun `clean rows keep their order while on screen, and are heaviest first again when the user comes back`() {
        runBlocking {
            val b = MediaRef("/sdcard/b1.jpg", 5_000, 1L)
            val s = MediaRef("/sdcard/s1.jpg", 2_000, 1L)
            app.index.recordAll(listOf(b, s))
            app.index.setSignals(b.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            app.index.setSignals(s.path, "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 0.9f)))
        }
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).size == 2 }
        assertEquals(listOf(Category.BLURRY, Category.SCREENSHOT), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })

        // Screenshot grows heavier mid-scan: no row moves, neither during the scan nor when it ends.
        runBlocking {
            val big = MediaRef("/sdcard/s2.jpg", 50_000, 2L)
            app.index.recordAll(listOf(big))
            app.index.setSignals(big.path, "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 0.9f)))
        }
        model.refresh()
        settle(model) { it.state.value.freeableBytes == 57_000L }
        assertEquals(listOf(Category.BLURRY, Category.SCREENSHOT), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }
        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Home }
        assertEquals(listOf(Category.SCREENSHOT, Category.BLURRY), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })
    }
}

/** Trash items for [this], for a fake trash that moves nothing: a file name per path, in no real folder. */
private fun List<MediaRef>.asItems() = map { TrashedImage(it, Instant.EPOCH, File("/trash/${it.path}"), Instant.EPOCH) }
