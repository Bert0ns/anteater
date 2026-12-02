package io.github.bert0ns.anteater

import android.Manifest
import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.Screen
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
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

            // Refresh should have updated the indexEmpty state in the view model
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idle()
                if (!activity.model.state.value.indexEmpty) return@repeat
                Thread.sleep(10)
            }
            assertFalse(activity.model.state.value.indexEmpty)
        }
    }

    @Test
    fun `a notification's tap opens its destination, in a new activity and in the open one`() {
        Robolectric.buildActivity(MainActivity::class.java, tapped(Destination.Compress)).use { controller ->
            controller.setup()
            val model = controller.get().model
            waitFor { model.state.value.screen == Screen.Compress }

            controller.newIntent(tapped(Destination.Clean))
            waitFor { model.state.value.screen == Screen.Home }

            controller.newIntent(tapped(Destination.Compress))
            waitFor { model.state.value.screen == Screen.Compress }
        }
    }

    @Test
    fun `a recreated activity stays where the user went after the tap`() {
        Robolectric.buildActivity(MainActivity::class.java, tapped(Destination.Compress)).use { controller ->
            controller.setup()
            val model = controller.get().model
            waitFor { model.state.value.screen == Screen.Compress }
            model.selectDestination(Destination.Settings)
            waitFor { model.state.value.screen == Screen.Settings }

            controller.recreate()
            repeat(20) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }

            assertEquals(Screen.Settings, controller.get().model.state.value.screen)
        }
    }

    private fun tapped(destination: Destination) = shadowOf(MainActivity.opening(app, destination)).savedIntent

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        Assert.fail("Timed out")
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
