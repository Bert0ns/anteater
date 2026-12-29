package io.github.bert0ns.anteater

import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.CompressTab
import io.github.bert0ns.anteater.ui.CompressViewModel
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

/**
 * Every page of the app, on the phone and on the open Fold: it draws, it has a snackbar host, Back leads out of it, and a
 * notification's tap over it comes back to it (docs/design.md §8). A page no branch draws would show up blank here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = CLOSED)
class NavigationPagesTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
        CompressBatch.reset()
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.notificationPreferences.permissionRequested = true
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = true
            override fun hasNotificationPermission(context: Context) = true
        }
        val dir = folder.newFolder("DCIM", "Camera")
        val photos = (0 until 3).map { i ->
            val file = File(dir, "IMG_2026101${i}_120000.jpg")
            file.writeBytes(ByteArray(1024) { i.toByte() })
            MediaRef(file.path, file.length(), 1)
        }
        runBlocking {
            app.index.recordAll(photos)
            for (photo in photos) app.index.setSignals(photo.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
        }
    }

    @After
    fun tearDown() {
        MainActivity.resetPermissions()
    }

    /** A page, how the app gets there from Clean, and a text of its body, which a title alone does not show. */
    private class Page(val screen: Screen, val text: String, val open: MainActivity.() -> Unit)

    private fun settingsPage(page: Screen, text: String) = Page(page, text) { model.openSettingsPage(page) }

    private val pages = listOf(
        Page(Screen.Category(Category.BLURRY), "Trash 3, keep 0") { model.open(Category.BLURRY) },
        Page(Screen.Storage, "Folders") { model.openStorage() },
        Page(Screen.StorageMap, "All explored folders") {
            model.openStorage()
            model.openStorageMap()
        },
        Page(Screen.Trash, "The trash is empty") { model.openTrash() },
        Page(Screen.Compressions, "No compressions.") {
            model.openStorage()
            model.openOverStorage(Screen.Compressions)
        },
        Page(Screen.Settings, "Suggestions") { model.openSettings() },
        settingsPage(Screen.Thresholds, "Conservative"),
        settingsPage(Screen.ExcludedFolders, "No folders are excluded"),
        settingsPage(Screen.HiddenFolders, "Files in these folders stay out"),
        settingsPage(Screen.DailyScan, "What it analyses"),
        settingsPage(Screen.ScanStatus, "Last finished scan"),
        settingsPage(Screen.Retention, "Applies to the files already in the trash too."),
        settingsPage(Screen.SpaceFreed, "No space freed yet"),
        settingsPage(Screen.OrganizeDownloads, "Nothing in Download to move"),
        settingsPage(Screen.AppData, "Delete the analysis data"),
        settingsPage(Screen.Language, "Open the Android settings"),
        settingsPage(Screen.Haptics, "A short vibration"),
        settingsPage(Screen.Diagnostics, "Share"),
        settingsPage(Screen.About, "Open-source licenses"),
        settingsPage(Screen.Licenses, "Models"),
    )

    @Test
    fun `every page draws on both layouts, shows a snackbar, and Back leads to Clean from it`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            for (layout in listOf(CLOSED, OPEN)) {
                changeSize(controller, layout)
                for (page in pages) {
                    atClean(activity)
                    page.open(activity)
                    shows(activity, page, "$layout ${page.screen}")

                    // The snackbar of an excluded folder has a host on every page.
                    activity.model.excludeFolder("/sdcard/Elsewhere")
                    await("the snackbar on ${page.screen}, $layout") { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
                    compose.onNodeWithText("Undo").performClick()
                    await("the exclusion undone") { activity.model.state.value.lastExclusion == null }

                    var presses = 0
                    while (!activity.atRoot() && presses++ < 4) back(activity)
                    assertEquals("Back from ${page.screen}, $layout", Destination.Clean, activity.model.state.value.destination)
                }
            }
        }
    }

    @Test
    fun `a notification's tap over any page shows its own page, and Back returns, on both layouts`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            for (layout in listOf(CLOSED, OPEN)) {
                changeSize(controller, layout)
                for (page in pages) {
                    for (tap in NotificationTap.entries) {
                        atClean(activity)
                        page.open(activity)
                        shows(activity, page, "$layout ${page.screen}")
                        val there = when (tap) {
                            NotificationTap.Clean -> activity.model.state.value.destination == Destination.Clean
                            NotificationTap.Compressions -> page.screen == Screen.Compressions
                        }

                        controller.newIntent(tapped(tap))
                        await("$tap over ${page.screen}, $layout") {
                            val state = activity.model.state.value
                            !state.loading &&
                                when (tap) {
                                    NotificationTap.Clean -> state.destination == Destination.Clean
                                    NotificationTap.Compressions -> state.screen == Screen.Compressions
                                }
                        }

                        if (!there) {
                            back(activity)
                            await("back to ${page.screen} after $tap, $layout") { activity.model.state.value.screen == page.screen }
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = OPEN)
    fun `a notification starts the app on its page on the open Fold, and Back leads to Clean`() {
        Robolectric.buildActivity(MainActivity::class.java, tapped(NotificationTap.Compressions)).use { controller ->
            controller.setup()
            val activity = controller.get()
            await("the queue") { activity.model.state.value.screen == Screen.Compressions }
            await("its body") { compose.onAllNodes(hasText("No compressions.")).fetchSemanticsNodes().isNotEmpty() }

            back(activity)
            await("Clean") { activity.model.state.value.destination == Destination.Clean }
        }
    }

    @Test
    fun `a full size view under a notification's page is back with Back`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.model.open(Category.BLURRY)
            await("the page") { compose.onAllNodesWithContentDescription("Marked for the trash", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performTouchInput { longClick() }
            await("full size") { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isNotEmpty() }

            controller.newIntent(tapped(NotificationTap.Compressions))
            await("the queue") { activity.model.state.value.screen == Screen.Compressions && compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isEmpty() }
            back(activity)

            await("full size again") { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test
    fun `the compare page under a notification stops once no Back leads to it`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            val compress = ViewModelProvider(activity)[CompressViewModel::class.java]
            activity.model.openStorage()
            // Drawn, not only asked for: as it comes up, Storage drops the selection of an earlier compare page.
            shows(activity, pages.single { it.screen == Screen.Storage }, "Storage")
            compose.waitForIdle()
            compress.select(CompressTab.PHOTOS, setOf(File(folder.root, "DCIM/Camera/IMG_20261010_120000.jpg").path))
            activity.model.openOverStorage(Screen.Compare)
            await("the compare page") { activity.model.state.value.screen == Screen.Compare }

            controller.newIntent(tapped(NotificationTap.Clean))
            await("Clean") { activity.model.state.value.screen == Screen.Home }
            assertEquals(1, compress.state.value.storageSelection.size) // Back still leads to it
            activity.model.selectCleanTab(CleanTab.VIDEOS)

            await("the compare page closed", { "${activity.model.state.value.run { "$screen, returnTo $returnTo, $cleanTab, loading $loading, loaded $cleanLoaded" }}, selection ${compress.state.value.storageSelection}" }) {
                compress.state.value.storageSelection.isEmpty()
            }
        }
    }

    private fun tapped(tap: NotificationTap) = shadowOf(MainActivity.opening(app, tap)).savedIntent

    private fun MainActivity.atRoot() = model.state.value.let {
        it.returnTo.isEmpty() && it.destination == Destination.Clean && (it.screen == Screen.Home || resources.configuration.screenWidthDp >= 700 && it.screen is Screen.Category)
    }

    /** Clean's root, whatever was on view: on the open Fold a category beside the list. */
    private fun atClean(activity: MainActivity) {
        var presses = 0
        while (!activity.atRoot() && presses++ < 6) back(activity)
        await("Clean's root, at ${activity.model.state.value.screen}") { activity.atRoot() && !activity.model.state.value.loading }
    }

    private fun back(activity: MainActivity) {
        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
        await("Back to settle") { !activity.model.state.value.loading }
    }

    private fun shows(activity: MainActivity, page: Page, what: String) = await("$what: ${page.text}") {
        !activity.model.state.value.loading &&
            activity.model.state.value.screen == page.screen &&
            compose.onAllNodes(hasText(page.text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun await(what: String, seen: () -> String = { "" }, condition: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("never saw: $what ${seen()}")
    }

    private fun changeSize(controller: ActivityController<MainActivity>, qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val (width, height) = if (qualifiers == OPEN) 750 to 832 else 411 to 960
        val config = Configuration(controller.get().resources.configuration).apply {
            screenWidthDp = width
            screenHeightDp = height
            smallestScreenWidthDp = width
        }
        controller.configurationChange(config)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }
}

private const val CLOSED = "en-w411dp-h960dp-port-xhdpi"
private const val OPEN = "en-w750dp-h832dp-port-xhdpi"
