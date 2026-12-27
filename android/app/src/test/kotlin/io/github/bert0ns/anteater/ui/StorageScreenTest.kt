package io.github.bert0ns.anteater.ui

import android.os.Environment
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** What Storage does with a selection, whatever the type: the videos, audio and files screens' tests hold the rest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp") // Compose tests reach InputManager.getInstance, which SDK 37 removed
class StorageScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val photos = listOf(
        photo("large.jpg", 9_000_000, saving = 6_000_000),
        photo("again.jpg", 5_000_000, compressed = true, saving = 1_000_000),
        photo("kept.jpg", 3_000_000, kept = true, saving = 2_000_000),
        photo("small.jpg", 1_000_000),
    )

    private fun show(files: List<StorageItem> = photos, tab: StorageTab = StorageTab.PHOTOS, actions: (StorageHarness) -> StorageActions = { it.actions }, batches: List<Batch> = emptyList()): StorageHarness {
        val page = StorageHarness(files, tab)
        val asked = actions(page)
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                if (batches.isEmpty()) page.Page(asked) else StorageScreen(page.state, asked, batches = batches)
            }
        }
        return page
    }

    private fun tile(name: String) = compose.onNodeWithTag(name)

    @Test
    fun `nothing is selected to begin with, and there are no buttons`() {
        val page = show()

        assertEquals(emptySet<String>(), page.state.selected)
        for (file in photos) tile(file.file.path.substringAfterLast('/')).assertIsNotSelected()
        compose.onNodeWithText("Trash", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Keep", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Compress", substring = true).assertDoesNotExist()
    }

    @Test
    fun `compress hands over the whole selection, and says how many can get smaller and how much that saves`() {
        val page = show()

        tile("large.jpg").performClick()
        tile("small.jpg").performClick()

        compose.onNodeWithText("saves about 6.0\u00A0MB").assertExists()
        compose.onNodeWithText("10\u00A0MB").assertExists() // the trash button's: everything selected
        compose.onNodeWithText("Compress 1 of 2").performClick()
        // The compare page says why the other stays.
        assertEquals(StorageTab.PHOTOS to setOf("/sdcard/DCIM/large.jpg", "/sdcard/DCIM/small.jpg"), page.compressed)
        assertNull(page.applied)
    }

    @Test
    fun `a photo compressed before is counted, and the button warns that it is the second time`() {
        val page = show()

        tile("large.jpg").performClick()
        tile("again.jpg").performClick()

        compose.onNodeWithText("1 for the second time").assertExists()
        compose.onNodeWithText("Compress 2").performClick()
        assertEquals(setOf("/sdcard/DCIM/large.jpg", "/sdcard/DCIM/again.jpg"), page.compressed?.second)
    }

    @Test
    fun `when nothing selected can get smaller, Keep takes the place of Compress`() {
        val page = show()

        tile("small.jpg").performClick()

        compose.onNodeWithText("Compress", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Keep 1").performClick()
        assertEquals(false, page.trashed)
    }

    @Test
    fun `the menu of a selection selects the whole page and marks it as kept`() {
        val page = show()
        tile("small.jpg").performClick()

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Select the whole page").performClick()
        assertEquals(photos.map { it.file.path }.toSet(), page.state.selected)

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Mark as kept").performClick()

        assertEquals(photos.map { it.file.path }.toSet(), page.applied)
        assertEquals(false, page.trashed)
    }

    @Test
    fun `the menu says what can be compressed`() {
        show()

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("What can be compressed").performClick()

        compose.onNodeWithText("What Anteater compresses").assertExists()
    }

    @Test
    fun `the line of a selection says what is selected, and its cross gives the header back`() {
        val page = show()
        tile("large.jpg").performClick()
        tile("kept.jpg").performClick()

        compose.onNodeWithContentDescription("2 photos selected, 12\u00A0MB").assertExists()
        compose.onNodeWithContentDescription("Photos, 18\u00A0MB").assertDoesNotExist() // the tabs gave way

        compose.onNodeWithContentDescription("Cancel selection").performClick()

        assertEquals(emptySet<String>(), page.state.selected)
        compose.onNodeWithContentDescription("Photos, 18\u00A0MB").assertExists()
    }

    @Test
    fun `a filter hides the rest and clears the selection, so the buttons only ever count what is listed`() {
        val page = show()
        tile("kept.jpg").performClick()

        page.model.setFilter(MediaFilter.TO_REVIEW)
        compose.waitForIdle()

        assertEquals(emptySet<String>(), page.state.selected)
        tile("kept.jpg").assertDoesNotExist()
        tile("small.jpg").assertExists()

        page.model.setFilter(MediaFilter.COMPRESSIBLE)
        compose.waitForIdle()
        tile("small.jpg").assertDoesNotExist()
        tile("kept.jpg").assertExists()
    }

    @Test
    fun `another tab clears the selection`() {
        val page = show(photos + storageFile("/sdcard/Movies/v.mp4", 100, MediaType.VIDEO))
        tile("large.jpg").performClick()

        page.model.selectTab(StorageTab.VIDEOS)
        page.model.selectTab(StorageTab.PHOTOS)
        compose.waitForIdle()

        tile("large.jpg").assertIsNotSelected()
    }

    @Test
    fun `a selected file that leaves the phone leaves the count and the size`() {
        val page = show()
        tile("large.jpg").performClick()
        tile("small.jpg").performClick()

        page.files = photos.drop(1)
        compose.waitForIdle()

        compose.onNodeWithText("Keep 1").assertExists()
        compose.onNodeWithText("Trash 1").performClick()
        assertEquals(setOf("/sdcard/DCIM/small.jpg"), page.applied)
    }

    @Test
    fun `the selection spans the pages of a list, and every file of it is counted`() {
        val files = (1..60).map { storageFile("/sdcard/Download/f$it.bin", 1_000L * (100 - it), MediaType.FILE, kind = FileKind.OTHER) }
        val page = show(files, StorageTab.FILES)
        tile("f1.bin").performClick()

        page.model.showPage(1)
        compose.waitForIdle()
        tile("f51.bin").performClick()

        compose.onNodeWithText("Trash 2").performClick()
        assertEquals(setOf("/sdcard/Download/f1.bin", "/sdcard/Download/f51.bin"), page.applied)
    }

    @Test
    fun `another sort order keeps the selection`() {
        val files = listOf(
            storageFile("/sdcard/Music/old.mp3", 200, MediaType.AUDIO, day = LocalDate.of(2025, 1, 1)),
            storageFile("/sdcard/Music/new.mp3", 100, MediaType.AUDIO, day = LocalDate.of(2026, 1, 1)),
        )
        val page = show(files, StorageTab.AUDIO)
        tile("old.mp3").performClick()

        page.model.setOrder(ReviewOrder.MONTH)
        compose.waitForIdle()

        tile("old.mp3").assertIsSelected()
        assertEquals(listOf("/sdcard/Music/new.mp3", "/sdcard/Music/old.mp3"), page.state.shown.map { it.file.path })
    }

    @Test
    fun `a date order groups by the week that starts as the locale's does, and by size inside it`() {
        fun note(name: String, size: Long, day: Int) = storageFile("/sdcard/Music/$name", size, MediaType.AUDIO, day = LocalDate.of(2026, 3, day))
        // The 1st of March 2026 is a Sunday.
        val page = show(listOf(note("sunday.mp3", 30, 1), note("monday.mp3", 20, 2), note("wednesday.mp3", 10, 4)), StorageTab.AUDIO)

        page.model.setOrder(ReviewOrder.WEEK)

        assertEquals(listOf("monday", "wednesday", "sunday"), page.state.shown.map { it.file.path.substringAfterLast('/').removeSuffix(".mp3") })
    }

    @Test
    fun `the first selection does not move the tile under the finger`() {
        val page = show((1..40).map { photo("p$it.jpg", 1_000_000L - it) })
        fun top(name: String) = tile(name).fetchSemanticsNode().boundsInRoot.top

        val atTop = top("p5.jpg")
        tile("p5.jpg").performClick()
        compose.waitForIdle()
        assertEquals(atTop, top("p5.jpg"), 1f)

        page.model.clearSelection()
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("/sdcard/DCIM/p22.jpg")
        compose.waitForIdle()
        val scrolled = top("p22.jpg")
        tile("p22.jpg").performClick()
        compose.waitForIdle()
        assertEquals(scrolled, top("p22.jpg"), 1f)
    }

    @Test
    fun `the room made for the first selection does not follow to the next page`() {
        val page = show((1..60).map { photo("p$it.jpg", 1_000_000L - it) })
        tile("p5.jpg").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToKey("pages")

        compose.onNodeWithContentDescription("Next page").performClick()
        compose.waitForIdle()

        assertEquals(1, page.state.shownPage)
        val top = tile("p49.jpg").fetchSemanticsNode().boundsInRoot.top
        val underTheBar = compose.onNodeWithContentDescription("Cancel selection").fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("$top under $underTheBar", top - underTheBar < 24)
    }

    @Test
    fun `the row that leads to Organize Downloads leaves no room behind on another tab`() {
        show((1..40).map { photo("p$it.jpg", 1_000_000L - it) } + storageFile("/sdcard/a.pdf", 1, MediaType.FILE), StorageTab.FILES).model.selectTab(StorageTab.PHOTOS)
        compose.waitForIdle()
        fun top() = tile("p5.jpg").fetchSemanticsNode().boundsInRoot.top
        val before = top()

        tile("p5.jpg").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()

        assertEquals(before, top(), 1f)
    }

    @Test
    fun `the first selection of a file does not move it on a short window either`() {
        RuntimeEnvironment.setQualifiers("w891dp-h411dp")
        show((1..40).map { storageFile("/sdcard/f$it.pdf", 1_000_000L - it, MediaType.FILE) }, StorageTab.FILES)
        // Scrolled by less than the row that leads to Organize Downloads is tall: the room above the files has to make up for it.
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20f) }
        compose.waitForIdle()
        fun top() = tile("f1.pdf").fetchSemanticsNode().boundsInRoot.top
        val before = top()

        tile("f1.pdf").performClick()
        compose.waitForIdle()

        assertEquals(before, top(), 1f)
    }

    @Test
    fun `a filter of audio or files shows its size beside the chip`() {
        val files = listOf(
            storageFile("/sdcard/a.pdf", 300, MediaType.FILE, kind = FileKind.DOCUMENT),
            storageFile("/sdcard/b.pdf", 200, MediaType.FILE, kind = FileKind.DOCUMENT),
            storageFile("/sdcard/c.zip", 100, MediaType.FILE, kind = FileKind.ARCHIVE),
        )
        val page = show(files, StorageTab.FILES)
        compose.onNodeWithText("Largest first").assertExists()

        page.model.setKind(FileKind.DOCUMENT)
        compose.waitForIdle()

        compose.onNodeWithText("500\u00A0B").assertExists()
        compose.onNodeWithText("Largest first").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // text has no width without it
    fun `a long filter leaves the sort and menu buttons whole on a narrow screen with large text`() {
        RuntimeEnvironment.setQualifiers("it-w320dp-h891dp")
        RuntimeEnvironment.setFontScale(2f)
        val page = show(listOf(storageFile("/sdcard/a.opus", 100, MediaType.AUDIO, source = AudioSource.CHAT)), StorageTab.AUDIO)
        page.model.setSource(AudioSource.CHAT)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Altre opzioni").assertWidthIsAtLeast(40.dp).assertIsDisplayed() // an icon button draws 40 dp and takes taps on 48
        val menu = compose.onNodeWithContentDescription("Altre opzioni").fetchSemanticsNode().boundsInRoot
        assertTrue("$menu", menu.right <= 320)
    }

    @Test
    fun `a file at the top of the phone's storage names no folder`() {
        val root = Environment.getExternalStorageDirectory().path
        show(listOf(storageFile("$root/notes.pdf", 100, MediaType.FILE, kind = FileKind.DOCUMENT)), StorageTab.FILES)

        compose.onNodeWithContentDescription("notes.pdf, 100 B, Document. Not selected").assertExists()
    }

    @Test
    fun `a photo's tile says its type, size, state and labels, and opens full size with its own checkbox`() {
        val page = show(listOf(photo("a.jpg", 2_000_000, kept = true, compressed = true, favorite = true)))

        compose.onNodeWithContentDescription("Photo, 2.0 MB. Not selected. Compressed. Kept. Favourite").assertExists()
        tile("a.jpg").performTouchInput { longClick() }
        compose.onNodeWithText("Selected").performClick()

        assertEquals(setOf("/sdcard/DCIM/a.jpg"), page.state.selected)
    }

    @Test
    fun `files appear after a scan, and a filter that hides them all says nothing matches`() {
        val page = show(listOf(photo("small.jpg", 1_000)))
        page.model.setFilter(MediaFilter.COMPRESSIBLE)
        compose.waitForIdle()
        compose.onNodeWithText("Nothing matches this filter.").assertExists()

        page.files = emptyList()
        compose.waitForIdle()
        compose.onNodeWithText("Photos appear after the next scan.").assertExists()
    }

    @Test
    fun `the queue's row says where the batch is, pauses it and opens the queue`() {
        val asked = mutableListOf<String>()
        show(
            actions = { it.actions.copy(onPause = { id -> asked += "pause $id" }, onOpenQueue = { asked += "open" }) },
            batches = listOf(Batch(7, MediaType.IMAGE, BatchState.Running(done = 4, total = 12, savedBytes = 41_000_000))),
        )

        compose.onNodeWithContentDescription("Pause the compression").performClick()
        compose.onNodeWithText("4 of 12", substring = true).performClick()

        assertEquals(listOf("pause 7", "open"), asked)
    }

    @Test
    fun `the header scrolls away with the files on a short window, so they get the screen`() {
        RuntimeEnvironment.setQualifiers("w891dp-h411dp")
        show((1..40).map { photo("p$it.jpg", 1_000_000L - it) })

        compose.onNode(hasScrollToIndexAction()).performScrollToKey("/sdcard/DCIM/p30.jpg")

        compose.onAllNodesWithContentDescription("Back").assertCountEquals(0)
    }
}
