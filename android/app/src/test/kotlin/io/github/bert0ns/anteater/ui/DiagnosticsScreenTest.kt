package io.github.bert0ns.anteater.ui

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.diagnostics.Crashes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class DiagnosticsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Test
    fun `settings opens the report, share sends the text on screen, and back returns there`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        Crashes.forDevice(app).add(IOException("/storage/emulated/0/IMG_1.jpg"), "5.0.1 (50001)")
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        compose.onNodeWithText("Settings").performClick()
        awaitText("Keep trashed files for")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Diagnostic report"))
        compose.onNodeWithText("Diagnostic report").performClick()
        awaitText("Share")

        assertEquals(Screen.Diagnostics, model.state.value.screen)
        val report = model.state.value.diagnostics
        for (part in listOf("image blurry: 0", "video takes: 0", "audio short_audio: 0", "file installed_apk: 0", "java.io.IOException")) assertTrue(part, part in report)
        assertTrue("IMG_1" !in report)
        compose.onNodeWithText(report).assertExists()
        compose.onNodeWithText("Compress").assertDoesNotExist()

        compose.onNodeWithText("Share").performScrollTo().assertIsDisplayed().performClick()
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(listOf(Intent.ACTION_SEND, "text/plain", report), listOf(send.action, send.type, send.getStringExtra(Intent.EXTRA_TEXT)))

        compose.onNodeWithContentDescription("Back").performClick()
        awaitText("Compress")
        assertEquals(Screen.Settings, model.state.value.screen)
    }

    /** Navigation runs on the view model scope, so the screen changes after the click returns. */
    private fun awaitText(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
