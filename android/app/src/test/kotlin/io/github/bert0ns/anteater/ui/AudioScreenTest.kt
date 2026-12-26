package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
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

/** The audio of Storage, the audio category reviews and the Audio tab of Clean. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp") // Compose tests reach InputManager.getInstance, which SDK 37 removed
class AudioScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val song = MediaRef("/sdcard/Music/song.mp3", 5_000_000, 0, MediaType.AUDIO)
    private val note = MediaRef("/sdcard/Download/PTT-20260105-WA0001.opus", 180_000, 0, MediaType.AUDIO)
    private val summary = mapOf(AudioSource.OTHER to FileCount(1, 5_000_000), AudioSource.VOICE_NOTES to FileCount(1, 180_000))

    private lateinit var page: StorageHarness
    private val players = Players()

    private fun audio(file: MediaRef, source: AudioSource = AudioSource.OTHER, durationMs: Long? = null, day: LocalDate? = null) = storageFile(file.path, file.size, MediaType.AUDIO, durationMs = durationMs, source = source, day = day)

    private fun show(files: List<StorageItem> = listOf(audio(song), audio(note, AudioSource.VOICE_NOTES)), order: ReviewOrder = ReviewOrder.SIZE): StorageHarness {
        page = StorageHarness(files, StorageTab.AUDIO, order)
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { page.Page() } }
        return page
    }

    private fun row(name: String) = compose.onNodeWithTag(name)

    private fun play(name: String) = compose.onNodeWithTag("play $name", useUnmergedTree = true)

    @Test
    fun `a row says the name, the length once the scan read it, the size and the folder`() {
        show(listOf(audio(song), audio(note, durationMs = 42_400)))

        compose.onNodeWithContentDescription("song.mp3, 5.0 MB, Music folder. Not selected").assertExists()
        compose.onNodeWithContentDescription("PTT-20260105-WA0001.opus, 42 seconds, 180 kB, Download folder. Not selected").assertExists()
    }

    @Test
    fun `nothing is selected to begin with, a tap selects a row, and the main button trashes the selection`() {
        show()

        compose.onNodeWithContentDescription("Audio, 5.2\u00A0MB").assertExists() // the tab
        row("song.mp3").assertIsNotSelected()
        compose.onNodeWithText("Keep", substring = true).assertDoesNotExist()

        row("song.mp3").performClick()
        row("song.mp3").assertIsSelected()
        compose.onNodeWithText("1 audio file · 5.0\u00A0MB").assertExists()
        compose.onNodeWithText("Trash 1").performClick()

        assertEquals(setOf(song.path), page.applied)
        assertEquals(true, page.trashed)
    }

    @Test
    fun `the chip filters by source, and says which one is on`() {
        show()

        compose.onNodeWithContentDescription("Filter: All, 5.2\u00A0MB").performClick()
        compose.onNodeWithText("Voice notes").performClick()

        compose.onNodeWithContentDescription("Filter: Voice notes, 180\u00A0kB, on").assertExists()
        row("song.mp3").assertDoesNotExist()
        row("PTT-20260105-WA0001.opus").assertExists()
    }

    @Test
    fun `a date order puts one heading over the audio of each period`() {
        val day = LocalDate.of(2026, 1, 5)
        show(listOf(audio(song, day = day), audio(note, day = day)), ReviewOrder.MONTH)

        compose.onAllNodesWithText("January 2026").assertCountEquals(1)
        val heading = compose.onNodeWithText("January 2026").fetchSemanticsNode().boundsInRoot.top
        assertTrue(heading < row("song.mp3").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun `a long press opens the audio at full size, with Open with`() {
        show()

        row("song.mp3").performTouchInput { longClick() }

        compose.onNodeWithContentDescription("Play audio").assertExists()
        compose.onNodeWithText("Open with").assertExists()
    }

    @Test
    fun `the play button plays a row in the mini-player, and a long press or a trash of the playing file stops it`() {
        show()
        val player by lazy { players.made.single() }

        play("song.mp3").performClick()
        compose.waitForIdle()
        assertEquals(listOf(song.path), player.paths)
        compose.onNodeWithContentDescription("Stop playing").assertExists()

        row("song.mp3").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), player.paths)
        compose.onNodeWithContentDescription("Close").performClick()

        play("song.mp3").performClick()
        row("song.mp3").performClick()
        compose.onNodeWithText("Trash 1").performClick()
        compose.waitForIdle()
        assertEquals(setOf(song.path), page.applied)
        assertEquals(emptyList<String>(), player.paths)
    }

    @Test
    fun `a source change stops the file at once, even while the list still shows it`() {
        show()
        play("song.mp3").performClick()
        compose.waitForIdle()
        assertEquals(listOf(song.path), players.made.single().paths)

        page.model.setSource(AudioSource.OTHER)
        compose.waitForIdle()

        assertEquals(emptyList<String>(), players.made.single().paths)
        compose.onNodeWithContentDescription("Stop playing").assertDoesNotExist()
    }

    @Test
    fun `an audio category plays its rows in the mini-player and opens them in the audio full size view, and its trash stops the file`() {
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
