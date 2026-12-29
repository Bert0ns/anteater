package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DragSelectTest {
    @get:Rule
    val compose = createComposeRule()

    private class RecordingHaptics : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `horizontal drag selects consecutive tiles and fires Haptic TICK per newly toggled tile`() {
        val keys = (0 until 12).map { "tile-$it" }
        var selected by mutableStateOf(setOf("tile-1"))
        val haptics = RecordingHaptics()
        val opened = mutableListOf<String>()

        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                val grid = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .size(300.dp, 400.dp)
                        .testTag("grid")
                        .dragToSelect(
                            gridState = grid,
                            itemKeys = keys,
                            isSelected = { it in selected },
                            onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                        ),
                    state = grid,
                ) {
                    items(keys, key = { it }) { key ->
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .testTag(key)
                                .combinedClickable(
                                    onClick = { selected = if (key in selected) selected - key else selected + key },
                                    onLongClick = { opened += key },
                                ),
                        )
                    }
                }
            }
        }

        // Sweep across the first row: tile-0 (unselected) -> tile-1 (already selected) -> tile-2 (unselected).
        compose.onNodeWithTag("grid").performTouchInput {
            swipe(start = Offset(width * 0.15f, height * 0.12f), end = Offset(width * 0.85f, height * 0.12f))
        }
        compose.waitForIdle()

        assertEquals(setOf("tile-0", "tile-1", "tile-2"), selected)
        // Only tile-0 and tile-2 changed state; tile-1 was already selected.
        assertEquals(listOf(Haptic.TICK.type, Haptic.TICK.type), haptics.events)
        assertTrue(opened.isEmpty())
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `horizontal drag starting on a selected tile deselects consecutive tiles`() {
        val keys = (0 until 9).map { "tile-$it" }
        var selected by mutableStateOf(setOf("tile-0", "tile-1", "tile-2"))
        val haptics = RecordingHaptics()

        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                val grid = rememberLazyGridState()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .size(300.dp, 300.dp)
                        .testTag("grid")
                        .dragToSelect(
                            gridState = grid,
                            itemKeys = keys,
                            isSelected = { it in selected },
                            onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                        ),
                    state = grid,
                ) {
                    items(keys, key = { it }) { key ->
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .testTag(key)
                                .combinedClickable(
                                    onClick = { selected = if (key in selected) selected - key else selected + key },
                                    onLongClick = {},
                                ),
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("grid").performTouchInput {
            swipe(start = Offset(width * 0.85f, height * 0.15f), end = Offset(width * 0.15f, height * 0.15f))
        }
        compose.waitForIdle()

        assertTrue(selected.isEmpty())
        assertEquals(3, haptics.events.count { it == Haptic.TICK.type })
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `vertical drag scrolls the grid without toggling tiles`() {
        val keys = (0 until 30).map { "tile-$it" }
        var selected by mutableStateOf(emptySet<String>())
        lateinit var gridState: LazyGridState

        compose.setContent {
            gridState = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .size(300.dp, 300.dp)
                    .testTag("grid")
                    .dragToSelect(
                        gridState = gridState,
                        itemKeys = keys,
                        isSelected = { it in selected },
                        onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                    ),
                state = gridState,
            ) {
                items(keys, key = { it }) { key ->
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .testTag(key)
                            .combinedClickable(
                                onClick = { selected = if (key in selected) selected - key else selected + key },
                                onLongClick = {},
                            ),
                    )
                }
            }
        }

        compose.onNodeWithTag("grid").performTouchInput {
            swipeUp(startY = height * 0.85f, endY = height * 0.15f)
        }
        compose.waitForIdle()

        assertTrue("Expected grid to scroll vertically", gridState.firstVisibleItemIndex > 0)
        assertTrue("Vertical scroll must not toggle any tile", selected.isEmpty())
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `long press opens full size and single tap toggles without interference`() {
        val keys = (0 until 6).map { "tile-$it" }
        var selected by mutableStateOf(emptySet<String>())
        val opened = mutableListOf<String>()

        compose.setContent {
            val grid = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .size(300.dp, 200.dp)
                    .testTag("grid")
                    .dragToSelect(
                        gridState = grid,
                        itemKeys = keys,
                        isSelected = { it in selected },
                        onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                    ),
                state = grid,
            ) {
                items(keys, key = { it }) { key ->
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .testTag(key)
                            .combinedClickable(
                                onClick = { selected = if (key in selected) selected - key else selected + key },
                                onLongClick = { opened += key },
                            ),
                    )
                }
            }
        }

        compose.onNodeWithTag("tile-0").performTouchInput { longClick(center) }
        compose.waitForIdle()
        assertEquals(listOf("tile-0"), opened)
        assertTrue(selected.isEmpty())

        compose.onNodeWithTag("tile-1").performTouchInput { click(center) }
        compose.waitForIdle()
        assertEquals(setOf("tile-1"), selected)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `drag respects disabled haptics setting`() {
        val keys = (0 until 6).map { "tile-$it" }
        var selected by mutableStateOf(emptySet<String>())
        val haptics = RecordingHaptics()

        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                WithHaptics(enabled = false) {
                    val grid = rememberLazyGridState()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .size(300.dp, 200.dp)
                            .testTag("grid")
                            .dragToSelect(
                                gridState = grid,
                                itemKeys = keys,
                                isSelected = { it in selected },
                                onToggle = { key -> selected = if (key in selected) selected - key else selected + key },
                            ),
                        state = grid,
                    ) {
                        items(keys, key = { it }) { key ->
                            Box(
                                Modifier
                                    .aspectRatio(1f)
                                    .combinedClickable(
                                        onClick = { selected = if (key in selected) selected - key else selected + key },
                                        onLongClick = {},
                                    ),
                            )
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag("grid").performTouchInput {
            swipe(start = Offset(width * 0.15f, height * 0.12f), end = Offset(width * 0.85f, height * 0.12f))
        }
        compose.waitForIdle()

        assertEquals(setOf("tile-0", "tile-1", "tile-2"), selected)
        assertTrue("No haptics should fire when disabled", haptics.events.isEmpty())
    }
}
