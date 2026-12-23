package io.github.bert0ns.anteater.ui

import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.text.format.Formatter
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.Marker
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.compress.estimatedSaving
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Keeps what the screen asks of the queue of batches. Most tests show one batch, through [mutableState]. */
class RecordingBatches(initial: BatchState? = null) : CompressBatches {
    val list = MutableStateFlow<List<Batch>>(emptyList())
    override val state: StateFlow<List<Batch>> = list

    /** The one batch's state, or null for an empty queue: setting it shows that one batch. */
    inner class One {
        var value: BatchState?
            get() = list.value.singleOrNull()?.state
            set(state) {
                list.value = listOfNotNull(state?.let { Batch(1, (it as? BatchState.Finished)?.result?.mediaType ?: MediaType.IMAGE, it) })
            }
    }

    val mutableState = One()

    init {
        mutableState.value = initial
    }

    val started = mutableListOf<Pair<List<String>, CompressionLevel>>()
    val startedVideos = mutableListOf<Triple<List<String>, ResolutionCap, FrameRateCap>>()
    var pauses = 0
    var resumes = 0
    var ends = 0
    var startNows = 0
    var cancels = 0
    val dismissed = mutableListOf<Long>()

    /** The paths the batches hold, which the list leaves out. */
    var held: Set<String> = emptySet()

    /** The schedule of each batch started for later, and of each paused one scheduled to resume. */
    val scheduled = mutableListOf<BatchSchedule>()
    val scheduledResumes = mutableListOf<BatchSchedule>()
    val undone = mutableListOf<BatchResult>()
    var stayed: List<MediaRef> = emptyList()

    /** Holds an undo until the test lets it go, as a running scan does. */
    var undoGate: CompletableDeferred<Unit>? = null

    override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?): Boolean {
        started += paths to level
        schedule?.let { scheduled += it }
        return true
    }

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?): Boolean {
        startedVideos += Triple(paths, resolution, frameRate)
        schedule?.let { scheduled += it }
        return true
    }

    override fun schedule(id: Long, schedule: BatchSchedule) {
        scheduledResumes += schedule
    }

    override fun startNow(id: Long) {
        startNows++
    }

    override fun cancelSchedule(id: Long) {
        cancels++
    }

    override fun pause(id: Long) {
        pauses++
    }

    override fun resume(id: Long) {
        resumes++
    }

    override fun end(id: Long) {
        ends++
    }

    override fun dismiss(id: Long) {
        dismissed += id
        list.value = list.value.filterNot { it.id == id }
    }

    override suspend fun undo(result: BatchResult): List<MediaRef> {
        undone += result
        undoGate?.await()
        list.value = list.value.filterNot { (it.state as? BatchState.Finished)?.result == result }
        return stayed
    }

    override fun held() = held
}

private fun jpeg(path: String, size: Long, width: Int = 4000, height: Int = 3000, info: JpegInfo = JpegInfo(JpegStatus.ELIGIBLE, quality = 92)) = CompressibleImage(path, size, width, height, info)

// The gesture text is the image's description: on screen the handle shows it.
private const val COMPARE = "Original on the left, compressed at the chosen level on the right. Drag the handle to move the line. Pinch to zoom, drag to move the photo, double tap to see the whole photo."
private const val SLIDER = "Comparison line. The original is on its left, the compressed copy on its right."

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class CompressScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val big = jpeg("/sdcard/DCIM/IMG_1.jpg", 24_000_000, 16320, 12240, JpegInfo(JpegStatus.ELIGIBLE, quality = 94, losses = Losses(reEdit = true, xmp = true)))
    private val middle = jpeg("/sdcard/DCIM/IMG_2.jpg", 6_200_000)
    private val before = jpeg("/sdcard/DCIM/IMG_3.jpg", 4_100_000, info = JpegInfo(JpegStatus.ELIGIBLE, quality = 85, marker = Marker(1, "balanced", "2026-11-01T10:00:00Z")))
    private val batches = RecordingBatches()
    private val haptics = RecordingHaptics()
    private val previewFile by lazy { File(folder.root, "preview.jpg").apply { writeBytes(ByteArray(1500)) } }
    private val refusals = mutableMapOf<String, Refusal>()

    // The video tiles loop and play: fakes, since Robolectric decodes no video and a real ExoPlayer hangs its release (#467).
    private val players = Players()
    private val clips = FakeClips()

    private var videoList: List<CompressibleVideo>? = emptyList()

    private fun model(vararg photos: CompressibleImage, favorites: Set<String> = emptySet()) = CompressViewModel(
        app,
        batches,
        photos = { photos.toList() },
        favorites = { favorites },
        videos = { videoList },
        encodesHlg = { true },
        retentionDays = { 30 },
        preview = { original, _, out ->
            previewFile.copyTo(out, overwrite = true)
            refusals[original.name]
        },
        previewFiles = List(MAX_COMPARED) { File(folder.root, "out$it.jpg") },
        videoPreview = { video, resolution, frameRate, out -> videoPreview(video, resolution, frameRate, out) },
    )

    // Robolectric has no codec to encode a clip with.
    private var videoPreview: suspend (MediaRef, ResolutionCap, FrameRateCap, File) -> VideoPreview = { _, _, _, _ -> VideoPreview.Refused(VideoRefusal.FAILED) }

    private var progress by mutableStateOf<ScanProgress?>(null)

    private fun show(model: CompressViewModel) {
        compose.setContent { CompositionLocalProvider(LocalHapticFeedback provides haptics, LocalPlayerFactory provides players.factory, LocalClips provides { clips }) { CompressScreen(model, progress) } }
    }

    private fun awaitText(text: String, substring: Boolean = false) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    /** Scrolls the page until [text] is on screen, once the list has loaded. */
    private fun scrollTo(text: String) = scrollTo(hasText(text))

    /** Scrolls whichever scrolling part holds [node], the queue or the list, until it is on screen. */
    private fun scrollTo(node: SemanticsMatcher) = compose.waitUntil(5_000) {
        val scrolling = compose.onAllNodes(hasScrollAction())
        scrolling.fetchSemanticsNodes().indices.any { runCatching { scrolling[it].performScrollToNode(node) }.isSuccess }
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(app, bytes)

    private fun tile(name: String) = compose.onNodeWithContentDescription(name, substring = true)

    @Test
    fun `no photo is preselected, and the photos come largest first with their size and resolution`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")

        tile("IMG_1.jpg").assertIsNotSelected()
        tile("IMG_2.jpg").assertIsNotSelected()
        compose.onAllNodesWithText("Continue with", substring = true).assertCountEquals(0)
        // The index gives them largest first, and the page keeps that order.
        assertTrue(tile("IMG_1.jpg").fetchSemanticsNode().boundsInRoot.left < tile("IMG_2.jpg").fetchSemanticsNode().boundsInRoot.left)
        compose.onNodeWithContentDescription("IMG_1.jpg, 16320 × 12240 pixels, ${size(24_000_000)}. Not selected").assertExists()
        compose.onNodeWithContentDescription("IMG_2.jpg, 4000 × 3000 pixels, ${size(6_200_000)}. Not selected").assertExists()
    }

    private fun slider() = compose.onNodeWithContentDescription("Level")

    private fun stop(index: Int) = compose.runOnUiThread { slider().fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!(index.toFloat()) }

    private fun stateDescription() = slider().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun `the level starts on Balanced, with the ends named as the levels and the numbers for a screen reader only`() {
        show(model(big))
        awaitText("1 photo, largest first")

        assertEquals("Balanced, Quality 85, up to 50 MP", stateDescription())
        compose.onNodeWithText("Balanced").assertExists()
        compose.onNodeWithText("Quality 85", substring = true).assertDoesNotExist()
        assertTrue(compose.onNodeWithText("High quality").fetchSemanticsNode().boundsInRoot.left < compose.onNodeWithText("Smallest").fetchSemanticsNode().boundsInRoot.left)
    }

    @Test
    fun `each stop says its exact numbers, and a screen reader hears them with the level name`() {
        val model = model(big)
        show(model)
        awaitText("1 photo, largest first")
        val info = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0f..2f, info.range)
        assertEquals(1, info.steps)
        assertEquals(1f, info.current)

        stop(0)
        compose.waitForIdle()
        assertEquals("High quality, Quality 90, full resolution", stateDescription())
        compose.onAllNodesWithText("High quality").assertCountEquals(2) // the level's name and the slider's end
        assertEquals(CompressionLevel.HIGH, model.state.value.level)
        stop(2)
        compose.waitForIdle()
        assertEquals("Smallest, Quality 80, up to 12 MP", stateDescription())
        compose.onAllNodesWithText("Smallest").assertCountEquals(2)
        assertEquals(CompressionLevel.SMALLEST, model.state.value.level)
    }

    @Test
    fun `a screen reader moves one stop at a time, and each new stop ticks once`() {
        show(model(big))
        awaitText("1 photo, largest first")
        haptics.types.clear()

        // What increment and decrement send: the value one step on each side of the current one.
        stop(2)
        stop(2)
        compose.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
        stop(1)
        stop(0)
        compose.waitForIdle()
        assertEquals(List(3) { HapticFeedbackType.SegmentTick }, haptics.types)
        assertEquals(0f, slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
    }

    @Test
    fun `a value between two stops snaps to the nearest one`() {
        val model = model(big)
        show(model)
        awaitText("1 photo, largest first")

        stop(0)
        compose.runOnUiThread { slider().fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!(1.4f) }
        compose.waitForIdle()

        assertEquals(CompressionLevel.BALANCED, model.state.value.level)
    }

    @Test
    fun `the chosen level survives a rotation`() {
        val model = model(big)
        var generation by mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics, LocalPlayerFactory provides players.factory, LocalClips provides { clips }) { key(generation) { CompressScreen(model, progress) } }
        }
        awaitText("1 photo, largest first")
        stop(2)
        compose.waitForIdle()

        // The view model outlives the activity: a new composition reads the level from it.
        generation++
        awaitText("1 photo, largest first")

        assertEquals("Smallest, Quality 80, up to 12 MP", stateDescription())
    }

    @Test
    fun `continuing needs photos, and the saving of the chosen level shows once photos are selected`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        compose.onAllNodesWithText("Saves about", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Continue with", substring = true).assertCountEquals(0)

        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").assertIsEnabled()
        compose.onAllNodesWithText("Saves about", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Saves about ${size(estimatedSaving(big.size, big.width, big.height, 94, CompressionLevel.BALANCED))}").assertExists()
        stop(2)
        compose.onNodeWithText("Saves about ${size(estimatedSaving(big.size, big.width, big.height, 94, CompressionLevel.SMALLEST))}").assertExists()
        compose.onAllNodesWithText("Saves about", substring = true).assertCountEquals(1)
    }

    @Test
    fun `select all picks the photos not compressed yet and leaves the compressed ones`() {
        show(model(big, middle, before))
        awaitText("2 photos, largest first")

        compose.onNodeWithText("Select all").performClick()

        tile("IMG_1.jpg").assertIsSelected()
        tile("IMG_2.jpg").assertIsSelected()
        compose.onNodeWithText("Deselect all").assertExists()
        scrollTo("Already compressed (1)")
        compose.onNodeWithText("Already compressed (1)").performClick()
        scrollTo(hasContentDescription("IMG_3.jpg", substring = true))
        tile("IMG_3.jpg").assertIsNotSelected()
    }

    @Test
    fun `the compressed photos are collapsed, and show the level from the marker`() {
        show(model(big, before))
        scrollTo("Already compressed (1)")
        compose.onAllNodesWithText("You already compressed these images once.", substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription("IMG_3.jpg").assertCountEquals(0)

        compose.onNodeWithText("Already compressed (1)").performClick()

        scrollTo("You already compressed these images once. If you want, you can compress them again.")
        scrollTo(hasContentDescription("IMG_3.jpg", substring = true))
        tile("IMG_3.jpg").assertExists()
        compose.onNodeWithContentDescription("IMG_3.jpg, 4000 × 3000 pixels, ${size(4_100_000)}. Compressed before at Balanced. Not selected").assertExists()
    }

    @Test
    fun `an info icon beside the count opens two short lists of what is compressed and what is not`() {
        compose.setContent { CompressContent(CompressState(loaded = true, photos = listOf(big)), emptyList(), hdrSupported = true, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

        compose.onNodeWithContentDescription("What can be compressed").performClick()

        compose.onNodeWithText("• JPEG, WebP, PNG and HEIC photos (PNGs are saved as WebP, HEIC photos stay HEIC)").assertExists()
        compose.onNodeWithText("• Ultra HDR JPEG photos").assertExists()
        compose.onNodeWithText("• Motion Photos and animated images, whose video or animation would be lost").assertExists()
        compose.onNodeWithText("HDR photos, on this version", substring = true).assertDoesNotExist()
    }

    @Test
    fun `below Android 14 the sheet says HDR photos are not compressed`() {
        compose.setContent { CompressContent(CompressState(loaded = true, photos = listOf(big)), emptyList(), hdrSupported = false, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

        compose.onNodeWithContentDescription("What can be compressed").performClick()

        compose.onNodeWithText("• HDR photos, on this version of Android").assertExists()
        compose.onNodeWithText("• Ultra HDR JPEG photos").assertDoesNotExist()
    }

    @Test
    fun `an empty page shows only why and the link to what is supported`() {
        compose.setContent { CompressContent(CompressState(loaded = true), emptyList(), hdrSupported = true, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

        compose.onNodeWithText("No photos to compress. They show up here after a scan.").assertExists()
        compose.onNodeWithContentDescription("Level").assertDoesNotExist()
        compose.onNodeWithText("photos, largest first", substring = true).assertDoesNotExist()
        compose.onNodeWithText("What can be compressed").performClick()
        compose.onNodeWithText("• JPEG, WebP, PNG and HEIC photos (PNGs are saved as WebP, HEIC photos stay HEIC)").assertExists()
    }

    @Test
    fun `a tile shows the size only`() {
        compose.setContent { CompressContent(CompressState(loaded = true, photos = listOf(big)), emptyList(), hdrSupported = true, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

        compose.onNodeWithText("16320 × 12240", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a batch with no real loss lists none, in one sentence`() {
        show(model(middle))
        awaitText("1 photo, largest first")
        compose.onNodeWithText("Select all").performClick()

        compose.onNodeWithText("Continue with 1 photo").performClick()

        awaitText("Compress 1 photo?")
        compose.onNodeWithText("The date, the place, the camera details and the shooting mode info are kept.").assertExists()
        compose.onNodeWithText("The compressed copy also loses:").assertDoesNotExist()
        compose.onAllNodesWithText("Revert", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("other apps saved", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the summary names the loss, counts the photos that have it, and shows a real before and after`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        compose.onNodeWithText("Select all").performClick()
        stop(2)

        compose.onNodeWithText("Continue with 2 photos").performClick()

        awaitText("Compress 2 photos?")
        compose.onNodeWithText("The date, the place, the camera details and the shooting mode info are kept.").assertExists()
        compose.onNodeWithText("The compressed copy also loses:").assertExists()
        compose.onNodeWithText("• Samsung Gallery's Revert, for 1 edited photo this level scales down").assertExists()
        compose.onNodeWithText("• The edits, ratings, keywords, captions and people tags that other apps saved, in 1 photo").assertExists()
        compose.onAllNodesWithText("Re-blurring", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Content credentials", substring = true).assertCountEquals(0)
        compose.onNodeWithText("All of it comes back only by restoring the original from the Anteater trash, within 30 days.").assertExists()
        // The level and its saving on one line, and the slider to change it.
        compose.onAllNodesWithText("Smallest").assertCountEquals(4) // the name and the slider's end, on the page and in the summary
        compose.onAllNodesWithText("Saves about", substring = true).assertCountEquals(2)
        // The largest selected photo, compressed for real: the preview is its size 24 MB / 1.5 kB and the level's resolution.
        awaitText("Compressed • ${size(1500)} • 4000 × 3000")
        compose.onNodeWithText("Original • ${size(24_000_000)} • 16320 × 12240").assertExists()
    }

    @Test
    fun `a photo that cannot be compressed has no preview but the summary stays`() {
        refusals["IMG_1.jpg"] = Refusal.NOT_SMALLER
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        stop(0)

        compose.onNodeWithText("Continue with 1 photo").performClick()

        awaitText("This photo cannot be compressed at this level, so there is no preview. It would be left as it is.")
        compose.onNodeWithText("Compress 1 photo").assertIsEnabled()
    }

    @Test
    fun `the preview is one image under a line, and a pinch zooms both layers`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").performClick()
        awaitText("Compressed •", substring = true)
        compose.onAllNodesWithContentDescription(COMPARE).assertCountEquals(1)
        fun zoom() = compose.onNodeWithContentDescription(COMPARE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Zoom: 2% of full resolution", zoom())

        compose.onNodeWithContentDescription(COMPARE).performTouchInput {
            pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 60, center.y), Offset(center.x + 60, center.y))
        }

        assertNotEquals("Zoom: 2% of full resolution", zoom())
    }

    private fun tab(description: String) = compose.onNodeWithContentDescription(description)

    @Test
    fun `up to three photos get a tab each, with their sizes read out, and the first shows while the others come`() {
        val third = jpeg("/sdcard/DCIM/IMG_4.jpg", 4_100_000)
        show(model(big, middle, third))
        awaitText("3 photos, largest first")
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 3 photos").performClick()

        awaitText("Compressed • ${size(1500)} • 8160 × 6120")
        compose.onNodeWithText("Original • ${size(24_000_000)} • 16320 × 12240").assertExists()
        compose.onNodeWithText("Before and after").assertDoesNotExist()
        for ((index, bytes) in listOf(24_000_000L, 6_200_000L, 4_100_000L).withIndex()) {
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo ${index + 1} of 3: ${size(bytes)} before, ${size(1500)} after").fetchSemanticsNodes().isNotEmpty() }
        }

        tab("Photo 2 of 3: ${size(6_200_000)} before, ${size(1500)} after").performClick()

        compose.onNodeWithText("Original • ${size(6_200_000)} • 4000 × 3000").assertExists()
        compose.onAllNodesWithText("Original • ${size(24_000_000)}", substring = true).assertCountEquals(0)
        // The photo on screen is the only one with layers, so the others hold no tiles.
        compose.onAllNodesWithContentDescription(COMPARE).assertCountEquals(1)
    }

    @Test
    fun `a single photo has no tabs`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").performClick()
        awaitText("Compressed •", substring = true)

        compose.onAllNodesWithText("Photo 1").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Photo 1 of 1", substring = true).assertCountEquals(0)
    }

    @Test
    fun `more than three photos compare the largest, the middle one and the smallest, and say so`() {
        val photos = many(5)
        show(model(*photos.toTypedArray()))
        awaitText("5 photos, largest first")
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 5 photos").performClick()

        for (index in 1..3) compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo $index of 3", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Photo 4", substring = true).assertCountEquals(0)
        tab("Photo 3 of 3: ${size(photos[4].size)} before, ${size(1500)} after").performClick()
        compose.onNodeWithText("Original • ${size(photos[4].size)} • 4000 × 3000").assertExists()
    }

    @Test
    fun `a tab says when its photo is refused, and the others keep their preview`() {
        refusals["IMG_2.jpg"] = Refusal.NOT_SMALLER
        show(model(big, middle))
        awaitText("2 photos, largest first")
        compose.onNodeWithText("Select all").performClick()
        stop(2)
        compose.onNodeWithText("Continue with 2 photos").performClick()

        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo 2 of 2: ${size(6_200_000)} before, cannot be compressed at this level").fetchSemanticsNodes().isNotEmpty() }
        tab("Photo 1 of 2: ${size(24_000_000)} before, ${size(1500)} after").assertExists()
        tab("Photo 2 of 2: ${size(6_200_000)} before, cannot be compressed at this level").performClick()
        awaitText("This photo cannot be compressed at this level, so there is no preview. It would be left as it is.")
        compose.onNodeWithText("Compress 2 photos").assertIsEnabled()
    }

    private val line = mutableFloatStateOf(0.5f)

    private fun zoomPanel(zoom: Zoom) = compose.setContent {
        CompositionLocalProvider(LocalHapticFeedback provides haptics) {
            Box(Modifier.size(200.dp)) { CompareSlider(File(folder.root, "none.jpg"), File(folder.root, "none2.jpg"), zoom, line, 1f, true) }
        }
    }

    private fun handle() = compose.onNodeWithContentDescription(SLIDER)

    private fun pinchOut() = compose.onNodeWithContentDescription(COMPARE).performTouchInput {
        pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 40, center.y), Offset(center.x + 40, center.y))
    }

    @Test
    fun `the zoom and its position stay after the fingers lift`() {
        val zoom = Zoom(IntSize(4000, 3000))
        zoomPanel(zoom)

        pinchOut()

        assertTrue(zoom.scale > 1f)
        assertTrue("the offset is ${zoom.offset}", zoom.offset.x.isFinite() && zoom.offset.y.isFinite())
        assertTrue(zoom.offset.x < 0f)
    }

    @Test
    fun `one finger pans while zoomed, and a double tap goes back to the whole photo`() {
        val zoom = Zoom(IntSize(4000, 3000))
        zoomPanel(zoom)
        pinchOut()
        val zoomed = zoom.offset

        compose.onNodeWithContentDescription(COMPARE).performTouchInput { swipe(Offset(150f, 50f), Offset(110f, 50f)) }

        assertTrue("panned from $zoomed to ${zoom.offset}", zoom.offset.x < zoomed.x)
        assertEquals(0.5f, line.floatValue)
        compose.onNodeWithContentDescription(COMPARE).performTouchInput { doubleClick(Offset(150f, 50f)) }
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
    }

    @Test
    fun `the handle moves the line, and a zoomed photo behind it does not pan`() {
        val zoom = Zoom(IntSize(4000, 3000))
        zoomPanel(zoom)
        pinchOut()
        val zoomed = zoom.offset

        val width = compose.onNodeWithContentDescription(COMPARE).fetchSemanticsNode().size.width
        handle().performTouchInput { swipe(center, Offset(center.x + 0.3f * width, center.y)) }

        assertEquals(0.8f, line.floatValue, 0.01f)
        assertEquals(zoomed, zoom.offset)
        assertTrue(zoom.scale > 1f)
    }

    @Test
    fun `the line gives a light tick on reaching either edge, once`() {
        zoomPanel(Zoom(IntSize(4000, 3000)))

        handle().performTouchInput { swipe(center, Offset(center.x + 150, center.y)) }
        assertEquals(1f, line.floatValue)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)

        handle().performTouchInput { swipe(center, Offset(center.x + 50, center.y)) }
        assertEquals(1, haptics.types.size)

        handle().performTouchInput { swipe(center, Offset(center.x - 300, center.y)) }
        assertEquals(0f, line.floatValue)
        assertEquals(2, haptics.types.size)
    }

    @Test
    fun `a screen reader hears which side is which and moves the line with increment and decrement`() {
        zoomPanel(Zoom(IntSize(4000, 3000)))
        val config = handle().fetchSemanticsNode().config

        assertEquals("Comparison line. The original is on its left, the compressed copy on its right.", config.getOrNull(SemanticsProperties.ContentDescription)?.single())
        assertEquals(0.5f, config[SemanticsProperties.ProgressBarRangeInfo].current)
        assertEquals(0f..1f, config[SemanticsProperties.ProgressBarRangeInfo].range)
        val set = config[SemanticsActions.SetProgress].action!!
        compose.runOnUiThread { set(0.6f) }
        assertEquals(0.6f, line.floatValue)
        assertEquals(0.6f, handle().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        assertTrue(haptics.types.isEmpty())
        compose.runOnUiThread { set(2f) }
        assertEquals(1f, line.floatValue)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
    }

    @Test
    fun `the handle is a target of 48 dp`() {
        zoomPanel(Zoom(IntSize(4000, 3000)))

        val bounds = handle().fetchSemanticsNode().boundsInRoot
        assertTrue("${bounds.width} x ${bounds.height}", bounds.width >= 47.5f && bounds.height >= 47.5f)
    }

    private fun many(count: Int, prefix: String = "IMG", info: JpegInfo = JpegInfo(JpegStatus.ELIGIBLE, quality = 92)) = List(count) { jpeg("/sdcard/DCIM/${prefix}_${"%03d".format(it)}.jpg", 100_000_000L - it, info = info) }

    private fun actionsOf(name: String) = tile(name).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    @Test
    fun `a long press opens the photo full screen, where a checkbox selects it and a swipe pages`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        assertTrue("Open full size" in actionsOf("IMG_1.jpg"))

        tile("IMG_1.jpg").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("16320 × 12240", substring = true).assertExists()
        compose.onNodeWithText("DCIM").assertExists() // the folder, not the path
        compose.onNodeWithText("Selected").assertIsOff().performClick()
        compose.onNodeWithText("Selected").assertIsOn()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.onNodeWithText("4000 × 3000", substring = true).assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
        tile("IMG_1.jpg").assertIsSelected()
        tile("IMG_2.jpg").assertIsNotSelected()
    }

    @Test
    fun `in the full screen photo a tap hides the bar and shows it again, with the checkbox in place`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        compose.onNodeWithText("DCIM").assertExists()

        tapPhoto()
        compose.onNodeWithText("DCIM").assertDoesNotExist()
        compose.onNodeWithText("Selected").assertExists()

        tapPhoto()
        compose.onNodeWithText("DCIM").assertExists()
    }

    @Test
    fun `one swipe down closes the full screen photo`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        compose.onNodeWithText("DCIM").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    /** A tap on the full screen photo, which waits to tell itself from a double tap. */
    private fun tapPhoto(gesture: TouchInjectionScope.() -> Unit = { click() }) {
        var doubleTap = 0L
        compose.onNodeWithTag("fullSize").performTouchInput {
            doubleTap = viewConfiguration.doubleTapTimeoutMillis
            gesture()
        }
        compose.mainClock.advanceTimeBy(doubleTap * 2)
        compose.waitForIdle()
    }

    /** A tap whose finger moves less than the touch slop, as a real one does. */
    private fun TouchInjectionScope.shakyTap() {
        down(center)
        moveBy(Offset(0f, viewConfiguration.touchSlop / 2))
        up()
    }

    private fun zoomFullSize() = compose.onNodeWithTag("fullSize").performTouchInput {
        pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 60, center.y), Offset(center.x + 60, center.y))
    }

    @Test
    fun `in the full screen photo, once zoomed, a tap whose finger moves a little hides the bar`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        zoomFullSize()

        tapPhoto { shakyTap() }

        compose.onNodeWithText("DCIM").assertDoesNotExist()
    }

    @Test
    fun `in the full screen photo a shaky double tap goes back to the whole photo, which a swipe down then closes`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        zoomFullSize()

        tapPhoto {
            shakyTap()
            advanceEventTime(100)
            shakyTap()
        }
        compose.onNodeWithText("DCIM").assertExists() // a double tap is not a tap
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `with a touch exploration service on, a swipe leaves the full screen photo alone, and a tap that says close closes it`() {
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithText("DCIM").assertExists()
        val photo = compose.onNode(hasContentDescription("IMG_1.jpg") and hasAnyAncestor(hasTestTag("fullSize")))
        assertEquals("Close", photo.fetchSemanticsNode().config[SemanticsActions.OnClick].label)

        tapPhoto()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a swipe up on a photo of the Compress page opens the file's details`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertExists()
        compose.onNodeWithText("IMG_1.jpg").assertExists()
    }

    @Test
    fun `in the full screen photo, once zoomed, a vertical pan neither hides the bar nor closes the view`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 60, center.y), Offset(center.x + 60, center.y))
        }

        repeat(3) { compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() } }
        compose.waitForIdle()

        compose.onNodeWithText("DCIM").assertExists()
        compose.onNodeWithTag("fullSize").assertExists()
    }

    @Test
    fun `in the full screen photo, once zoomed, a swipe up pans and does not bring the bar back`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")
        tile("IMG_1.jpg").performTouchInput { longClick() }
        tapPhoto()
        compose.onNodeWithText("DCIM").assertDoesNotExist()

        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 60, center.y), Offset(center.x + 60, center.y))
        }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("DCIM").assertDoesNotExist()
    }

    @Test
    fun `a screen reader opens the photo full screen with an action`() {
        show(model(big))
        awaitText("1 photo, largest first")

        tile("IMG_1.jpg").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)!!.first { it.label == "Open full size" }.action()
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertExists()
    }

    @Test
    fun `the list shows 50 photos at a time with its position, and Select all takes the current page only`() {
        val all = many(120)
        show(model(*all.toTypedArray()))
        awaitText("120 photos, largest first")

        compose.onNodeWithText("1 to 50 of 120").assertExists()
        tile("IMG_000.jpg").assertExists()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 50 photos").assertExists()

        compose.onAllNodesWithContentDescription("Next page")[0].performClick()
        compose.onNodeWithText("51 to 100 of 120").assertExists()
        tile("IMG_050.jpg").assertIsNotSelected()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 100 photos").assertExists()

        compose.onAllNodesWithContentDescription("Previous page")[0].performClick()
        tile("IMG_000.jpg").assertIsSelected()
        compose.onNodeWithText("Deselect all").performClick()
        compose.onNodeWithText("Continue with 50 photos").assertExists()
    }

    @Test
    fun `the first page has no previous, the last has no next, and one page has no controls`() {
        show(model(*many(120).toTypedArray()))
        awaitText("120 photos, largest first")
        compose.onAllNodesWithContentDescription("Previous page")[0].assertIsNotEnabled()
        compose.onAllNodesWithContentDescription("Next page")[0].assertIsEnabled()

        compose.onAllNodesWithContentDescription("Next page")[0].performClick()
        compose.onAllNodesWithContentDescription("Next page")[0].performClick()

        compose.onNodeWithText("101 to 120 of 120").assertExists()
        compose.onAllNodesWithContentDescription("Next page")[0].assertIsNotEnabled()
    }

    @Test
    fun `fewer than 51 photos show no page controls`() {
        show(model(big, middle))
        awaitText("2 photos, largest first")

        compose.onAllNodesWithContentDescription("Next page").assertCountEquals(0)
    }

    @Test
    fun `the already compressed photos page too`() {
        val done = many(70, "OLD", before.info)
        show(model(big, *done.toTypedArray()))
        scrollTo("Already compressed (70)")
        compose.onNodeWithText("Already compressed (70)").performClick()

        scrollTo("1 to 50 of 70")
        compose.onAllNodesWithContentDescription("Next page")[0].performClick()

        compose.onNodeWithText("51 to 70 of 70").assertExists()
        tile("OLD_050.jpg").assertExists()
    }

    @Test
    fun `a held image opens no decoder until it is let go`() {
        var tiled by mutableStateOf(false)
        var opened = 0
        compose.setContent {
            TiledImage(File(folder.root, "none.jpg"), remember { Zoom(IntSize(4000, 3000)) }, Modifier.size(100.dp), tiled) {
                opened++
                TiledImageTest.FakeDecoder()
            }
        }
        compose.waitForIdle()
        assertEquals(0, opened)

        tiled = true
        compose.waitForIdle()

        compose.waitUntil { opened == 1 }
    }

    @Test
    fun `one finger on a photo that is not zoomed leaves the drag to the page`() {
        val zoom = Zoom(IntSize(4000, 3000))
        zoomPanel(zoom)

        compose.onNodeWithContentDescription(COMPARE).performTouchInput { swipe(Offset(150f, 50f), Offset(110f, 50f)) }

        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
    }

    @Test
    fun `confirming starts the batch, largest first, with a strong haptic and an empty selection`() {
        val model = model(big, middle)
        show(model)
        awaitText("2 photos, largest first")
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 2 photos").performClick()
        awaitText("Compress 2 photos?")
        haptics.types.clear()

        compose.onNodeWithText("Compress 2 photos").performClick()

        assertEquals(listOf(listOf(big.path, middle.path) to CompressionLevel.BALANCED), batches.started)
        assertEquals(listOf(HapticFeedbackType.Reject), haptics.types)
        assertEquals(emptySet<String>(), model.state.value.selected)
    }

    @Test
    fun `Schedule on the summary starts the batch for later, at 23 by default and without the charger`() {
        val model = model(big)
        show(model)
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").performClick()
        awaitText("Compress 1 photo?")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("The compression starts after this time", substring = true).assertExists()
        compose.onNodeWithText("Wait for the charger").performScrollTo().assertExists()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(listOf(big.path) to CompressionLevel.BALANCED), batches.started)
        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = false)), batches.scheduled)
        assertEquals(emptySet<String>(), model.state.value.selected)
    }

    private fun exempt() = shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)

    @Test
    fun `scheduling asks for the battery exemption, after saying why, and schedules the batch whatever the answer`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").performClick()
        awaitText("Compress 1 photo?")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("always run in the background", substring = true).assertExists()
        assertNull(shadowOf(app).nextStartedActivity)
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        val asked = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, asked.action)
        assertEquals("package:${app.packageName}", asked.dataString)
        assertEquals(1, batches.scheduled.size)
    }

    @Test
    fun `with the battery exemption scheduling asks for nothing`() {
        exempt()
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show(model(big))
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
        val model = model(big)
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { CompressScreen(model, null) } }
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
        show(model(big))

        awaitText("Starts after 11:00", substring = true)
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("12 of 12 left").assertExists()
        compose.onNodeWithText("saved so far", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("Continue", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Start now").performClick()
        compose.onNodeWithContentDescription("Cancel the scheduled compression").performClick()

        assertEquals(1, batches.startNows)
        assertEquals(1, batches.cancels)
    }

    @Test
    fun `a scheduled resume shows the saving so far`() {
        batches.mutableState.value = BatchState.Scheduled(LocalTime.of(7, 30), charging = false, done = 5, total = 12, savedBytes = 412_000_000)
        show(model(big))

        awaitText("Starts after 7:30", substring = true)
        compose.onNodeWithText("while charging", substring = true).assertDoesNotExist()
        compose.onNodeWithText("7 of 12 left").assertExists()
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
    }

    @Test
    fun `Schedule on a paused batch schedules its resume`() {
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show(model(big))
        awaitText("Paused, 7 of 12 left")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Wait for the charger").performScrollTo().performClick()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = true)), batches.scheduledResumes)
    }

    @Test
    fun `cancelling the summary starts nothing`() {
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Continue with 1 photo").performClick()
        awaitText("Compress 1 photo?")

        compose.onNodeWithText("Cancel").performClick()

        compose.onAllNodesWithText("Compress 1 photo?").assertCountEquals(0)
        assertEquals(emptyList<Any>(), batches.started)
    }

    @Test
    fun `selecting gives a tick, and a screen reader gets select and deselect as actions`() {
        show(model(big, favorites = setOf(big.path)))
        awaitText("1 photo, largest first")
        fun actions() = actionsOf("IMG_1.jpg")
        assertEquals(listOf("Select", "Open full size"), actions())
        tile("IMG_1.jpg").assertExists()
        compose.onNodeWithContentDescription("Favourite", substring = true).assertExists()

        tile("IMG_1.jpg").performClick()

        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
        assertEquals(listOf("Deselect", "Open full size"), actions())
        tile("IMG_1.jpg").assertIsSelected()
        assertTrue(tile("IMG_1.jpg").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single().endsWith("Selected. Favourite"))
    }

    @Test
    fun `a running batch shows its progress, the saving so far and a heat pause, and pauses on request`() {
        batches.mutableState.value = BatchState.Running(3, 12, 412_000_000, paused = true)
        show(model(big))

        awaitText("Compressing 4 of 12")
        compose.onAllNodesWithText("Continue", substring = true).assertCountEquals(0)
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
        compose.onNodeWithText("Paused while the phone cools down.").assertExists()
        compose.onNodeWithText("Pause").performClick()

        assertEquals(1, batches.pauses)
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.types)
    }

    @Test
    fun `a paused batch takes the page with the files left and the saving so far, and resumes or ends on request`() {
        batches.mutableState.value = BatchState.Paused(5, 12, 412_000_000)
        show(model(big))

        awaitText("Paused, 7 of 12 left")
        compose.onAllNodesWithText("Continue", substring = true).assertCountEquals(0)
        compose.onNodeWithText("${size(412_000_000)} saved so far").assertExists()
        compose.onNodeWithText("Resume").performClick()
        compose.onNodeWithText("End batch").performClick()

        assertEquals(1, batches.resumes)
        assertEquals(1, batches.ends)
        assertEquals(listOf(HapticFeedbackType.Confirm, HapticFeedbackType.SegmentTick), haptics.types)
    }

    @Test
    fun `the page has no Scan now and no scan status, which live on Clean`() {
        show(model(big))
        awaitText("1 photo, largest first")

        progress = ScanProgress("detectors", 12, 100)

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("12 of 100", substring = true).assertDoesNotExist()
        tile("IMG_1.jpg").assertExists()
    }

    @Test
    fun `a batch waiting for a scan shows the scan's phase, and nothing that contradicts it`() {
        batches.mutableState.value = BatchState.WaitingForScan(2)
        progress = ScanProgress("detectors", 12, 100)
        show(model(big))

        awaitText("Waiting for the scan to finish. The compression starts by itself afterwards.")
        compose.onNodeWithText("Phase 3 of 5 · Analyzing the images").assertExists()
        compose.onNodeWithText("A compression is running", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the list reads the index again when the scan ends`() {
        var found = listOf(big)
        show(CompressViewModel(app, batches, photos = { found }, favorites = { emptySet() }, retentionDays = { 30 }, preview = { _, _, _ -> null }, previewFiles = emptyList()))
        awaitText("1 photo, largest first")
        progress = ScanProgress("scan", 0, 0)
        compose.waitForIdle()
        found = listOf(big, middle)

        progress = null

        awaitText("2 photos, largest first")
        tile("IMG_2.jpg").assertExists()
    }

    @Test
    fun `a declined request to mark the favourites again is told on the result, and an accepted one says nothing`() {
        val result = BatchResult(3, 3, emptyMap(), 100, emptyList(), favorites = listOf("/p/a.jpg", "/p/b.jpg"))
        batches.mutableState.value = BatchState.Finished(result)
        show(model(big))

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
        show(model(big))
        awaitText("3 photos compressed")

        val done = compose.onNodeWithText("Done").fetchSemanticsNode().boundsInRoot
        val undo = compose.onNodeWithText("Restore originals").fetchSemanticsNode().boundsInRoot
        assertTrue("$done before $undo", done.right <= undo.left || done.bottom <= undo.top)
    }

    @Test
    fun `a finished batch shows the real saving, what was refused and one Undo, and leaves the queue with it`() {
        val result = BatchResult(14, 10, mapOf(Refusal.NOT_SMALLER to 2, Refusal.LOW_MEMORY to 1), 1_300_000_000, emptyList())
        batches.mutableState.value = BatchState.Finished(result)
        show(model(big))

        awaitText("10 photos compressed")
        compose.onNodeWithText("Saved ${size(1_300_000_000)}").assertExists()
        compose.onNodeWithText("2 photos did not get smaller, so they were left as they were").assertExists()
        compose.onNodeWithText("1 photo needed more free memory than the phone had, so it was left as it was").assertExists()
        compose.onNodeWithText("The originals stay in the Anteater trash for 30 days, and Restore originals puts them back.").assertExists()
        compose.onNodeWithText("Restore originals").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("10 photos compressed").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("1 photo, largest first").assertExists()
        assertEquals(listOf(result), batches.undone)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
    }

    @Test
    fun `an undo that waits for a scan says so, cannot be asked twice, and ends with the list`() {
        batches.undoGate = CompletableDeferred()
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, emptyList()))
        show(model(big))
        awaitText("1 photo compressed")

        compose.onNodeWithText("Restore originals").performClick()

        awaitText("Putting the originals back. This waits for a scan or a compression that is running, which can take minutes.")
        compose.onNodeWithText("Restore originals").assertIsNotEnabled()
        compose.onNodeWithText("Done").assertIsNotEnabled()
        assertEquals(1, batches.undone.size)
        batches.undoGate!!.complete(Unit)

        awaitText("1 photo, largest first")
        compose.onAllNodesWithText("Putting the originals back", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a process that died mid-batch comes back to the list`() {
        show(model(big))

        awaitText("1 photo, largest first")
        compose.onAllNodesWithText("Restore originals").assertCountEquals(0)
    }

    @Test
    fun `Done closes the result and shows the list again`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, emptyList()))
        show(model(big))
        awaitText("1 photo compressed")

        compose.onNodeWithText("Done").performClick()

        awaitText("1 photo, largest first")
        compose.onAllNodesWithText("Restore originals").assertCountEquals(0)
    }

    @Test
    fun `originals an undo could not put back are said`() {
        batches.stayed = listOf(MediaRef("/p/x.jpg", 1, 1))
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 1, emptyMap(), 100, listOf(MediaRef("/p/x.jpg", 1, 1))))
        show(model(big))
        awaitText("1 photo compressed")

        compose.onNodeWithText("Restore originals").performClick()

        awaitText("1 original stayed in the trash, because another file took its place. Restore it from the trash.")
    }

    @Test
    fun `a finished batch of videos counts videos and words their refusals`() {
        val result = BatchResult(6, 2, mapOf(VideoRefusal.PQ to 1, VideoRefusal.LOW_SPACE to 2), 100, emptyList(), mediaType = MediaType.VIDEO)
        batches.mutableState.value = BatchState.Finished(result, favoritesLost = 1)
        show(model(big))

        awaitText("2 videos compressed")
        compose.onNodeWithText("1 HDR10 or HDR10+ video would have lost its HDR, so it was left as it was").assertExists()
        compose.onNodeWithText("2 videos needed more free storage than the phone had, so they were left as they were").assertExists()
        compose.onNodeWithText("1 video was not reached and stays as it was").assertExists()
        compose.onNodeWithText("1 video lost its favourite flag, because the request to mark it again was declined").assertExists()
    }

    @Test
    fun `a batch stopped before it reached some photos says so`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(5, 2, mapOf(Refusal.NOT_SMALLER to 1), 100, emptyList()))
        show(model(big))

        awaitText("2 photos were not reached and stay as they were")
    }

    @Test
    fun `a finished batch with nothing compressed offers no Undo`() {
        batches.mutableState.value = BatchState.Finished(BatchResult(1, 0, mapOf(Refusal.FAILED to 1), 0, emptyList()))
        show(model(big))

        awaitText("0 photos compressed")
        compose.onAllNodesWithText("Restore originals").assertCountEquals(0)
    }

    /** A video of 1080 × 1920 at 60 fps and 10 s whose video track runs at [mbps]: listed from 18 Mbit/s up, with the default caps. */
    private fun clip(name: String, mbps: Double, transfer: HdrTransfer = HdrTransfer.SDR, slowMotion: SlowMotion? = null) = CompressibleVideo("/sdcard/DCIM/$name.mp4", ((mbps * 1_000_000 + 256_000) * 10_000 / 8000).toLong(), 1080, 1920, 10_000, 60.0, transfer, true, slowMotion)

    private fun openVideos(model: CompressViewModel) {
        show(model)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Videos").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Videos").performClick()
    }

    @Test
    fun `the page has a Photos and a Videos tab, on Photos at first`() {
        show(model(big))
        awaitText("1 photo, largest first")

        compose.onNodeWithText("Photos").assertIsSelected()
        compose.onNodeWithText("Videos").assertIsNotSelected()
        compose.onNodeWithText("Videos").performClick()

        compose.onNodeWithText("Videos").assertIsSelected()
        compose.onNodeWithText("1 photo, largest first").assertDoesNotExist()
        assertEquals(listOf(Haptic.TICK.type), haptics.types.takeLast(1))
    }

    @Test
    fun `before a video scan the Videos tab says to run Scan videos, and offers no choice`() {
        videoList = null
        openVideos(model(big))

        awaitText("No videos read yet. Run Scan videos on Clean and they show up here.")
        compose.onAllNodesWithText("1080p").assertCountEquals(0)
    }

    @Test
    fun `with no video worth compressing the Videos tab says so, and the settings stay`() {
        videoList = listOf(clip("small", 10.0))
        openVideos(model(big))

        awaitText("No videos to compress with these settings", substring = true)
        compose.onNodeWithText("720p").performClick()
        awaitText("1 video worth compressing")
    }

    @Test
    fun `the videos come largest first with their size and a check once selected`() {
        videoList = listOf(clip("big", 100.0), clip("small", 30.0))
        openVideos(model(big, favorites = setOf("/sdcard/DCIM/small.mp4")))

        awaitText("2 videos worth compressing")
        val bigSize = size(clip("big", 100.0).size)
        tile("big.mp4").assertIsNotSelected()
        compose.onNodeWithContentDescription("big.mp4. Video, 00:10, $bigSize. Not selected").assertExists()
        assertTrue(tile("big.mp4").fetchSemanticsNode().boundsInRoot.left < tile("small.mp4").fetchSemanticsNode().boundsInRoot.left)
        assertTrue(tile("small.mp4").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.single().endsWith("Not selected. Favourite"))
        compose.onAllNodesWithText("Continue with", substring = true).assertCountEquals(0)

        tile("big.mp4").performClick()

        tile("big.mp4").assertIsSelected()
        awaitText("Continue with 1 video")
        // The saving of the selection, at 1080p60: 12 Mbit/s × 1.25 and the audio for 10 s.
        val saving = clip("big", 100.0).size - ((12_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        awaitText("Saves about ${size(saving)}")
    }

    @Test
    fun `the choosers change the list and the estimate`() {
        videoList = listOf(clip("big", 100.0), clip("mid", 25.0))
        openVideos(model(big))
        awaitText("2 videos worth compressing")
        compose.onNodeWithText("1080p").assertIsSelected()
        compose.onNodeWithText("60 fps").assertIsSelected()

        // 1080p60 needs 18 Mbit/s: the 25 Mbit/s video is listed. At 30 fps the table says 8, margin 12, still listed.
        // At the original size and 60 fps the table says 12 for a 1080p video: 18 again.
        compose.onNodeWithText("Original").performClick()
        compose.onNodeWithText("30 fps").performClick()

        compose.onNodeWithText("Original").assertIsSelected()
        compose.onNodeWithText("30 fps").assertIsSelected()
        compose.onNodeWithText("60 fps").assertIsNotSelected()
        tile("mid.mp4").performClick()
        val saving = clip("mid", 25.0).size - ((8_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        awaitText("Saves about ${size(saving)}")
    }

    @Test
    fun `each tab keeps its own selection`() {
        videoList = listOf(clip("big", 100.0))
        show(model(big))
        awaitText("1 photo, largest first")
        tile("IMG_1.jpg").performClick()
        compose.onNodeWithText("Videos").performClick()
        awaitText("1 video worth compressing")
        compose.onAllNodesWithText("Continue with", substring = true).assertCountEquals(0)
        tile("big.mp4").performClick()
        awaitText("Continue with 1 video")

        compose.onNodeWithText("Photos").performClick()

        awaitText("Continue with 1 photo")
        tile("IMG_1.jpg").assertIsSelected()
        compose.onNodeWithText("Videos").performClick()
        tile("big.mp4").assertIsSelected()
    }

    @Test
    fun `each tab keeps its own scroll position`() {
        val photos = Array(40) { jpeg("/sdcard/DCIM/IMG_%02d.jpg".format(it), 9_000_000L - it) }
        videoList = List(40) { clip("clip_%02d".format(it), 100.0 - it) }
        show(model(*photos))
        awaitText("40 photos, largest first")
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("IMG_39.jpg", substring = true))
        compose.onNodeWithText("Videos").performClick()
        awaitText("40 videos worth compressing")
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("clip_39.mp4", substring = true))

        compose.onNodeWithText("Photos").performClick()
        tile("IMG_39.jpg").assertExists()
        compose.onNodeWithText("Videos").performClick()

        tile("clip_39.mp4").assertExists()
    }

    private fun summaryOf(vararg videos: CompressibleVideo): CompressViewModel {
        videoList = videos.toList()
        val model = model(big)
        openVideos(model)
        awaitText("${videos.size} video", substring = true)
        for (video in videos) tile(File(video.path).name).performClick()
        compose.onNodeWithText("Continue with ${videos.size} video", substring = true).performClick()
        return model
    }

    @Test
    fun `the summary warns about slow motion, says HDR stays HLG and lists what is skipped`() {
        summaryOf(
            clip("slow", 100.0, slowMotion = SlowMotion(0, 5_000, 3)),
            clip("hlg", 90.0, HdrTransfer.HLG),
            clip("pq", 80.0, HdrTransfer.PQ),
            clip("sdr", 70.0),
        )

        awaitText("Compress 3 videos?")
        compose.onNodeWithText("1 slow motion video loses Samsung\'s slow motion editing", substring = true).assertExists()
        compose.onNodeWithText("1 HDR video stays HDR (HLG), never turned into SDR.").assertExists()
        compose.onNodeWithText("1 video is left as it is").assertExists()
        compose.onNodeWithText("• 1 HDR10 or HDR10+ video, which would lose its HDR").assertExists()
        compose.onNodeWithText("Compress 3 videos").assertExists()
    }

    @Test
    fun `the summary of videos with nothing to warn about has no slow motion line and no skip box`() {
        summaryOf(clip("sdr", 70.0))

        awaitText("Compress 1 video?")
        compose.onNodeWithText("slow motion", substring = true).assertDoesNotExist()
        compose.onNodeWithText("is left as it is", substring = true).assertDoesNotExist()
        compose.onNodeWithText("The date, the place and the rotation are kept.", substring = true).assertExists()
    }

    @Test
    fun `confirming the summary starts the batch of videos with the caps, and cancelling does not`() {
        val model = summaryOf(clip("a", 100.0), clip("b", 90.0))
        awaitText("Compress 2 videos?")
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Any>(), batches.startedVideos)
        compose.onNodeWithText("Continue with 2 videos").performClick()

        compose.onNodeWithText("Compress 2 videos").performClick()

        assertEquals(listOf(Triple(listOf("/sdcard/DCIM/a.mp4", "/sdcard/DCIM/b.mp4"), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
        assertEquals(emptySet<String>(), model.state.value.videoSelected)
    }

    @Test
    fun `Schedule on the summary of videos starts their batch for later`() {
        val model = summaryOf(clip("a", 100.0))
        awaitText("Compress 1 video?")

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(Triple(listOf("/sdcard/DCIM/a.mp4"), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = false)), batches.scheduled)
        assertEquals(emptySet<String>(), model.state.value.videoSelected)
    }

    @Test
    fun `the caps change on the summary, and its saving follows`() {
        summaryOf(clip("a", 100.0))
        awaitText("Compress 1 video?")

        compose.onNode(hasText("720p") and hasAnyAncestor(isDialog())).performClick()

        val saving = clip("a", 100.0).size - ((6_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        awaitText("Saves about ${size(saving)}")
    }

    @Test
    fun `the queue shows each batch with its kind, the one that waits its turn with Pause, and a result beside them`() {
        batches.list.value = listOf(
            Batch(1, MediaType.IMAGE, BatchState.Finished(BatchResult(2, 2, emptyMap(), 1_000, emptyList()))),
            Batch(2, MediaType.IMAGE, BatchState.Running(1, 4, 1_000)),
            Batch(3, MediaType.VIDEO, BatchState.Queued(0, 3, 0)),
            Batch(4, MediaType.IMAGE, BatchState.Scheduled(LocalTime.of(23, 0), charging = false, done = 0, total = 5, savedBytes = 0)),
        )
        show(model(big))

        awaitText("2 photos compressed")
        compose.onNodeWithText("Compressing 2 of 4").assertExists()
        scrollTo("Starts after the compressions before it")
        compose.onNodeWithText("3 of 3 left").assertExists()
        scrollTo(hasText("Starts after 11:00", substring = true))
        assertEquals(3, compose.onAllNodesWithText("Photo compression").fetchSemanticsNodes().size)
        compose.onNodeWithText("Video compression").assertExists()
        compose.onNodeWithText("1 photo, largest first").assertExists()
    }

    @Test
    fun `a running batch shows its progress above the list, which stays usable`() {
        batches.mutableState.value = BatchState.Running(1, 4, 1_000)
        videoList = listOf(clip("a", 100.0))
        show(model(big))

        awaitText("Compressing 2 of 4")
        // The list stays under the queue, so another batch can be chosen meanwhile (#580).
        compose.onNodeWithText("Videos").assertExists()
    }

    @Test
    fun `a finished batch of videos shows its result and undo on the Videos tab, with the originals that stayed in the trash`() {
        val result = BatchResult(3, 2, mapOf(VideoRefusal.NOT_SMALLER to 1), 5_000, emptyList(), mediaType = MediaType.VIDEO)
        batches.mutableState.value = BatchState.Finished(result)
        batches.stayed = listOf(MediaRef("/sdcard/DCIM/a.mp4", 1, 1))
        videoList = listOf(clip("a", 100.0))
        val model = model(big)
        model.chooseTab(CompressTab.VIDEOS)
        show(model)
        awaitText("2 videos compressed")
        compose.onNodeWithText("1 video did not get smaller, so it was left as it was", substring = true).assertExists()

        compose.onNodeWithText("Restore originals").performClick()

        awaitText("1 original stayed in the trash", substring = true)
        tile("a.mp4").assertExists()
    }

    @Test
    fun `a selection of videos that are all left as they are still opens the summary, with the confirm button off`() {
        videoList = listOf(clip("pq", 100.0, HdrTransfer.PQ))
        openVideos(model(big))
        awaitText("1 video worth compressing")
        tile("pq.mp4").performClick()

        compose.onNodeWithText("Continue with 1 video").performClick()

        awaitText("1 video is left as it is")
        compose.onNodeWithText("Compress 0 videos").assertIsNotEnabled()
    }

    private fun videoColumns(): Int {
        val tops = compose.onAllNodesWithContentDescription(".mp4", substring = true).fetchSemanticsNodes().map { it.boundsInRoot.top }
        return tops.count { it == tops.min() }
    }

    @Test
    fun `the videos have 2 columns on a compact width`() {
        videoList = List(6) { clip("clip_$it", 100.0 - it) }
        openVideos(model(big))
        awaitText("6 videos worth compressing")

        assertEquals(2, videoColumns())
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun `the videos have 4 columns on a medium width`() {
        videoList = List(6) { clip("clip_$it", 100.0 - it) }
        openVideos(model(big))
        awaitText("6 videos worth compressing")

        assertEquals(4, videoColumns())
    }

    @Test
    fun `a long press opens the video full size with its length and size, and its checkbox selects it`() {
        videoList = listOf(clip("big", 100.0), clip("small", 30.0))
        openVideos(model(big))
        awaitText("2 videos worth compressing")
        val actions = tile("small.mp4").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertTrue("Open full size" in actions)

        tile("small.mp4").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("Video, 00:10, ${size(clip("small", 30.0).size)}").assertExists()
        haptics.types.clear()
        compose.onNode(hasText("Selected") and isToggleable()).assertIsOff().performClick()
        compose.onNode(hasText("Selected") and isToggleable()).assertIsOn()
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.types)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
        tile("small.mp4").assertIsSelected()
        awaitText("Continue with 1 video")
    }

    /** Lets the screen and the loops' thread answer each other until both are quiet. */
    private fun settle() {
        repeat(3) {
            compose.waitForIdle()
            val done = CountDownLatch(1)
            Handler(clipLoops).post { done.countDown() }
            assertTrue(done.await(5, TimeUnit.SECONDS))
        }
        compose.waitForIdle()
    }

    @Test
    fun `the first two videos on screen loop their first 10 seconds, muted, and the others show the slideshow`() {
        videoList = List(6) { clip("clip_$it", 100.0 - it) }
        openVideos(model(big))
        awaitText("6 videos worth compressing")
        settle()

        val loops = players.made.filter { it.builtOn == clipLoops.thread && !it.released }
        // In any order: the tiles post their plays in the order Compose recomposes them (#562).
        assertEquals(listOf("/sdcard/DCIM/clip_0.mp4", "/sdcard/DCIM/clip_1.mp4"), loops.flatMap { it.paths }.sorted())
        assertTrue(loops.all { it.endMs == LONG_LOOP_MS && it.muted && it.repeating })
        val slideshows = compose.onAllNodesWithTag("slideshow", useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals(compose.onAllNodesWithContentDescription(".mp4", substring = true).fetchSemanticsNodes().size - LOOPING_CLIPS, slideshows)
    }

    @Test
    fun `the full size view shows a favourite's heart, with no button to change it`() {
        videoList = listOf(clip("big", 100.0))
        openVideos(model(big, favorites = setOf("/sdcard/DCIM/big.mp4")))
        awaitText("1 video worth compressing")

        tile("big.mp4").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNode(hasContentDescription("Favourite") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithContentDescription("Remove from favourites").assertDoesNotExist()
    }

    @Test
    fun `the tiles stop moving while the summary covers them`() {
        videoList = List(6) { clip("clip_$it", 100.0 - it) }
        openVideos(model(big))
        awaitText("6 videos worth compressing")
        settle()
        tile("clip_0.mp4").performClick()

        compose.onNodeWithText("Continue with 1 video").performClick()
        settle()

        assertTrue(players.made.none { it.builtOn == clipLoops.thread && !it.released })
    }

    private fun ready(canCompareSplit: Boolean) {
        videoPreview = { _, _, _, out -> VideoPreview.Ready(out, 3_500, 6_500, 1920, 1080, 60.0, canCompareSplit) }
    }

    private fun landscape(name: String, mbps: Double) = clip(name, mbps).copy(width = 1920, height = 1080)

    /** The players of the summary's preview: the grid's loops are built on their own thread. */
    private fun previewPlayers() = players.made.filter { it.builtOn != clipLoops.thread }

    private fun previewSummaryOf(vararg videos: CompressibleVideo): CompressViewModel {
        val model = summaryOf(*videos)
        settle()
        return model
    }

    private fun preview() = compose.onNodeWithTag("videoPreview")

    @Test
    fun `up to three videos get a tab each, and a tab shows its video`() {
        val model = previewSummaryOf(clip("a", 100.0), clip("b", 90.0), clip("c", 80.0))

        for (n in 1..3) compose.onNodeWithContentDescription("Video $n of 3:", substring = true).assertExists()
        compose.onNodeWithContentDescription("Video 1 of 3:", substring = true).assertIsSelected()

        compose.onNodeWithContentDescription("Video 2 of 3:", substring = true).performScrollTo().performClick()

        compose.onNodeWithContentDescription("Video 2 of 3:", substring = true).assertIsSelected()
        assertEquals(1, model.state.value.activeVideoPreviewTab)
        awaitText("Original • ${size(clip("b", 90.0).size)} • 1080p • 60 fps")
    }

    @Test
    fun `while the preview encodes it shows progress, what the video is and would become, and builds no player`() {
        videoPreview = { _, _, _, _ -> awaitCancellation() }
        val video = clip("a", 100.0)
        previewSummaryOf(video)
        compose.onAllNodesWithContentDescription("of 1:", substring = true).assertCountEquals(0)

        compose.onNodeWithText("Compressing a 3 s clip for the preview").assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and hasAnyAncestor(isDialog())).assertExists()
        compose.onNodeWithText("Original • ${size(video.size)} • 1080p • 60 fps").assertExists()
        compose.onNodeWithText("Compressed • about ${size(video.estimatedBytes(ResolutionCap.P1080, FrameRateCap.FPS_60))} • 1080p • 60 fps").assertExists()
        compose.onNode(hasText("720p") and hasAnyAncestor(isDialog())).performClick()
        compose.onNode(hasText("30 fps") and hasAnyAncestor(isDialog())).performClick()
        awaitText("Compressed • about ${size(video.estimatedBytes(ResolutionCap.P720, FrameRateCap.FPS_30))} • 720p • 30 fps")
        compose.onNodeWithContentDescription("Pause video").assertDoesNotExist()
        compose.onNodeWithContentDescription(SLIDER).assertDoesNotExist()
        assertEquals(emptyList<FakePlayer>(), previewPlayers())
    }

    @Test
    fun `a refused preview says why`() {
        videoPreview = { _, _, _, _ -> VideoPreview.Refused(VideoRefusal.CHECK_FAILED) }
        previewSummaryOf(clip("a", 100.0))

        awaitText("There is no preview: 1 video failed the check of its copy, so it was left as it was.")
        compose.onNodeWithText("Compressing a 3 s clip for the preview").assertDoesNotExist()
        compose.onNodeWithContentDescription(SLIDER).assertDoesNotExist()
    }

    @Test
    fun `a video that falls below the margin under the caps of the summary is listed as left as it is`() {
        videoList = listOf(clip("a", 100.0), clip("b", 10.0))
        openVideos(model(big))
        awaitText("1 video worth compressing")
        compose.onNodeWithText("720p").performClick()
        awaitText("2 videos worth compressing")
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Continue with 2 videos").performClick()

        compose.onNode(hasText("1080p") and hasAnyAncestor(isDialog())).performClick()

        awaitText("1 video is left as it is")
        compose.onNodeWithText("• 1 video whose bitrate is already close to or below what these settings give it, so there is little to save").assertExists()
    }

    @Test
    fun `the original and the copy play muted and in step, pause on the same frame, and loop together`() {
        ready(canCompareSplit = true)
        previewSummaryOf(landscape("a", 100.0))

        val (original, copy) = previewPlayers()
        assertEquals(listOf("/sdcard/DCIM/a.mp4"), original.paths)
        assertEquals(3_500L, original.startMs)
        assertEquals(6_500L, original.endMs)
        assertNotEquals(original.paths, copy.paths)
        assertTrue(listOf(original, copy).all { it.playing && it.muted && it.soundless && !it.focus && it.output != null })

        handle().assertExists()
        compose.runOnUiThread { handle().fetchSemanticsNode().config[SemanticsActions.SetProgress].action!!(0.6f) }
        compose.waitForIdle()
        assertEquals(0.6f, handle().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)

        compose.runOnUiThread {
            original.seekTo(1_200)
            copy.seekTo(1_100)
        }
        compose.onNodeWithContentDescription("Pause video").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(!original.playing && !copy.playing)
        assertEquals(original.positionMs, copy.positionMs)
        // The one behind, which may have moved on a little since its seek.
        assertTrue(copy.positionMs in 1_100L until 1_200L)

        // A tap on the video, away from the handle.
        preview().performScrollTo().performTouchInput { click(Offset(width * 0.1f, height * 0.2f)) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertTrue(original.playing && copy.playing)
        compose.onNodeWithContentDescription("Pause video").assertExists()

        compose.runOnUiThread { copy.ended() }
        compose.waitForIdle()
        assertTrue(original.playing && copy.playing)
        assertEquals(listOf(0L, 0L), listOf(original.positionMs, copy.positionMs))

        compose.runOnUiThread { original.fail() }
        awaitText("Can\'t play the preview on this phone.")
        assertTrue(original.released && copy.released)
        compose.onNodeWithContentDescription(SLIDER).assertDoesNotExist()
        compose.onNodeWithContentDescription("Pause video").assertDoesNotExist()
        compose.onNodeWithContentDescription("Play video").assertDoesNotExist()
    }

    @Test
    fun `closing the summary releases the preview's players`() {
        ready(canCompareSplit = true)
        previewSummaryOf(landscape("a", 100.0))
        assertEquals(2, previewPlayers().size)

        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        assertTrue(previewPlayers().all { it.released })
    }

    @Test
    fun `a slow part too short to compare plays the copy alone, with no line, and says why`() {
        ready(canCompareSplit = false)
        previewSummaryOf(landscape("a", 100.0).copy(slowMotion = SlowMotion(0, 500, 3)))

        val copy = previewPlayers().single()
        assertTrue(copy.playing && copy.muted)
        assertNotEquals(listOf("/sdcard/DCIM/a.mp4"), copy.paths)
        compose.onNodeWithText("The slow motion part is too short to compare side by side, so only the compressed clip plays.").assertExists()
        compose.onNodeWithContentDescription(SLIDER).assertDoesNotExist()
        compose.onNodeWithContentDescription("Pause video").assertExists()
    }
}
