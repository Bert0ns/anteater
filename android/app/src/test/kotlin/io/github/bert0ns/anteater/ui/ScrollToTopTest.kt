package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.trash.TrashedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScrollToTopTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `trash overview scrolls back to top when scrollToTop increments`() {
        val today = LocalDate.of(2026, 6, 15)
        val now = today.atTime(12, 0).toInstant(ZoneOffset.UTC)
        val trashed = (0 until 15).map { dayOffset ->
            val date = today.minusDays(dayOffset.toLong())
            val instant = date.atTime(10, 0).toInstant(ZoneOffset.UTC)
            TrashedImage(
                original = io.github.bert0ns.anteater.model.MediaRef(
                    path = "/storage/emulated/0/DCIM/img_$dayOffset.jpg",
                    size = 1024L * 1024L,
                    mtimeNs = instant.toEpochMilli() * 1_000_000L,
                    mediaType = MediaType.IMAGE,
                ),
                file = File("/tmp/trash_$dayOffset.jpg"),
                trashedAt = instant,
                purgeAt = instant.plusSeconds(30L * 86_400L),
            )
        }
        var scrollToTop by mutableIntStateOf(0)

        compose.setContent {
            AnteaterTheme {
                Box(Modifier.size(360.dp, 480.dp)) {
                    TrashScreen(
                        trashed = trashed,
                        selected = emptySet(),
                        onSelect = {},
                        onSelectAll = { _, _ -> },
                        onRestore = {},
                        onDelete = {},
                        openFold = false,
                        today = today,
                        now = now,
                        zone = ZoneOffset.UTC,
                        scrollToTop = scrollToTop,
                    )
                }
            }
        }

        // Verify top item ("Today") is initially visible, then scroll down until it's off screen.
        compose.onNodeWithText("Today").assertIsDisplayed()
        repeat(6) {
            if (compose.onAllNodesWithText("Today").fetchSemanticsNodes().isEmpty()) return@repeat
            compose.onNodeWithText("Trash").performTouchInput {
                // Swipe up on the list area below the top bar.
                swipeUp(startY = 400f, endY = 60f)
            }
            compose.waitForIdle()
        }
        compose.onNodeWithText("Today").assertDoesNotExist()

        // Incrementing scrollToTop returns the list to item 0 ("Today").
        scrollToTop++
        compose.waitForIdle()
        compose.onNodeWithText("Today").assertIsDisplayed()
    }

    @Test
    fun `re-entering a screen with an already-incremented scrollToTop preserves scroll position`() {
        var scrollToTop by mutableIntStateOf(2)
        var shown by mutableStateOf(true)
        var listState: LazyListState? = null

        compose.setContent {
            AnteaterTheme {
                if (shown) {
                    val state = remember { LazyListState(firstVisibleItemIndex = 10) }
                    listState = state
                    ScrollToTopEffect(scrollToTop) { state.scrollToItem(0) }
                    LazyColumn(Modifier.size(360.dp, 240.dp), state = state) {
                        items(30) { Text("Row $it") }
                    }
                }
            }
        }

        compose.waitForIdle()
        assertEquals(10, listState?.firstVisibleItemIndex)

        // Incrementing scrollToTop after entering composition scrolls back to 0.
        scrollToTop++
        compose.waitForIdle()
        assertEquals(0, listState?.firstVisibleItemIndex)

        // Leaving and re-entering composition with scrollToTop == 3 keeps the restored index.
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        assertTrue((listState?.firstVisibleItemIndex ?: 0) >= 10)
    }
}
