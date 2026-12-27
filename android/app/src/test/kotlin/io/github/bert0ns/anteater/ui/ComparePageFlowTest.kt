package io.github.bert0ns.anteater.ui

import android.os.Handler
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.HdrTransfer
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.compress.Losses
import io.github.bert0ns.anteater.compress.Refusal
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.compress.SlowMotion
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.pipeline.ScanProgress
import kotlinx.coroutines.awaitCancellation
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

// The gesture text is the image's description: on screen the handle shows it.
private const val COMPARE = "Original on the left, compressed at the chosen level on the right. Drag the handle to move the line. Pinch to zoom, drag to move the photo, double tap to see the whole photo."
private const val SLIDER = "Comparison line. The original is on its left, the compressed copy on its right."

private fun jpeg(path: String, size: Long, width: Int = 4000, height: Int = 3000, info: JpegInfo = JpegInfo(JpegStatus.ELIGIBLE, quality = 92)) = CompressibleImage(path, size, width, height, info)

/** The compare page over its view model: what Storage's "Compress" opens (#721). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class ComparePageFlowTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
    private val big = jpeg("/sdcard/DCIM/IMG_1.jpg", 24_000_000, 16320, 12240, JpegInfo(JpegStatus.ELIGIBLE, quality = 94, losses = Losses(reEdit = true, xmp = true)))
    private val middle = jpeg("/sdcard/DCIM/IMG_2.jpg", 6_200_000)
    private val batches = RecordingBatches()
    private val haptics = RecordingHaptics()
    private val previewFile by lazy { File(folder.root, "preview.jpg").apply { writeBytes(ByteArray(1500)) } }
    private val refusals = mutableMapOf<String, Refusal>()

    // The previews play: fakes, since Robolectric decodes no video and a real ExoPlayer hangs its release (#467).
    private val players = Players()
    private val clips = FakeClips()

    private var found = emptyList<CompressibleImage>()
    private var videoList: List<CompressibleVideo>? = emptyList()

    // Robolectric has no codec to encode a clip with.
    private var videoPreview: suspend (MediaRef, ResolutionCap, FrameRateCap, File) -> VideoPreview = { _, _, _, _ -> VideoPreview.Refused(VideoRefusal.FAILED) }

    private var progress by mutableStateOf<ScanProgress?>(null)
    private var onScreen by mutableStateOf(true)
    private var closed = 0
    private var confirmed = 0

    private fun model() = CompressViewModel(
        app,
        batches,
        photos = { found },
        videos = { videoList },
        encodesHlg = { true },
        retentionDays = { 30 },
        preview = { original, _, out ->
            previewFile.copyTo(out, overwrite = true)
            refusals[original.name]
        },
        previewFiles = List(MAX_COMPARED) { File(folder.root, "out$it.jpg") },
        videoPreview = { video, resolution, frameRate, out -> videoPreview(video, resolution, frameRate, out) },
        present = { _, _ -> true },
        exists = { true },
        unread = { emptySet() },
    )

    /** The page as Storage opens it, over [paths]. */
    private fun start(tab: CompressTab, paths: Set<String>): CompressViewModel {
        val model = model()
        model.select(tab, paths)
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics, LocalPlayerFactory provides players.factory, LocalClips provides { clips }) {
                if (onScreen) ComparePage(model, progress, { closed++ }, { confirmed++ })
            }
        }
        return model
    }

    private fun show(vararg photos: CompressibleImage): CompressViewModel {
        found = photos.toList()
        return start(CompressTab.PHOTOS, photos.mapTo(HashSet()) { it.path })
    }

    private fun videoSummary(vararg videos: CompressibleVideo): CompressViewModel {
        videoList = videos.toList()
        return start(CompressTab.VIDEOS, videos.mapTo(HashSet()) { it.path })
    }

    private fun awaitText(text: String, substring: Boolean = false) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(app, bytes)

    /** The button, not the title that says the same. */
    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())

    private fun tab(description: String) = compose.onNodeWithContentDescription(description)

    private fun many(count: Int) = List(count) { jpeg("/sdcard/DCIM/IMG_${"%03d".format(it)}.jpg", 100_000_000L - it) }

    private fun handle() = compose.onNodeWithContentDescription(SLIDER)

    @Test
    fun `up to three photos get a tab each, with their sizes read out, and the first shows while the others come`() {
        val third = jpeg("/sdcard/DCIM/IMG_4.jpg", 4_100_000)
        show(big, middle, third)

        awaitText("Compressed\n${size(1500)}", substring = true)
        compose.onNodeWithText("Original\n${size(24_000_000)}", substring = true).assertExists()
        for ((index, bytes) in listOf(24_000_000L, 6_200_000L, 4_100_000L).withIndex()) {
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo ${index + 1} of 3: ${size(bytes)} before, ${size(1500)} after").fetchSemanticsNodes().isNotEmpty() }
        }

        tab("Photo 2 of 3: ${size(6_200_000)} before, ${size(1500)} after").performScrollTo().performClick()

        compose.onNodeWithText("Original\n${size(6_200_000)}", substring = true).assertExists()
        compose.onAllNodesWithText("Original\n${size(24_000_000)}", substring = true).assertCountEquals(0)
        // The photo on screen is the only one with layers, so the others hold no tiles.
        compose.onAllNodesWithContentDescription(COMPARE).assertCountEquals(1)
    }

    @Test
    fun `a single photo has no tabs`() {
        show(big)
        awaitText("Compressed\n", substring = true)

        compose.onAllNodesWithContentDescription("Photo 1 of 1", substring = true).assertCountEquals(0)
    }

    @Test
    fun `more than three photos compare the largest, the middle one and the smallest`() {
        val photos = many(5)
        show(*photos.toTypedArray())

        for (index in 1..3) compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo $index of 3", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("Photo 4", substring = true).assertCountEquals(0)
        tab("Photo 3 of 3: ${size(photos[4].size)} before, ${size(1500)} after").performScrollTo().performClick()
        compose.onNodeWithText("Original\n${size(photos[4].size)}", substring = true).assertExists()
    }

    @Test
    fun `a tab says when its photo is refused, and the others keep their preview`() {
        refusals["IMG_2.jpg"] = Refusal.NOT_SMALLER
        show(big, middle)

        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Photo 2 of 2: ${size(6_200_000)} before, cannot be compressed at this level").fetchSemanticsNodes().isNotEmpty() }
        tab("Photo 1 of 2: ${size(24_000_000)} before, ${size(1500)} after").assertExists()
        tab("Photo 2 of 2: ${size(6_200_000)} before, cannot be compressed at this level").performScrollTo().performClick()
        awaitText("This photo cannot be compressed at this level, so there is no preview. It would be left as it is.")
        button("Compress 2 photos").assertIsEnabled()
    }

    @Test
    fun `the preview is one image under a line, and a pinch zooms both layers`() {
        show(big)
        awaitText("Compressed\n", substring = true)
        compose.onAllNodesWithContentDescription(COMPARE).assertCountEquals(1)
        fun zoom() = compose.onNodeWithContentDescription(COMPARE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        val whole = zoom()

        compose.onNodeWithContentDescription(COMPARE).performTouchInput {
            pinch(Offset(center.x - 10, center.y), Offset(center.x + 10, center.y), Offset(center.x - 60, center.y), Offset(center.x + 60, center.y))
        }

        assertNotEquals(whole, zoom())
    }

    @Test
    fun `a batch with no real loss lists none, in one sentence`() {
        show(middle)

        awaitText("The date, the place, the camera details and the shooting mode info are kept.")
        compose.onNodeWithText("The compressed copy also loses:").assertDoesNotExist()
        compose.onAllNodesWithText("Revert", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("other apps saved", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the page names the loss, counts the photos that have it, and shows a real before and after`() {
        show(big, middle)

        awaitText("Smallest")
        compose.onNodeWithText("Smallest").performScrollTo().performClick()

        awaitText("The compressed copy also loses:")
        compose.onNodeWithText("• Samsung Gallery's Revert, for 1 edited photo this level scales down").assertExists()
        compose.onNodeWithText("• The edits, ratings, keywords, captions and people tags that other apps saved, in 1 photo").assertExists()
        compose.onAllNodesWithText("Re-blurring", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Content credentials", substring = true).assertCountEquals(0)
        compose.onNodeWithText("All of it comes back only by restoring the original from the Anteater trash, within 30 days.").assertExists()
        // The largest selected photo, compressed for real.
        awaitText("Compressed\n${size(1500)}", substring = true)
        compose.onNodeWithText("Original\n${size(24_000_000)}", substring = true).assertExists()
    }

    @Test
    fun `confirming starts the batch, largest first, with a strong haptic and an empty selection`() {
        val model = show(big, middle)
        awaitText("Compressed\n", substring = true)
        haptics.types.clear()

        button("Compress 2 photos").performClick()

        assertEquals(listOf(listOf(big.path, middle.path) to CompressionLevel.BALANCED), batches.started)
        assertEquals(listOf(HapticFeedbackType.Reject), haptics.types)
        assertEquals(emptySet<String>(), model.state.value.selected)
        assertEquals(1, confirmed)
    }

    @Test
    fun `Schedule starts the batch for later, at 23 by default and without the charger`() {
        val model = show(big)
        awaitText("Compressed\n", substring = true)

        button("Schedule").performClick()
        compose.onNodeWithText("The compression starts after this time", substring = true).assertExists()
        compose.onNodeWithText("Wait for the charger").performScrollTo().assertExists()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(listOf(big.path) to CompressionLevel.BALANCED), batches.started)
        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = false)), batches.scheduled)
        assertEquals(emptySet<String>(), model.state.value.selected)
    }

    @Test
    fun `scheduling asks for the battery exemption, after saying why, and schedules the batch whatever the answer`() {
        show(big)
        awaitText("Compressed\n", substring = true)

        button("Schedule").performClick()
        compose.onNodeWithText("always run in the background", substring = true).assertExists()
        assertNull(shadowOf(app).nextStartedActivity)
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        val asked = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, asked.action)
        assertEquals("package:${app.packageName}", asked.dataString)
        assertEquals(1, batches.scheduled.size)
    }

    @Test
    fun `closing the page starts nothing`() {
        show(big)
        awaitText("Compressed\n", substring = true)

        compose.onNodeWithContentDescription("Close").performClick()

        assertEquals(1, closed)
        assertEquals(emptyList<Any>(), batches.started)
    }

    @Test
    fun `the list reads the index again when the scan ends`() {
        found = listOf(big)
        start(CompressTab.PHOTOS, setOf(big.path, middle.path))
        awaitText("Compress 1 of 2", substring = false)
        progress = ScanProgress("scan", 0, 0)
        compose.waitForIdle()
        found = listOf(big, middle)

        progress = null

        awaitText("Compress 2 photos")
    }

    /** A video of 1080 × 1920 at 60 fps and 10 s whose video track runs at [mbps]: listed from 18 Mbit/s up, with the default caps. */
    private fun clip(name: String, mbps: Double, transfer: HdrTransfer = HdrTransfer.SDR, slowMotion: SlowMotion? = null) = CompressibleVideo("/sdcard/DCIM/$name.mp4", ((mbps * 1_000_000 + 256_000) * 10_000 / 8000).toLong(), 1080, 1920, 10_000, 60.0, transfer, true, slowMotion)

    @Test
    fun `the page warns about slow motion, says HDR stays HLG and lists what is skipped`() {
        videoSummary(
            clip("slow", 100.0, slowMotion = SlowMotion(0, 5_000, 3)),
            clip("hlg", 90.0, HdrTransfer.HLG),
            clip("pq", 80.0, HdrTransfer.PQ),
            clip("sdr", 70.0),
        )

        awaitText("1 video is left as it is")
        compose.onNodeWithText("1 slow motion video loses Samsung\'s slow motion editing", substring = true).assertExists()
        compose.onNodeWithText("1 HDR video stays HDR (HLG), never turned into SDR.").assertExists()
        compose.onNodeWithText("• 1 HDR10 or HDR10+ video, which would lose its HDR").assertExists()
        button("Compress 3 of 4").assertExists()
    }

    @Test
    fun `videos with nothing to warn about have no slow motion line and no skip box`() {
        videoSummary(clip("sdr", 70.0))

        awaitText("Compress 1 video")
        compose.onNodeWithText("slow motion", substring = true).assertDoesNotExist()
        compose.onNodeWithText("is left as it is", substring = true).assertDoesNotExist()
        compose.onNodeWithText("The date, the place and the rotation are kept.", substring = true).assertExists()
    }

    @Test
    fun `confirming starts the batch of videos with the caps`() {
        val model = videoSummary(clip("a", 100.0), clip("b", 90.0))
        awaitText("Compress 2 videos")

        button("Compress 2 videos").performClick()

        assertEquals(listOf(Triple(listOf("/sdcard/DCIM/a.mp4", "/sdcard/DCIM/b.mp4"), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
        assertEquals(emptySet<String>(), model.state.value.videoSelected)
    }

    @Test
    fun `Schedule on videos starts their batch for later`() {
        val model = videoSummary(clip("a", 100.0))
        awaitText("Compress 1 video")

        button("Schedule").performClick()
        compose.onNodeWithText("Schedule the compression").performScrollTo().performClick()

        assertEquals(listOf(Triple(listOf("/sdcard/DCIM/a.mp4"), ResolutionCap.P1080, FrameRateCap.FPS_60)), batches.startedVideos)
        assertEquals(listOf(BatchSchedule(LocalTime.of(23, 0), charging = false)), batches.scheduled)
        assertEquals(emptySet<String>(), model.state.value.videoSelected)
    }

    @Test
    fun `the caps change on the page, and its saving follows`() {
        videoSummary(clip("a", 100.0))
        awaitText("Compress 1 video")

        compose.onNodeWithText("720p").performScrollTo().performClick()

        val saving = clip("a", 100.0).size - ((6_000_000 * 1.25 + 256_000) * 10 / 8).toLong()
        awaitText("Saves about ${size(saving)}", substring = true)
    }

    @Test
    fun `videos that are all left as they are are counted, with nothing to confirm`() {
        videoSummary(clip("pq", 100.0, HdrTransfer.PQ))

        awaitText("1 video is left as it is")
        compose.onNode(hasText("Schedule")).assertDoesNotExist()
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

    private fun ready(canCompareSplit: Boolean) {
        videoPreview = { _, _, _, out -> VideoPreview.Ready(out, 3_500, 6_500, 1920, 1080, 60.0, canCompareSplit) }
    }

    private fun landscape(name: String, mbps: Double) = clip(name, mbps).copy(width = 1920, height = 1080)

    /** The players of the summary's preview: the grid's loops are built on their own thread. */
    private fun previewPlayers() = players.made.filter { it.builtOn != clipLoops.thread }

    private fun previewSummaryOf(vararg videos: CompressibleVideo): CompressViewModel {
        val model = videoSummary(*videos)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("videoPreview").fetchSemanticsNodes().isNotEmpty() }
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
        awaitText("Original\n${size(clip("b", 90.0).size)} · 1080p · 60 fps")
    }

    @Test
    fun `while the preview encodes it shows progress, what the video is and would become, and builds no player`() {
        videoPreview = { _, _, _, _ -> awaitCancellation() }
        val video = clip("a", 100.0)
        previewSummaryOf(video)
        compose.onAllNodesWithContentDescription("of 1:", substring = true).assertCountEquals(0)
        fun after(resolution: ResolutionCap, frameRate: FrameRateCap, facts: String) = "Compressed\nabout ${size(video.estimatedBytes(resolution, frameRate))} · $facts"

        compose.onNodeWithText("Compressing a 3 s clip for the preview").assertExists()
        compose.onNodeWithText("Original\n${size(video.size)} · 1080p · 60 fps").assertExists()
        compose.onNodeWithText(after(ResolutionCap.P1080, FrameRateCap.FPS_60, "1080p · 60 fps")).assertExists()
        compose.onNodeWithText("720p").performScrollTo().performClick()
        compose.onNodeWithText("30 fps").performScrollTo().performClick()
        awaitText(after(ResolutionCap.P720, FrameRateCap.FPS_30, "720p · 30 fps"))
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
    fun `a video that falls below the margin under the caps is listed as left as it is`() {
        videoSummary(clip("a", 100.0), clip("b", 10.0))
        awaitText("1 video is left as it is")

        compose.onNodeWithText("720p").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1 video is left as it is").assertDoesNotExist()
        compose.onNodeWithText("1080p").performScrollTo().performClick()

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
    fun `leaving the page releases the preview's players`() {
        ready(canCompareSplit = true)
        previewSummaryOf(landscape("a", 100.0))
        assertEquals(2, previewPlayers().size)

        onScreen = false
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
