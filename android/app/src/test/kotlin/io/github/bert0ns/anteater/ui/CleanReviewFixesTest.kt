package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.DefaultPermissions
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.NotificationTap
import io.github.bert0ns.anteater.Permissions
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.review.Decision
import io.github.bert0ns.anteater.review.PAGE_SIZE
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.ExpiredPurge
import io.github.bert0ns.anteater.trash.Trash
import io.github.bert0ns.anteater.trash.TrashedImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Regression tests reproducing the 12 must-fix review findings of PR #735. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-w411dp-h960dp-xhdpi")
class CleanReviewFixesTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: AnteaterApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.notificationPreferences.permissionRequested = true
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = true
            override fun hasNotificationPermission(context: Context) = true
        }
    }

    @After
    fun tearDown() {
        MainActivity.resetPermissions()
    }

    private fun seedPhoto(name: String, category: Category, size: Int = 2000, parent: String = "DCIM/Camera"): MediaRef {
        val dir = File(folder.root, parent).apply { mkdirs() }
        val file = File(dir, name).apply { writeBytes(ByteArray(size) { 1 }) }
        val ref = file.toMediaRef()
        runBlocking {
            app.index.recordAll(listOf(ref))
            app.index.setSignals(ref.path, category.name.lowercase(), 1, listOf(Signal(category.name.lowercase(), 1, category, 0.9f)))
        }
        return ref
    }

    private fun settle(model: ReviewViewModel, until: (ReviewViewModel) -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!model.state.value.loading && until(model)) return
            Thread.sleep(10)
        }
        throw AssertionError("never settled: ${model.state.value}")
    }

    private fun await(what: String, condition: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("never saw: $what")
    }

    private fun changeSize(controller: ActivityController<MainActivity>, widthDp: Int, heightDp: Int) {
        val orientation = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
        RuntimeEnvironment.setQualifiers("en-w${widthDp}dp-h${heightDp}dp-${if (orientation == Configuration.ORIENTATION_LANDSCAPE) "land" else "port"}-xhdpi")
        val config = Configuration(controller.get().resources.configuration).apply {
            screenWidthDp = widthDp
            screenHeightDp = heightDp
            smallestScreenWidthDp = minOf(widthDp, heightDp)
            this.orientation = orientation
        }
        controller.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    // Point 1: Opening and closing the Fold must update the actual layout on screen (foldPanel appears on open, disappears on close).
    @Test
    fun `point 1 - opening the Fold shows foldPanel and closing returns to cleanStart without foldPanel`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            await("phone Clean list") { compose.onAllNodesWithTag("cleanStart").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().size)

            changeSize(controller, 750, 832)
            await("open Fold panel appears") { compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("foldPanel").assertIsDisplayed()

            changeSize(controller, 411, 960)
            await("phone Clean list returns without panel") {
                compose.onAllNodesWithTag("cleanStart").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("cleanStart").assertIsDisplayed()
        }
    }

    // Point 2: Skipped files must be reachable again when reopening a category whose only remaining items were skipped.
    @Test
    fun `point 2 - reopening a category after skipping all its pages brings skipped files back`() {
        val b = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2000)
        val model = ReviewViewModel(app, Review(app.index, AppTrash({ listOf(folder.root) })))

        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.isNotEmpty() }
        model.skip(model.state.value.page.map { it.id }.toSet())
        settle(model) { it.state.value.end != null }

        // Leave via Back (or Next), then reopen Blurry: skipped file must return instead of being trapped on end page.
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }
        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        assertNull("end page should not trap skipped files", model.state.value.end)
        assertEquals(listOf(b.path), model.state.value.page.flatMap { g -> g.images.map { it.image.path } })
    }

    // Point 4: Snackbar Undo from another destination must update the saved CategorySession.
    @Test
    fun `point 4 - snackbar Undo from Settings updates the saved category session`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val model = ReviewViewModel(app, Review(app.index, AppTrash({ listOf(folder.root) })))

        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.size == 1 }
        val shown = model.state.value.page.flatMap { g -> g.images.map { it.image.path } }.toSet()
        model.applyPage(shown, emptySet())
        settle(model) { it.state.value.lastDecision != null }
        val decision = model.state.value.lastDecision!!

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }
        model.undo(decision)
        settle(model) { it.state.value.lastDecision == null }

        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        assertEquals(1, model.state.value.pageNumber)
        assertEquals(0, model.state.value.handled)
        assertTrue(model.state.value.visit.isEmpty())
        assertEquals(listOf(b1.path), model.state.value.page.flatMap { g -> g.images.map { it.image.path } })
    }

    // Point 5: First scan update must not re-sort already displayed rows, and a finished row must stay in its place.
    @Test
    fun `point 5 - first scan update keeps existing row order instead of jumping`() {
        seedPhoto("b1.jpg", Category.BLURRY, 5_000)
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2_000)
        val model = ReviewViewModel(app)

        // First load: Blurry is above Screenshot.
        model.refresh()
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).size == 2 }
        assertEquals(listOf(Category.BLURRY, Category.SCREENSHOT), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })

        // First scan update arrives with Screenshot now heavier: order must NOT jump on the first update.
        seedPhoto("s2.jpg", Category.SCREENSHOT, 50_000)
        model.refresh()
        settle(model) { it.state.value.freeableBytes == 57_000L }
        assertEquals(listOf(Category.BLURRY, Category.SCREENSHOT), model.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { it.category })
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `a finished row keeps its place in the panel when another category grows`() {
        seedPhoto("s1.jpg", Category.SCREENSHOT, 9_000)
        seedPhoto("b1.jpg", Category.BLURRY, 5_000)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val model = controller.get().model
            // The app's trash knows the device's volumes only, and these photos are not on one.
            ReviewViewModel::class.java.getDeclaredField("review").apply { isAccessible = true }
                .set(model, Review(app.index, AppTrash({ listOf(folder.root) })))
            fun top(name: String) = compose.onNode(hasContentDescription(name, substring = true) and hasAnyAncestor(hasTestTag("foldPanel"))).fetchSemanticsNode().positionInRoot.y
            await("first page") { compose.onAllNodesWithText("Trash 1, keep 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trash 1, keep 0").performClick()
            await("screenshots finished") { model.state.value.categorySessions[Screen.Category(Category.SCREENSHOT)]?.finished == true && !model.state.value.loading }

            seedPhoto("b2.jpg", Category.BLURRY, 50_000)
            model.refresh()
            await("the new photo counted") { model.state.value.freeableBytes == 55_000L && !model.state.value.loading }

            assertTrue(top("Screenshots") < top("Blurry"))
        }
    }

    @Test
    fun `a scan's update with a category open leaves its buttons on`() {
        seedPhoto("b1.jpg", Category.BLURRY, 5_000)
        val model = model()
        model.show(Category.BLURRY)
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2_000)

        model.refresh()

        assertEquals(false, model.state.value.loading)
        settle(model) { it.state.value.freeableBytes == 7_000L }
    }

    @Test
    fun `on a phone a decision reads Clean's figures only once its panel shows`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 5_000)
        val model = model()
        model.showPanel(false)
        model.refresh()
        settle(model) { it.state.value.freeableBytes == 5_000L }
        model.show(Category.BLURRY)

        model.applyPage(setOf(b1.path), emptySet())
        settle(model) { it.state.value.end != null }
        repeat(20) {
            Thread.sleep(10)
            settle(model) { true }
        }
        assertEquals(5_000L, model.state.value.freeableBytes)

        model.showPanel(true)
        settle(model) { it.state.value.freeableBytes == 0L }
    }

    // Point 9: Trash summary date must use only files trashed in this session, not an older trash item.
    @Test
    fun `point 9 - trash summary uses session files purge date rather than older trash items`() {
        val oldDate = Instant.now() - Duration.ofDays(20)
        val oldItem = TrashedImage(
            MediaRef("/sdcard/old.jpg", 50_000, 1L),
            oldDate,
            File(folder.root, "old.jpg").apply { writeBytes(ByteArray(10)) },
            oldDate + Duration.ofDays(30),
        )
        val newRef = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val newPurge = Instant.now() + Duration.ofDays(30)
        val items = mutableListOf(oldItem)
        val trash = object : Trash {
            override suspend fun moveToTrash(images: List<MediaRef>): List<TrashedImage> {
                val moved = images.map {
                    TrashedImage(it, Instant.now(), File(folder.root, File(it.path).name).apply { writeBytes(ByteArray(10)) }, newPurge)
                }
                items += moved
                return moved
            }
            override suspend fun moveToTrashKeepingDates(items: List<TrashedImage>) = emptyList<TrashedImage>()
            override suspend fun restore(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun trashed() = items.toList()
            override suspend fun purge(images: List<MediaRef>) = emptyList<MediaRef>()
            override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()
            override suspend fun purgeExpired() = ExpiredPurge.NONE
        }
        val model = ReviewViewModel(app, Review(app.index, trash))
        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.isNotEmpty() }
        model.applyPage(setOf(newRef.path), emptySet())
        settle(model) { it.state.value.hasCleanedInSession }
        model.back()
        settle(model) { it.state.value.screen == Screen.Home }

        assertEquals(newPurge.atZone(ZoneId.systemDefault()).toLocalDate(), model.state.value.cleanTrashNextPurge)
    }

    // Point 10: Saving current category must not overwrite live trashed count after restoring from Trash.
    @Test
    fun `point 10 - panel trashed count stays accurate after restoring a file from Trash`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val b2 = seedPhoto("b2.jpg", Category.BLURRY, 4000)
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2000)
        val trash = AppTrash({ listOf(folder.root) })
        val model = ReviewViewModel(app, Review(app.index, trash))

        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.size == 2 }
        model.applyPage(setOf(b1.path, b2.path), emptySet())
        settle(model) { it.state.value.end != null }

        // Restore 1 of 2 via Trash, then switch from Blurry to Screenshot.
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 2 }
        model.restoreTrashItems(listOf(model.state.value.trashed.first()))
        settle(model) { it.state.value.trashed.size == 1 }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        model.open(Category.SCREENSHOT)
        settle(model) { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }

        val blurrySession = model.state.value.categorySessions[Screen.Category(Category.BLURRY)]!!
        assertEquals(1, blurrySession.trashedCount)
    }

    @Test
    fun `a row still counts a file restored from Trash and put back by that restore's Undo`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val model = model()
        val blurry = Screen.Category(Category.BLURRY)
        model.show(Category.BLURRY)
        model.applyPage(setOf(b1.path), emptySet())
        settle(model) { it.state.value.categorySessions[blurry]?.trashedCount == 1 }

        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }
        model.restoreTrashItems(model.state.value.trashed)
        settle(model) { it.state.value.trashed.isEmpty() }
        assertEquals(0, model.state.value.categorySessions.getValue(blurry).trashedCount)
        model.undoRestore(model.state.value.lastRestore!!)
        settle(model) { it.state.value.trashed.size == 1 }

        assertEquals(1, model.state.value.categorySessions.getValue(blurry).trashedCount)
        assertEquals(4000L, model.state.value.categorySessions.getValue(blurry).trashedBytes)
    }

    @Test
    fun `a review with a changed mark or scrolled survives a tab switch and closing the Fold`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        seedPhoto("b2.jpg", Category.BLURRY, 4000)
        val blurry = Screen.Category(Category.BLURRY)
        for (edit in listOf<(ReviewViewModel) -> Unit>({ it.toggle(b1) }, { it.saveCategoryScroll(1) })) {
            val model = model()
            model.refresh()
            settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).isNotEmpty() }
            model.ensureFoldCategory()
            settle(model) { it.state.value.screen == blurry }

            edit(model)
            model.selectCleanTab(CleanTab.VIDEOS, openFold = true)
            settle(model) { it.state.value.screen == Screen.Home }
            model.selectCleanTab(CleanTab.PHOTOS, openFold = true)
            settle(model) { it.state.value.screen == blurry }
            model.collapseFromFold()
            settle(model) { true }

            assertEquals(blurry, model.state.value.screen)
        }
    }

    // Point 11: Notification tap on open Fold must navigate to Compress even while Clean shows a Category.
    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `point 11 - notification tap opens the compressions on the open Fold while Clean shows a category`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("open Fold category") { activity.model.state.value.screen is Screen.Category }

            val intent = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_DESTINATION, NotificationTap.Compressions.name)
            controller.newIntent(intent)
            await("compressions opened") { activity.model.state.value.screen == Screen.Compressions }
        }
    }

    // Point 12: Closing the Fold from Settings after leaving Clean untouched must return to Home (not untouched Category) on Back to Clean.
    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `point 12 - closing the Fold from Settings resets untouched category so Back opens Clean on its list`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("open Fold untouched category") {
                activity.model.state.value.screen == Screen.Category(Category.BLURRY) &&
                    !activity.model.state.value.categoryTouched
            }

            compose.onNodeWithText("Settings").performClick()
            await("Settings open") { activity.model.state.value.screen == Screen.Settings }

            changeSize(controller, 411, 960)
            // On the phone Settings covers the bar: Back leads to Clean.
            compose.onNodeWithContentDescription("Back").performClick()
            await("Clean list with Start") {
                activity.model.state.value.screen == Screen.Home &&
                    compose.onAllNodesWithTag("cleanStart").fetchSemanticsNodes().isNotEmpty()
            }
            assertNotEquals(Screen.Category(Category.BLURRY), activity.model.state.value.screen)
        }
    }

    // Point 3: Late scroll, touch or Skip from another category must be ignored on the category just opened.
    @Test
    fun `point 3 - late scroll, touch and skip from another category are ignored on the active category`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2000)
        val model = ReviewViewModel(app)

        model.open(Category.BLURRY)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        val blurryIds = model.state.value.page.map { it.id }.toSet()

        model.open(Category.SCREENSHOT, touched = false)
        settle(model) { it.state.value.screen == Screen.Category(Category.SCREENSHOT) }

        val stale = Screen.Category(Category.BLURRY)
        model.saveCategoryScroll(7, stale)
        model.touchCategory(stale)
        model.skip(blurryIds, stale)
        settle(model) { true }

        assertEquals(0, model.state.value.categoryScrollIndex)
        assertEquals(false, model.state.value.categoryTouched)
        assertTrue(model.state.value.skipped.isEmpty())
    }

    // Point 3 again: the taps that waited for another category's load.
    @Test
    fun `point 3 - a late mark, Keep all, apply or Back to Clean from another category changes nothing here`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val s = seedPhoto("s1.jpg", Category.SCREENSHOT, 2000)
        val model = ReviewViewModel(app, Review(app.index, AppTrash({ listOf(folder.root) })))
        model.open(Category.SCREENSHOT)
        settle(model) { it.state.value.page.isNotEmpty() }
        val marked = model.state.value.marked

        val stale = Screen.Category(Category.BLURRY)
        model.toggle(s, stale)
        model.keep(setOf(s.path), stale)
        model.applyPage(setOf(s.path), emptySet(), stale)
        model.leaveEnd(CleanTab.VIDEOS, stale)
        model.touchCategory() // queued after them all, so they have run once this one has
        settle(model) { it.state.value.categoryTouched }

        assertEquals(marked, model.state.value.marked)
        assertEquals(Screen.Category(Category.SCREENSHOT), model.state.value.screen)
        assertNull(model.state.value.lastDecision)
        assertTrue(File(s.path).exists())
    }

    // Point 2, the other side: coming back is not opening again, so it loses no skip.
    @Test
    fun `a category left for another destination comes back with its skipped files still skipped`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.isNotEmpty() }
        model.skip(model.state.value.page.map { it.id }.toSet())
        settle(model) { it.state.value.end != null }
        val skipped = model.state.value.skipped

        model.selectDestination(Destination.Settings)
        settle(model) { it.state.value.screen == Screen.Settings }
        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        assertEquals(skipped, model.state.value.skipped)
        assertTrue(model.state.value.page.isEmpty())

        model.openTrash()
        settle(model) { it.state.value.screen is Screen.Trash }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }
        assertEquals(skipped, model.state.value.skipped)
    }

    @Test
    fun `point 10 - a row counts nothing in the trash once Free now deleted its files`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val model = ReviewViewModel(app, Review(app.index, AppTrash({ listOf(folder.root) })))
        val blurry = Screen.Category(Category.BLURRY)

        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.size == 1 }
        model.applyPage(setOf(b1.path), emptySet())
        settle(model) { it.state.value.categorySessions[blurry]?.trashedCount == 1 }
        model.askFreeNow(model.state.value.lastDecision!!)
        settle(model) { it.state.value.freeNow != null }
        model.confirmFreeNow()
        settle(model) { it.state.value.freeNow == null }

        assertEquals(0, model.state.value.categorySessions.getValue(blurry).trashedCount)
    }

    @Test
    fun `a category left for Storage from the panel comes back with its marks`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        seedPhoto("b2.jpg", Category.BLURRY, 4000)
        val model = ReviewViewModel(app)
        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.size == 2 }
        model.toggle(b1)
        settle(model) { b1.path !in it.state.value.marked }
        val marked = model.state.value.marked

        model.openStorage(StorageTab.PHOTOS)
        settle(model) { it.state.value.screen == Screen.Storage }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.BLURRY) }

        assertEquals(marked, model.state.value.marked)
    }

    @Test
    fun `point 10 - the panel's rows follow a folder excluded from the review page`() {
        val away = seedPhoto("b1.jpg", Category.BLURRY, 4000, parent = "Pictures/Memes")
        seedPhoto("s1.jpg", Category.SCREENSHOT, 2000)
        val model = ReviewViewModel(app)
        model.refresh()
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).size == 2 }
        model.open(Category.BLURRY)
        settle(model) { it.state.value.page.isNotEmpty() }

        model.excludeFolder(away)
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).map { row -> row.category } == listOf(Category.SCREENSHOT) }
        model.undoExclusion()
        settle(model) { it.state.value.cleanCategoriesFor(CleanTab.PHOTOS).size == 2 }
    }

    // Point 6: the trash stays reachable on the open Fold: it is in the bar.
    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `point 6 - the open Fold reaches the trash from the bar`() {
        seedPhoto("b1.jpg", Category.BLURRY, 4000)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            await("Trash in the bar") { compose.onAllNodesWithText("Trash").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trash").assertIsDisplayed().performClick()
            await("trash opened") { controller.get().model.state.value.screen is Screen.Trash }
        }
    }

    private fun near(ref: MediaRef, role: Role) = runBlocking {
        app.index.setSignals(ref.path, "near", 1, listOf(Signal("near", 1, Category.NEAR_DUPLICATE, if (role == Role.BEST) 0f else 0.8f, mapOf(GROUP_KEY to "g", ROLE_KEY to role.value))))
    }

    /** A group of similar copies, the best one first. The best one is in Blurry too. */
    private fun seedCopies(): List<MediaRef> {
        val best = seedPhoto("best.jpg", Category.BLURRY, 3000)
        val copies = listOf("c1.jpg", "c2.jpg").map { name -> File(folder.root, "DCIM/Camera/$name").apply { writeBytes(ByteArray(2000)) }.toMediaRef() }
        runBlocking { app.index.recordAll(copies) }
        near(best, Role.BEST)
        copies.forEach { near(it, Role.INFERIOR) }
        return listOf(best) + copies
    }

    private fun ReviewViewModel.show(category: Category) {
        open(category)
        settle(this) { it.state.value.screen == Screen.Category(category) }
    }

    private fun ReviewViewModel.leaveAndReturn() {
        show(Category.BLURRY)
        show(Category.NEAR_DUPLICATE)
    }

    private fun model() = ReviewViewModel(app, Review(app.index, AppTrash({ listOf(folder.root) })))

    @Test
    fun `a group whose best copy went to the trash from another category comes back with nothing marked`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        assertEquals(setOf(c1.path, c2.path), model.state.value.marked)

        model.show(Category.BLURRY)
        model.applyPage(setOf(best.path), emptySet())
        settle(model) { it.state.value.lastDecision != null }
        model.show(Category.NEAR_DUPLICATE)

        assertEquals(emptySet<String>(), model.state.value.marked)

        // A mark made knowing the best copy is gone stays.
        model.toggle(c1)
        settle(model) { c1.path in it.state.value.marked }
        model.leaveAndReturn()

        assertEquals(setOf(c1.path), model.state.value.marked)
    }

    @Test
    fun `a group whose best copy went to the trash from Storage comes back with nothing marked`() {
        val (best) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)

        model.openStorage(StorageTab.PHOTOS)
        settle(model) { it.state.value.screen == Screen.Storage && model.storagePage.state.value.listed.isNotEmpty() }
        model.storagePage.toggle(best.path)
        settle(model) { model.storagePage.state.value.selected == setOf(best.path) }
        model.applyStorage(setOf(best.path), trash = true)
        settle(model) { it.state.value.lastDecision != null }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.NEAR_DUPLICATE) }

        assertEquals(emptySet<String>(), model.state.value.marked)
    }

    @Test
    fun `a group whose best copy was deleted outside the app comes back with nothing marked`() {
        val (best, c1) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)

        // Deleted in the gallery: no scan has run yet, so the index still has it.
        assertTrue(File(best.path).delete())
        model.leaveAndReturn()

        assertEquals(emptySet<String>(), model.state.value.marked)

        model.toggle(c1)
        settle(model) { c1.path in it.state.value.marked }
        model.leaveAndReturn()

        assertEquals(setOf(c1.path), model.state.value.marked)
    }

    @Test
    fun `a copy a scan makes the best one is not marked any more, and the group's other marks stay`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)

        model.show(Category.BLURRY)
        near(c1, Role.BEST)
        near(best, Role.INFERIOR)
        model.show(Category.NEAR_DUPLICATE)

        assertEquals(setOf(c2.path), model.state.value.marked)
    }

    @Test
    fun `an Undo dismissed or deleted for good from another page does not come back with its category`() {
        val model = model()
        fun trashOneKeepOne(category: Category): Decision {
            val name = category.name.lowercase()
            seedPhoto("${name}1.jpg", category, 4000)
            val kept = seedPhoto("${name}2.jpg", category, 4000)
            model.show(category)
            model.toggle(kept)
            settle(model) { kept.path !in it.state.value.marked }
            val marked = model.state.value.marked
            model.applyPage(marked, setOf(kept.path))
            settle(model) { it.state.value.lastDecision != null }
            model.selectDestination(Destination.Storage)
            settle(model) { it.state.value.screen == Screen.Storage }
            return model.state.value.lastDecision!!
        }
        fun returnTo(category: Category) {
            model.selectDestination(Destination.Clean)
            settle(model) { it.state.value.screen == Screen.Category(category) }
        }

        model.dismissUndo(trashOneKeepOne(Category.BLURRY))
        settle(model) { it.state.value.lastDecision == null }
        returnTo(Category.BLURRY)

        assertNull(model.state.value.lastDecision)

        model.askFreeNow(trashOneKeepOne(Category.SCREENSHOT))
        settle(model) { it.state.value.freeNow != null }
        model.confirmFreeNow()
        settle(model) { it.state.value.freeNow == null }
        returnTo(Category.SCREENSHOT)

        assertNull(model.state.value.lastDecision)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `after an undo from Settings the category opens at the top of the page that came back`() {
        repeat(PAGE_SIZE * 2 + 6) { seedPhoto("p%03d.jpg".format(it), Category.BLURRY) }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            // The app's trash knows the device's volumes only, and these photos are not on one.
            ReviewViewModel::class.java.getDeclaredField("review").apply { isAccessible = true }
                .set(controller.get().model, Review(app.index, AppTrash({ listOf(folder.root) })))
            fun grid() = compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("foldDetail")))
            fun scrolled() = grid().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            await("first page") { shows("Trash $PAGE_SIZE, keep 0") }

            compose.onNodeWithText("Trash $PAGE_SIZE, keep 0").performClick()
            await("second page") { shows("Page 2 of 3") }
            grid().performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.1f, durationMillis = 200) }
            compose.waitForIdle()
            assertTrue(scrolled() > 0f)

            compose.onNodeWithText("Settings").performClick()
            await("undo offered") { shows("Undo") }
            compose.onNodeWithText("Undo").performClick()
            await("undone") { controller.get().model.state.value.lastDecision == null }
            compose.onNodeWithText("Clean").performClick()

            await("first page again") { shows("Page 1 of 3") }
            assertEquals(0f, scrolled())
        }
    }

    /** The same three files as exact copies too, the same one the best. */
    private fun alsoExact(copies: List<MediaRef>) = runBlocking {
        copies.forEachIndexed { index, ref ->
            val role = if (index == 0) Role.BEST else Role.INFERIOR
            app.index.setSignals(ref.path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(GROUP_KEY to "e", ROLE_KEY to role.value))))
        }
    }

    private fun ReviewViewModel.shown() = state.value.page.flatMap { group -> group.images.map { it.image.path } }.toSet()

    private fun ReviewViewModel.mark(ref: MediaRef) {
        toggle(ref)
        settle(this) { ref.path in it.state.value.marked }
    }

    private fun ReviewViewModel.confirm() = applyPage(state.value.marked, shown() - state.value.marked)

    @Test
    fun `a best copy deleted outside the app clears the marks of every category that saved them`() {
        val copies = seedCopies()
        alsoExact(copies)
        val model = model()
        model.show(Category.EXACT_DUPLICATE)
        model.show(Category.NEAR_DUPLICATE)

        assertTrue(File(copies.first().path).delete())
        model.show(Category.EXACT_DUPLICATE)
        assertEquals(emptySet<String>(), model.state.value.marked)
        model.show(Category.NEAR_DUPLICATE)

        assertEquals(emptySet<String>(), model.state.value.marked)
    }

    @Test
    fun `nothing is suggested in a group whose best copy is gone, on a first opening or after an Undo`() {
        val (best) = seedCopies()
        assertTrue(File(best.path).delete())
        val model = model()

        model.show(Category.NEAR_DUPLICATE)
        assertEquals(emptySet<String>(), model.state.value.marked)

        model.confirm() // keep all
        settle(model) { it.state.value.lastDecision != null }
        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null && model.shown().size == 3 }

        assertEquals(emptySet<String>(), model.state.value.marked)
    }

    @Test
    fun `a group that loses the only copy kept comes back with nothing marked, the best one marked or not`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        model.mark(best)
        model.toggle(c2) // kept
        settle(model) { c2.path !in it.state.value.marked }

        model.openStorage(StorageTab.PHOTOS)
        settle(model) { it.state.value.screen == Screen.Storage && model.storagePage.state.value.listed.isNotEmpty() }
        model.storagePage.toggle(c2.path)
        settle(model) { model.storagePage.state.value.selected == setOf(c2.path) }
        model.applyStorage(setOf(c2.path), trash = true)
        settle(model) { it.state.value.lastDecision != null }
        model.back()
        settle(model) { it.state.value.screen == Screen.Category(Category.NEAR_DUPLICATE) }

        assertEquals(setOf(best.path, c1.path), model.shown())
        assertEquals(emptySet<String>(), model.state.value.marked)
    }

    @Test
    fun `confirming a page whose kept copy went since it showed trashes nothing and says why`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)

        assertTrue(File(best.path).delete()) // the page stays on screen as it was
        model.confirm()
        settle(model) { it.state.value.marked.isEmpty() }

        assertTrue(model.state.value.copiesGone)
        assertTrue(File(c1.path).exists() && File(c2.path).exists())
        assertNull(model.state.value.lastDecision)
        assertEquals(emptySet<String>(), model.state.value.categorySessions.getValue(Screen.Category(Category.NEAR_DUPLICATE)).marked)
    }

    @Test
    fun `every copy still on the phone can be trashed when the user marks them all`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        model.mark(best)

        model.confirm()
        settle(model) { it.state.value.lastDecision != null }

        assertFalse(model.state.value.copiesGone)
        assertTrue(listOf(best, c1, c2).none { File(it.path).exists() })
    }

    @Test
    fun `copies marked by hand on a page that showed their best one already gone are trashed`() {
        val (best, c1, c2) = seedCopies()
        assertTrue(File(best.path).delete())
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        model.mark(c1)
        model.mark(c2)

        model.confirm()
        settle(model) { it.state.value.lastDecision != null }

        assertFalse(model.state.value.copiesGone)
        assertTrue(listOf(c1, c2).none { File(it.path).exists() })
    }

    /** The best copy in an excluded folder, which the page does not list, and two copies of it in the camera's. */
    private fun seedExcludedBest(): List<MediaRef> {
        val best = seedPhoto("best.jpg", Category.BLURRY, 3000, parent = "Pictures/Memes")
        val copies = listOf("c1.jpg", "c2.jpg").map { seedPhoto(it, Category.BLURRY, 2000) }
        near(best, Role.BEST)
        copies.forEach { near(it, Role.INFERIOR) }
        runBlocking { app.index.excludeFolder(best.path.substringBeforeLast('/')) }
        return listOf(best) + copies
    }

    @Test
    fun `a best copy the page does not list counts too, gone before the page shows or while it does`() {
        val (best, c1, c2) = seedExcludedBest()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        assertEquals(setOf(c1.path, c2.path), model.state.value.marked)

        assertTrue(File(best.path).delete())
        model.confirm()
        settle(model) { it.state.value.marked.isEmpty() }

        assertTrue(model.state.value.copiesGone)
        assertTrue(File(c1.path).exists() && File(c2.path).exists())
    }

    @Test
    fun `Undo on the Trash page reads its list again`() {
        val b1 = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val model = model()
        model.show(Category.BLURRY)
        model.applyPage(setOf(b1.path), emptySet())
        settle(model) { it.state.value.lastDecision != null }
        model.openTrash()
        settle(model) { it.state.value.trashed.size == 1 }
        model.select(model.state.value.trashed.single())
        settle(model) { it.state.value.selected.size == 1 }

        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null }

        assertEquals(emptyList<TrashedImage>(), model.state.value.trashed)
        assertEquals(emptySet<String>(), model.state.value.selected) // or the page stays selecting nothing
    }

    @Test
    fun `a heart given while Clean's figures are being read stays`() {
        val photo = seedPhoto("b1.jpg", Category.BLURRY, 4000)
        val favorites = mutableSetOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        var waiting = false
        val appTrash = AppTrash({ listOf(folder.root) })
        // The panel's read ends with the trash: held there, it has read the page without the heart.
        val trash = object : Trash by appTrash {
            override suspend fun trashed(): List<TrashedImage> {
                gate?.let {
                    waiting = true
                    it.await()
                }
                return appTrash.trashed()
            }
        }
        val model = ReviewViewModel(app, Review(app.index, trash, favorites = { favorites.toSet() })) { path, _ -> favorites.add(path) }
        model.refresh()
        settle(model) { it.state.value.cleanLoaded }
        model.show(Category.BLURRY)
        // Unmark so setFavorite is allowed on the open page.
        model.toggle(photo)
        settle(model) { photo.path !in it.state.value.marked }

        val held = CompletableDeferred<Unit>()
        gate = held
        model.refresh() // with a category open, read outside the lock
        await("the read waits") { waiting }
        gate = null
        model.setFavorite(photo, true)
        await("the heart") { model.state.value.page.single().images.single().isFavorite }
        held.complete(Unit)
        repeat(50) {
            Thread.sleep(10)
            settle(model) { true }
        }

        assertTrue(model.state.value.page.single().images.single().isFavorite)
    }

    @Test
    fun `an Undo that brings a copy back does not finish marking a group the user marked the rest of`() {
        val (best, c1, c2) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        assertTrue(File(c1.path).delete())
        model.confirm() // c2 goes to the trash, c1 cannot: the group stays
        settle(model) { it.state.value.lastDecision != null && it.shown() == setOf(best.path, c1.path) }
        model.mark(best)
        model.selectDestination(Destination.Storage)
        settle(model) { it.state.value.screen == Screen.Storage }
        model.undo(model.state.value.lastDecision!!)
        settle(model) { it.state.value.lastDecision == null }

        model.selectDestination(Destination.Clean)
        settle(model) { it.state.value.screen == Screen.Category(Category.NEAR_DUPLICATE) && it.shown().size == 3 }

        assertEquals(emptySet<String>(), model.state.value.marked)
    }

    @Test
    fun `a newly scanned copy does not finish marking a group, and marks made by hand stay`() {
        val (best, c1) = seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)
        model.mark(best)

        val c3 = File(folder.root, "DCIM/Camera/c3.jpg").apply { writeBytes(ByteArray(2000)) }.toMediaRef()
        runBlocking { app.index.recordAll(listOf(c3)) }
        near(c3, Role.INFERIOR)
        model.leaveAndReturn()

        assertEquals(4, model.shown().size)
        assertEquals(emptySet<String>(), model.state.value.marked)

        model.shown().forEach { path -> model.mark(model.state.value.page.single().images.first { it.image.path == path }.image) }
        model.leaveAndReturn()

        assertEquals(model.shown(), model.state.value.marked)
        assertTrue(c1.path in model.state.value.marked)
    }

    @Test
    fun `the home drops the marks of the page with the page`() {
        seedCopies()
        val model = model()
        model.show(Category.NEAR_DUPLICATE)

        model.back()
        settle(model) { it.state.value.screen == Screen.Home }

        assertEquals(emptySet<String>(), model.state.value.marked)
        assertEquals(emptySet<String>(), model.state.value.onPhone)
    }
}
