package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Runs [onScroll] only when [scrollToTop] increments after this composable enters composition,
 * so re-entering a screen with an already-incremented counter never clobbers its saved scroll
 * position (docs/design.md §8, #724).
 */
@Composable
internal fun ScrollToTopEffect(scrollToTop: Int, onScroll: suspend (reducedMotion: Boolean) -> Unit) {
    val reduced = isReducedMotion()
    var handled by remember { mutableIntStateOf(scrollToTop) }
    LaunchedEffect(scrollToTop) {
        if (scrollToTop > handled) {
            handled = scrollToTop
            onScroll(reduced)
        }
    }
}

/**
 * Horizontal drag-to-select / drag-to-mark across tiles in a [LazyGridState] (docs/design.md §8).
 *
 * Only activates when the pointer moves horizontally past touch slop before vertical scroll or
 * long-press takes over, so vertical scrolling, single-tap toggling and long-press full-size
 * preview remain unaffected. Once active, sweeping horizontally or across rows applies the
 * starting tile's toggled state to every newly crossed tile and triggers [Haptic.TICK] for each
 * tile whose state actually changes.
 */
@Composable
internal fun Modifier.dragToSelect(
    gridState: LazyGridState,
    itemKeys: List<String>,
    isSelected: (String) -> Boolean,
    onToggle: (String) -> Unit,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || itemKeys.isEmpty()) return this
    val haptics = LocalHapticFeedback.current
    val indexByKey = remember(itemKeys) { itemKeys.withIndex().associate { (i, key) -> key to i } }
    val currentKeys by rememberUpdatedState(itemKeys)
    val currentIndexByKey by rememberUpdatedState(indexByKey)
    val currentIsSelected by rememberUpdatedState(isSelected)
    val currentOnToggle by rememberUpdatedState(onToggle)
    return pointerInput(gridState) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pointerId = down.id
            var startKey: String? = null
            var lastIndex = -1
            var targetState = false
            val visited = HashSet<String>()

            // Wait for horizontal slop before claiming the gesture so vertical scroll, tap and
            // long-press keep working undisturbed.
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                if (!change.pressed || change.isConsumed) break
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (abs(dy) > touchSlop && abs(dy) >= abs(dx)) break
                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    val keys = currentKeys
                    val keyIndex = currentIndexByKey
                    val hit = hitTileKey(gridState.layoutInfo.visibleItemsInfo, keyIndex.keys, down.position)
                        ?: hitTileKey(gridState.layoutInfo.visibleItemsInfo, keyIndex.keys, change.position)
                        ?: break
                    val idx = keyIndex[hit] ?: break
                    change.consume()
                    startKey = hit
                    lastIndex = idx
                    targetState = !currentIsSelected(hit)
                    visited.add(hit)
                    currentOnToggle(hit)
                    haptics.performHapticFeedback(Haptic.TICK.type)
                    // Also cover the tile the pointer already reached when crossing slop.
                    val currentHit = hitTileKey(gridState.layoutInfo.visibleItemsInfo, keyIndex.keys, change.position)
                    if (currentHit != null && currentHit != hit) {
                        val currentIdx = keyIndex[currentHit]
                        if (currentIdx != null) {
                            applySweepRange(keys, lastIndex, currentIdx, targetState, visited, currentIsSelected, currentOnToggle) {
                                haptics.performHapticFeedback(Haptic.TICK.type)
                            }
                            lastIndex = currentIdx
                        }
                    }
                    break
                }
            }

            if (startKey == null) return@awaitEachGesture

            // Gesture is active: consume in Initial pass so vertical scroll and combinedClickable
            // do not interfere while the user sweeps across tiles and rows.
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                change.consume()
                if (!change.pressed) break
                val keys = currentKeys
                val keyIndex = currentIndexByKey
                val hit = hitTileKey(gridState.layoutInfo.visibleItemsInfo, keyIndex.keys, change.position) ?: continue
                val currentIdx = keyIndex[hit]
                if (currentIdx != null && currentIdx != lastIndex) {
                    applySweepRange(keys, lastIndex, currentIdx, targetState, visited, currentIsSelected, currentOnToggle) {
                        haptics.performHapticFeedback(Haptic.TICK.type)
                    }
                    lastIndex = currentIdx
                }
            }
        }
    }
}

internal fun hitTileKey(
    visibleItems: List<LazyGridItemInfo>,
    selectableKeys: Set<String>,
    position: Offset,
): String? {
    val x = position.x.toInt()
    val y = position.y.toInt()
    for (item in visibleItems) {
        val key = item.key as? String ?: continue
        if (key !in selectableKeys) continue
        val left = item.offset.x
        val top = item.offset.y
        if (x in left until (left + item.size.width) && y in top until (top + item.size.height)) {
            return key
        }
    }
    return null
}

private inline fun applySweepRange(
    keys: List<String>,
    fromIndex: Int,
    toIndex: Int,
    targetState: Boolean,
    visited: MutableSet<String>,
    isSelected: (String) -> Boolean,
    onToggle: (String) -> Unit,
    onTick: () -> Unit,
) {
    val start = min(fromIndex, toIndex)
    val end = max(fromIndex, toIndex)
    for (i in start..end) {
        val key = keys[i]
        if (visited.add(key) && isSelected(key) != targetState) {
            onToggle(key)
            onTick()
        }
    }
}
