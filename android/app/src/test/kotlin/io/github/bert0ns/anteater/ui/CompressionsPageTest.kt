package io.github.bert0ns.anteater.ui

import android.os.PowerManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanProgress
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalTime

/** The queue of compressions: what each batch shows and asks (#580). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class CompressionsPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val batches = RecordingBatches()
    private val haptics = RecordingHaptics()
    private var progress by mutableStateOf<ScanProgress?>(null)

    private fun model() = CompressViewModel(app, batches, photos = { emptyList() }, videos = { null }, encodesHlg = { true }, retentionDays = { 30 })

    private fun show() {
        val model = model()
        compose.setContent { CompositionLocalProvider(LocalHapticFeedback provides haptics) { CompressionsPage(model, progress, {}) } }
    }

    private fun awaitText(text: String, substring: Boolean = false) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun scrollTo(text: String) = scrollTo(hasText(text))

    private fun scrollTo(node: SemanticsMatcher) = compose.waitUntil(5_000) {
        val scrolling = compose.onAllNodes(hasScrollAction())
        scrolling.fetchSemanticsNodes().indices.any { runCatching { scrolling[it].performScrollToNode(node) }.isSuccess }
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(app, bytes)

    private fun exempt() = shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)

    @Test
    fun `with the battery exemption scheduling asks for nothing`() {
        exempt()
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show()
        awaitText("Paused, 7 of 12 left")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("always run in the background", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(1, batches.scheduledResumes.size)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `only a scheduled batch of videos warns that it may start over, until the user gives the exemption`() {
        val state = BatchState.Scheduled(LocalTime.of(23, 0), charging = false, done = 0, total = 2, savedBytes = 0)
        batches.list.value = listOf(Batch(1, MediaType.IMAGE, state), Batch(2, MediaType.VIDEO, state))
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { CompressionsPage(model(), null, {}) } }
        awaitText("The phone can stop the compression", substring = true)
        compose.onAllNodesWithText("The phone can stop the compression", substring = true).assertCountEquals(1)

        exempt()
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }

        compose.waitUntil(5_000) { compose.onAllNodesWithText("The phone can stop the compression", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `a scheduled batch takes the page with its time, the charger and the files left, and starts now or cancels on request`() {
        batches.mutableState.value = BatchState.Scheduled(LocalTime.of(23, 0), charging = true, done = 0, total = 12, savedBytes = 0)
        show()

        awaitText("Starts after 11:00", substring = true)
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("12 of 12 left").assertExists()
        compose.onNodeWithText("saved so far", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Start now").performClick()
        compose.onNodeWithContentDescription("Cancel the scheduled compression").performClick()

        assertEquals(1, batches.startNows)
        assertEquals(1, batches.cancels)
    }

    @Test
    fun `a scheduled resume shows the saving so far`() {
        batches.mutableState.value = BatchState.Scheduled(LocalTime.of(7, 30), charging = false, done = 5, total = 12, savedBytes = 412_000_000)
        show()

        awaitText("Starts after 7:30", substring = true)
        compose.onNodeWithText("while charging", substring = true).assertDoesNotExist()
        compose.onNodeWithText("7 of 12 left").assertExists()
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
    }

    @Test
    fun `Schedule on a paused batch schedules its resume`() {
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show()
        awaitText("Paused, 7 of 12 left")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Wait for the charger").performScrollTo().performClick()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = true)), batches.scheduledResumes)
    }

    @Test
    fun `a running batch shows its progress, the saving so far and a heat pause, and pauses on request`() {
        batches.mutableState.value = BatchState.Running(3, 12, 412_000_000, paused = true)
        show()

        awaitText("Compressing 4 of 12")
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
        compose.onNodeWithText("Paused while the phone cools down.").assertExists()
        compose.onNodeWithText("Pause").performClick()

        assertEquals(1, batches.pauses)
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.types)
    }

    @Test
    fun `a paused batch takes the page with the files left and the saving so far, and resumes or ends on request`() {
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show()

        awaitText("Paused, 7 of 12 left")
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("End batch").performClick()

        assertEquals(1, batches.resumes)
        assertEquals(1, batches.ends)
        assertEquals(listOf(HapticFeedbackType.Confirm, HapticFeedbackType.SegmentTick), haptics.types)
    }

    @Test
    fun `a batch waiting for a scan shows the scan's phase, and nothing that contradicts it`() {
        batches.mutableState.value = BatchState.WaitingForScan(2)
        progress = ScanProgress("detectors", 12, 100)
        show()

        awaitText("Waiting for the scan to finish. The compression starts by itself afterwards.")
        compose.onNodeWithText("Phase 3 of 5 · Analyzing the images").assertExists()
        compose.onNodeWithText("A compression is running", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a declined request to mark the favourites again is told on the result, and an accepted one says nothing`() {
        val result = BatchResult(3, 3, emptyMap(), 100, emptyList(), favorites = listOf("/p/a.jpg", "/p/b.jpg"))
        batches.mutableState.value = BatchState.Finished(result)
        show()

        awaitText("3 photos compressed")
        compose.onNodeWithText("2 photos lost their favourite flag", substring = true).assertDoesNotExist()
        batches.mutableState.value = BatchState.Finished(result, favoritesLost = 2)
        awaitText("2 photos lost their favourite flag, because the request to mark them again was declined")
        batches.mutableState.value = BatchState.Finished(result, favoritesLost = 1)
        awaitText("1 photo lost its favourite flag, because the request to mark it again was declined")
    }

    @Test
    fun `Done comes first on the result, with Undo after it`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(3, 3, emptyMap(), 1_000_000, emptyList()))
        show()
        awaitText("3 photos compressed")

        val done = compose.onNodeWithText("Done").fetchSemanticsNode().boundsInRoot
        val undo = compose.onNodeWithText("Restore originals").fetchSemanticsNode().boundsInRoot
        assertTrue("$done before $undo", done.right <= undo.left || done.bottom <= undo.top)
    }

    @Test
    fun `a finished batch shows the real saving, what was refused and one Undo, and leaves the queue with it`() {
        val result = BatchResult(14, 10, mapOf(Refusal.NOT_SMALLER to 2, Refusal.LOW_MEMORY to 1), 1_300_000_000, emptyList())
        batches.mutableState.value = BatchState.Finished(result)
        show()

        awaitText("10 photos compressed")
        compose.onNodeWithText("Saved ${size(1_300_000_000)}").assertExists()
        compose.onNodeWithText("2 photos did not get smaller, so they were left as they were").assertExists()
        compose.onNodeWithText("1 photo needed more free memory than the phone had, so it was left as it was").assertExists()
        compose.onNodeWithText("The originals stay in the Anteater trash for 30 days, and Restore originals puts them back.").assertExists()
        compose.onNodeWithText("Restore originals").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("10 photos compressed").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("No compressions.").assertExists()
        assertEquals(listOf(result), batches.undone)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
    }

    @Test
    fun `an undo that waits for a scan says so, cannot be asked twice, and ends with the batch gone`() {
        batches.undoGate = CompletableDeferred()
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, emptyList()))
        show()
        awaitText("1 photo compressed")

        compose.onNodeWithText("Restore originals").performClick()

        awaitText("Putting the originals back. This waits for a scan or a compression that is running, which can take minutes.")
        compose.onNodeWithText("Restore originals").assertIsNotEnabled()
        compose.onNodeWithText("Done").assertIsNotEnabled()
        assertEquals(1, batches.undone.size)
        batches.undoGate!!.complete(Unit)

        awaitText("No compressions.")
        compose.onAllNodesWithText("Putting the originals back", substring = true).assertCountEquals(0)
    }

    @Test
    fun `Done closes the result and leaves an empty queue`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, emptyList()))
        show()
        awaitText("1 photo compressed")

        compose.onNodeWithText("Done").performClick()

        awaitText("No compressions.")
        compose.onAllNodesWithText("Restore originals").assertCountEquals(0)
    }

    @Test
    fun `originals an undo could not put back are said`() {
        batches.stayed = listOf(MediaRef("/p/x.jpg", 1, 1))
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, listOf(MediaRef("/p/x.jpg", 1, 1))))
        show()
        awaitText("1 photo compressed")

        compose.onNodeWithText("Restore originals").performClick()

        awaitText("1 original stayed in the trash, because another file took its place. Restore it from the trash.")
    }

    @Test
    fun `a finished batch of videos counts videos and words their refusals`() {
        val result = BatchResult(6, 2, mapOf(VideoRefusal.PQ to 1, VideoRefusal.LOW_SPACE to 2), 100, emptyList(), mediaType = MediaType.VIDEO)
        batches.mutableState.value = BatchState.Finished(result, favoritesLost = 1)
        show()

        awaitText("2 videos compressed")
        compose.onNodeWithText("1 HDR10 or HDR10+ video would have lost its HDR, so it was left as it was").assertExists()
        compose.onNodeWithText("2 videos needed more free storage than the phone had, so they were left as they were").assertExists()
        compose.onNodeWithText("1 video was not reached and stays as it was").assertExists()
        compose.onNodeWithText("1 video lost its favourite flag, because the request to mark it again was declined").assertExists()
    }

    @Test
    fun `a batch stopped before it reached some photos says so`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(5, 2, mapOf(Refusal.NOT_SMALLER to 1), 100, emptyList()))
        show()

        awaitText("2 photos were not reached and stay as they were")
    }

    @Test
    fun `a finished batch with nothing compressed offers no Undo`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 0, mapOf(Refusal.FAILED to 1), 0, emptyList()))
        show()

        awaitText("0 photos compressed")
        compose.onAllNodesWithText("Restore originals").assertCountEquals(0)
    }

    @Test
    fun `the queue shows each batch with its kind, the one that waits its turn with Pause, and a result beside them`() {
        batches.list.value = listOf(
            Batch(1, MediaType.IMAGE, BatchState.Finished(BatchResult(2, 2, emptyMap(), 1_000, emptyList()))),
            Batch(2, MediaType.IMAGE, BatchState.Running(1, 4, 1_000)),
            Batch(3, MediaType.VIDEO, BatchState.Queued(0, 3, 0)),
            Batch(4, MediaType.IMAGE, BatchState.Scheduled(LocalTime.of(23, 0), charging = false, done = 0, total = 5, savedBytes = 0)),
        )
        show()

        awaitText("2 photos compressed")
        compose.onNodeWithText("Compressing 2 of 4").assertExists()
        scrollTo("Starts after the compressions before it")
        compose.onNodeWithText("3 of 3 left").assertExists()
        scrollTo(hasText("Starts after 11:00", substring = true))
        assertEquals(3, compose.onAllNodesWithText("Photos").fetchSemanticsNodes().size)
        compose.onNodeWithText("Videos").assertExists()
    }
}
