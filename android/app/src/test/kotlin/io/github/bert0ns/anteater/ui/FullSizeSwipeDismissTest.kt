package io.github.bert0ns.anteater.ui

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.up
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class FullSizeSwipeDismissTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `dismissProgress scales linearly and clamps to 0_1`() {
        assertEquals(0f, dismissProgress(0f, 300f), 1e-5f)
        assertEquals(0.5f, dismissProgress(150f, 300f), 1e-5f)
        assertEquals(1f, dismissProgress(300f, 300f), 1e-5f)
        assertEquals(1f, dismissProgress(600f, 300f), 1e-5f)
        assertEquals(0f, dismissProgress(-50f, 300f), 1e-5f)
        assertEquals(0f, dismissProgress(100f, 0f), 1e-5f)
    }

    @Test
    fun `dismissScale and dismissBackdropAlpha respond to progress`() {
        assertEquals(1f, dismissScale(0f), 1e-5f)
        assertEquals(0.925f, dismissScale(0.5f), 1e-5f)
        assertEquals(0.85f, dismissScale(1f), 1e-5f)
        assertEquals(1f, dismissBackdropAlpha(0f), 1e-5f)
        assertEquals(0.5f, dismissBackdropAlpha(0.5f), 1e-5f)
        assertEquals(0f, dismissBackdropAlpha(1f), 1e-5f)
    }

    @Test
    fun `shouldDismiss triggers on distance or velocity past threshold`() {
        assertTrue(shouldDismiss(offsetPx = 240f, velocityPxPerSec = 0f, distanceThresholdPx = 240f, velocityThresholdPxPerSec = 1200f, minFlickDistancePx = 96f))
        assertTrue(shouldDismiss(offsetPx = 100f, velocityPxPerSec = 1500f, distanceThresholdPx = 240f, velocityThresholdPxPerSec = 1200f, minFlickDistancePx = 96f))
        assertFalse(shouldDismiss(offsetPx = 100f, velocityPxPerSec = 200f, distanceThresholdPx = 240f, velocityThresholdPxPerSec = 1200f, minFlickDistancePx = 96f))
        assertFalse(shouldDismiss(offsetPx = 50f, velocityPxPerSec = 2000f, distanceThresholdPx = 240f, velocityThresholdPxPerSec = 1200f, minFlickDistancePx = 96f))
    }

    @Test
    fun `dragging down tracks live offset and progress and closes past threshold`() {
        val bar = FullSizeBarState()
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalFullSizeBar provides bar) {
                Box(Modifier.fillMaxSize().testTag("media").swipeBar(bar, onClose = { closed = true }, closesAtOnce = true))
            }
        }
        compose.onNodeWithTag("media").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 500L)
        }
        compose.waitForIdle()
        assertFalse(closed)
        assertTrue("expected positive dismissOffset, got ${bar.dismissOffset}", bar.dismissOffset > 0f)
        assertTrue("expected positive dismissProgress, got ${bar.dismissProgress}", bar.dismissProgress > 0f)
        assertTrue("expected faded backdrop alpha", dismissBackdropAlpha(bar.dismissProgress) < 1f)

        compose.onNodeWithTag("media").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(closed)
        assertEquals(0f, bar.dismissOffset, 1e-4f)
        assertEquals(0f, bar.dismissProgress, 1e-4f)
    }

    @Test
    fun `releasing below threshold springs back without closing`() {
        val bar = FullSizeBarState()
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalFullSizeBar provides bar) {
                Box(Modifier.fillMaxSize().testTag("media").swipeBar(bar, onClose = { closed = true }, closesAtOnce = true))
            }
        }
        compose.onNodeWithTag("media").performTouchInput {
            down(center)
            moveBy(Offset(0f, 120f), delayMillis = 500L)
        }
        compose.waitForIdle()
        assertTrue("expected positive dismissOffset during drag", bar.dismissOffset > 0f)

        compose.onNodeWithTag("media").performTouchInput { up() }
        compose.waitForIdle()
        assertFalse(closed)
        assertEquals(0f, bar.dismissOffset, 1e-4f)
        assertEquals(0f, bar.dismissProgress, 1e-4f)
    }

    @Test
    fun `video swipe down hides bar first, then interactively dismisses on second swipe`() {
        val bar = FullSizeBarState()
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalFullSizeBar provides bar) {
                Box(Modifier.fillMaxSize().testTag("video").swipeBar(bar, onClose = { closed = true }, closesAtOnce = false))
            }
        }
        compose.onNodeWithTag("video").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 300L)
        }
        compose.waitForIdle()
        assertEquals("first swipe should not drag-dismiss while bar is shown", 0f, bar.dismissOffset, 1e-4f)
        compose.onNodeWithTag("video").performTouchInput { up() }
        compose.waitForIdle()
        assertFalse(closed)
        assertTrue(bar.hidden)

        compose.onNodeWithTag("video").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 300L)
        }
        compose.waitForIdle()
        assertTrue("second swipe should drag-dismiss once bar is hidden", bar.dismissOffset > 0f)
        compose.onNodeWithTag("video").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun `zoomed photo pans on downward drag without dismissing`() {
        val bar = FullSizeBarState()
        val position = mutableStateOf(PhotoPosition(centerU = 0.5f, centerV = 0.5f, scale = 2.5f))
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalFullSizeBar provides bar) {
                Box(Modifier.fillMaxSize().testTag("zoomed")) {
                    ZoomableImage("/sdcard/a.jpg", onClose = { closed = true }, position = position)
                }
            }
        }
        compose.onNodeWithTag("zoomed").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 300L)
            up()
        }
        compose.waitForIdle()
        assertFalse(closed)
        assertEquals(0f, bar.dismissOffset, 1e-4f)
        assertTrue("expected zoomed photo to pan vertically", position.value.centerV != 0.5f)
    }

    @Test
    fun `horizontal paging works without triggering dismiss`() {
        var settledPage = 0
        var closed = false
        compose.setContent {
            FullSizeViewer(
                paths = listOf("/sdcard/a.jpg", "/sdcard/b.jpg"),
                start = "/sdcard/a.jpg",
                onClose = { closed = true },
                onPage = { settledPage = it },
            ) {}
        }
        compose.onNodeWithTag("fullSize").assertIsDisplayed()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertFalse(closed)
        assertEquals(1, settledPage)
    }

    @Test
    fun `upward swipe opens file details without dismissing`() {
        val bar = FullSizeBarState()
        var closed = false
        compose.setContent {
            CompositionLocalProvider(LocalFullSizeBar provides bar) {
                Box(Modifier.fillMaxSize().testTag("media").swipeBar(bar, onClose = { closed = true }, closesAtOnce = true, path = "/sdcard/a.jpg"))
            }
        }
        compose.onNodeWithTag("media").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertFalse(closed)
        assertTrue(bar.details)
        assertEquals("/sdcard/a.jpg", bar.detailsPath)
        assertEquals(0f, bar.dismissOffset, 1e-4f)
    }

    @Test
    fun `reduced motion skips live drag motion and dismisses immediately on release`() {
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var capturedBar: FullSizeBarState? = null
        var closed = false
        compose.setContent {
            ViewerDialog(onClose = { closed = true }, page = 0, shareable = false) { bar ->
                capturedBar = bar
                Box(Modifier.fillMaxSize().testTag("media").swipeBar(bar, onClose = { closed = true }, closesAtOnce = true))
            }
        }
        compose.onNodeWithTag("media").performTouchInput {
            down(center)
            moveBy(Offset(0f, 300f), delayMillis = 300L)
        }
        compose.waitForIdle()
        assertTrue(capturedBar!!.reducedMotion)
        assertEquals(0f, capturedBar!!.dismissOffset, 1e-4f)
        assertEquals(0f, capturedBar!!.dismissProgress, 1e-4f)

        compose.onNodeWithTag("media").performTouchInput { up() }
        compose.waitForIdle()
        assertTrue(closed)
    }
}
