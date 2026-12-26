package io.github.bert0ns.anteater.ui

import android.text.format.Formatter
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.FreedKind
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class SpaceFreedScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val today = LocalDate.of(2026, 12, 4)
    private val records = listOf(
        Freed(today.minusDays(20), FreedKind.DELETED_VIDEOS, 2_000_000_000),
        Freed(today.minusDays(2), FreedKind.DELETED_PHOTOS, 300_000_000),
        Freed(today, FreedKind.COMPRESSED_PHOTOS, 40_000_000),
    )

    private fun size(bytes: Long) = Formatter.formatShortFileSize(app, bytes)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun chartDescription() = compose.onNodeWithTag("space_freed_chart").fetchSemanticsNode().config.toString()

    @Test
    fun `with nothing recorded it says so and how to fill it`() {
        compose.setContent { SpaceFreedScreen(emptyList(), today = today) }

        compose.onNodeWithText("No space freed yet").assertIsDisplayed()
        compose.onNodeWithText("Delete files from the trash for good", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("space_freed_chart").assertDoesNotExist()
    }

    @Test
    fun `it shows the all time total, the week and each source`() {
        compose.setContent { SpaceFreedScreen(records, today = today) }

        compose.onNodeWithText(size(2_340_000_000)).assertIsDisplayed()
        compose.onNodeWithText("7 days").assertIsSelected()
        compose.onNodeWithText("${size(340_000_000)} in the last 7 days").assertIsDisplayed()
        compose.onNodeWithText("Highest bar: Dec 2, ${size(300_000_000)}").assertIsDisplayed()
        for ((label, bytes) in listOf("Deleted photos" to 300_000_000L, "Deleted videos" to 2_000_000_000L, "Compressed photos" to 40_000_000L, "Compressed videos" to 0L)) {
            compose.onNode(hasText(label) and hasText(size(bytes))).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `deleted files have a row of their own`() {
        compose.setContent { SpaceFreedScreen(listOf(Freed(today, FreedKind.DELETED_FILES, 70_000_000)), today = today) }

        compose.onNode(hasText("Deleted files") and hasText(size(70_000_000))).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the chart tells a screen reader the total and the highest bar of the period chosen`() {
        compose.setContent { SpaceFreedScreen(records, today = today) }
        compose.onNodeWithContentDescription("${size(340_000_000)} in the last 7 days · Highest bar: Dec 2, ${size(300_000_000)}").assertIsDisplayed()

        compose.onNodeWithText("30 days").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("${size(2_340_000_000)} in the last 30 days · Highest bar: Nov 14, ${size(2_000_000_000)}").assertIsDisplayed()

        compose.onNodeWithTag("space_freed_chart").assertIsDisplayed()
        compose.onAllNodesWithText("All time")[1].performClick()
        compose.onNodeWithText("${size(2_340_000_000)} since the first record").assertIsDisplayed()
        compose.onNodeWithText("Highest bar: Nov 2026, ${size(2_000_000_000)}").assertIsDisplayed()
        compose.onNodeWithText("Jul 2026").assertIsDisplayed()
        compose.onNodeWithText("Dec 2026").assertIsDisplayed()
    }

    @Test
    fun `a period with nothing freed says so`() {
        compose.setContent { SpaceFreedScreen(listOf(records.first()), today = today) }

        compose.onNodeWithText("Nothing freed in this period.").assertIsDisplayed()
        assert("Nothing freed in this period." in chartDescription())
    }

    @Test
    fun `settings shows the total on its row, which opens the screen`() {
        var opened = false
        val state = ReviewState(spaceFreed = listOf(Freed(today, FreedKind.DELETED_PHOTOS, 2_340_000_000)))
        compose.setContent { SettingsList(state, null, SettingsActions(onOpen = { opened = it == Screen.SpaceFreed })) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Space freed"))
        compose.onNodeWithText("${size(2_340_000_000)} in all").assertIsDisplayed()
        compose.onNodeWithText("Space freed").performClick()

        assertEquals(true, opened)
    }

    @Test
    fun `settings says when nothing is freed yet`() {
        compose.setContent { SettingsList(ReviewState(spaceFreed = emptyList()), null, SettingsActions()) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Space freed"))
        compose.onNodeWithText("No space freed yet").assertIsDisplayed()
    }

    @Test
    fun `it opens from settings with the history the app kept, and back returns there`() {
        app.spaceFreed.add(listOf(Freed(LocalDate.now(), FreedKind.DELETED_PHOTOS, 5_000_000)))
        // viewModel() caches the first Application it sees, which is stale after another test class.
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }
        compose.onNodeWithContentDescription("Settings").performClick()
        awaitText("Suggestions")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Space freed"))
        compose.onNodeWithText("${size(5_000_000)} in all").assertIsDisplayed()

        compose.onNodeWithText("Space freed").performClick()
        awaitText("${size(5_000_000)} in the last 7 days")
        assertEquals(Screen.SpaceFreed, model.state.value.screen)
        // A page of Settings, so the bar is away.
        compose.onNodeWithText("Storage").assertDoesNotExist()

        // Freed while the screen was open, as by a scan's purge: the row has it on the way back.
        app.spaceFreed.add(listOf(Freed(LocalDate.now(), FreedKind.DELETED_PHOTOS, 2_000_000)))
        compose.onNodeWithContentDescription("Back").performClick()
        awaitText("${size(7_000_000)} in all")
        assertEquals(Screen.Settings, model.state.value.screen)
    }

    /** Navigation runs on the view model scope, so the screen changes after the click returns. */
    private fun awaitText(text: String) = compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
