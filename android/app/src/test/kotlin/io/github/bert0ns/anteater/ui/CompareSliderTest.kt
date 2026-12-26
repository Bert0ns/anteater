package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

// The gesture text is the image's description: on screen the handle shows it.
private const val COMPARE = "Original on the left, compressed at the chosen level on the right. Drag the handle to move the line. Pinch to zoom, drag to move the photo, double tap to see the whole photo."
private const val SLIDER = "Comparison line. The original is on its left, the compressed copy on its right."

/** The before and after of a photo, and the sheet of what is compressed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h740dp")
class CompareSliderTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val haptics = RecordingHaptics()

    private val line = mutableFloatStateOf(0.5f)

    private fun zoomPanel(zoom: Zoom) = compose.setContent {
        CompositionLocalProvider(LocalHapticFeedback provides haptics) {
            Box(Modifier.size(200.dp)) { CompareSlider(File(folder.root, "none.jpg"), File(folder.root, "none2.jpg"), zoom, line, true, Modifier.fillMaxSize()) }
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

    @Test
    fun `one finger on a photo that is not zoomed leaves the drag to the page`() {
        val zoom = Zoom(IntSize(4000, 3000))
        zoomPanel(zoom)

        compose.onNodeWithContentDescription(COMPARE).performTouchInput { swipe(Offset(150f, 50f), Offset(110f, 50f)) }

        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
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
    fun `the sheet of what is compressed has two short lists`() {
        compose.setContent { SupportedFormatsSheet(hdrSupported = true) {} }

        compose.onNodeWithText("• JPEG, WebP, PNG and HEIC photos (PNGs are saved as WebP, HEIC photos stay HEIC)").assertExists()
        compose.onNodeWithText("• Ultra HDR JPEG photos").assertExists()
        compose.onNodeWithText("• Motion Photos and animated images, whose video or animation would be lost").assertExists()
        compose.onNodeWithText("HDR photos, on this version", substring = true).assertDoesNotExist()
    }

    @Test
    fun `below Android 14 the sheet says HDR photos are not compressed`() {
        compose.setContent { SupportedFormatsSheet(hdrSupported = false) {} }

        compose.onNodeWithText("• HDR photos, on this version of Android").assertExists()
        compose.onNodeWithText("• Ultra HDR JPEG photos").assertDoesNotExist()
    }
}
