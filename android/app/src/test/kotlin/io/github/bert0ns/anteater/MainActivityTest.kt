package io.github.bert0ns.anteater

import android.Manifest
import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.ReviewState
import io.github.bert0ns.anteater.ui.ReviewViewModel
import io.github.bert0ns.anteater.ui.Screen
import io.github.bert0ns.anteater.ui.StorageTab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
        // The factory of the activity's view models keeps the first Application it saw, and Robolectric keeps that static
        // from one test to the next: without this, a model here reads an earlier test's index.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.notificationPreferences.permissionRequested = false
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = true
            override fun hasNotificationPermission(context: Context) = true
        }
    }

    @After
    fun tearDown() {
        MainActivity.resetPermissions()
        app.notificationPreferences.permissionRequested = false
    }

    @Test
    fun `when all files access is not granted, the access gate is shown and clicking grant launches settings`() {
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = false
        }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            compose.onNodeWithText("Anteater needs All files access").assertIsDisplayed()
            val grantButton = compose.onNodeWithText("Allow access")
            grantButton.assertIsDisplayed()
            grantButton.performClick()

            val nextIntent = shadowOf(activity).nextStartedActivity
            assertNotNull(nextIntent)
            assertEquals(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, nextIntent.action)
            assertEquals("package:" + activity.packageName, nextIntent.dataString)
        }
    }

    @Test
    fun `when all files access is granted on resume, model refresh is called`() {
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = false
        }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            // Record an image into index while out of app
            runBlocking {
                app.index.record(MediaRef("/sdcard/test.jpg", 1000, 1L))
            }

            // User grants permission and returns to app
            MainActivity.permissions = object : Permissions by DefaultPermissions {
                override fun hasAllFilesAccess() = true
            }
            controller.resume()
            shadowOf(Looper.getMainLooper()).idle()

            // The home comes up, which reads it, and sees the image
            compose.waitForIdle()
            settle(activity.model) { it.categories.isNotEmpty() }
            assertFalse(activity.model.state.value.indexEmpty)
        }
    }

    @Test
    fun `a notification's tap opens its destination, in a new activity and in the open one`() {
        Robolectric.buildActivity(MainActivity::class.java, tapped(Destination.Compress)).use { controller ->
            controller.setup()
            val model = controller.get().model
            settle(model) { it.screen == Screen.Compress }

            controller.newIntent(tapped(Destination.Clean))
            settle(model) { it.screen == Screen.Home }

            controller.newIntent(tapped(Destination.Compress))
            settle(model) { it.screen == Screen.Compress }
        }
    }

    @Test
    fun `a notification's tap opens Compress from a review page, which keeps its marks, and leaves a selection alone`() {
        val photo = MediaRef("/sdcard/blurry.jpg", 1_000, 1L)
        val video = MediaRef("/sdcard/clip.mp4", 1_000, 1L, MediaType.VIDEO)
        runBlocking {
            app.index.record(photo)
            app.index.setSignals(photo.path, "blur", 1, listOf(Signal("blur", 1, Category.BLURRY, 0.9f)))
            app.index.record(video)
        }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val model = controller.get().model
            model.open(Category.BLURRY)
            settle(model) { it.page.isNotEmpty() }
            val unmarked = model.state.value.marked
            model.toggle(photo)
            settle(model) { it.marked != unmarked }
            val marked = model.state.value.marked
            controller.newIntent(tapped(Destination.Clean))
            settle(model)
            assertEquals(Screen.Category(Category.BLURRY), model.state.value.screen)
            controller.newIntent(tapped(Destination.Compress))
            settle(model) { it.screen == Screen.Compress }
            controller.newIntent(tapped(Destination.Clean))
            settle(model) { it.screen == Screen.Category(Category.BLURRY) }
            assertEquals(marked, model.state.value.marked)

            model.openStorage(StorageTab.VIDEOS)
            settle(model) { it.screen == Screen.Storage && model.storagePage.state.value.shown.isNotEmpty() }
            model.storagePage.toggle(video.path)
            assertTapsChangeNothing(controller, model)
        }
    }

    @Test
    fun `a Clean tap on Home does not read it again, which would drop its Undo`() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val model = controller.get().model
            model.excludeFolder("/sdcard/Memes")
            settle(model) { it.lastExclusion != null }

            controller.newIntent(tapped(Destination.Clean))
            settle(model)

            assertEquals("/sdcard/Memes", model.state.value.lastExclusion)
        }
    }

    private fun assertTapsChangeNothing(controller: ActivityController<MainActivity>, model: ReviewViewModel) {
        val before = model.state.value
        val selected = model.storagePage.state.value.selected
        for (destination in listOf(Destination.Clean, Destination.Compress)) {
            controller.newIntent(tapped(destination))
            settle(model)
            val after = model.state.value
            assertEquals(before.screen, after.screen)
            assertEquals(before.marked, after.marked)
            assertEquals(selected, model.storagePage.state.value.selected)
        }
    }

    @Test
    fun `each notification's intent keeps its own destination once both exist`() {
        val clean = MainActivity.opening(app, Destination.Clean)
        val compress = MainActivity.opening(app, Destination.Compress)

        assertOpensApp(Destination.Clean, clean)
        assertOpensApp(Destination.Compress, compress)
    }

    @Test
    fun `a recreated activity stays where the user went after the tap`() {
        Robolectric.buildActivity(MainActivity::class.java, tapped(Destination.Compress)).use { controller ->
            controller.setup()
            val model = controller.get().model
            settle(model) { it.screen == Screen.Compress }
            model.selectDestination(Destination.Settings)
            settle(model) { it.screen == Screen.Settings }

            controller.recreate()
            val recreated = controller.get().model
            settle(recreated)

            assertEquals(Screen.Settings, recreated.state.value.screen)
        }
    }

    private fun tapped(destination: Destination) = shadowOf(MainActivity.opening(app, destination)).savedIntent

    /** Runs the main looper until no change of [model] is running and [done] holds. */
    private fun settle(model: ReviewViewModel, done: (ReviewState) -> Boolean = { true }) = waitFor { !model.state.value.loading && done(model.state.value) }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.nanoTime() > deadline) Assert.fail("Timed out")
            Thread.sleep(10)
        }
    }

    @Test
    fun `notification permission is requested once and rotation does not re-request`() {
        MainActivity.permissions = object : Permissions by DefaultPermissions {
            override fun hasAllFilesAccess() = true
            override fun hasNotificationPermission(context: Context) = false
        }
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            val firstRequest = shadowOf(activity).lastRequestedPermission
            assertNotNull(firstRequest)
            assertTrue(firstRequest.requestedPermissions.contains(Manifest.permission.POST_NOTIFICATIONS))
            assertTrue(app.notificationPreferences.permissionRequested)

            // Recreate activity (simulating rotation)
            controller.recreate()
            val recreatedActivity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()

            val secondRequest = shadowOf(recreatedActivity).lastRequestedPermission
            Assert.assertNull(secondRequest)
            assertTrue(app.notificationPreferences.permissionRequested)
        }
    }
}
