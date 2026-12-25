package io.github.bert0ns.anteater.ui

import androidx.compose.material3.Button
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.AudioItem
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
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
    fun `a row shows the duration beside the size once the scan read it`() {
        show(listOf(AudioItem(song), AudioItem(note, durationMs = 42_400)))

        compose.onNodeWithText("00:42 · 180 kB").assertExists()
        compose.onNodeWithText("5.0 MB").assertExists()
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
    fun `the play button plays a row in the mini-player, and a long press or a trash of the playing file stops it`() {
        val players = Players()
        val applied = Applied()
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                AudioScreen(listOf(AudioItem(song), AudioItem(note)), summary, null, ReviewOrder.SIZE, 0, selected, {}, {}, { selected = if (it in selected) selected - it else selected + it }, { paths, trash ->
                    applied.paths = paths
                    applied.trash = trash
                }, {})
            }
        }
        val player by lazy { players.made.single() }
        // The row, not the mini-player that names the same file.
        val songRow = hasText("song.mp3") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)

        compose.onNodeWithContentDescription("Play song.mp3").performClick()
        compose.waitForIdle()
        assertEquals(listOf(song.path), player.paths)
        compose.onNodeWithContentDescription("Stop playing").assertExists()

        compose.onNode(songRow).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), player.paths)
        compose.onNodeWithContentDescription("Close").performClick()

        compose.onNodeWithContentDescription("Play song.mp3").performClick()
        compose.onNode(songRow).performClick()
        compose.onNodeWithText("Trash 1 file, 5.0\u00A0MB").performClick()
        compose.waitForIdle()
        assertEquals(setOf(song.path), applied.paths)
        assertEquals(emptyList<String>(), player.paths)
    }

    @Test
    fun `a source change stops the file at once, even while the page still shows it`() {
        val players = Players()
        var source by mutableStateOf<AudioSource?>(null)
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                AudioScreen(listOf(AudioItem(song), AudioItem(note)), summary, source, ReviewOrder.SIZE, 0, emptySet(), {}, {}, {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithContentDescription("Play song.mp3").performClick()
        compose.waitForIdle()
        assertEquals(listOf(song.path), players.made.single().paths)

        source = AudioSource.OTHER
        compose.waitForIdle()

        assertEquals(emptyList<String>(), players.made.single().paths)
        compose.onNodeWithContentDescription("Stop playing").assertDoesNotExist()
    }

    @Test
    fun `an audio category plays its rows in the mini-player and opens them in the audio full size view, and its trash stops the file`() {
        val players = Players()
        val copy = note.copy(path = "/sdcard/WhatsApp/Media/WhatsApp Voice Notes/202641/PTT-20260105-WA0002.opus")
        val group = ReviewGroup("g", listOf(ReviewItem(note, suggestTrash = false, isCandidate = false, isBest = true), ReviewItem(copy, suggestTrash = true, isCandidate = true)))
        var trashed: Set<String>? = null
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                CategoryScreen(listOf(group), 1, setOf(copy.path), true, {}, { toTrash, _ -> trashed = toTrash }, {}, mediaType = MediaType.AUDIO, category = Category.EXACT_DUPLICATE)
            }
        }
        val player by lazy { players.made.single() }
        val copyRow = hasContentDescription("PTT-20260105-WA0002,", substring = true)

        compose.onNode(copyRow and hasContentDescription("Marked for the trash", substring = true)).assertExists()
        compose.onNodeWithTag("play PTT-20260105-WA0002.opus", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(listOf(copy.path), player.paths)
        compose.onNodeWithContentDescription("Stop playing").assertExists()

        compose.onNode(copyRow).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), player.paths)
        compose.onNodeWithContentDescription("Play audio").assertExists()
        compose.onNodeWithText("Open with").assertExists()
        compose.onNodeWithContentDescription("Close").performClick()

        compose.onNodeWithTag("play PTT-20260105-WA0002.opus", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Trash 1, keep 1").performClick()
        compose.waitForIdle()
        assertEquals(setOf(copy.path), trashed)
        assertEquals(emptyList<String>(), player.paths)
    }

    @Test
    fun `a list can add a bar above its buttons, hear about a trash and a full size view, and give a view of its own`() {
        val events = mutableListOf<String>()
        compose.setContent {
            FileListScreen(
                listOf(song),
                view = { FileView(it.path, it, FileKind.OTHER) },
                listed = FileCount(1, song.size),
                counted = R.plurals.audio_count,
                noneLeft = R.string.audio_none_left,
                chips = {},
                page = 0,
                selected = setOf(song.path),
                onPage = {},
                onToggle = {},
                onApply = { _, trash -> events += "apply $trash" },
                onExcludeFolder = {},
                modifier = Modifier,
                snackbar = remember { SnackbarHostState() },
                loading = false,
                aboveButtons = { Text("player") },
                beforeTrash = { events += "before ${it.size}" },
                onOpenFullSize = { events += "open $it" },
                fullSizeView = { _, start, _, _, close, _ -> Button(close) { Text("own view of $start") } },
            ) { item, _, _, hold -> Button(hold) { Text("row ${item.size}") } }
        }

        val player = compose.onNodeWithText("player").fetchSemanticsNode().boundsInRoot
        assertTrue(player.bottom <= compose.onNodeWithText("Keep").fetchSemanticsNode().boundsInRoot.top)
        compose.onNodeWithText("Keep").performClick()
        compose.onNodeWithText("Trash 1 file, 5.0\u00A0MB").performClick()
        compose.onNodeWithText("row ${song.size}").performClick()
        compose.onNodeWithText("own view of ${song.path}").performClick()

        compose.onNodeWithText("own view of ${song.path}").assertDoesNotExist()
        assertEquals(listOf("apply false", "before 1", "apply true", "open ${song.path}"), events)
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
    fun `the tab lists the categories under largest audio, and a tap on one opens it`() {
        val opened = mutableListOf<Category>()
        compose.setContent { AudioTab(summary, true, {}, categories = listOf(CategorySummary(Category.EXACT_DUPLICATE, 3, bytes = 2_000))) { opened += it } }

        compose.onNodeWithText("3 audio files · 2.0 kB").assertExists()
        compose.onNodeWithText("Exact copies").performClick()

        assertEquals(listOf(Category.EXACT_DUPLICATE), opened)
    }

    @Test
    fun `Clean has the tabs Photos, Videos, Audio and Files`() {
        var tab = CleanTab.PHOTOS
        compose.setContent { CleanTabs(tab, { tab = it }) }

        val tabs = listOf("Photos", "Videos", "Audio", "Files").map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.x }
        compose.onNodeWithText("Audio").performClick()

        assertEquals(tabs.sorted(), tabs)
        assertEquals(CleanTab.AUDIO, tab)
    }
}
