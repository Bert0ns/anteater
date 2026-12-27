package io.github.bert0ns.anteater

import android.content.Context
import android.content.res.Configuration
import android.os.Environment
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Constraints
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Tracks
import io.github.bert0ns.anteater.compress.VideoInfo
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoStatus
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.pipeline.IndexWorker
import io.github.bert0ns.anteater.pipeline.Indexing
import io.github.bert0ns.anteater.review.PAGE_SIZE
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.sources.FakeFavoriteMedia
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.CompressViewModel
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.LocalPlayerFactory
import io.github.bert0ns.anteater.ui.MediaFilter
import io.github.bert0ns.anteater.ui.Players
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.Screen
import io.github.bert0ns.anteater.ui.StorageTab
import io.github.bert0ns.anteater.ui.openStorage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File

/** Real MainActivity tests for the open Fold bottom bar and state preservation across Fold open/close/rotation. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-w411dp-h960dp-xhdpi")
class FoldMainActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: AnteaterApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        // The queue is the process's: a batch another test started would still be in it.
        CompressBatch.reset()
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

    /** [into] is where the files are: the trash only takes files of a storage volume. */
    private fun seedBlurry(count: Int, into: File = folder.newFolder("DCIM", "Camera")): List<MediaRef> {
        val dir = into.apply { mkdirs() }
        val refs = (0 until count).map { i ->
            val file = File(dir, "IMG_202610%02d_120000.jpg".format(i + 1))
            file.writeBytes(ByteArray(1024) { i.toByte() })
            // What the file is, or the trash would leave it as changed since the scan.
            file.toMediaRef()
        }
        runBlocking {
            app.index.recordAll(refs)
            for ((i, ref) in refs.withIndex()) {
                app.index.setSignals(ref.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f - i * 0.005f)))
            }
        }
        return refs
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

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `on open Fold, destinations stay beside a review page and leaving and returning loses nothing`() {
        seedBlurry(6)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("open Fold review page") {
                activity.model.state.value.screen is Screen.Category &&
                    compose.onAllNodesWithText("Trash 6, keep 0").fetchSemanticsNodes().isNotEmpty()
            }

            // Destinations stay visible beside Clean's review pages on the open Fold (#723).
            assertEquals(4, compose.onAllNodesWithTag("foldDestination").fetchSemanticsNodes().size)
            compose.onNodeWithText("Skip").assertIsDisplayed()
            compose.onNodeWithText("Trash 6, keep 0").assertIsDisplayed()

            // Change a mark, switch to Settings and back to Clean: marks and page are preserved.
            compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performClick()
            await("mark changed") { compose.onAllNodesWithText("Trash 5, keep 1").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithText("Settings").performClick()
            await("settings open") { activity.model.state.value.screen == Screen.Settings }

            compose.onNodeWithText("Clean").performClick()
            await("back to review page") {
                activity.model.state.value.screen is Screen.Category &&
                    compose.onAllNodesWithText("Trash 5, keep 1").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Trash 5, keep 1").assertIsDisplayed()
        }
    }

    @Test
    fun `marks, selections and a pending Undo survive moving between destinations, turning, opening and closing the Fold`() {
        // The trash takes and lists only the files of a storage volume.
        val card = folder.newFolder("card")
        val volume = StorageVolumeBuilder("card", card, "card", Process.myUserHandle(), Environment.MEDIA_MOUNTED).build()
        shadowOf(app.getSystemService(StorageManager::class.java)).addStorageVolume(volume)
        seedBlurry(PAGE_SIZE + 6, File(card, "DCIM/Camera"))
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            val model = activity.model
            fun ready(what: String, condition: () -> Boolean) = await(what) { !model.state.value.loading && condition() }
            fun go(destination: Destination) {
                model.selectDestination(destination)
                ready("$destination") { model.state.value.destination == destination }
            }
            ready("home") { model.state.value.categories.isNotEmpty() }

            // A page trashed, so there is an Undo, and a mark changed on the page after it.
            model.open(Category.BLURRY)
            ready("a page") { model.state.value.page.isNotEmpty() }
            val first = model.state.value.marked
            button("Trash ${first.size}, keep 0").performClick()
            ready("the next page") { model.state.value.lastDecision != null && model.state.value.page.isNotEmpty() }
            val undo = model.state.value.lastDecision
            val kept = model.state.value.page.first().images.first().image
            model.toggle(kept)
            ready("mark changed") { kept.path !in model.state.value.marked }
            val marked = model.state.value.marked
            activity.onBackPressedDispatcher.onBackPressed()
            ready("home again") { model.state.value.screen == Screen.Home }

            go(Destination.Storage)
            model.storagePage.selectTab(StorageTab.PHOTOS)
            ready("the photos") { model.storagePage.state.value.listed.isNotEmpty() }
            val chosen = model.storagePage.state.value.listed.take(2).map { it.file.path }.toSet()
            chosen.forEach(model.storagePage::toggle)

            go(Destination.Trash)
            ready("the trash") { model.state.value.trashed.isNotEmpty() }
            model.select(model.state.value.trashed.first())
            ready("one selected") { model.state.value.selected.size == 1 }
            val inTrash = model.state.value.selected

            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960)) {
                changeSize(controller, width, height)
                assertSame("activity must not recreate at $width x $height", activity, controller.get())

                go(Destination.Storage)
                assertEquals(StorageTab.PHOTOS, model.storagePage.state.value.tab)
                assertEquals("Storage's selection at $width x $height", chosen, model.storagePage.state.value.selected)
                go(Destination.Clean)
                // On the open Fold the category is beside the list; on the phone it is a tap away.
                if (model.state.value.screen == Screen.Home) {
                    model.open(Category.BLURRY)
                    ready("the category") { model.state.value.screen is Screen.Category }
                }
                assertEquals("marks at $width x $height", marked, model.state.value.marked)
                assertEquals("Undo at $width x $height", undo, model.state.value.lastDecision)
                go(Destination.Trash)
                assertEquals("the trash's selection at $width x $height", inTrash, model.state.value.selected)
            }

            go(Destination.Clean)
            model.undo(undo!!)
            ready("undone") { first.all { File(it).exists() } }
        }
    }

    @Test
    fun `opening, rotating and closing the Fold keeps marks, page, scroll and full size viewer`() {
        seedBlurry(36)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("home categories") { compose.onAllNodesWithText("Blurry").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithText("Blurry").performClick()
            await("review page") {
                activity.model.state.value.screen is Screen.Category &&
                    compose.onAllNodesWithText("Trash 36, keep 0").fetchSemanticsNodes().isNotEmpty()
            }

            // Change a mark on the closed Fold.
            compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performClick()
            await("mark changed") { compose.onAllNodesWithText("Trash 35, keep 1").fetchSemanticsNodes().isNotEmpty() }

            // Scroll the grid down, then open the full size viewer on a visible photo.
            compose.onAllNodes(hasScrollAction())[0].performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.15f, durationMillis = 120) }
            compose.waitForIdle()
            val scrollBefore = compose.onAllNodes(hasScrollAction())[0].fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue("grid should have scrolled ($scrollBefore)", scrollBefore > 0f)

            compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performTouchInput { longClick() }
            await("full size open") { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isNotEmpty() }

            // Unfold (411x960 -> 750x832), rotate (832x750), and fold back (411x960).
            changeSize(controller, 750, 832)
            assertSame("activity must not recreate on unfold", activity, controller.get())
            compose.onNodeWithTag("fullSize").assertIsDisplayed()

            changeSize(controller, 832, 750)
            assertSame("activity must not recreate on rotate", activity, controller.get())
            compose.onNodeWithTag("fullSize").assertIsDisplayed()

            changeSize(controller, 411, 960)
            assertSame("activity must not recreate on close", activity, controller.get())
            compose.onNodeWithTag("fullSize").assertIsDisplayed()

            // Close full size viewer: page, mark and scrolled position are still there, and no Fold panel on closed screen.
            compose.onAllNodesWithContentDescription("Close")[0].performClick()
            await("full size closed") { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isEmpty() }
            assertEquals(0, compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().size)
            compose.onNodeWithText("Trash 35, keep 1").assertIsDisplayed()
            val scrollAfter = compose.onAllNodes(hasScrollAction())[0].fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue("scroll position should survive unfold/rotate/close ($scrollAfter)", scrollAfter > 0f)

            // Unfold again: foldPanel must appear on screen beside the review page.
            changeSize(controller, 750, 832)
            await("foldPanel on unfold") { compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("foldPanel").assertIsDisplayed()
            compose.onNodeWithText("Trash 35, keep 1").assertIsDisplayed()
        }
    }

    @Test
    fun `a later review page and its marks stay as the Fold opens, turns and closes and the phone turns`() {
        seedBlurry(PAGE_SIZE + 30)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val model = controller.get().model
            await("home categories") { compose.onAllNodesWithText("Blurry").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Blurry").performClick()
            await("first page") { compose.onAllNodesWithText("Trash $PAGE_SIZE, keep 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Skip").performClick()
            await("second page") { compose.onAllNodesWithText("Trash 30, keep 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performClick()
            await("mark changed") { compose.onAllNodesWithText("Trash 29, keep 1").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(hasScrollAction())[0].performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.15f, durationMillis = 120) }
            compose.waitForIdle()
            val marked = model.state.value.marked

            // The last but one is a phone on its side, where the header and the buttons stand beside the grid.
            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960, 960 to 411, 411 to 960)) {
                changeSize(controller, width, height)
                assertEquals(marked, model.state.value.marked)
                compose.onNodeWithText("Page 2 of 2 · ${PAGE_SIZE + 30} photos").assertIsDisplayed()
                compose.onNodeWithText("Trash 29, keep 1").assertIsDisplayed()
                val scroll = compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }
                assertTrue("the grid keeps its place at $width x $height", scroll.any { it.value() > 0f })
            }
        }
    }

    @Test
    fun `the end of a category and its Undo survive the Fold opening, turning and closing`() {
        val refs = seedBlurry(4)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            // A real trash over the folder of the photos, so the Undo moves files.
            ReviewViewModel::class.java.getDeclaredField("review").apply { isAccessible = true }
                .set(activity.model, Review(app.index, AppTrash({ listOf(folder.root) })))
            await("home categories") { compose.onAllNodesWithText("Blurry").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Blurry").performClick()
            await("review page") { compose.onAllNodesWithText("Trash 4, keep 0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Trash 4, keep 0").performClick()
            // Blurry is the only category with something, so this is the end of the photos too.
            val title = "You're done with the photos"
            val undo = "Undo Blurry, 4 photos"
            await("end of the category") { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(refs.none { File(it.path).exists() })

            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960, 960 to 411, 750 to 832)) {
                changeSize(controller, width, height)
                assertSame("activity must not recreate at $width x $height", activity, controller.get())
                compose.onNodeWithText(title).assertIsDisplayed()
                compose.onNodeWithText(undo).performScrollTo().assertIsDisplayed()
            }

            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText(undo).performClick()
            await("page back") { compose.onAllNodesWithText("Trash 4, keep 0").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(refs.all { File(it.path).exists() })
            changeSize(controller, 411, 960)
            compose.onNodeWithText("Trash 4, keep 0").assertIsDisplayed()
        }
    }

    @Test
    fun `favorites confirmation dialog survives opening and closing the Fold`() {
        val refs = seedBlurry(4)
        FakeFavoriteMedia.paths = listOf(refs.last().path)
        Robolectric.setupContentProvider(FakeFavoriteMedia::class.java, MediaStore.AUTHORITY)
        try {
            Robolectric.buildActivity(MainActivity::class.java).use { controller ->
                controller.setup()
                val activity = controller.get()
                await("home categories") { compose.onAllNodesWithText("Blurry").fetchSemanticsNodes().isNotEmpty() }

                compose.onNodeWithText("Blurry").performClick()
                await("review page") {
                    activity.model.state.value.screen is Screen.Category &&
                        compose.onAllNodesWithContentDescription("Favourite", substring = true).fetchSemanticsNodes().isNotEmpty()
                }

                // Mark the favorite and tap Trash to open the confirmation dialog.
                compose.onAllNodesWithContentDescription("Favourite", substring = true)[0].performClick()
                await("all 4 marked") { compose.onAllNodesWithText("Trash 4, keep 0").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Trash 4, keep 0").performClick()
                await("favorites dialog open") { compose.onAllNodesWithText("Move 4 images to the trash?").fetchSemanticsNodes().isNotEmpty() }

                // Unfold and close again: the dialog stays open on the same Activity.
                changeSize(controller, 750, 832)
                assertSame("activity must not recreate on unfold", activity, controller.get())
                compose.onNodeWithText("Move 4 images to the trash?").assertIsDisplayed()

                changeSize(controller, 411, 960)
                assertSame("activity must not recreate on close", activity, controller.get())
                compose.onNodeWithText("Move 4 images to the trash?").assertIsDisplayed()
            }
        } finally {
            FakeFavoriteMedia.paths = emptyList()
        }
    }

    @Test
    fun `trash selection, open day, scroll and panel fold setting survive opening, rotating and closing the Fold`() {
        val dir = folder.newFolder("DCIM", "TrashTest")
        val day1 = java.time.Instant.now() - java.time.Duration.ofDays(5)
        val day2 = java.time.Instant.now()
        val day1Refs = (0 until 48).map { i ->
            val file = File(dir, "OLD_%02d.jpg".format(i))
            file.writeBytes(ByteArray(1024) { i.toByte() })
            MediaRef(file.absolutePath, 1024L, 1_700_000_000_000L + i * 1000L)
        }
        val day2Ref = File(dir, "NEW_00.jpg").let {
            it.writeBytes(ByteArray(1024))
            MediaRef(it.absolutePath, 1024L, 1_700_000_100_000L)
        }
        val items = day1Refs.mapIndexed { i, ref ->
            val trashFile = File(folder.root, ".anteater-trash/old-$i/${File(ref.path).name}").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(1024))
            }
            io.github.bert0ns.anteater.trash.TrashedImage(ref, day1, trashFile, day1 + java.time.Duration.ofDays(30))
        } + io.github.bert0ns.anteater.trash.TrashedImage(
            day2Ref,
            day2,
            File(folder.root, ".anteater-trash/new-0/NEW_00.jpg").apply {
                parentFile!!.mkdirs()
                writeBytes(ByteArray(1024))
            },
            day2 + java.time.Duration.ofDays(30),
        )
        val day1Date = day1.atZone(java.time.ZoneId.systemDefault()).toLocalDate()

        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("home ready") { !activity.model.state.value.loading }

            // Open Trash and seed its items directly via openTrash + state update through ReviewViewModel.
            val fakeTrash = object : io.github.bert0ns.anteater.trash.Trash {
                override suspend fun moveToTrash(images: List<MediaRef>) = emptyList<io.github.bert0ns.anteater.trash.TrashedImage>()
                override suspend fun moveToTrashKeepingDates(items: List<io.github.bert0ns.anteater.trash.TrashedImage>) = emptyList<io.github.bert0ns.anteater.trash.TrashedImage>()
                override suspend fun restore(images: List<MediaRef>) = emptyList<MediaRef>()
                override suspend fun trashed() = items
                override suspend fun purge(images: List<MediaRef>) = emptyList<MediaRef>()
                override suspend fun purgeItems(files: Collection<File>) = emptyList<MediaRef>()
                override suspend fun purgeExpired() = io.github.bert0ns.anteater.trash.ExpiredPurge.NONE
            }
            val reviewField = ReviewViewModel::class.java.getDeclaredField("review").apply { isAccessible = true }
            reviewField.set(activity.model, io.github.bert0ns.anteater.review.Review(app.index, fakeTrash))

            activity.model.openTrash()
            await("trash overview") {
                activity.model.state.value.screen is Screen.Trash &&
                    compose.onAllNodesWithText("Today").fetchSemanticsNodes().isNotEmpty()
            }

            // Open the older day, select a file, and scroll the grid down.
            activity.model.openTrashDay(day1Date)
            await("day grid") { compose.onAllNodesWithTag("trashGrid").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription("OLD_", substring = true)[0].performClick()
            await("selected") { compose.onAllNodesWithText("Restore 1").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithTag("trashGrid").performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.15f, durationMillis = 120) }
            compose.waitForIdle()
            val scrollBefore = compose.onNodeWithTag("trashGrid").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue("trash grid should have scrolled ($scrollBefore)", scrollBefore > 0f)

            // Unfold: open day, selection and scroll stay, and panel toggle persists via PanelSetting.
            changeSize(controller, 750, 832)
            assertSame("activity must not recreate on unfold", activity, controller.get())
            assertEquals(day1Date, activity.model.state.value.trashDay)
            assertEquals(1, activity.model.state.value.selected.size)
            compose.onNodeWithTag("foldPanel").assertIsDisplayed()
            compose.onNodeWithTag("foldToggle").performClick()
            await("panel folded") { activity.model.state.value.panelFolded && app.panel.folded }

            // Rotate and fold back closed: day, selection and scroll survive.
            changeSize(controller, 832, 750)
            assertSame("activity must not recreate on rotate", activity, controller.get())
            assertEquals(day1Date, activity.model.state.value.trashDay)
            assertEquals(1, activity.model.state.value.selected.size)

            changeSize(controller, 411, 960)
            assertSame("activity must not recreate on close", activity, controller.get())
            assertEquals(day1Date, activity.model.state.value.trashDay)
            assertEquals(1, activity.model.state.value.selected.size)
            compose.onNodeWithText("Restore 1").assertIsDisplayed()
            val scrollAfter = compose.onNodeWithTag("trashGrid").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
            assertTrue("trash scroll should survive unfold/rotate/close ($scrollAfter)", scrollAfter > 0f)
        }
    }

    @Test
    fun `Storage keeps its tab, filter, selection, scroll and full size view as the Fold opens, turns and closes`() {
        // More photos than any of these sizes shows at once, so there is a place to keep.
        val photos = seedBlurry(40).sortedByDescending { it.size }
        fun name(i: Int) = File(photos[i].path).name
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            val model = activity.model
            fun storage() = model.storagePage.state.value
            await("home ready") { !model.state.value.loading }
            model.openStorage(StorageTab.PHOTOS)
            await("the photos") { compose.onAllNodesWithTag(name(0)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Filter: All").performClick()
            compose.onNodeWithText("To review").performClick()
            compose.onNodeWithTag(name(0)).performClick()
            await("selected") { compose.onAllNodesWithText("Trash 1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollToIndexAction()).performScrollToKey(photos[24].path)
            compose.waitForIdle()

            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960)) {
                changeSize(controller, width, height)
                assertSame("activity must not recreate at $width x $height", activity, controller.get())
                assertEquals(Screen.Storage, model.state.value.screen)
                assertEquals(StorageTab.PHOTOS, storage().tab)
                assertEquals(MediaFilter.TO_REVIEW, storage().filter)
                assertEquals(setOf(photos[0].path), storage().selected)
                compose.onNodeWithText("Trash 1").assertIsDisplayed()
                compose.onNodeWithTag(name(0)).assertDoesNotExist() // still scrolled down
                compose.onNodeWithTag(name(24)).assertIsDisplayed()
            }

            compose.onNodeWithTag(name(24)).performTouchInput { longClick() }
            await("full size open") { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isNotEmpty() }
            changeSize(controller, 750, 832)
            compose.onNodeWithTag("fullSize").assertIsDisplayed()
            changeSize(controller, 411, 960)
            compose.onNodeWithTag("fullSize").assertIsDisplayed()
        }
    }

    /** Camera photos a scan has read, so Storage can compress them. */
    private fun seedCompressible(count: Int) = seedBlurry(count).sortedByDescending { it.path }.also { refs ->
        runBlocking {
            for (ref in refs) {
                app.index.setMetadata(ref.path, ImageMetadata(4000, 3000, "image/jpeg"))
                app.index.setJpeg(ref.path, JpegInfo(JpegStatus.ELIGIBLE, quality = 92))
            }
        }
    }

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())

    @Test
    fun `the compare page keeps its selection and level as the Fold opens, turns and closes, and compresses them once`() {
        val photos = seedCompressible(3)
        fun name(i: Int) = File(photos[i].path).name
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            val model = activity.model
            val compare = ViewModelProvider(activity).get(CompressViewModel::class.java)
            await("home ready") { !model.state.value.loading }
            model.openStorage(StorageTab.PHOTOS)
            await("the photos") { compose.onAllNodesWithTag(name(0)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(name(0)).performClick()
            compose.onNodeWithTag(name(1)).performClick()
            await("selected") { compose.onAllNodesWithText("Compress 2").fetchSemanticsNodes().isNotEmpty() }
            button("Compress 2").performClick()
            await("the compare page") { model.state.value.screen == Screen.Compare && compare.state.value.loaded }
            button("Smallest").performScrollTo().performClick()

            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960)) {
                changeSize(controller, width, height)
                assertSame("activity must not recreate at $width x $height", activity, controller.get())
                assertEquals(Screen.Compare, model.state.value.screen)
                assertEquals(CompressionLevel.SMALLEST, compare.state.value.level)
                assertEquals(setOf(photos[0].path, photos[1].path), compare.state.value.selected)
                button("Smallest").performScrollTo().assertIsSelected()
                button("Compress 2 photos").assertIsDisplayed()
            }

            // Closing keeps Storage's selection, to change it and compare again.
            compose.onNodeWithContentDescription("Close").performClick()
            await("back on Storage") { model.state.value.screen == Screen.Storage && !model.state.value.loading }
            assertEquals(2, model.storagePage.state.value.selected.size)

            button("Compress 2").performClick()
            await("the compare page again") { compose.onAllNodes(hasText("Compress 2 photos") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            button("Compress 2 photos").performClick()
            await("back on Storage") { model.state.value.screen == Screen.Storage }
            assertEquals(emptySet<String>(), model.storagePage.state.value.selected)
            assertEquals(1, compare.batches.state.value.size)

            // The row of the running batch opens the queue, which stays open across the Fold too.
            val row = (hasText("Compressing", substring = true) or hasText("Compression", substring = true) or hasText("Waiting", substring = true)) and hasClickAction()
            await("the queue row") { compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
            // A tap right after the confirmation is ignored.
            compose.onAllNodes(row).onFirst().performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(Screen.Storage, model.state.value.screen)
            compose.mainClock.advanceTimeBy(600)
            compose.onAllNodes(row).onFirst().performClick()
            await("the queue") { model.state.value.screen == Screen.Compressions }
            changeSize(controller, 750, 832)
            assertEquals(Screen.Compressions, model.state.value.screen)
            compose.onNodeWithText("Compressions").assertIsDisplayed()
            compose.onNodeWithText("Photos").assertExists()
            compose.onNodeWithContentDescription("Back").performClick()
            await("Storage behind the queue") { model.state.value.screen == Screen.Storage }
        }
    }

    /** Three large videos a video scan has read, the second of them HDR10, which Storage counts but compresses not. */
    private fun seedVideos(): List<String> {
        val dir = folder.newFolder("DCIM", "Camera")
        val files = (0 until 3).map { i ->
            val file = File(dir, "VID_2026101${i}_120000.mp4")
            file.writeBytes(ByteArray(6_000_000 - i * 1_000_000))
            file.toMediaRef(MediaType.VIDEO)
        }
        runBlocking {
            app.index.recordAll(files)
            files.forEachIndexed { i, ref ->
                app.index.setVideoMetadata(ref.path, VideoMetadata(1920, 1080, 1_000, 30.0, 40_000_000L, true, "video/hevc", false))
                app.index.setVideo(ref.path, VideoInfo(VideoStatus.ELIGIBLE, if (i == 1) HdrTransfer.PQ else HdrTransfer.SDR, Tracks(1, 1, 0)))
            }
        }
        return files.map { it.path }
    }

    @Test
    fun `a mixed selection of videos says why one stays, keeps its paused preview across the Fold, and starts one batch`() {
        val videos = seedVideos()
        fun name(i: Int) = File(videos[i]).name
        val players = Players()
        var encodes = 0
        val discarded = mutableListOf<File>()
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.create()
            val activity = controller.get()
            // Robolectric has no codec: an empty file stands for the clip, and a player that decodes nothing plays it.
            val compare = ViewModelProvider(
                activity.viewModelStore,
                viewModelFactory {
                    initializer {
                        CompressViewModel(
                            app,
                            encodesHlg = { true },
                            videoPreview = { _, _, _, out ->
                                encodes++
                                VideoPreview.Ready(out, 0, 1_000, 1920, 1080, 30.0, true)
                            },
                            videoPreviewFile = { File(folder.root, "clip$encodes.mp4") },
                            discard = { discarded += it },
                        )
                    }
                },
            ).get(CompressViewModel::class.java)
            controller.start().resume().visible()
            val model = activity.model
            activity.setContent { AnteaterTheme { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { App(model) } } }
            await("home ready") { !model.state.value.loading }
            model.openStorage(StorageTab.VIDEOS)
            await("the videos") { compose.onAllNodesWithTag(name(0)).fetchSemanticsNodes().isNotEmpty() }
            for (i in 0..2) compose.onNodeWithTag(name(i)).performClick()
            await("selected") { compose.onAllNodesWithText("Compress 2 of 3").fetchSemanticsNodes().isNotEmpty() }
            button("Compress 2 of 3").performClick()
            await("the preview") { compose.onAllNodesWithContentDescription("Pause video").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("1 video is left as it is").assertExists()
            compose.onNodeWithText("HDR10", substring = true).assertExists()
            compose.onNodeWithContentDescription("Pause video").performScrollTo().performClick()
            val made = players.made.size
            // The preview's two: those of Storage's tiles went with the grid.
            val playing = players.made.filterNot { it.released }
            assertEquals(2, playing.size)

            for ((width, height) in listOf(750 to 832, 832 to 750, 411 to 960)) {
                changeSize(controller, width, height)
                assertSame("activity must not recreate at $width x $height", activity, controller.get())
                compose.onNodeWithContentDescription("Play video").assertExists()
                assertEquals("no new players at $width x $height", made, players.made.size)
                assertTrue(playing.none { it.released })
                assertEquals(1, encodes)
                assertEquals("the clip stays", emptyList<File>(), discarded.filter { it.extension == "mp4" })
                button("Compress 2 of 3").assertIsDisplayed()
            }

            button("Compress 2 of 3").performTouchInput { doubleClick() }
            await("back on Storage") { model.state.value.screen == Screen.Storage }
            assertEquals(1, compare.batches.state.value.size)
        }
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `closing the Fold from an untouched category returns to Clean list, and folding the panel keeps the scan sheet reachable`() {
        seedBlurry(4)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("open Fold auto-selected category") {
                activity.model.state.value.screen == Screen.Category(Category.BLURRY) &&
                    compose.onAllNodesWithText("Trash 4, keep 0").fetchSemanticsNodes().isNotEmpty()
            }

            // Fold the panel, open the type menu, and open the Scan sheet from it.
            compose.onNodeWithTag("foldToggle").performClick()
            await("panel folded") { activity.model.state.value.panelFolded }
            compose.onNodeWithTag("foldTypeCell").performClick()
            await("type menu open") { compose.onAllNodesWithText("Scan").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Scan").performClick()
            await("scan sheet open") { compose.onAllNodesWithTag("scanSheet").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Photos, audio and files").assertIsDisplayed()

            // Close the Fold without touching the category: returns to the Clean list and keeps the open Scan sheet.
            changeSize(controller, 411, 960)
            await("back to Clean list") {
                activity.model.state.value.screen == Screen.Home
            }
            compose.onNodeWithTag("scanSheet").assertIsDisplayed()
            compose.onNodeWithTag("cleanStart").assertExists()
            assertEquals(0, compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().size)

            // And open again, from the Clean list: the panel is back beside the category.
            changeSize(controller, 750, 832)
            await("foldPanel on unfold") { compose.onAllNodesWithTag("foldPanel").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, compose.onAllNodesWithTag("cleanStart").fetchSemanticsNodes().size)
        }
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `a tap on another category of the panel moves focus to its title`() {
        seedBlurry(4)
        val shot = File(folder.root, "shot.png").apply { writeBytes(ByteArray(10)) }.toMediaRef()
        runBlocking {
            app.index.record(shot)
            app.index.setSignals(shot.path, "screenshot", 1, listOf(Signal("screenshot", 1, Category.SCREENSHOT, 0.9f)))
        }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            await("open Fold review page") { compose.onAllNodesWithText("Trash 4, keep 0").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithContentDescription("Screenshots, ", substring = true).performClick()
            await("focused title") { compose.onAllNodes(hasText("Screenshots") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun `the heat warning of a scan that starts after the screen is shown reaches the scan sheet`() {
        seedBlurry(4)
        shadowOf(app.getSystemService(PowerManager::class.java)).setCurrentThermalStatus(PowerManager.THERMAL_STATUS_SEVERE)
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            await("home categories") { compose.onAllNodesWithText("Blurry").fetchSemanticsNodes().isNotEmpty() }

            // A scan that waits to start is enough: its constraint is never met here.
            val waiting = OneTimeWorkRequestBuilder<IndexWorker>()
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build())
                .addTag(Indexing.TAG)
                .build()
            WorkManager.getInstance(app).enqueue(waiting).result.get()
            await("running scan in the header") { compose.onAllNodesWithText("Starting…").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("cleanScanHeader").performClick()

            await("heat warning") { compose.onAllNodesWithText(app.getString(R.string.scan_heat_slow)).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
