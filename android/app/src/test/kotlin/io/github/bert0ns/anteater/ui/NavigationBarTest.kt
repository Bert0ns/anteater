package io.github.bert0ns.anteater.ui

import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.model.Category
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NavigationBarTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun awaitText(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    /** The model finishes its changes on a background thread, which posts back to the main looper. */
    private fun awaitScreen(model: ReviewViewModel, screen: Screen) = compose.waitUntil(5_000) {
        shadowOf(Looper.getMainLooper()).idle()
        !model.state.value.loading && model.state.value.screen == screen
    }

    @Test
    fun `the bar lists clean, storage and trash, and the gear opens Settings`() {
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        awaitScreen(model, Screen.Home)

        for (label in listOf("Clean", "Storage", "Trash")) compose.onNodeWithText(label).assertIsDisplayed()
        compose.onNodeWithText("Compress").assertDoesNotExist()
        compose.onNodeWithText("Settings").assertDoesNotExist()

        compose.onNodeWithContentDescription("Settings").performClick()
        awaitScreen(model, Screen.Settings)
        // A page of Settings covers the bar and has its way back.
        compose.onNodeWithText("Clean").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        awaitScreen(model, Screen.Home)
    }

    @Test
    fun `a full screen view covers the bar`() {
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        compose.onNodeWithText("Clean").assertIsDisplayed()

        model.open(Category.BLURRY)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Clean").fetchSemanticsNodes().isEmpty() }

        compose.onAllNodesWithText("Storage").assertCountEquals(0)
    }

    @Test
    fun `the bar moves between destinations, and Back from one goes to Clean`() {
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        awaitScreen(model, Screen.Home)

        compose.onNodeWithText("Trash").performClick()
        awaitScreen(model, Screen.Trash)
        compose.onNodeWithText("Storage").performClick()
        awaitScreen(model, Screen.Storage)
        compose.onNodeWithContentDescription("Settings").performClick()
        awaitScreen(model, Screen.Settings)
        compose.onNodeWithContentDescription("Back").performClick()
        awaitScreen(model, Screen.Storage)

        compose.runOnUiThread { model.back() }
        awaitScreen(model, Screen.Home)
    }

    @Test
    fun `Organize Downloads opens from Storage's files, and Back returns there`() {
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        awaitScreen(model, Screen.Home)
        compose.runOnUiThread { model.openStorage(StorageTab.FILES) }
        awaitText("Organize Downloads")

        compose.onNodeWithText("Organize Downloads").performClick()
        awaitScreen(model, Screen.OrganizeDownloads)
        compose.onAllNodesWithText("Trash").assertCountEquals(0)

        compose.onNodeWithContentDescription("Back").performClick()
        awaitScreen(model, Screen.Storage)
    }
}
