package io.github.bert0ns.anteater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.compress.CompressBatch
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.ui.CleanTab
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.ReviewState
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** A tap on a widget: a tab of Clean or a category, over whatever the app was showing (docs/design.md §8, Home screen widgets). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-w411dp-h960dp-port-xhdpi")
class WidgetLinkTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private lateinit var photos: List<MediaRef>
    private var access = true

    private val blurry = Screen.Category(Category.BLURRY)
    private val dark = Screen.Category(Category.BAD_EXPOSURE)

    /** Three photos in two categories, so the same file can be on both pages. No other category has anything. */
    @Before
    fun setUp() {
        CompressBatch.reset()
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.notificationPreferences.permissionRequested = true
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = access
            override fun hasNotificationPermission(context: Context) = true
        }
        val dir = folder.newFolder("DCIM", "Camera")
        photos = (0 until 3).map { i ->
            val file = File(dir, "IMG_2026101${i}_120000.jpg")
            file.writeBytes(ByteArray(1024) { i.toByte() })
            MediaRef(file.path, file.length(), 1)
        }
        runBlocking {
            app.index.recordAll(photos)
            for (photo in photos) {
                app.index.setSignals(photo.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
                app.index.setSignals(photo.path, "exposure", 1, listOf(Signal("exposure", 1, Category.BAD_EXPOSURE, 0.9f)))
            }
        }
    }

    @After
    fun tearDown() = MainActivity.resetPermissions()

    @Test
    fun `a link starts the closed app on its tab or its category, and Back leads to Clean`() {
        started(link(CleanTab.AUDIO)) { model, _ -> settle(model) { it.screen == Screen.Home && it.cleanTab == CleanTab.AUDIO && it.cleanLoaded } }
        started(link(CleanTab.PHOTOS, Category.BLURRY)) { model, _ ->
            settle(model) { it.screen == blurry && it.page.isNotEmpty() }
            model.back()
            settle(model) { it.screen == Screen.Home && it.returnTo.isEmpty() && it.cleanTab == CleanTab.PHOTOS }
        }
    }

    @Test
    fun `a link over Clean shows its tab or its category, and keeps a pending Undo`() = started { model, send ->
        model.excludeFolder("/sdcard/Memes")
        settle(model) { it.lastExclusion != null }

        send(link(CleanTab.VIDEOS))
        settle(model) { it.cleanTab == CleanTab.VIDEOS }
        assertEquals(Screen.Home, model.state.value.screen)
        assertEquals("/sdcard/Memes", model.state.value.lastExclusion)

        send(link(CleanTab.PHOTOS, Category.BLURRY))
        settle(model) { it.screen == blurry }
        assertEquals("/sdcard/Memes", model.state.value.lastExclusion)
        model.back()
        settle(model) { it.screen == Screen.Home }
        assertEquals("/sdcard/Memes", model.state.value.lastExclusion)
    }

    @Test
    fun `a link over a review keeps its marks and its Undo, and Back returns to them`() = started { model, send ->
        model.open(Category.BLURRY)
        settle(model) { it.page.isNotEmpty() }
        val suggested = model.state.value.marked
        model.toggle(photos[0])
        settle(model) { it.marked != suggested }
        val marked = model.state.value.marked
        model.excludeFolder("/sdcard/Memes")
        settle(model) { it.lastExclusion != null }
        assertEquals(marked, model.state.value.marked)

        val links = listOf(
            link(CleanTab.PHOTOS) to Screen.Home,
            link(CleanTab.FILES) to Screen.Home,
            link(CleanTab.PHOTOS, Category.BAD_EXPOSURE) to dark,
            // Nothing in it, so its tab opens.
            link(CleanTab.VIDEOS, Category.TAKES) to Screen.Home,
        )
        for ((link, screen) in links) {
            send(link)
            settle(model) { it.screen == screen }
            assertEquals("/sdcard/Memes", model.state.value.lastExclusion)
            model.back()
            settle(model) { it.screen == blurry }
            assertEquals("$link", marked, model.state.value.marked)
            assertEquals("/sdcard/Memes", model.state.value.lastExclusion)
            assertTrue(model.state.value.returnTo.isEmpty())
        }

        // Its own category is already there.
        send(link(CleanTab.PHOTOS, Category.BLURRY))
        settle(model)
        assertEquals(blurry, model.state.value.screen)
        assertEquals(marked, model.state.value.marked)
        assertTrue(model.state.value.returnTo.isEmpty())
    }

    @Test
    fun `a link over Storage keeps its selection, and Back returns to it`() = started { model, send ->
        model.openStorage()
        settle(model) { it.screen == Screen.Storage }
        model.storagePage.toggle(photos[0].path)
        val selected = model.storagePage.state.value.selected
        for ((link, screen) in listOf(link(CleanTab.FILES) to Screen.Home, link(CleanTab.PHOTOS, Category.BLURRY) to blurry)) {
            send(link)
            settle(model) { it.screen == screen }
            model.back()
            settle(model) { it.screen == Screen.Storage }
            assertEquals(selected, model.storagePage.state.value.selected)
        }
    }

    @Test
    fun `an empty category opens its tab`() = started(link(CleanTab.FILES, Category.INSTALLED_APK)) { model, _ ->
        settle(model) { it.screen == Screen.Home && it.cleanTab == CleanTab.FILES }
    }

    @Test
    fun `a link to another category closes the full size view, though the file is on both pages`() = started { model, send ->
        model.open(Category.BLURRY)
        waitFor { compose.onAllNodesWithContentDescription("Marked for the trash", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Marked for the trash", substring = true)[0].performTouchInput { longClick() }
        waitFor { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isNotEmpty() }

        send(link(CleanTab.PHOTOS, Category.BAD_EXPOSURE))
        settle(model) { it.screen == dark }
        waitFor { compose.onAllNodesWithTag("fullSize").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-port-xhdpi")
    fun `on the open Fold a link opens beside the list, and Back stops only on what was open`() {
        started(link(CleanTab.PHOTOS, Category.BAD_EXPOSURE)) { model, send ->
            settle(model) { it.screen == dark && it.cleanLoaded }
            assertTrue(model.state.value.returnTo.isEmpty())

            send(link(CleanTab.PHOTOS)) // on show already
            settle(model)
            assertEquals(dark, model.state.value.screen)
            assertTrue(model.state.value.returnTo.isEmpty())

            send(link(CleanTab.AUDIO))
            settle(model) { it.cleanTab == CleanTab.AUDIO && it.screen == Screen.Home }
            model.back()
            settle(model) { it.screen == dark && it.cleanTab == CleanTab.PHOTOS && it.returnTo.isEmpty() }
        }
    }

    @Test
    fun `without All files access a link opens the page that asks for it, and its category once it is granted`() {
        access = false
        Robolectric.buildActivity(MainActivity::class.java, link(CleanTab.PHOTOS, Category.BLURRY)).use { controller ->
            controller.setup()
            compose.onNodeWithText("Anteater needs All files access").assertExists()
            controller.newIntent(link(CleanTab.VIDEOS))
            compose.onNodeWithText("Anteater needs All files access").assertExists()
            controller.newIntent(link(CleanTab.PHOTOS, Category.BLURRY))

            access = true
            controller.pause().resume()
            settle(controller.get().model) { it.screen == blurry && it.page.isNotEmpty() }
        }
    }

    @Test
    fun `a link to copies waits for the access, through a recreation, and shows them with their marks`() {
        access = false
        val copies = listOf("best.jpg", "copy.jpg").map { File(folder.root, it) }
        runBlocking {
            for ((file, role) in copies.zip(listOf(Role.BEST, Role.INFERIOR))) {
                app.index.record(MediaRef(file.path, 100, 1))
                val evidence = mapOf(GROUP_KEY to "g", ROLE_KEY to role.value)
                app.index.setSignals(file.path, "exact_duplicate", 1, listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, evidence)))
            }
        }
        Robolectric.buildActivity(MainActivity::class.java, link(CleanTab.PHOTOS, Category.BLURRY)).use { controller ->
            controller.setup()
            controller.newIntent(link(CleanTab.PHOTOS, Category.EXACT_DUPLICATE)) // the last one counts
            controller.recreate()
            settle(controller.get().model)
            assertEquals(Screen.Home, controller.get().model.state.value.screen)

            // Without the access no file is seen on the phone.
            for (file in copies) file.writeBytes(ByteArray(100))
            access = true
            controller.pause().resume()

            settle(controller.get().model) { it.screen == Screen.Category(Category.EXACT_DUPLICATE) && it.page.isNotEmpty() }
            assertEquals(setOf(copies[1].path), controller.get().model.state.value.marked)

            // It opens once.
            controller.get().model.back()
            settle(controller.get().model) { it.screen == Screen.Home }
            controller.pause().resume()
            settle(controller.get().model)
            assertEquals(Screen.Home, controller.get().model.state.value.screen)
        }
    }

    @Test
    fun `opening the app from its icon forgets a link that waited for the access`() {
        access = false
        Robolectric.buildActivity(MainActivity::class.java, link(CleanTab.PHOTOS, Category.BLURRY)).use { controller ->
            controller.setup()
            controller.newIntent(Intent(Intent.ACTION_MAIN))

            access = true
            controller.pause().resume()
            settle(controller.get().model) { it.cleanLoaded }
            assertEquals(Screen.Home, controller.get().model.state.value.screen)
        }
    }

    @Test
    fun `reopening the app from Recents does not follow the old tap again`() {
        val notification = shadowOf(MainActivity.opening(app, NotificationTap.Compressions)).savedIntent
        for (tap in listOf(link(CleanTab.VIDEOS), link(CleanTab.PHOTOS, Category.BLURRY), notification)) {
            started(Intent(tap).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)) { model, _ ->
                settle(model) { it.cleanLoaded }
                assertEquals(Screen.Home, model.state.value.screen)
                assertEquals(CleanTab.PHOTOS, model.state.value.cleanTab)
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-port-xhdpi")
    fun `on the open Fold a link from another destination reads the panel again`() = started { model, send ->
        settle(model) { it.cleanLoaded }
        model.selectDestination(Destination.Trash)
        settle(model) { it.screen == Screen.Trash }
        val before = model.state.value.categories.single { it.category == Category.BLURRY }.count
        runBlocking {
            val path = File(folder.root, "new.jpg").path
            app.index.record(MediaRef(path, 100, 1))
            app.index.setSignals(path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
        }

        send(link(CleanTab.PHOTOS, Category.BAD_EXPOSURE))

        settle(model) { it.screen == dark && it.categories.single { row -> row.category == Category.BLURRY }.count == before + 1 }
    }

    @Test
    fun `a link the app does not know opens Clean and changes nothing`() {
        val wrong = listOf(
            "anteater:",
            "anteater:clean",
            "anteater://clean",
            "anteater://clean/",
            "anteater://clean/TRASH/blurry",
            "anteater://clean/photos",
            "anteater://clean/%00/%ZZ",
            "anteater://clean/..//PHOTOS",
        )
        started { model, send ->
            for (address in wrong) {
                model.selectDestination(Destination.Settings)
                settle(model) { it.screen == Screen.Settings }
                send(Intent(app, MainActivity::class.java).setData(Uri.parse(address)))
                settle(model) { it.destination == Destination.Clean }
                assertEquals(address, CleanTab.PHOTOS, model.state.value.cleanTab)
            }
            send(Intent(app, MainActivity::class.java).setData(Uri.parse("anteater://clean/VIDEOS/everything")))
            settle(model) { it.screen == Screen.Home && it.cleanTab == CleanTab.VIDEOS }

            // Another address is not a link, and leaves the screen as it is.
            model.selectDestination(Destination.Settings)
            settle(model) { it.screen == Screen.Settings }
            send(Intent(app, MainActivity::class.java).setData(Uri.parse("https://clean/VIDEOS")))
            settle(model)
            assertEquals(Screen.Settings, model.state.value.screen)
        }
        for (address in wrong) started(Intent(app, MainActivity::class.java).setData(Uri.parse(address))) { model, _ -> settle(model) { it.screen == Screen.Home } }
        assertEquals(3, runBlocking { app.index.imageCount() })
    }

    @Test
    fun `each link has a PendingIntent of its own`() {
        val links = CleanTab.entries.flatMap { tab -> listOf(link(tab)) + Category.entries.map { link(tab, it) } }
        // As Glance makes them: one request code for all.
        val taps = links.map { PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }

        assertEquals(links.map { it.data }, taps.map { shadowOf(it).savedIntent.data })
        assertEquals(links.size, links.map { it.data }.toSet().size)
    }

    @Test
    fun `launcher shortcuts open Clean, Storage and Trash and keep an in-progress review`() {
        started(shortcut("storage")) { model, send ->
            settle(model) { it.screen == Screen.Storage }
            send(shortcut("trash"))
            settle(model) { it.screen == Screen.Trash }
            send(shortcut("clean"))
            settle(model) { it.screen == Screen.Home }
        }
        started { model, send ->
            model.open(Category.BLURRY)
            settle(model) { it.screen == blurry && it.page.isNotEmpty() }
            // Opening the Clean shortcut while reviewing keeps the active category.
            send(shortcut("clean"))
            settle(model) { it.screen == blurry }
            // Switching to Storage and back via the Clean shortcut restores the in-progress review.
            send(shortcut("storage"))
            settle(model) { it.screen == Screen.Storage }
            send(shortcut("clean"))
            settle(model) { it.screen == blurry }
        }
    }

    @Test
    fun `a launcher shortcut without All files access waits on the permission screen until access is granted`() {
        access = false
        Robolectric.buildActivity(MainActivity::class.java, shortcut("trash")).use { controller ->
            controller.setup()
            waitFor { compose.onAllNodesWithText(app.getString(R.string.access_title)).fetchSemanticsNodes().isNotEmpty() }
            access = true
            controller.pause().resume()
            settle(controller.get().model) { it.screen == Screen.Trash }
        }
    }

    @Test
    fun `predictive back returns from Storage and Trash to Clean and does not intercept at root`() {
        Robolectric.buildActivity(MainActivity::class.java, shortcut("storage")).use { controller ->
            controller.setup()
            val activity = controller.get()
            val model = activity.model
            settle(model) { it.screen == Screen.Storage }
            assertTrue(activity.onBackPressedDispatcher.hasEnabledCallbacks())
            activity.onBackPressedDispatcher.onBackPressed()
            settle(model) { it.screen == Screen.Home }
            // At root on Clean, the predictive back handler is disabled so the system handles exit.
            assertTrue(!activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }

    private fun shortcut(destination: String) = Intent(Intent.ACTION_VIEW, Uri.parse("anteater://$destination"))
        .setClass(app, MainActivity::class.java)

    private fun link(tab: CleanTab, category: Category? = null) = MainActivity.linking(app, tab, category)

    /** The app started by [intent], with a function that sends it another one. */
    private fun started(intent: Intent? = null, test: (ReviewViewModel, (Intent) -> Unit) -> Unit) {
        Robolectric.buildActivity(MainActivity::class.java, intent).use { controller ->
            controller.setup()
            val model = controller.get().model
            settle(model)
            test(model) { controller.newIntent(it) }
        }
    }

    private fun settle(model: ReviewViewModel, done: (ReviewState) -> Boolean = { true }) = waitFor { !model.state.value.loading && done(model.state.value) }

    private fun waitFor(condition: () -> Boolean) {
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }
}
