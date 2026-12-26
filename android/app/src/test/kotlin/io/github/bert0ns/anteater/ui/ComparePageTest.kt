package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime

/** The compare page and the queue Storage opens, apart from the app around them (#721). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h960dp-xhdpi")
class ComparePageTest {
    @get:Rule
    val compose = createComposeRule()

    private val photo = CompressibleImage("/p/a.jpg", 9_000_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92))
    private val balanced = CompressibleImage("/p/balanced.jpg", 2_000_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 85, marker = Marker(1, "balanced", null)))

    @Test
    fun `the page says how many of the selection it takes, why the others stay, and that Smallest would take one`() {
        val state = CompressState(loaded = true, fromStorage = true, photos = listOf(photo), compressed = listOf(balanced), selected = setOf(photo.path, balanced.path), others = StorageOthers(inQueue = 1, unsupported = 2))
        compose.setContent { CompareContent(state, busy = false, CompareActions()) }

        compose.onNodeWithText("4 photos stay as they are").assertExists()
        compose.onNodeWithText("• 1 already in the compression queue").assertExists()
        compose.onNodeWithText("• 2 of a kind that cannot be compressed safely").assertExists()
        compose.onNodeWithText("Smallest would compress 1 of them.").assertExists()
        // The title and the button, as Storage writes it.
        compose.onAllNodesWithText("Compress 1 of 5").assertCountEquals(2)
    }

    @Test
    fun `a list that cannot be read offers to try again`() {
        var retries = 0
        compose.setContent { CompareContent(CompressState(fromStorage = true, failed = true), busy = false, CompareActions(onRetry = { retries++ })) }

        compose.onNodeWithText("The files could not be read.").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()

        assertEquals(1, retries)
    }

    @Test
    fun `originals an undo left in the trash are told once, on any page but the queue's, which says it itself`() {
        val batches = RecordingBatches().apply { stayed = listOf(MediaRef("/p/a.jpg", 1, 1)) }
        val model = CompressViewModel(ApplicationProvider.getApplicationContext<AnteaterApp>(), batches, photos = { emptyList() }, favorites = { emptySet() }, videos = { null }, encodesHlg = { true }, retentionDays = { 30 })
        var queueOpen by mutableStateOf(true)
        compose.setContent {
            val snackbar = remember { SnackbarHostState() }
            StayedInTrashNotice(model, queueOpen, snackbar)
            SnackbarHost(snackbar)
        }
        val message = "1 original stayed in the trash, because another file took its place. Restore it from the trash."

        model.undo(BatchResult(1, 1, emptyMap(), 1, emptyList()))
        compose.waitForIdle()
        compose.onNodeWithText(message).assertDoesNotExist()
        assertEquals(1, model.state.value.stayedUntold)

        // Seen on the queue page, it is not said again.
        model.stayedTold()
        queueOpen = false
        compose.waitForIdle()
        compose.onNodeWithText(message).assertDoesNotExist()

        // Undone while the user was elsewhere.
        model.undo(BatchResult(2, 2, emptyMap(), 1, emptyList()))
        compose.waitUntil { model.state.value.stayedUntold > 0 }
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(20_000)
        compose.onNodeWithText(message).assertDoesNotExist()
        assertEquals(0, model.state.value.stayedUntold)
    }

    @Test
    fun `the queue gives no pause hint when every batch waits for its time`() {
        var states by mutableStateOf<List<BatchState>>(listOf(BatchState.Scheduled(LocalTime.of(23, 0), true, 0, 2, 0)))
        compose.setContent { CompressionsContent(states.mapIndexed { i, state -> Batch(i + 1L, MediaType.IMAGE, state) }, CompressState(), null, BatchActions(), {}, {}) }
        val hint = "Pausing waits for the photo in progress."

        compose.onNodeWithText(hint, substring = true).assertDoesNotExist()

        states = states + BatchState.Running(1, 3, 0)
        compose.onNodeWithText(hint, substring = true).assertExists()
    }

    @Test
    fun `the queue ignores taps while the cards move up after one leaves`() {
        val result = BatchResult(total = 1, compressed = 1, refused = emptyMap(), savedBytes = 1, originals = emptyList())
        var batches by mutableStateOf(listOf(Batch(1, MediaType.IMAGE, BatchState.Finished(result)), Batch(2, MediaType.IMAGE, BatchState.Finished(result.copy(total = 2)))))
        val dismissed = mutableListOf<Long>()
        val actions = BatchActions(onDismiss = { id ->
            dismissed += id
            batches = batches.filterNot { it.id == id }
        })
        compose.mainClock.autoAdvance = false
        compose.setContent { CompressionsContent(batches, CompressState(), null, actions, {}, {}) }
        fun tapFirstDone() {
            compose.onAllNodesWithText("Done").onFirst().performClick()
            compose.mainClock.advanceTimeBy(50)
        }

        tapFirstDone()
        assertEquals(listOf(1L), dismissed)
        // The second tap of a double tap lands on the card that moved up.
        tapFirstDone()
        assertEquals(listOf(1L), dismissed)

        compose.mainClock.advanceTimeBy(PAGE_SETTLE_MILLIS)
        tapFirstDone()
        assertEquals(listOf(1L, 2L), dismissed)
    }
}
