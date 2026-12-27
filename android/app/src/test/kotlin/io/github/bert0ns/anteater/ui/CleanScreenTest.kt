package io.github.bert0ns.anteater.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.VideoItem
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.FreedKind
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
import java.time.LocalDate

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
                    onOpenDaily = {},
                    onOpenTrash = { opened += "trash" },
                    onOpenSettings = { opened += "settings" },
                    onOpenStorage = { opened += "storage" },
                    onOpenSpaceFreed = { opened += "freed" },
                    onTogglePanelFolded = {},
                    snackbar = snackbar,
                )
            }
        }
    }

    /** A report of scans that reached their end, of photos and videos, with audio and files counted. */
    private val scanned = ScanReport(1, 0, emptyMap(), emptyList(), videos = true, videosFound = 3, audioFound = 0, filesFound = 0)

    /** Clean once it has read what a finished scan left: what is empty there is empty. */
    private fun done(tab: CleanTab = CleanTab.PHOTOS) = ReviewState(cleanLoaded = true, cleanTab = tab, lastScan = scanned, videoScanRan = true)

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

        state = done(CleanTab.VIDEOS)
        compose.onNodeWithText("No videos left to clean").assertDoesNotExist()
        compose.onNodeWithText("Nothing to clean").assertIsDisplayed()
    }

    @Test
    fun `the first Scan now button stays in view once the empty index loads`() {
        show(ReviewState(cleanLoaded = false))
        compose.onNodeWithText("Scan now").assertDoesNotExist()

        state = state.copy(cleanLoaded = true, indexEmpty = true)
        compose.onNodeWithText("Scan now").assertIsDisplayed()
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
        show(done().copy(videoCategories = listOf(CategorySummary(Category.TAKES, 2, hasDetector = true, bytes = 2_000))))

        compose.onNodeWithText("No photos left to clean").assertDoesNotExist()
        compose.onNodeWithContentDescription("Photos, Not scanned yet").assertExists()

        // The video scan fills nothing of the Photos tab.
        progress = ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true)
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()

        // Nor that there is no image yet, which an index with images never says.
        compose.onNodeWithText("No images found yet", substring = true).assertDoesNotExist()
        progress = null
        state = state.copy(lastScan = null, indexEmpty = true)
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

        compose.onNodeWithContentDescription("Exact copies, 0 files, Size not available yet.").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("2 files").assertExists()
        compose.onNodeWithText("Installed APKs").performClick()

        assertEquals(listOf("FILE INSTALLED_APK"), opened)
    }

    @Test
    fun `audio and files say they come after the next scan until one is recorded`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.AUDIO))
        compose.onNodeWithText("Audio appears after the next scan.").assertExists()

        state = state.copy(cleanTab = CleanTab.FILES)
        compose.onNodeWithText("Files appear after the next scan.").assertExists()
    }

    @Test
    fun `the gear opens Settings, and Storage, Trash and the old ways in are not on the page`() {
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, hasUnreviewedVideos = true))

        for (gone in listOf("Largest videos", "Organize Downloads", "Trash")) compose.onNodeWithText(gone).assertDoesNotExist()
        compose.onNodeWithContentDescription("Settings").assertIsDisplayed().performClick()

        assertEquals(listOf("settings"), opened)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths, so the header can be too long for the panel
    fun `the open Fold says there is nothing to clean instead of 0 B to free`() {
        val audio = listOf(CategorySummary(Category.SHORT_AUDIO, 2, hasDetector = true, bytes = 2_000))
        show(done().copy(audioIndexed = true, audioCategories = audio), openFold = true)

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Nothing to clean").assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse("the header is cut", layouts.single().hasVisualOverflow)
        compose.onNodeWithText("From photos you can free up to").assertDoesNotExist()
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()

        // A phone not scanned yet has not been found clean.
        state = state.copy(lastScan = null, indexEmpty = true)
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

    @Test
    fun `a scan that was stopped or failed leaves a tab unknown, not clean`() {
        show(done().copy(unfinishedScans = setOf(ScanKind.IMAGES)))

        compose.onNodeWithContentDescription("Photos, Not scanned yet").assertExists()
        compose.onNodeWithContentDescription("Audio, Not scanned yet").assertExists()
        compose.onNodeWithText("No photos left to clean").assertDoesNotExist()
        compose.onNodeWithText("The last scan did not finish", substring = true).assertIsDisplayed()

        state = state.copy(unfinishedScans = emptySet(), lastScanFailed = true)
        compose.onNodeWithText("No photos left to clean").assertDoesNotExist()
        compose.onNodeWithText("The last scan did not finish", substring = true).assertIsDisplayed()

        // A video scan that did not finish says nothing about the photos.
        state = state.copy(lastScanFailed = false, unfinishedScans = setOf(ScanKind.VIDEOS))
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()
        compose.onNodeWithContentDescription("Videos, Not scanned yet").assertExists()
    }

    @Test
    fun `videos that wait for their scan are not nothing to clean`() {
        show(done(CleanTab.VIDEOS).copy(videosWaiting = 4))

        compose.onNodeWithText("No videos left to clean").assertDoesNotExist()
        compose.onNodeWithText("Nothing to clean").assertDoesNotExist()
        compose.onNodeWithText("4 videos not analysed yet").assertIsDisplayed()
        compose.onNodeWithContentDescription("Videos, Not scanned yet").assertExists()
    }

    @Test
    fun `a type with nothing left offers the heaviest other type, and what takes the most space`() {
        show(
            done().copy(
                audioIndexed = true,
                audioCategories = listOf(CategorySummary(Category.SHORT_AUDIO, 2, hasDetector = true, bytes = 30_000_000)),
                audioFreeableBytes = 30_000_000,
                videoCategories = listOf(CategorySummary(Category.TAKES, 2, hasDetector = true, bytes = 2_000_000_000)),
                videoFreeableBytes = 2_000_000_000,
                spaceFreed = listOf(Freed(LocalDate.now(), FreedKind.DELETED_PHOTOS, 41_000_000_000)),
            ),
        )

        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()
        compose.onNodeWithText("41 GB").assertIsDisplayed()
        compose.onNodeWithText("freed so far").performClick()
        compose.onNodeWithText("See what takes the most space").performClick()
        compose.onNodeWithText("Switch to videos, 2.0 GB").performClick()

        assertEquals(CleanTab.VIDEOS, state.cleanTab)
        assertEquals(listOf("freed", "storage"), opened)
    }

    @Test
    fun `nothing left in any type says so for all, with no type to switch to`() {
        show(done())

        compose.onNodeWithText("Nothing to clean").assertIsDisplayed()
        compose.onNodeWithText("Switch to", substring = true).assertDoesNotExist()
        for (tab in listOf("Photos", "Videos", "Audio", "Files")) compose.onNodeWithContentDescription("$tab, all done").assertExists()

        // Not while one of them still has something, or has not been looked at.
        state = state.copy(videoScanRan = false)
        compose.onNodeWithText("Nothing to clean").assertDoesNotExist()
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()
    }

    @Test
    fun `during the first photo scan the total is what was found so far, and the copies come at the end`() {
        progress = ScanProgress("detectors", 10, 100)
        show(ReviewState(cleanLoaded = true, categories = listOf(CategorySummary(Category.SCREENSHOT, 2, hasDetector = true, bytes = 2_000_000)), freeableBytes = 2_000_000))

        compose.onNodeWithText("Photos found so far").assertIsDisplayed()
        compose.onNodeWithText("The copies arrive at the end").assertExists()

        // A later scan is not the first one.
        state = state.copy(lastScan = scanned)
        compose.onNodeWithText("Photos found so far").assertDoesNotExist()
        compose.onNodeWithText("The copies arrive at the end").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `the open Fold lists what is left beside a type with nothing to clean`() {
        show(
            done().copy(
                audioIndexed = true,
                audioCategories = listOf(CategorySummary(Category.SHORT_AUDIO, 2, hasDetector = true, bytes = 30_000_000)),
                audioFreeableBytes = 30_000_000,
            ),
            openFold = true,
        )

        compose.onNodeWithText("Left to check").assertIsDisplayed()
        compose.onNodeWithText("Switch to", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Audio, 30 MB. 2 audio files in 1 category").assertIsDisplayed().performClick()

        assertEquals(CleanTab.AUDIO, state.cleanTab)
    }

    @Test
    fun `a stopped or failed video scan overrides an earlier zero-video result`() {
        val zeroVideos = scanned.copy(videosFound = 0, audioFound = 0, filesFound = 0)
        show(ReviewState(cleanLoaded = true, cleanTab = CleanTab.VIDEOS, lastScan = zeroVideos, unfinishedScans = setOf(ScanKind.VIDEOS)))

        compose.onNodeWithText("No videos found on the phone.").assertDoesNotExist()
        compose.onNodeWithText("Nothing to clean").assertDoesNotExist()
        compose.onNodeWithText("The last scan did not finish.", substring = true).assertIsDisplayed()

        // Same for the all-types empty page on Photos: Videos is unfinished, so it is not all done.
        state = state.copy(cleanTab = CleanTab.PHOTOS)
        compose.onNodeWithText("Nothing to clean").assertDoesNotExist()
        compose.onNodeWithText("No photos left to clean").assertIsDisplayed()
    }

    @Test
    fun `an unknown tab size shows question mark GB and speaks Not scanned yet`() {
        show(ReviewState(cleanLoaded = true))

        compose.onNodeWithContentDescription("Audio, Not scanned yet").assertExists()
        compose.onNode(hasText("? GB") and hasAnyAncestor(hasContentDescription("Audio, Not scanned yet")), useUnmergedTree = true).assertExists()
    }

    @Test
    fun `phone puts priority rows above larger categories and empty rows`() {
        show(
            done().copy(
                categories = listOf(
                    CategorySummary(Category.SCREENSHOT, 1, hasDetector = true, bytes = 900),
                    CategorySummary(Category.DOCUMENT, 1, hasDetector = true, bytes = 1),
                ),
            ),
        )
        val document = compose.onNodeWithText("Documents and notes").fetchSemanticsNode().positionInRoot.y
        val screenshot = compose.onNodeWithText("Screenshots").fetchSemanticsNode().positionInRoot.y
        val empty = compose.onNodeWithContentDescription("Exact copies,", substring = true).fetchSemanticsNode().positionInRoot.y
        assert(document < screenshot && screenshot < empty)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `open Fold puts priority rows above larger categories and empty rows`() {
        show(
            done().copy(
                categories = listOf(
                    CategorySummary(Category.SCREENSHOT, 1, hasDetector = true, bytes = 900),
                    CategorySummary(Category.DOCUMENT, 1, hasDetector = true, bytes = 1),
                ),
            ),
            openFold = true,
        )
        val document = compose.onNodeWithContentDescription("Documents and notes,", substring = true).fetchSemanticsNode().positionInRoot.y
        val screenshot = compose.onNodeWithContentDescription("Screenshots,", substring = true).fetchSemanticsNode().positionInRoot.y
        val empty = compose.onNodeWithContentDescription("Exact copies,", substring = true).fetchSemanticsNode().positionInRoot.y
        assert(document < screenshot && screenshot < empty)
    }

    @Test
    fun `each tab shows its empty categories before during and after scanning`() {
        val fresh = ReviewState(cleanLoaded = true, indexEmpty = true)
        show(fresh)
        val exampleRows = mapOf(
            CleanTab.PHOTOS to "Exact copies",
            CleanTab.VIDEOS to "Takes of one moment",
            CleanTab.AUDIO to "Short audio",
            CleanTab.FILES to "Installed APKs",
        )
        for ((tab, category) in exampleRows) {
            state = fresh.copy(cleanTab = tab)
            compose.onNodeWithContentDescription("$category,", substring = true).assertIsDisplayed().assertHasNoClickAction()

            progress = ScanProgress("walk", 0, 0, kind = if (tab == CleanTab.VIDEOS) ScanKind.VIDEOS else ScanKind.IMAGES)
            compose.onNodeWithContentDescription("$category,", substring = true).assertIsDisplayed().assertHasNoClickAction()

            progress = null
            state = done(tab)
            compose.onNodeWithContentDescription("$category,", substring = true).assertIsDisplayed().assertHasNoClickAction()
        }
        assertEquals(emptyList<String>(), opened)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `the open Fold shows the welcome and empty rows until a category opens`() {
        show(ReviewState(cleanLoaded = true, indexEmpty = true), openFold = true)
        compose.onNodeWithText("Welcome to Anteater").assertIsDisplayed()
        compose.onNodeWithContentDescription("Exact copies,", substring = true).assertIsDisplayed().assertHasNoClickAction()

        progress = ScanProgress("walk", 0, 0)
        compose.onNodeWithText("Welcome to Anteater").assertIsDisplayed()
        compose.onNodeWithContentDescription("Exact copies,", substring = true).assertHasNoClickAction()

        state = state.copy(categories = rows(Category.EXACT_DUPLICATE))
        compose.onNodeWithContentDescription("Exact copies,", substring = true).performClick()
        assertEquals(listOf("IMAGE EXACT_DUPLICATE"), opened)

        state = state.copy(screen = Screen.Category(Category.EXACT_DUPLICATE, MediaType.IMAGE))
        compose.onNodeWithText("Welcome to Anteater").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "it-w750dp-h832dp-xhdpi")
    fun `the folded panel and its menu describe unknown sizes in Italian`() {
        show(ReviewState(cleanLoaded = true, panelFolded = true), openFold = true)
        compose.onNodeWithContentDescription("Foto, Non ancora scansionato. Apre un menu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Copie identiche, 0 foto, Dimensione non ancora disponibile.").assertIsDisplayed()
        compose.onNodeWithTag("foldTypeCell").performClick()
        compose.onNodeWithContentDescription("Audio, Non ancora scansionato").assertIsDisplayed()
    }
}
