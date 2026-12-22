// The pages of a PDF in the full size view of a file (docs/design.md §8): one list that zooms as a whole, with the part on screen drawn again at the zoom.
package io.github.bert0ns.anteater.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How far a page zooms, as a multiple of the screen's width. */
private const val PDF_MAX_ZOOM = 8f

/** The zoom of a double tap: a column of an A4 page about fills a phone. */
internal const val PDF_DOUBLE_TAP_ZOOM = 2.5f

/** How long the pages rest before the part on screen is drawn again, so a pan or a pinch does not draw at every frame. */
private const val SHARPEN_DELAY_MS = 150L

/** How long a finger rests before it lifts for its pan to end there, without a fling. */
private const val FLING_REST_MS = 40L

/** The [rect] of a page that is on screen, in the pixels of the whole page at the zoom, which is [page] large. */
internal data class PagePart(val page: IntSize, val rect: IntRect) {
    /** From the points of a page of [width] by [height] to the pixels of a bitmap of [rect]. */
    fun matrix(width: Int, height: Int) = Matrix().apply {
        setScale(page.width.toFloat() / width, page.height.toFloat() / height)
        postTranslate(-rect.left.toFloat(), -rect.top.toFloat())
    }
}

/** A [part] of a page drawn at the zoom it was asked for. */
internal class SharpPart(val part: PagePart, val bitmap: Bitmap)

/**
 * What the [view] shows of a page of [size] whose top is [top] in the list, zoomed by [scale] and moved by [offset]. Null when it
 * shows none of it, or when the page is not zoomed and its base bitmap is enough. A part is never larger than the view, so the
 * parts on screen hold about one screen of pixels at any zoom.
 */
internal fun visiblePart(size: IntSize, top: Float, view: IntSize, scale: Float, offset: Offset): PagePart? {
    if (scale <= 1f) return null
    val page = IntSize((size.width * scale).roundToInt(), (size.height * scale).roundToInt())
    val y = top * scale + offset.y
    val left = max(0, floor(-offset.x).toInt())
    val upper = max(0, floor(-y).toInt())
    val rect = IntRect(
        left,
        upper,
        min(min(page.width, ceil(view.width - offset.x).toInt()), left + view.width),
        min(min(page.height, ceil(view.height - y).toInt()), upper + view.height),
    )
    return if (rect.width > 0 && rect.height > 0) PagePart(page, rect) else null
}

private fun LazyListState.visiblePart(index: Int, zoom: Zoom): PagePart? {
    if (zoom.scale <= 1f) return null // read first, so a scroll at rest scale does not look the page up at every frame
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
    return visiblePart(IntSize(info.viewportSize.width, item.size), (item.offset - info.viewportStartOffset).toFloat(), zoom.size, zoom.scale, zoom.offset)
}

/** Zooms and pans, and scrolls the list by what is left of a pan once the view is at the edge of what the list lays out. Returns whether the pages moved. */
private fun LazyListState.transform(zoom: Zoom, centroid: Offset, pan: Offset, by: Float): Boolean {
    val before = zoom.offset
    val rest = zoom.transform(centroid, pan, by)
    val scrolled = if (rest.y != 0f) dispatchRawDelta(-rest.y / zoom.scale) else 0f
    return scrolled != 0f || zoom.offset != before
}

/**
 * Pinch zooms, one finger pans once zoomed, with a fling, and a double tap zooms in on its point or back out. It takes the fingers
 * before the list and the pager see them, so a pan can go both ways. One finger on pages that are not zoomed is left to them.
 */
private fun Modifier.pageGestures(zoom: Zoom, list: LazyListState, scope: CoroutineScope, onTap: () -> Unit) = this
    .pointerInput(zoom, list) {
        detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = { list.transform(zoom, it, Offset.Zero, if (zoom.scale > 1f) 1f / zoom.scale else PDF_DOUBLE_TAP_ZOOM) },
        )
    }
    .pointerInput(zoom, list) {
        val decay = splineBasedDecay<Offset>(this)
        var fling: Job? = null
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // A finger that stops a fling is not a tap.
            if (fling?.isActive == true) down.consume()
            fling?.cancel()
            val tracker = VelocityTracker()
            var panned = Offset.Zero
            var lastMove = down.uptimeMillis
            var dragging = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                dragging = dragging || event.isPastTap(down, viewConfiguration.touchSlop)
                val pressed = event.changes.any { it.pressed }
                if (pressed && (event.changes.size > 1 || (dragging && zoom.scale > 1f))) {
                    val pan = event.calculatePan()
                    list.transform(zoom, event.calculateCentroid(), pan, event.calculateZoom())
                    event.changes.forEach { it.consume() }
                    if (event.changes.size > 1) tracker.resetTracking()
                    panned += pan
                    lastMove = event.changes[0].uptimeMillis
                    tracker.addPosition(lastMove, panned)
                    // A lift that comes consumed is a gesture the system took over: it has no fling.
                } else if (!pressed && dragging && zoom.scale > 1f && event.changes.none { it.isConsumed } && event.changes[0].uptimeMillis - lastMove < FLING_REST_MS) {
                    val limit = viewConfiguration.maximumFlingVelocity
                    val velocity = tracker.calculateVelocity(Velocity(limit, limit))
                    fling = scope.launch {
                        var last = Offset.Zero
                        AnimationState(Offset.VectorConverter, Offset.Zero, Offset(velocity.x, velocity.y)).animateDecay(decay) {
                            val step = value - last
                            last = value
                            // At the edge it ends, or it would take the taps that follow as fingers that stop it.
                            if (step != Offset.Zero && !list.transform(zoom, Offset.Zero, step, 1f)) cancelAnimation()
                        }
                    }
                }
            } while (pressed)
            if (zoom.scale < FIT_SNAP) zoom.reset()
        }
    }

/**
 * The pages of a PDF, each of a shape in [aspects], one under the other. [render] draws a page at a width in pixels, and
 * [renderPart] the part of one that a zoom shows. A tap that is not the first of two calls [onTap].
 */
@Composable
internal fun PdfPageList(
    aspects: List<Float>,
    width: Int,
    onTap: () -> Unit,
    render: suspend (index: Int, width: Int) -> Bitmap?,
    renderPart: suspend (index: Int, part: PagePart) -> Bitmap?,
    modifier: Modifier = Modifier,
    zoom: Zoom = remember { Zoom(IntSize.Zero, PDF_MAX_ZOOM) },
    list: LazyListState = rememberLazyListState(),
) {
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap)
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).clipToBounds().onSizeChanged { zoom.size = it }.pageGestures(zoom, list, scope) { tap() }) {
        LazyColumn(
            Modifier.fillMaxSize().zoomed(zoom),
            state = list,
            contentPadding = PaddingValues(top = 64.dp, bottom = BAR_ROOM),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(aspects.size) { index ->
                val page by produceState<Bitmap?>(null, index, width) { value = render(index, width) }
                // The last part stays while the next one is drawn: it is still where it belongs on the page.
                val sharp by produceState<SharpPart?>(null, index) {
                    snapshotFlow { list.visiblePart(index, zoom) }.collectLatest { part ->
                        if (part == null) {
                            value = null
                        } else {
                            delay(SHARPEN_DELAY_MS)
                            renderPart(index, part)?.let { value = SharpPart(part, it) }
                        }
                    }
                }
                // The white page keeps its room before it is drawn, so only the pages on screen are asked for.
                PdfPage(index, aspects.size, aspects[index], page, sharp)
            }
        }
    }
}

private val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)

/**
 * Page [index] of [count] as a white sheet of the shape [aspect], with its [bitmap] once drawn and the [sharp] part of a zoom over
 * it. Its own node for a screen reader, whatever holds it.
 */
@Composable
internal fun PdfPage(index: Int, count: Int, aspect: Float, bitmap: Bitmap?, sharp: SharpPart? = null) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.White).semantics(mergeDescendants = true) {}.drawWithContent {
            drawContent()
            sharp?.let {
                // Through the native canvas, since a whole pixel of the page is several of the screen's once zoomed.
                val x = size.width / it.part.page.width
                val y = size.height / it.part.page.height
                val rect = it.part.rect
                drawIntoCanvas { canvas -> canvas.nativeCanvas.drawBitmap(it.bitmap, null, RectF(rect.left * x, rect.top * y, rect.right * x, rect.bottom * y), SMOOTH) }
            }
        },
    ) {
        bitmap?.let {
            Image(it.asImageBitmap(), stringResource(R.string.file_pdf_page, index + 1, count), Modifier.fillMaxSize(), contentScale = ContentScale.FillWidth)
        }
    }
}
