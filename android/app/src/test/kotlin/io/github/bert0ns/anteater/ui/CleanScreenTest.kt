package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.VideoItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h960dp-xhdpi")
class CleanScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(ReviewState(cleanLoaded = true))
    private var progress by mutableStateOf<ScanProgress?>(null)
    private val opened = mutableListOf<String>()
    private val snackbar = SnackbarHostState()

    private fun show(initial: ReviewState, openFold: Boolean = false, compressing: Boolean = false) {
        state = initial
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = state,
                    progress = progress,
                    heat = null,
                    compressing = compressing,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = openFold,
                    onSelectTab = { state = state.copy(cleanTab = it) },
                    onOpenCategory = { category, type -> opened += "$type $category" },
                    onScanImages = {},
                    onScanVideos = {},
                    onStopScan = {},
                    onScheduleScan = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onChangeDaily = { _, _ -> },
                    onOpenTrash = { opened += "trash" },
                    onTogglePanelFolded = {},
                    snackbar = snackbar,
                    onOpenLargestVideos = { opened += "videos" },
                    onOpenLargestAudio = { opened += "audio" },
                    onOpenLargestFiles = { opened += "files" },
                    onOpenOrganizeDownloads = { opened += "organize" },
                )
            }
        }
    }

    private val videos = listOf(VideoItem(MediaRef("/sdcard/Movies/big.mp4", 1_500_000_000, 0, MediaType.VIDEO), 61_000, false, false))

    @Test
    fun `the four tabs are in order, and a tap switches`() {
        show(ReviewState(cleanLoaded = true))

        val tabs = listOf("Photos", "Videos", "Audio", "Files").map { compose.onNodeWithContentDescription("$it, ", substring = true).fetchSemanticsNode().positionInRoot.x }
        compose.onNodeWithContentDescription("Audio, ", substring = true).performClick()

        assertEquals(tabs.sorted(), tabs)
        assertEquals(CleanTab.AUDIO, state.cleanTab)
    }

    @Test
    fun `Clean says nothing before it has loaded, not even that videos were never scanned`() {
        show(ReviewState(cleanLoaded = false, cleanTab = CleanTab.VIDEOS))

        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        compose.onNodeWithText("No videos left to clean").assertDoesNotExist()

        state = state.copy(cleanLoaded = true, videoScanRan = true)
        compose.onNodeWithText("No videos left to clean").assertIsDisplayed()
    }

    @Test
    fun `a phone the last scan found no video on says so instead of offering to scan them`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, lastScan = ScanReport(0, 0, emptyMap(), emptyList(), videosFound = 0)))

        compose.onNodeWithText("No videos found on this phone.").assertIsDisplayed()
        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        compose.onNodeWithContentDescription("to scan", substring = true).assertDoesNotExist()

        // A report from before the scan counted them says nothing either way.
        state = state.copy(lastScan = ScanReport(0, 0, emptyMap(), emptyList()))
        compose.onNodeWithText("Scan videos").assertIsDisplayed()
    }

    @Test
    fun `an empty tab says nothing about it while the scan that fills it runs`() {
        progress = ScanProgress("", 0, 0, waiting = true)
        show(ReviewState(cleanLoaded = true))

        compose.onNodeWithText("No photos left to clean").assertDoesNotExist()
        compose.onNodeWithContentDescription("Photos, …").assertExists()

        // The video scan fills nothing of the Photos tab.
        progress = ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true)
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()

        // Nor that there is no image yet, which an index with images never says.
        compose.onNodeWithText("No images found yet", substring = true).assertDoesNotExist()
        progress = null
        state = state.copy(indexEmpty = true)
        compose.onNodeWithText("No images found yet", substring = true).assertExists()
        progress = ScanProgress("detectors", 12, 100)
        compose.onNodeWithText("No images found yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun `videos waiting for their scan and the trash summary stay when no category has anything`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, videoScanRan = true, videosWaiting = 5, hasCleanedInSession = true, cleanTrashBytes = 10_000_000))

        compose.onNodeWithText("5 videos not analysed yet").assertIsDisplayed()
        compose.onNodeWithText("10 MB in the trash.", substring = true).assertIsDisplayed()

        state = state.copy(videosWaiting = 0)
        compose.onNodeWithText("not analysed yet", substring = true).assertDoesNotExist()
    }

    @Test
    fun `categories with files are rows with their count and size, and open`() {
        show(
            ReviewState(
                cleanLoaded = true,
                cleanTab = CleanTab.FILES,
                filesIndexed = true,
                fileCategories = listOf(CategorySummary(Category.INSTALLED_APK, 2, hasDetector = true, bytes = 3_000_000), CategorySummary(Category.EXACT_DUPLICATE, 0, hasDetector = true)),
            ),
        )

        compose.onNodeWithText("Exact copies").assertDoesNotExist()
        compose.onNodeWithText("2 files").assertExists()
        compose.onNodeWithText("Installed APKs").performClick()

        assertEquals(listOf("FILE INSTALLED_APK"), opened)
    }

    @Test
    fun `audio and files say they come after the next scan until one is recorded`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.AUDIO))
        compose.onNodeWithText("Audio appears after the next scan.").assertExists()
        compose.onNodeWithText("Largest audio").assertDoesNotExist()

        state = state.copy(audioIndexed = true, audioSummary = mapOf(AudioSource.OTHER to FileCount(2, 5_200_000)))
        compose.onNodeWithText("Largest audio").performClick()

        state = state.copy(cleanTab = CleanTab.FILES)
        compose.onNodeWithText("Files appear after the next scan.").assertExists()
        compose.onNodeWithText("Organize Downloads").performClick() // reads the disk itself, scan or not

        state = state.copy(filesIndexed = true, fileSummary = mapOf(FileKind.ARCHIVE to FileCount(1, 9_000)))
        compose.onNodeWithText("Largest files").performClick()

        assertEquals(listOf("audio", "organize", "files"), opened)
    }

    @Test
    fun `Largest videos is reachable on the phone before the first video scan too`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, videos = videos))

        compose.onNodeWithText("Largest videos").assertIsDisplayed().performClick()

        assertEquals(listOf("videos"), opened)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `the open Fold keeps Largest videos and Trash before the first video scan`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, videos = videos), openFold = true)

        compose.onNodeWithText("Largest videos").assertIsDisplayed().performClick()
        compose.onNodeWithText("Trash").assertIsDisplayed().performClick()

        assertEquals(listOf("videos", "trash"), opened)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths, so the header can be too long for the panel
    fun `the open Fold says there is nothing to clean instead of 0 B to free`() {
        show(ReviewState(cleanLoaded = true), openFold = true)

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Nothing to clean").assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse("the header is cut", layouts.single().hasVisualOverflow)
        compose.onNodeWithText("From photos you can free up to").assertDoesNotExist()

        // A phone not scanned yet has not been found clean.
        state = state.copy(indexEmpty = true)
        compose.onNodeWithText("Nothing to clean").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `a long press on a row of the folded panel shows its name`() {
        show(ReviewState(cleanLoaded = true, panelFolded = true, categories = listOf(CategorySummary(Category.SCREENSHOT, 2, hasDetector = true, bytes = 2_000))), openFold = true)

        compose.onNodeWithContentDescription("Screenshots, ", substring = true).performTouchInput { longClick() }

        assertEquals("Screenshots", ShadowToast.getTextOfLatestToast())
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `while compressing, the panel's scan button still opens the sheet on a long press`() {
        show(ReviewState(cleanLoaded = true), openFold = true, compressing = true)

        compose.onNodeWithContentDescription("Scan photos", substring = true).performTouchInput { longClick() }

        compose.onNodeWithTag("scanSheet").assertExists()
    }

    @Test
    fun `a running scan says how far it is and how long this step takes`() {
        progress = ScanProgress("detectors", 4_320, 10_220, 11 * 60_000L)
        show(ReviewState(cleanLoaded = true))

        compose.onNodeWithText("4,320 of 10,220, about 11 min").assertExists()
        compose.onNodeWithTag("cleanScanHeader").performClick()

        compose.onNodeWithText("4,320 of 10,220, about 11 min for this step.").assertExists()
    }

    @Test
    fun `during a video scan the sheet does not say videos are scanned after it`() {
        progress = ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true)
        show(ReviewState(cleanLoaded = true))

        compose.onNodeWithTag("cleanScanHeader").performClick()

        compose.onNodeWithText("You can leave the app or review what it already found.").assertExists()
    }
    private fun rows(vararg categories: Category) = categories.map { CategorySummary(it, 2, hasDetector = true, bytes = 2_000) }

    private val manyPhotos = rows(Category.EXACT_DUPLICATE, Category.NEAR_DUPLICATE, Category.BURST, Category.BLURRY, Category.SCREENSHOT, Category.FORWARDED, Category.BAD_EXPOSURE, Category.DOCUMENT, Category.STICKER)

    @Test
    @Config(qualifiers = "en-w750dp-h480dp-xhdpi")
    fun `the panel of the open Fold opens at its first row once Clean has loaded`() {
        show(ReviewState(cleanLoaded = false), openFold = true)

        state = state.copy(cleanLoaded = true, categories = manyPhotos)

        compose.onNodeWithContentDescription("Exact copies, ", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h480dp-xhdpi")
    fun `each tab of the panel keeps its own place`() {
        // The same rows on two tabs, so a shared list would carry the place of one to the other.
        show(ReviewState(cleanLoaded = true, categories = manyPhotos, audioCategories = manyPhotos, audioIndexed = true), openFold = true)
        compose.onNodeWithTag("foldPanelList").performScrollToIndex(manyPhotos.size - 1)

        state = state.copy(cleanTab = CleanTab.AUDIO)
        compose.onNodeWithContentDescription("Exact copies, ", substring = true).assertIsDisplayed()

        state = state.copy(cleanTab = CleanTab.PHOTOS)
        compose.onNodeWithContentDescription("Exact copies, ", substring = true).assertIsNotDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `the open Fold shows a snackbar on a tab with no category to open`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.FILES, filesIndexed = true), openFold = true)
        compose.runOnUiThread { CoroutineScope(Dispatchers.Main).launch { snackbar.showSnackbar("1 photo in the trash", "Undo", duration = SnackbarDuration.Indefinite) } }

        compose.onNodeWithText("Undo").assertIsDisplayed()

        state = state.copy(cleanTab = CleanTab.VIDEOS)
        compose.onNodeWithText("Scan videos").assertIsDisplayed()
        compose.onNodeWithText("Undo").assertIsDisplayed()
    }
}
