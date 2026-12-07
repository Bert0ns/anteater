package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.AudioItem
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.ReviewOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class AudioScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val song = MediaRef("/sdcard/Music/song.mp3", 5_000_000, 0, MediaType.AUDIO)
    private val note = MediaRef("/sdcard/Download/PTT-20260105-WA0001.opus", 180_000, 0, MediaType.AUDIO)
    private val summary = mapOf(AudioSource.OTHER to FileCount(1, 5_000_000), AudioSource.VOICE_NOTES to FileCount(1, 180_000))

    private class Applied(var paths: Set<String>? = null, var trash: Boolean? = null)

    private fun show(
        shown: List<AudioItem> = listOf(AudioItem(song), AudioItem(note)),
        order: ReviewOrder = ReviewOrder.SIZE,
        applied: Applied = Applied(),
        onSource: (AudioSource?) -> Unit = {},
    ) {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            AudioScreen(shown, summary, null, order, 0, selected, onSource, {}, { selected = if (it in selected) selected - it else selected + it }, { paths, trash ->
                applied.paths = paths
                applied.trash = trash
            }, {})
        }
    }

    @Test
    fun `nothing is selected to begin with, a tap selects a row, and the main button trashes the selection`() {
        val applied = Applied()
        show(applied = applied)

        compose.onNodeWithText("2 audio files · 5.2 MB").assertExists()
        compose.onNodeWithText("song.mp3").assertIsOff()
        compose.onNodeWithText("Keep").assertDoesNotExist()

        compose.onNodeWithText("song.mp3").performClick()
        compose.onNodeWithText("song.mp3").assertIsOn()
        compose.onNodeWithText("Trash 1 file, 5.0 MB").performClick()

        assertEquals(setOf(song.path), applied.paths)
        assertEquals(true, applied.trash)
    }

    @Test
    fun `a chip filters by source, and the chip already on does nothing`() {
        val sources = mutableListOf<AudioSource?>()
        show(onSource = { sources += it })

        compose.onNodeWithText("All").performClick() // on already
        compose.onNodeWithText("Voice notes").performClick()
        compose.onNodeWithText("Chat audio").performClick()
        compose.onNodeWithText("Other").performClick()

        assertEquals(listOf<AudioSource?>(AudioSource.VOICE_NOTES, AudioSource.CHAT, AudioSource.OTHER), sources)
    }

    @Test
    fun `a date order puts one heading over the audio of each period`() {
        val month = LocalDate.of(2026, 1, 1)
        show(listOf(AudioItem(song, month), AudioItem(note, month)), ReviewOrder.MONTH)

        compose.onAllNodesWithText("January 2026").assertCountEquals(1)
        val heading = compose.onNodeWithText("January 2026").fetchSemanticsNode().boundsInRoot.top
        assertTrue(heading < compose.onNodeWithText("song.mp3").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun `a long press opens the audio at full size, with Open with`() {
        show()

        compose.onNodeWithText("song.mp3").performTouchInput { longClick() }

        compose.onAllNodesWithText("song.mp3").assertCountEquals(2) // the row and the view
        compose.onNodeWithText("Open with").assertExists()
    }

    @Test
    fun `the tab says audio comes with the next scan until some is indexed, then counts it`() {
        var indexed by mutableStateOf(false)
        compose.setContent { AudioTab(summary, indexed, {}) }

        compose.onNodeWithText("Audio appears after the next scan.").assertExists()
        compose.onNodeWithText("Largest audio").assertDoesNotExist()

        indexed = true
        compose.onNodeWithText("Up to 5.2 MB can be freed").assertExists()
        compose.onNodeWithText("2 audio files · 5.2 MB").assertExists()
    }

    @Test
    fun `Clean has the tabs Photos, Videos, Audio and Files`() {
        var tab = CleanTab.PHOTOS
        compose.setContent { CleanTabs(tab, { tab = it }) }

        val tabs = listOf("Photos", "Videos", "Audio", "Files").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.left }
        compose.onNodeWithText("Audio").performClick()

        assertEquals(tabs.sorted(), tabs)
        assertEquals(CleanTab.AUDIO, tab)
    }
}
