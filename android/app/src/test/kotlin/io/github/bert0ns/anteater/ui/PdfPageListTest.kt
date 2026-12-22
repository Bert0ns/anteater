package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfPageListTest {
    @get:Rule
    val compose = createComposeRule()

    private val zoom = Zoom(IntSize.Zero, 8f)
    private val list = LazyListState()
    private val parts = mutableListOf<Pair<Int, PagePart>>()
    private var taps = 0

    private fun show(pages: Int = 20) = compose.setContent {
        Box(Modifier.size(200.dp, 300.dp)) {
            PdfPageList(
                List(pages) { 0.7f },
                200,
                { taps++ },
                { _, _ -> Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) },
                { index, part ->
                    parts += index to part
                    Bitmap.createBitmap(part.rect.width, part.rect.height, Bitmap.Config.ARGB_8888)
                },
                Modifier.testTag("pages"),
                zoom,
                list,
            )
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onNodeWithTag("pages").performTouchInput(block)
        compose.waitForIdle()
    }

    /** How far down the pages the top of the view is, for a view that stays on the first page. */
    private fun position() = list.firstVisibleItemScrollOffset - zoom.offset.y / zoom.scale

    @Test
    fun `one finger scrolls pages that are not zoomed, and draws no part again`() {
        show()

        touch { swipeUp() }

        assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
        assertEquals(1f, zoom.scale)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(emptyList<Any>(), parts)
    }

    @Test
    fun `a pinch zooms, and draws what is on screen again within a screen of pixels`() {
        show()

        touch { pinch(center - Offset(20f, 0f), center - Offset(80f, 0f), center + Offset(20f, 0f), center + Offset(80f, 0f)) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        assertTrue("the zoom is ${zoom.scale}", zoom.scale > 2f)
        assertTrue(parts.isNotEmpty())
        for ((_, part) in parts) assertTrue("$part in ${zoom.size}", part.rect.width <= zoom.size.width && part.rect.height <= zoom.size.height)
    }

    @Test
    fun `a double tap zooms in on its point, and another goes back out`() {
        show()

        touch { doubleClick(Offset(50f, 120f)) }
        assertEquals(PDF_DOUBLE_TAP_ZOOM, zoom.scale, 0.001f)
        assertEquals(50f * (1 - PDF_DOUBLE_TAP_ZOOM), zoom.offset.x, 0.5f)
        assertEquals(120f * (1 - 1 / PDF_DOUBLE_TAP_ZOOM), position(), 1f)

        touch { doubleClick(Offset(50f, 120f)) }
        assertEquals(1f, zoom.scale)
        assertEquals(Offset.Zero, zoom.offset)
        assertEquals(0, taps)
    }

    @Test
    fun `a drag on zoomed pages pans both ways, and on through the pages to the end of the last`() {
        show(pages = 3)
        touch { doubleClick(center) }
        val before = zoom.offset

        touch { swipe(center, center - Offset(40f, 40f), durationMillis = 400) }
        assertTrue("panned from $before to ${zoom.offset}", zoom.offset.x < before.x && zoom.offset.y < before.y)

        repeat(15) { touch { swipeUp() } }
        assertTrue(!list.canScrollForward)
        assertEquals(zoom.size.height * (1 - zoom.scale), zoom.offset.y, 0.5f)
    }

    @Test
    fun `a pan goes on after the finger lifts, and not when it rested first`() {
        show()
        touch { doubleClick(center) }
        val start = position()
        touch {
            down(center)
            repeat(5) { moveBy(Offset(0f, -10f), delayMillis = 10) }
            advanceEventTime(200)
            up()
        }
        val rested = position() - start

        val again = position()
        touch {
            down(center)
            repeat(5) { moveBy(Offset(0f, -10f), delayMillis = 10) }
            up()
        }

        assertTrue("rested $rested, flung ${position() - again}", list.firstVisibleItemIndex > 0 || position() - again > rested * 1.2f)
    }

    @Test
    fun `a tap soon after a fling reaches the end of the last page is told`() {
        show(pages = 2)
        touch { doubleClick(center) }
        repeat(15) { touch { swipeUp() } }
        assertTrue(!list.canScrollForward)
        compose.mainClock.autoAdvance = false
        val pages = compose.onNodeWithTag("pages")

        pages.performTouchInput { swipe(center, center - Offset(0f, 100f), durationMillis = 50) }
        compose.mainClock.advanceTimeBy(200)
        pages.performTouchInput { click() }
        compose.mainClock.advanceTimeBy(1_000)

        assertEquals(1, taps)
    }

    @Test
    fun `a drag the system takes over does not fling`() {
        show()
        touch { doubleClick(center) }
        touch {
            down(center)
            repeat(5) { moveBy(Offset(0f, -10f), delayMillis = 10) }
        }
        val before = list.firstVisibleItemIndex to position()

        touch { cancel() }
        compose.mainClock.advanceTimeBy(1_000)

        assertEquals(before, list.firstVisibleItemIndex to position())
    }

    @Test
    fun `the corners of a part are the corners of its bitmap`() {
        val part = PagePart(IntSize(4000, 5600), IntRect(500, 300, 1500, 2300))
        val corners = floatArrayOf(500f / 8, 300f / 8, 1500f / 8, 2300f / 8) // a page of 500 x 700 points, at 8 pixels to a point

        part.matrix(500, 700).mapPoints(corners)

        assertArrayEquals(floatArrayOf(0f, 0f, 1000f, 2000f), corners, 0.01f)
    }

    @Test
    fun `a tap is told, zoomed or not`() {
        show()

        touch { click() }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1, taps)
        touch { doubleClick() }
        touch { click() }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(2, taps)
    }

    @Test
    fun `the part of a page to draw is what the view shows of it`() {
        val view = IntSize(1000, 2000)
        val page = IntSize(1000, 1400)

        assertNull(visiblePart(page, 0f, view, 1f, Offset.Zero))
        // At 4 times the page is 4000 x 5600, and the view is 500 to the right and 300 below its corner.
        assertEquals(PagePart(IntSize(4000, 5600), IntRect(500, 300, 1500, 2300)), visiblePart(page, 0f, view, 4f, Offset(-500f, -300f)))
        // The next page starts at 1408 in the list, past the bottom of the view, then partly in it.
        assertNull(visiblePart(page, 1408f, view, 4f, Offset(-500f, -300f)))
        assertEquals(IntRect(500, 0, 1500, 368), visiblePart(page, 1408f, view, 4f, Offset(-500f, -4000f))?.rect)
    }
}
