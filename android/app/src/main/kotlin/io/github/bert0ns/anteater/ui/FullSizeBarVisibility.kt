package io.github.bert0ns.anteater.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Whether the bar of the full size view is out of the way, so the photo or the video shows whole (#473). A tap sets it on a
 * photo ([tapPhoto]), a vertical swipe on a video and a swipe up on a photo too ([swipeBar]), and [BarAutoHide] sets it while a
 * video plays. The view makes one, resets it on every page, and [FullSizeBar] reads it. It also holds whether the sheet of the
 * file's details is open, which a swipe up on a bar that shows and a button of the bar open (#568).
 */
internal class FullSizeBarState {
    var hidden by mutableStateOf(false)

    /** Whether the sheet with the details of the page's file is open. */
    var detailsPath by mutableStateOf<String?>(null)
    var details by mutableStateOf(false)

    /** The switch "Move to trash after sharing" of the bar (#399). Off each time the view opens. */
    var trashAfterShare by mutableStateOf(false)

    /** Whether the view offers that switch: the app can honour it and the view shares. The view tells it. */
    var offersTrashAfterShare by mutableStateOf(false)

    /** Whether a touch exploration service such as TalkBack is on, which keeps the bar on screen: the view tells it. */
    var screenReader by mutableStateOf(false)

    /** Whether system animations are disabled (reduced motion): keeps immediate dismiss without spring animations. */
    var reducedMotion by mutableStateOf(false)

    /** Live downward drag offset in pixels during an interactive swipe-to-dismiss, or 0 when at rest. */
    var dismissOffset by mutableFloatStateOf(0f)

    /** Progress of the interactive swipe-to-dismiss in 0..1, used to scale the media and fade the backdrop. */
    var dismissProgress by mutableFloatStateOf(0f)

    fun resetDismiss() {
        dismissOffset = 0f
        dismissProgress = 0f
    }

    /** Whether the bar shows: it always does with a screen reader on, whose user could not reach its controls. */
    val shown get() = !hidden || screenReader

    /** Whether the video of the page plays, as [BarAutoHide] saw it last. */
    var playing = false

    /** A swipe up brought the bar back while a video plays, so it stays until the next pause. */
    var pinned = false

    /** Whether a finger is on the seek bar, which the bar must not fade out from under. */
    var holding by mutableStateOf(false)

    /** Counts the touches of the controls that start the wait for [BarAutoHide] again. */
    var touches by mutableIntStateOf(0)
        private set

    fun touched() {
        touches++
    }

    /**
     * A swipe up shows a hidden bar, and a swipe up on a bar the video hid keeps it; on a bar that shows, it asks for the file's
     * details (#568). A swipe down hides a bar that shows, and closes the view once it is hidden, so it takes two (#523), unless it
     * [closesAtOnce], as on a photo (#567). Returns whether the swipe asks for that second step, the details or the close. Does
     * nothing with a screen reader on.
     */
    fun swipe(hide: Boolean, closesAtOnce: Boolean = false): Boolean {
        if (screenReader) return false
        if (!hide) {
            if (!hidden) return true
            if (playing) pinned = true
            hidden = false
            return false
        }
        if (hidden || closesAtOnce) return true
        pinned = false
        hidden = true
        return false
    }

    /**
     * A tap on a photo hides the bar or shows it, since its swipe down closes the view (#567). With a screen reader on, whose bar
     * stays, it closes the view. Returns whether the view should close.
     */
    fun tapPhoto(): Boolean {
        if (screenReader) return true
        hidden = !hidden
        return false
    }
}

internal val LocalFullSizeBar = staticCompositionLocalOf { FullSizeBarState() }

/**
 * Hides the bar of the full size view [BAR_HIDE_DELAY_MS] after the video starts to play, and shows it again when the video
 * pauses, ends or gives way to another, so a tap, which pauses, brings the controls back. A touch of the controls starts the wait
 * again, and a finger on the seek bar holds the bar. A swipe up while it plays keeps the bar until the next pause. It never hides
 * the bar on its own with a screen reader on. A photo never hides it on its own.
 */
@Composable
internal fun BarAutoHide(playback: VideoPlayback) {
    val bar = LocalFullSizeBar.current
    // A drag on the seek bar pauses the video under the finger, which is not a pause of the user's (#579).
    val playing = playback.playsOn
    LaunchedEffect(playing, playback.loaded, bar.screenReader, bar.touches, bar.holding) {
        bar.playing = playing
        if (!playing || bar.screenReader) {
            bar.pinned = false
            bar.hidden = false
        } else if (!bar.pinned) {
            bar.hidden = false
            if (!bar.holding) {
                delay(BAR_HIDE_DELAY_MS)
                bar.hidden = true
            }
        }
    }
}

/** Whether TalkBack or another touch exploration service is on, kept up to date while it changes. */
@Composable
internal fun rememberTouchExploration(): Boolean {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var on by remember { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

/**
 * A vertical swipe: up shows the bar and, with the bar already shown, opens the file's details (#568); down hides it and, with the
 * bar already hidden, calls [onClose] (#523). With [closesAtOnce], down calls [onClose] whether the bar shows or not (#567).
 * When a downward swipe can close the view and [isAtRest] holds (photo at scale 1), the media follows the finger, scales down
 * slightly, and fades the backdrop proportionally unless [FullSizeBarState.reducedMotion] is on. Releasing past the distance or
 * velocity threshold closes the view; releasing below it springs back to rest. It claims a finger only when the first move past
 * the touch slop is more vertical than horizontal, so a flick that is mostly sideways stays the pager's. A second finger leaves
 * it to the pinch.
 */
internal fun Modifier.swipeBar(
    bar: FullSizeBarState,
    onClose: () -> Unit,
    closesAtOnce: Boolean = false,
    path: String? = null,
    isAtRest: () -> Boolean = { true },
): Modifier = pointerInput(bar, onClose, closesAtOnce, path) {
    val fadeDistance = DISMISS_FADE_DISTANCE.toPx()
    val dismissDistance = DISMISS_DISTANCE.toPx()
    val dismissVelocity = DISMISS_VELOCITY.toPx()
    val minSwipe = SWIPE_DISTANCE.toPx()
    var resetJob: Job? = null
    coroutineScope {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!isAtRest()) return@awaitEachGesture
            var dx = 0f
            var dy = 0f
            var startOffset = 0f
            var claimed = false
            var dismissing = false
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || event.changes.size > 1 || (change.isConsumed && !claimed)) {
                    if (dismissing) resetJob = launch { animateDismissReset(bar, fadeDistance) }
                    return@awaitEachGesture
                }
                val move = change.positionChange()
                dx += move.x
                dy += move.y
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                if (!claimed && hypot(dx, dy) >= viewConfiguration.touchSlop) {
                    if (abs(dy) <= abs(dx) || !isAtRest()) return@awaitEachGesture
                    claimed = true
                    val canDismiss = !bar.screenReader && (closesAtOnce || bar.hidden)
                    dismissing = dy > 0f && canDismiss && !bar.reducedMotion
                    if (dismissing) {
                        resetJob?.cancel()
                        startOffset = bar.dismissOffset
                    }
                }
                if (claimed) {
                    change.consume()
                    if (dismissing) {
                        val offset = (startOffset + dy).coerceAtLeast(0f)
                        bar.dismissOffset = offset
                        bar.dismissProgress = dismissProgress(offset, fadeDistance)
                    }
                }
                if (!change.pressed) {
                    if (dismissing) {
                        val offset = (startOffset + dy).coerceAtLeast(0f)
                        val velocityY = velocityTracker.calculateVelocity().y
                        if (shouldDismiss(offset, velocityY, dismissDistance, dismissVelocity, minSwipe)) {
                            bar.resetDismiss()
                            onClose()
                        } else {
                            resetJob = launch { animateDismissReset(bar, fadeDistance) }
                        }
                    } else if (claimed && dy != 0f && bar.swipe(hide = dy > 0, closesAtOnce) && abs(dy) >= minSwipe) {
                        if (dy > 0) {
                            onClose()
                        } else {
                            bar.detailsPath = path
                            bar.details = true
                        }
                    }
                    return@awaitEachGesture
                }
            }
        }
    }
}.graphicsLayer {
    val offset = bar.dismissOffset
    if (offset > 0f) {
        val scale = dismissScale(bar.dismissProgress)
        translationY = offset
        scaleX = scale
        scaleY = scale
    }
}

private suspend fun animateDismissReset(bar: FullSizeBarState, fadeDistance: Float) {
    val start = bar.dismissOffset
    if (start <= 0f) {
        bar.resetDismiss()
        return
    }
    animate(
        initialValue = start,
        targetValue = 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
    ) { value, _ ->
        val clamped = value.coerceAtLeast(0f)
        bar.dismissOffset = clamped
        bar.dismissProgress = dismissProgress(clamped, fadeDistance)
    }
    bar.resetDismiss()
}

internal fun dismissProgress(offsetPx: Float, fadeDistancePx: Float): Float = if (fadeDistancePx <= 0f) 0f else (offsetPx / fadeDistancePx).coerceIn(0f, 1f)

internal fun dismissScale(progress: Float): Float = 1f - progress.coerceIn(0f, 1f) * DISMISS_MAX_SCALE_REDUCTION

internal fun dismissBackdropAlpha(progress: Float): Float = (1f - progress.coerceIn(0f, 1f)).coerceIn(0f, 1f)

internal fun shouldDismiss(
    offsetPx: Float,
    velocityPxPerSec: Float,
    distanceThresholdPx: Float,
    velocityThresholdPxPerSec: Float,
    minFlickDistancePx: Float,
): Boolean = offsetPx >= distanceThresholdPx || (offsetPx >= minFlickDistancePx && velocityPxPerSec >= velocityThresholdPxPerSec)

private const val BAR_HIDE_DELAY_MS = 1_000L

/** How far from where it went down a finger lifts for its swipe to close the view, or to open the details. */
private val SWIPE_DISTANCE = 48.dp

/** Distance of a slow downward drag that closes the full-size viewer. */
private val DISMISS_DISTANCE = 120.dp

/** Downward release velocity (per second) that closes the full-size viewer after at least [SWIPE_DISTANCE]. */
private val DISMISS_VELOCITY = 600.dp

/** Downward drag distance over which the backdrop fades out and the media reaches its minimum scale. */
private val DISMISS_FADE_DISTANCE = 300.dp

private const val DISMISS_MAX_SCALE_REDUCTION = 0.15f
