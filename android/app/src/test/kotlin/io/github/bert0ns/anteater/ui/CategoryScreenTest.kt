package io.github.bert0ns.anteater.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.detectors.InstalledApkDetector
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import io.github.bert0ns.anteater.review.ReviewOrder
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
// A phone's width: on a narrower one the middle of a tile is within the 48 dp of its expand mark.
@Config(sdk = [36], qualifiers = "w411dp-h891dp") // Compose tests reach InputManager.getInstance, which SDK 37 removed
class CategoryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    // One folder each, so the full size view, which names the folder, says which image it shows.
    private val images = (1..3).map { MediaRef("/sdcard/Album$it/img$it.jpg", 1_000_000, 0) }
    private val page = images.map { ReviewGroup(it.path, listOf(ReviewItem(it, suggestTrash = true, isCandidate = true))) }

    @Test
    fun `Clean screen shows candidate count and opens on tap`() {
        var opened: Category? = null
        val categories = listOf(CategorySummary(Category.BLURRY, 3, hasDetector = true, bytes = 3_000_000))
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = ReviewState(cleanLoaded = true, categories = categories, freeableBytes = 3_000_000),
                    progress = null,
                    heat = null,
                    compressing = false,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onSelectTab = {},
                    onOpenCategory = { cat, _ -> opened = cat },
                    onScanImages = {},
                    onScanVideos = {},
                    onStopScan = {},
                    onScheduleScan = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                    onOpenTrash = {},
                    onOpenSettings = {},
                    onTogglePanelFolded = {},
                )
            }
        }

        compose.onNodeWithText("Blurry").assertTextContains("3 photos").assertTextContains("3.0 MB")
        compose.onNodeWithText("Blurry").assertIsEnabled().performClick()
        assertEquals(Category.BLURRY, opened)
    }

    private val clips = listOf("/sdcard/DCIM/Camera/clip.mp4", "/sdcard/Download/clip.mp4").map { MediaRef(it, 800_000_000, 0, MediaType.VIDEO) }
    private val clipGroup = ReviewGroup(
        "g",
        listOf(ReviewItem(clips[0], suggestTrash = false, isCandidate = false, isBest = true), ReviewItem(clips[1], suggestTrash = true, isCandidate = true, reasons = listOf(Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f, mapOf(ROLE_KEY to Role.INFERIOR.value))))),
    )

    @Test
    fun `a group of duplicate videos shows each copy as a frame with its size, and says videos`() {
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                CategoryScreen(listOf(clipGroup), 1, setOf(clips[1].path), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.VIDEO)
            }
        }

        compose.onNodeWithText("1 copy in 1 group · 800 MB").assertExists()
        compose.onNodeWithText("1 identical video").assertDoesNotExist()
        compose.onNodeWithText("2 identical videos").assertExists()
        compose.onNodeWithText("Those with the bin go to the trash, those with the check stay.").assertExists()
        compose.onNodeWithContentDescription("Best copy, 800 MB. Kept").assertExists()
        compose.onNodeWithContentDescription("Copy 1 of 1, 800 MB. Marked for the trash").assertExists()
    }

    @Test
    fun `holding a video of a group opens it full size with its folder and plays it, and trashing the copy applies as for images`() {
        var confirmed: Pair<Set<String>, Set<String>>? = null
        val players = Players()
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                CategoryScreen(listOf(clipGroup), 1, setOf(clips[1].path), grouped = true, onToggle = {}, onApply = { trash, keep -> confirmed = trash to keep }, onSkip = {}, mediaType = MediaType.VIDEO)
            }
        }

        compose.onNodeWithContentDescription("Marked for the trash", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("Download").assertExists() // the folder of the copy
        compose.waitForIdle()
        assertEquals(listOf(clips[1].path), players.made.single().paths)
        assertTrue(players.made.single().playing)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("Trash 1, keep 1").performClick()

        assertEquals(setOf(clips[1].path) to setOf(clips[0].path), confirmed)
    }

    @Test
    fun `an unreadable video of a group has the placeholder in its tile and its full size view, with no player`() {
        val players = Players()
        val broken = ReviewGroup("g", listOf(ReviewItem(clips[0], suggestTrash = false, isCandidate = false, isBest = true), ReviewItem(clips[1], suggestTrash = true, isCandidate = true, unreadable = true)))
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                CategoryScreen(listOf(broken), 1, setOf(clips[1].path), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.VIDEO)
            }
        }

        compose.onNodeWithContentDescription("Marked for the trash", substring = true).performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("Open with").assertExists()
        trashChoice().assertIsSelected()
        compose.onAllNodes(hasText("Can't be read") and hasAnyAncestor(hasTestTag("fullSize"))).assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Play video").assertCountEquals(0)
        assertTrue(players.made.isEmpty())
    }

    @Test
    fun `the favourite dialog of a page of videos says videos`() {
        val favourite = ReviewGroup("g", listOf(ReviewItem(clips[0], suggestTrash = false, isCandidate = false, isBest = true), ReviewItem(clips[1], suggestTrash = true, isCandidate = true, isFavorite = true)))
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                CategoryScreen(listOf(favourite), 1, setOf(clips[1].path), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.VIDEO)
            }
        }

        compose.onNodeWithText("Trash 1, keep 1").performClick()

        compose.onNodeWithText("Move 1 video to the trash?").assertExists()
        compose.onNodeWithText("image", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the full size heart of a page of videos makes a kept video a favourite, and is off while it is marked`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                var shown by remember { mutableStateOf(listOf(clipGroup)) }
                CategoryScreen(shown, 1, setOf(clips[1].path), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.VIDEO, onFavorite = { video, favorite ->
                    requests += video.path to favorite
                    shown = shown.map { group -> group.copy(images = group.images.map { if (it.image == video) it.copy(isFavorite = favorite) else it }) }
                })
            }
        }

        tile("Best copy").performTouchInput { longClick() } // the best copy, kept
        compose.onNodeWithContentDescription("Add to favourites").assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Remove from favourites").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() } // the copy, marked for the trash
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Add to favourites").assertIsNotEnabled()
        assertEquals(
            "Unavailable while the video is marked for the trash. Unmark it first.",
            compose.onNodeWithContentDescription("Add to favourites").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        assertEquals(listOf(clips[0].path to true), requests)
    }

    @Test
    fun `Clean screen has no trash summary row before cleaning`() {
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = ReviewState(
                        cleanLoaded = true,
                        categories = listOf(CategorySummary(Category.BLURRY, 3, hasDetector = true, bytes = 3_000_000)),
                        freeableBytes = 3_000_000,
                    ),
                    progress = null,
                    heat = null,
                    compressing = false,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onSelectTab = {},
                    onOpenCategory = { _, _ -> },
                    onScanImages = {},
                    onScanVideos = {},
                    onStopScan = {},
                    onScheduleScan = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                    onOpenTrash = {},
                    onOpenSettings = {},
                    onTogglePanelFolded = {},
                )
            }
        }

        compose.onNodeWithText("in the trash", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Clean screen says what the candidates can free in all, and shows nothing to clean when there are none`() {
        var state by mutableStateOf(
            ReviewState(
                cleanLoaded = true,
                categories = listOf(CategorySummary(Category.BLURRY, 3, hasDetector = true, bytes = 2_000_000), CategorySummary(Category.SCREENSHOT, 1, hasDetector = true, bytes = 1_000_000)),
                freeableBytes = 3_000_000,
            ),
        )
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = state,
                    progress = null,
                    heat = null,
                    compressing = false,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onSelectTab = {},
                    onOpenCategory = { _, _ -> },
                    onScanImages = {},
                    onScanVideos = {},
                    onStopScan = {},
                    onScheduleScan = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                    onOpenTrash = {},
                    onOpenSettings = {},
                    onTogglePanelFolded = {},
                )
            }
        }

        compose.onNodeWithText("3.0 MB").assertExists()

        state = ReviewState(cleanLoaded = true, categories = emptyList(), freeableBytes = 0, lastScan = ScanReport(1, 0, emptyMap(), emptyList()))
        compose.onNodeWithText("No photos left to clean").assertExists()
    }

    @Test
    fun `Clean screen omits empty categories and categories without detectors`() {
        var opened: Category? = null
        val categories = listOf(
            CategorySummary(Category.BLURRY, 0, hasDetector = true),
            CategorySummary(Category.NEAR_DUPLICATE, 0, hasDetector = false),
        )
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = ReviewState(cleanLoaded = true, categories = categories, freeableBytes = 0, lastScan = ScanReport(1, 0, emptyMap(), emptyList())),
                    progress = null,
                    heat = null,
                    compressing = false,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onSelectTab = {},
                    onOpenCategory = { cat, _ -> opened = cat },
                    onScanImages = {},
                    onScanVideos = {},
                    onStopScan = {},
                    onScheduleScan = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                    onOpenTrash = {},
                    onOpenSettings = {},
                    onTogglePanelFolded = {},
                )
            }
        }

        compose.onNodeWithText("Blurry").assertDoesNotExist()
        compose.onNodeWithText("Similar copies").assertDoesNotExist()
        compose.onNodeWithText("No photos left to clean").assertExists()
        assertNull(opened)
    }

    @Test
    fun `every candidate starts marked, a tap keeps it, and the button applies the page at once`() {
        var applied = 0
        compose.setContent {
            var marked by remember { mutableStateOf(images.map { it.path }.toSet()) }
            CategoryScreen(page, 100, marked, grouped = false, onToggle = { image ->
                marked = if (image.path in marked) marked - image.path else marked + image.path
            }, onApply = { _, _ -> applied++ }, onSkip = {}, pageCount = 34)
        }

        compose.onNodeWithText("Page 1 of 34 · 100 photos").assertExists()
        compose.onNodeWithText("Trash 3, keep 0").assertExists()
        tile("img1.jpg").performClick()
        assertEquals(0, applied)
        compose.onNodeWithText("Trash 2, keep 1").performClick()

        // The button and its counts are the confirmation (D6): no dialog asks again.
        compose.onNodeWithText("Move 2 images to the trash?").assertDoesNotExist()
        assertEquals(1, applied)
    }

    @Test
    fun `confirming hands over the paths to trash and the paths to keep`() {
        var confirmed: Pair<Set<String>, Set<String>>? = null
        compose.setContent {
            CategoryScreen(page, 3, setOf(images[0].path, images[2].path), false, {}, { trash, keep -> confirmed = trash to keep }, {})
        }

        compose.onNodeWithText("Trash 2, keep 1").performClick()

        assertEquals(setOf(images[0].path, images[2].path) to setOf(images[1].path), confirmed)
    }

    @Test
    fun `the trash button, Skip and the favourite confirm are off while a change loads`() {
        var applied = 0
        var loading by mutableStateOf(false)
        compose.setContent {
            CategoryScreen(favoritePage, 3, images.map { it.path }.toSet(), false, {}, { _, _ -> applied++ }, {}, loading = loading)
        }
        compose.onNodeWithText("Trash 3, keep 0").performClick() // opens the dialog before the load starts
        loading = true

        compose.onNodeWithText("Move to trash anyway").assertIsNotEnabled().performClick()
        assertEquals(0, applied)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Trash 3, keep 0").assertIsNotEnabled()
        compose.onNodeWithText("Skip").assertIsNotEnabled()
        loading = false
        compose.onNodeWithText("Trash 3, keep 0").assertIsEnabled()
        compose.onNodeWithText("Skip").assertIsEnabled()
    }

    @Test
    fun `the full size view closes when the page empties under it`() {
        var shown by mutableStateOf(page)
        compose.setContent { CategoryScreen(shown, 3, emptySet(), false, {}, { _, _ -> }, {}) }
        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").assertExists()

        shown = emptyList()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `the full size view closes when its image leaves the page and the others stay`() {
        var shown by mutableStateOf(page)
        compose.setContent { CategoryScreen(shown, 3, emptySet(), false, {}, { _, _ -> }, {}) }
        openFullSize("img3.jpg")

        shown = page.take(2)

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
        tile("img1.jpg").assertExists()
    }

    @Test
    fun `skip sits right of the trash button and skips without a summary`() {
        var skipped = emptySet<String>()
        var applied = 0
        compose.setContent {
            CategoryScreen(page, 3, images.map { it.path }.toSet(), false, {}, { _, _ -> applied++ }, onSkip = { skipped = it })
        }

        val trash = compose.onNodeWithText("Trash 3, keep 0").fetchSemanticsNode().boundsInRoot
        val skip = compose.onNodeWithText("Skip").fetchSemanticsNode().boundsInRoot
        assertTrue("$skip right of $trash", skip.left >= trash.right)
        compose.onNodeWithText("Skip").performClick()

        assertEquals(images.map { it.path }.toSet(), skipped)
        assertEquals(0, applied)
    }

    @Test
    fun `an empty page says there is nothing more and offers no buttons`() {
        compose.setContent { CategoryScreen(emptyList(), 0, emptySet(), false, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("No more images to review. Skipped ones come back when you open this category again.").assertExists()
        compose.onNodeWithText("Skip").assertDoesNotExist()
    }

    @Test
    fun `holding an image offers to never suggest its folder again`() {
        var excluded: MediaRef? = null
        compose.setContent {
            CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}, onExcludeFolder = { excluded = it })
        }

        tile("img2.jpg").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Never suggest this folder or its subfolders").performClick()

        assertEquals(images[1], excluded)
        compose.onNodeWithText("Never suggest this folder or its subfolders").assertDoesNotExist()
    }

    private fun dated(grouping: ReviewOrder, vararg days: LocalDate) = images.zip(days.toList()).map { (image, day) ->
        ReviewGroup(image.path, listOf(ReviewItem(image, suggestTrash = true, isCandidate = true)), date = if (grouping == ReviewOrder.OFF) null else grouping.start(day, DayOfWeek.MONDAY))
    }

    @Test
    fun `a header marks where each date starts and nothing is shown when the grouping is off`() {
        val days = arrayOf(LocalDate.of(2026, 3, 2), LocalDate.of(2026, 3, 2), LocalDate.of(2026, 2, 28))
        var grouping by mutableStateOf(ReviewOrder.DAY)
        compose.setContent { CategoryScreen(dated(grouping, *days), 3, emptySet(), false, {}, { _, _ -> }, {}, reviewOrder = grouping) }

        compose.onNodeWithText("Mar 2, 2026").assertExists()
        compose.onNodeWithText("Feb 28, 2026").assertExists()
        compose.onAllNodesWithText("Mar 2, 2026").assertCountEquals(1)

        grouping = ReviewOrder.OFF
        compose.onNodeWithText("Mar 2, 2026").assertDoesNotExist()
    }

    @Test
    fun `changing the grouping scrolls the grid back to its top`() {
        val many = (1..80).map { MediaRef("/sdcard/DCIM/many$it.jpg", 1_000, 0) }
        val long = many.map { ReviewGroup(it.path, listOf(ReviewItem(it, suggestTrash = true, isCandidate = true))) }
        var grouping by mutableStateOf(ReviewOrder.OFF)
        compose.setContent { CategoryScreen(long, 80, emptySet(), false, {}, { _, _ -> }, {}, reviewOrder = grouping) }

        compose.onNode(hasScrollAction()).performScrollToIndex(60)
        compose.onAllNodesWithContentDescription("many1.jpg", substring = true).assertCountEquals(0)

        grouping = ReviewOrder.DAY
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("many1.jpg", substring = true).assertCountEquals(1)
    }

    @Test
    fun `the next page opens at its top, and a page that loses a group keeps its place`() {
        fun groups(name: String) = (1..80).map { ReviewGroup("$name$it", listOf(ReviewItem(MediaRef("/sdcard/DCIM/$name$it.jpg", 1_000, 0), suggestTrash = true, isCandidate = true))) }
        var shown by mutableStateOf(groups("first"))
        compose.setContent { CategoryScreen(shown, 160, emptySet(), false, {}, { _, _ -> }, {}) }
        compose.onNode(hasScrollAction()).performScrollToIndex(60)

        shown = shown.drop(1)
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("first2.jpg", substring = true).assertCountEquals(0)

        shown = groups("second")
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("second1.jpg", substring = true).assertCountEquals(1)
    }

    @Test
    fun `the page after an apply opens at its top even when it still holds a group of the last one`() {
        fun groups(name: String) = (1..80).map { ReviewGroup("$name$it", listOf(ReviewItem(MediaRef("/sdcard/DCIM/$name$it.jpg", 1_000, 0), suggestTrash = true, isCandidate = true))) }
        val first = groups("first")
        var state by mutableStateOf(first to 0)
        compose.setContent { CategoryScreen(state.first, 160, emptySet(), false, {}, { _, _ -> }, {}, pageTurn = state.second) }
        compose.onNode(hasScrollAction()).performScrollToIndex(60)

        state = groups("second") + first[60] to 1
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("second1.jpg", substring = true).assertCountEquals(1)
    }

    @Test
    fun `the date control offers off, day, week, month and size and reports the choice`() {
        var chosen: ReviewOrder? = null
        compose.setContent { ReviewOrderMenu(ReviewOrder.DAY, ReviewOrder.entries) { chosen = it } }

        compose.onNodeWithText("By week").assertDoesNotExist()
        compose.onNodeWithContentDescription("Group by date or sort by size").performClick()
        listOf("Suggested order", "By day", "By week", "By month", "Largest first").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("By week").performClick()

        assertEquals(ReviewOrder.WEEK, chosen)
        compose.onNodeWithText("By week").assertDoesNotExist()
    }

    @Test
    fun `the control of a category without dates offers off and size only`() {
        compose.setContent { ReviewOrderMenu(ReviewOrder.OFF, ReviewOrder.optionsFor(Category.STICKER)) {} }

        compose.onNodeWithContentDescription("Group by date or sort by size").performClick()

        listOf("Suggested order", "Largest first").forEach { compose.onNodeWithText(it).assertExists() }
        listOf("By day", "By week", "By month").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test
    fun `viewer menu offers details folder exclusion and optional trash after sharing`() {
        val share = ShareThenTrash(ApplicationProvider.getApplicationContext(), { null }, {})
        try {
            compose.setContent {
                CompositionLocalProvider(LocalShareThenTrash provides share) {
                    CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {})
                }
            }
            openFullSize("img1.jpg")
            compose.onNodeWithContentDescription("Share").assertExists()
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText("Never suggest this folder or its subfolders").assertExists()
            compose.onNodeWithText("Move to trash after sharing").assertIsOff().performClick().assertIsOn()
            compose.onNodeWithText("File details").performClick()
            compose.onNodeWithText("/sdcard/Album1").assertExists()
        } finally {
            share.release()
        }
    }

    private fun openFullSize(name: String) = tile(name).performTouchInput { longClick() }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun `opening and closing the Fold during comparison keeps the zoom and edited mark`() {
        var open by mutableStateOf(false)
        var marked by mutableStateOf(emptySet<String>())
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(if (open) density else density * 2)) {
                CategoryScreen(listOf(copies), 1, marked, true, { marked = setOf(it.path) }, { _, _ -> }, {}, fullSizeState = remember { mutableStateOf(images[1].path) })
            }
        }
        trashChoice().performClick()
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithText("Show the best").performClick()
        compose.runOnIdle { open = true }
        compose.onAllNodesWithText("Trash")[1].assertIsSelected()
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithText("Album2").assertExists()
        compose.runOnIdle { open = false }
        compose.onNodeWithText("You are seeing the best").performClick()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeRight() }
        compose.onNodeWithText("Album2").assertExists()
        trashChoice().assertIsSelected()
    }

    @Test
    fun `an unreadable photo still offers another app and the page mark`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }
        openFullSize("img1.jpg")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open with").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Can't be read").assertExists()
        keepChoice().assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun `Fold comparison has separate marks and share menus for the two photos`() {
        var changed: MediaRef? = null
        compose.setContent {
            CategoryScreen(listOf(copies), 1, setOf(images[1].path), true, { changed = it }, { _, _ -> }, {}, fullSizeState = remember { mutableStateOf(images[1].path) })
        }
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithText("Album2").assertExists()
        compose.onNodeWithText("Show the best").assertDoesNotExist()
        compose.onAllNodesWithText("Trash")[0].performClick()
        assertEquals(images[0], changed)
        compose.onAllNodesWithText("Keep")[1].performClick()
        assertEquals(images[1], changed)
        compose.onNodeWithContentDescription("Share").assertDoesNotExist()
        for (index in 0..1) {
            compose.onAllNodesWithContentDescription("More options")[index].performClick()
            compose.onNodeWithText("Share").assertExists()
            compose.onNodeWithText("File details").performClick()
            compose.onNodeWithText("/sdcard/Album${index + 1}").assertExists()
            compose.onNodeWithText("Close", useUnmergedTree = true).performClick()
        }
    }

    @Test
    fun `comparison restores zoom and the marked copy after rotation`() {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restore.setContent {
            CategoryScreen(listOf(copies), 1, setOf(images[1].path), true, {}, { _, _ -> }, {}, fullSizeState = remember { mutableStateOf(images[1].path) })
        }
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithText("Show the best").performClick()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeRight() }
        compose.onNodeWithText("You are seeing the best").performClick()
        compose.onNodeWithText("Album2").assertExists()
        trashChoice().assertIsSelected()
    }

    private val copies = ReviewGroup("pair", listOf(ReviewItem(images[0], false, false, isBest = true), ReviewItem(images[1], true, true)))

    @Test
    fun `phone comparison temporarily shows the best and leaves the copy marked`() {
        compose.setContent {
            CategoryScreen(listOf(copies), 1, setOf(images[1].path), true, { error("unexpected mark") }, { _, _ -> }, {})
        }
        openFullSize("Copy 1 of 1")
        compose.onNodeWithText("Show the best").assertIsOff().performClick()
        compose.onNodeWithText("Album1").assertExists()
        keepChoice().assertIsNotEnabled()
        compose.onNodeWithText("You are seeing the best").assertIsOn().performClick()
        compose.onNodeWithText("Album2").assertExists()
        trashChoice().assertIsEnabled().assertIsSelected()
    }

    @Test
    fun `swiping the full size view pages through the images of the list`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Album2").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeRight() }
        compose.onNodeWithText("Album1").assertExists()
    }

    @Test
    fun `the full size switch follows the mark, including the user's taps`() {
        val best = ReviewGroup("g", listOf(ReviewItem(images[0], suggestTrash = false, isCandidate = false, isBest = true), ReviewItem(images[1], suggestTrash = true, isCandidate = true)))
        compose.setContent {
            var marked by remember { mutableStateOf(setOf(images[1].path)) }
            CategoryScreen(listOf(best), 1, marked, true, { image ->
                marked = if (image.path in marked) marked - image.path else marked + image.path
            }, { _, _ -> }, {})
        }

        openFullSize("Best copy")
        trashChoice().assertIsNotSelected()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        trashChoice().assertIsSelected()
        compose.onNodeWithContentDescription("Close").performClick()
        tile("Copy 1 of 1").performClick()
        openFullSize("Copy 1 of 1")
        trashChoice().assertIsNotSelected()
    }

    @Test
    fun `tapping the switch in full size toggles the mark`() {
        var marked by mutableStateOf(setOf(images[0].path))
        compose.setContent {
            CategoryScreen(page, 3, marked, false, { image ->
                marked = if (image.path in marked) marked - image.path else marked + image.path
            }, { _, _ -> }, {})
        }

        openFullSize("img1.jpg")
        keepChoice().performClick().assertIsSelected()
        assertEquals(emptySet<String>(), marked)

        trashChoice().performClick().assertIsSelected()
        assertEquals(setOf(images[0].path), marked)
    }

    @Test
    fun `the full size view has a visible close button`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithContentDescription("Close").performClick()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a mark changed in full size shows in the grid and is what confirming applies`() {
        var confirmed: Pair<Set<String>, Set<String>>? = null
        compose.setContent {
            var marked by remember { mutableStateOf(images.map { it.path }.toSet()) }
            CategoryScreen(page, 3, marked, false, { image ->
                marked = if (image.path in marked) marked - image.path else marked + image.path
            }, { trash, keep -> confirmed = trash to keep }, {})
        }

        openFullSize("img1.jpg")
        keepChoice().performClick()
        assertNull(confirmed)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithContentDescription("img1.jpg. 1.0 MB. Kept").assertExists()
        compose.onNodeWithText("Trash 2, keep 1").performClick()

        assertEquals(setOf(images[1].path, images[2].path) to setOf(images[0].path), confirmed)
    }

    @Test
    fun `the full size view says why the image is a candidate, strongest reason first`() {
        val dark = Signal("exposure", 1, Category.BAD_EXPOSURE, 1f, mapOf("case" to "dark"))
        val blurry = Signal("blur", 1, Category.BLURRY, 0.9f)
        val group = ReviewGroup("g", listOf(ReviewItem(images[0], suggestTrash = true, isCandidate = true, reasons = listOf(dark, blurry)), ReviewItem(images[1], suggestTrash = true, isCandidate = true)))
        compose.setContent { CategoryScreen(listOf(group), 2, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("Too dark")
        compose.onNodeWithText("Too dark").assertExists()
        compose.onNodeWithText("Blurry, the subject is out of focus").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.onNodeWithText("Too dark").assertDoesNotExist()
    }

    @Test
    fun `excluding a folder from the full size view excludes the image on show and closes the view`() {
        var excluded: MediaRef? = null
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}, onExcludeFolder = { excluded = it }) }
        val exclude = "Never suggest this folder or its subfolders"

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText(exclude).performClick()

        assertEquals(images[1], excluded)
        compose.onNodeWithText(exclude).assertDoesNotExist()
    }

    @Test
    fun `a drag on a zoomed image pans instead of changing page`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }

        compose.onNodeWithText("Album1").assertExists()
    }

    @Test
    fun `a tap on a photo hides the bar and shows it again, and the switch and the close button stay`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
        compose.mainClock.advanceTimeBy(3_000) // a photo never hides the bar on its own
        compose.onNodeWithText("Album1").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertDoesNotExist()
        trashChoice().assertExists()
        compose.onNodeWithContentDescription("Close").assertExists()
        compose.onNodeWithContentDescription("Share").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
    }

    @Test
    fun `a swipe up shows the bar a tap hid`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertDoesNotExist()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithText("File details").assertDoesNotExist() // the first swipe up only brings the bar back
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertExists()
    }

    @Test
    fun `a swipe up on a photo with its bar shown opens the file's details`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertExists()
        compose.onAllNodesWithText("img1.jpg").assertCountEquals(2) // viewer and details sheet
        compose.onNodeWithText("/sdcard/Album1").assertExists()
    }

    @Test
    fun `a short slip up on a photo opens no details`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipe(center, center - Offset(0f, 30.dp.toPx()), durationMillis = 100) }
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertDoesNotExist()
    }

    @Test
    fun `the button on the bar opens the file's details with a touch exploration service on, where a swipe opens none`() {
        shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithText("File details").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("File details").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertExists()
        compose.onNodeWithText("Close", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("File details").assertDoesNotExist()
        compose.onNodeWithTag("fullSize").assertExists()
    }

    @Test
    fun `one swipe down closes a photo, with its bar shown`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `one swipe down closes a photo, with its bar hidden`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a short slip down on a photo neither closes it nor hides the bar`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipe(center, center + Offset(0f, 30.dp.toPx()), durationMillis = 100) }
        compose.waitForIdle()

        compose.onNodeWithText("Album1").assertExists()
    }

    @Test
    fun `a drag down on a photo that comes back up does not close it`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput {
            down(center)
            repeat(5) { moveBy(Offset(0f, 40.dp.toPx())) }
            repeat(5) { moveBy(Offset(0f, -38.dp.toPx())) }
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithText("Album1").assertExists()
    }

    @Test
    fun `a tap whose finger moves a little on a zoomed photo hides the bar`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithTag("fullSize").performTouchInput {
            down(center)
            moveBy(Offset(0f, viewConfiguration.touchSlop / 2))
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithText("Album1").assertDoesNotExist()
    }

    @Test
    fun `a horizontal swipe still pages and brings the bar of the next photo`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertDoesNotExist()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("Album2").assertExists() // each page starts with its bar
    }

    @Test
    fun `a vertical drag on a zoomed photo pans it and leaves the bar alone`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
        compose.onNodeWithText("File details").assertDoesNotExist()
    }

    @Test
    fun `a swipe that is mostly sideways, a little askew, pages and leaves the bar alone`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput {
            swipe(Offset(width * 0.9f, height * 0.4f), Offset(width * 0.9f - 250f, height * 0.4f + 45f), durationMillis = 150)
        }
        compose.waitForIdle()

        compose.onNodeWithText("Album2").assertExists()
    }

    @Test
    fun `a photo with its bar hidden, then zoomed, pans on a swipe up and the bar stays hidden`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithTag("fullSize").performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(150f, 0f), center + Offset(50f, 0f), center + Offset(150f, 0f))
        }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("Album1").assertDoesNotExist()
    }

    @Test
    fun `with a touch exploration service on, a swipe leaves a photo and its bar alone, and a tap closes it`() {
        shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        openFullSize("img1.jpg")
        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithText("Album1").assertExists()
        val photo = compose.onNode(hasContentDescription("img1.jpg") and hasAnyAncestor(hasTestTag("fullSize")))
        assertEquals("Close", photo.fetchSemanticsNode().config[SemanticsActions.OnClick].label)

        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a group with a copy in an excluded folder says so`() {
        val group = ReviewGroup("g", listOf(ReviewItem(images[0], suggestTrash = true, isCandidate = true)), hasExcludedCopy = true)
        compose.setContent { CategoryScreen(listOf(group), 1, emptySet(), grouped = true, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("Another copy is in an excluded folder").assertExists()
    }

    @Test
    fun `a group with its best copy in the trash says so`() {
        val group = ReviewGroup("g", listOf(ReviewItem(images[0], suggestTrash = false, isCandidate = true)), hasTrashedBestCopy = true)
        compose.setContent { CategoryScreen(listOf(group), 1, emptySet(), grouped = true, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("The best copy is in the trash").assertExists()
    }

    @Test
    fun `a single page says what it holds and the space it takes, with no progress bar`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("3 photos · 3.0 MB").assertExists()
        compose.onNodeWithTag("page-progress").assertDoesNotExist()
    }

    @Test
    fun `one of several pages says its number and the candidates of the category, over a progress bar`() {
        compose.setContent { CategoryScreen(page, 100, emptySet(), false, {}, { _, _ -> }, {}, category = Category.BLURRY, pageNumber = 2, pageCount = 3) }

        compose.onNodeWithText("Blurry").assertExists()
        compose.onNodeWithText("Page 2 of 3 · 100 photos").assertExists()
        compose.onNodeWithTag("page-progress").assertExists()
    }

    @Test
    fun `the hint is on the first page, and the i reads it again on any page`() {
        val hint = "The subject is out of focus. Those with the bin go to the trash, those with the check stay."
        var number by mutableStateOf(1)
        compose.setContent { CategoryScreen(page, 100, emptySet(), false, {}, { _, _ -> }, {}, category = Category.BLURRY, pageNumber = number, pageCount = 3) }
        compose.onNodeWithText(hint).assertExists()

        number = 2
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.onNodeWithContentDescription("What the marks mean").performClick()

        compose.onNodeWithText(hint).assertExists()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText(hint).assertDoesNotExist()
    }

    @Test
    fun `back and the sort menu are in the header`() {
        var back = 0
        val picked = mutableListOf<ReviewOrder>()
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}, category = Category.BLURRY, onBack = { back++ }, onReviewOrder = { picked += it }) }

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Group by date or sort by size").performClick()
        compose.onNodeWithText("By week").performClick()

        assertEquals(1, back)
        assertEquals(listOf(ReviewOrder.WEEK), picked)
    }

    @Test
    fun `keep all takes the marks off its group, and is off once nothing is marked`() {
        val group = ReviewGroup("g", images.mapIndexed { i, image -> ReviewItem(image, suggestTrash = i > 0, isCandidate = i > 0, isBest = i == 0) })
        compose.setContent {
            var marked by remember { mutableStateOf(setOf(images[1].path, images[2].path)) }
            CategoryScreen(listOf(group), 2, marked, true, {}, { _, _ -> }, {}, category = Category.NEAR_DUPLICATE, onKeepAll = { marked = marked - it })
        }
        val header = compose.onNodeWithText("3 similar photos").fetchSemanticsNode().config
        assertTrue(SemanticsProperties.Heading in header)
        assertEquals("2 marked for the trash", header[SemanticsProperties.StateDescription])
        compose.onNodeWithText("Trash 2, keep 1").assertExists()

        compose.onNodeWithContentDescription("Keep all, 3 similar photos").performClick()

        compose.onNodeWithText("Trash 0, keep 3").assertExists()
        compose.onNodeWithContentDescription("Keep all, 3 similar photos").assertIsNotEnabled()
    }

    @Test
    fun `the expand mark opens full size and leaves the mark as it is`() {
        var toggled = 0
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, { toggled++ }, { _, _ -> }, {}) }

        compose.onAllNodesWithTag("expand", useUnmergedTree = true)[1].performClick()

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("Album2").assertExists()
        assertEquals(0, toggled)
    }

    @Test
    fun `two copies share a row in halves and more in thirds, and large text halves them all`() {
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                CategoryScreen(listOf(group("two", 2), group("three", 3)), 5, emptySet(), true, {}, { _, _ -> }, {})
            }
        }
        fun width(name: String) = tile(name).getUnclippedBoundsInRoot().width.value
        // 411 dp less the margins of 16 dp, with 4 dp between tiles.
        assertEquals(187.5f, width("Copy 1 of 2"), 1f)
        assertEquals(123.7f, width("Copy 1 of 3"), 1f)

        fontScale = 1.5f

        assertEquals(187.5f, width("Copy 1 of 3"), 1f)
    }

    private fun group(name: String, count: Int) = ReviewGroup(name, (1..count).map { ReviewItem(MediaRef("/sdcard/$name$it.jpg", 1_000_000, 0), suggestTrash = false, isCandidate = true) })

    @Test
    @Config(qualifiers = "w750dp-h832dp")
    fun `on the open Fold two copies share a row in halves and more in thirds, at any text size`() {
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                CategoryScreen(listOf(group("two", 2), group("five", 5)), 7, emptySet(), true, {}, { _, _ -> }, {})
            }
        }
        fun width(name: String) = tile(name).getUnclippedBoundsInRoot().width.value

        for (scale in listOf(1f, 1.5f)) {
            fontScale = scale
            // 750 dp less the margins of 16 dp, with 4 dp between tiles.
            assertEquals(357f, width("Copy 1 of 2"), 1.5f)
            assertEquals(236.7f, width("Copy 1 of 5"), 1.5f)
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp")
    fun `a phone on its side has five tiles to a row`() {
        val photos = (1..10).map { ReviewGroup("g$it", listOf(ReviewItem(MediaRef("/sdcard/photo$it.jpg", 1_000_000, 0), suggestTrash = false, isCandidate = true))) }
        compose.setContent { CategoryScreen(photos, 10, emptySet(), false, {}, { _, _ -> }, {}) }

        val tops = (1..6).map { tile("photo$it.jpg").getUnclippedBoundsInRoot().top }

        assertEquals(1, tops.take(5).toSet().size)
        assertTrue("$tops", tops[5] > tops[0])
    }

    @Test
    fun `a screen reader has no stop at the expand mark of a tile or of a row`() {
        var files by mutableStateOf(false)
        val apk = ReviewItem(MediaRef("/sdcard/Download/chat.apk", 1_000_000, 0, MediaType.FILE), suggestTrash = true, isCandidate = true)
        compose.setContent {
            CategoryScreen(if (files) listOf(ReviewGroup("a", listOf(apk))) else page, 3, emptySet(), false, {}, { _, _ -> }, {}, mediaType = if (files) MediaType.FILE else MediaType.IMAGE)
        }

        for (isFiles in listOf(false, true)) {
            files = isFiles
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("expand") and hasClickAction()).assertCountEquals(0)
            // The tile or the row itself opens full size for it.
            val name = if (isFiles) "chat.apk" else File(images[0].path).name
            val node = compose.onNodeWithContentDescription(name, substring = true).fetchSemanticsNode()
            assertEquals("Open full size", node.config[SemanticsActions.OnLongClick].label)
            assertTrue(node.config[SemanticsActions.CustomActions].any { it.label == "Open full size" })
        }
    }

    @Test
    fun `an installer says its app has the version installed, and other files only their folder`() {
        fun item(name: String, signal: Signal) = ReviewItem(MediaRef("/sdcard/Download/$name", 1_000_000, 0, MediaType.FILE), suggestTrash = true, isCandidate = true, reasons = listOf(signal))
        val apk = item("chat.apk", Signal("apk", 1, Category.INSTALLED_APK, 1f, mapOf(InstalledApkDetector.VERSION_KEY to "2", InstalledApkDetector.INSTALLED_VERSION_KEY to "2")))
        val empty = item("note.tmp", Signal("empty", 1, Category.EMPTY_TEMPORARY, 1f))
        compose.setContent { CategoryScreen(listOf(ReviewGroup("a", listOf(apk)), ReviewGroup("b", listOf(empty))), 2, setOf(apk.image.path), false, {}, { _, _ -> }, {}, mediaType = MediaType.FILE) }

        compose.onNodeWithContentDescription("chat.apk, 1.0 MB, Download folder, This version is installed. Marked for the trash").assertExists()
        compose.onNodeWithContentDescription("note.tmp, 1.0 MB, Download folder. Kept").assertExists()
        compose.onNodeWithText("This version is installed", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an audio row is one stop that says its length in words, with play as an action`() {
        val audio = ReviewItem(MediaRef("/sdcard/Recordings/Voice 12.m4a", 800_000, 0, MediaType.AUDIO), suggestTrash = true, isCandidate = true, durationMs = 61_000)
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                CategoryScreen(listOf(ReviewGroup("a", listOf(audio))), 1, setOf(audio.image.path), false, {}, { _, _ -> }, {}, mediaType = MediaType.AUDIO)
            }
        }

        val row = compose.onNodeWithContentDescription("Voice 12, 1 minute, 1 second, 800 kB, Recordings folder. Marked for the trash")

        assertEquals(listOf("Play audio", "Keep", "Open full size"), customActions(row).map { it.label })
    }

    @Test
    fun `a voice note is under its app's folder, not its week, and a format the player lacks says so before any tap`() {
        fun audio(path: String) = ReviewGroup(path, listOf(ReviewItem(MediaRef(path, 800_000, 0, MediaType.AUDIO), suggestTrash = false, isCandidate = true)))
        val page = listOf(audio("/sdcard/WhatsApp Voice Notes/202644/note.opus"), audio("/sdcard/Music/test.wma"))
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                CategoryScreen(page, 2, emptySet(), false, {}, { _, _ -> }, {}, mediaType = MediaType.AUDIO)
            }
        }

        compose.onNodeWithText("WhatsApp Voice Notes", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Music · can't play", useUnmergedTree = true).assertExists()
        assertEquals(listOf("Mark for the trash", "Open full size"), customActions(compose.onNodeWithContentDescription("test, ", substring = true)).map { it.label })
    }

    @Test
    fun `a new page ignores taps for half a second`() {
        var turn by mutableStateOf(0)
        var toggled = 0
        var applied = 0
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, { toggled++ }, { _, _ -> applied++ }, {}, pageTurn = turn) }
        compose.mainClock.autoAdvance = false

        turn = 1
        compose.mainClock.advanceTimeBy(100)
        tile("img1.jpg").performClick()
        compose.onNodeWithText("Trash 0, keep 3").performClick()
        compose.mainClock.advanceTimeBy(100)
        assertEquals(0, toggled + applied)

        compose.mainClock.advanceTimeBy(500)
        tile("img1.jpg").performClick()
        compose.onNodeWithText("Trash 0, keep 3").performClick()
        assertEquals(1, toggled)
        assertEquals(1, applied)
    }

    @Test
    fun `keep counts everything on the page, the best copy too`() {
        val best = ReviewItem(images[0], suggestTrash = false, isCandidate = false, isBest = true)
        val group = ReviewGroup("g", listOf(best) + images.drop(1).map { ReviewItem(it, suggestTrash = true, isCandidate = true) })
        compose.setContent { CategoryScreen(listOf(group), 2, setOf(images[1].path), true, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("2 copies in 1 group · 2.0 MB").assertExists()
        compose.onNodeWithText("Trash 1, keep 2").assertExists()
    }

    private fun take(clip: MediaRef) = ReviewItem(clip, suggestTrash = false, isCandidate = true, reasons = listOf(Signal("takes", 1, Category.TAKES, 1f, mapOf(ROLE_KEY to Role.TAKE.value, "takes" to "3"))))

    @Test
    fun `a page of takes counts every take, marks none and says a tap marks one`() {
        val takes = ReviewGroup("t", (clips + MediaRef("/sdcard/DCIM/Camera/third.mp4", 1_000, 0, MediaType.VIDEO)).map(::take))
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides Players().factory) {
                CategoryScreen(listOf(takes), 3, emptySet(), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.VIDEO, category = Category.TAKES)
            }
        }

        compose.onNodeWithText("3 videos in 1 group · ", substring = true).assertExists()
        compose.onNodeWithText("Trash 0, keep 3").assertExists()
        compose.onNodeWithText("Nothing is marked: tap what should go to the trash.", substring = true).assertExists()
        compose.onNodeWithText("Those with the bin", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a group whose best copy is in the trash counts its copies and says a tap marks one`() {
        val group = ReviewGroup("g", images.take(2).map { ReviewItem(it, suggestTrash = false, isCandidate = true) }, hasTrashedBestCopy = true)
        compose.setContent { CategoryScreen(listOf(group), 2, setOf(images[0].path), grouped = true, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("2 copies in 1 group · ", substring = true).assertExists()
        compose.onNodeWithText("Trash 1, keep 1").assertExists()
        compose.onNodeWithText("Nothing is marked", substring = true).assertExists()
    }

    @Test
    fun `on a plain category page keep counts all unmarked images`() {
        val plainPage = images.map { ReviewGroup(it.path, listOf(ReviewItem(it, suggestTrash = false, isCandidate = false))) }
        compose.setContent { CategoryScreen(plainPage, 3, setOf(images[1].path), grouped = false, {}, { _, _ -> }, {}) }

        compose.onNodeWithText("Trash 1, keep 2").assertExists()
    }

    private val favoritePage = images.mapIndexed { i, image -> ReviewGroup(image.path, listOf(ReviewItem(image, suggestTrash = true, isCandidate = true, isFavorite = i < 2))) }

    @Test
    fun `a favourite wears a heart at the top left, kept or marked, and others wear none`() {
        compose.setContent { CategoryScreen(favoritePage, 3, setOf(images[1].path), false, {}, { _, _ -> }, {}) }
        compose.waitForIdle()

        val hearts = compose.onAllNodesWithTag("heart", useUnmergedTree = true)
        hearts.assertCountEquals(2)
        val tiles = images.map { image -> compose.onNodeWithContentDescription(File(image.path).name, substring = true, useUnmergedTree = false) }
        val kept = hearts[0].fetchSemanticsNode().boundsInRoot
        val marked = hearts[1].fetchSemanticsNode().boundsInRoot
        val keptTile = tiles[0].fetchSemanticsNode().boundsInRoot
        val markedTile = tiles[1].fetchSemanticsNode().boundsInRoot
        // The bin and the check take the top right corner.
        assertTrue(kept.center.y < keptTile.center.y && kept.center.x < keptTile.center.x)
        assertTrue(marked.center.y < markedTile.center.y && marked.center.x < markedTile.center.x)
    }

    /** The page and the marks as a view model holds them: a heart flips the flag of its image in place, and a tap on the switch flips the mark. */
    private fun heartScreen(requests: MutableList<Pair<String, Boolean>>, marked: Set<String>, start: List<ReviewGroup> = page, inGallery: (String) -> Boolean = { true }) {
        compose.setContent {
            var shown by remember { mutableStateOf(start) }
            var now by remember { mutableStateOf(marked) }
            CompositionLocalProvider(LocalCanFavorite provides { path -> inGallery(path) }) {
                CategoryScreen(shown, 3, now, false, { image -> now = if (image.path in now) now - image.path else now + image.path }, { _, _ -> }, {}, onFavorite = { image, favorite ->
                    requests += image.path to favorite
                    shown = shown.map { group -> group.copy(images = group.images.map { if (it.image == image) it.copy(isFavorite = favorite) else it }) }
                })
            }
        }
    }

    private fun heart(label: String) = compose.onNodeWithContentDescription(label)

    private fun stateDescription(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test
    fun `the full size heart makes a kept image a favourite and takes the mark off again, keeping the view on the image`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = setOf(images[1].path, images[2].path))

        openFullSize("img1.jpg")
        heart("Add to favourites").assertIsEnabled().performClick()
        heart("Remove from favourites").assertIsEnabled()
        compose.onNodeWithText("Album1").assertExists() // still the same image, with the same switch
        trashChoice().assertIsNotSelected()
        heart("Remove from favourites").performClick()
        heart("Add to favourites").assertExists()

        assertEquals(listOf(images[0].path to true, images[0].path to false), requests)
    }

    @Test
    fun `the heart is off while the image is marked for the trash, says why, and comes on when the mark goes`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = setOf(images[0].path))

        openFullSize("img1.jpg")
        heart("Add to favourites").assertIsNotEnabled().performClick()
        assertEquals("Unavailable while the image is marked for the trash. Unmark it first.", stateDescription(heart("Add to favourites")))
        assertEquals(emptyList<Pair<String, Boolean>>(), requests)

        keepChoice().performClick().assertIsSelected()
        heart("Add to favourites").assertIsEnabled()
        assertNull(stateDescription(heart("Add to favourites")))
        trashChoice().performClick().assertIsSelected()
        heart("Add to favourites").assertIsNotEnabled()
    }

    @Test
    fun `the heart of an image MediaStore does not index is dimmed, says why in a toast, and asks for nothing`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = emptySet(), inGallery = { false })

        openFullSize("img1.jpg")
        compose.waitForIdle()
        heart("Add to favourites").performClick()

        assertEquals("Not in your gallery, so it can't be added to favourites.", stateDescription(heart("Add to favourites")))
        assertEquals("Not in your gallery, so it can't be added to favourites.", ShadowToast.getTextOfLatestToast())
        assertEquals(emptyList<Pair<String, Boolean>>(), requests)
    }

    @Test
    fun `the heart follows the page in the full size view, dimmed for an unindexed image and live for an indexed one`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = emptySet(), inGallery = { it != images[0].path })

        openFullSize("img1.jpg")
        compose.waitForIdle()
        assertEquals("Not in your gallery, so it can't be added to favourites.", stateDescription(heart("Add to favourites")))

        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertNull(stateDescription(heart("Add to favourites")))
        heart("Add to favourites").performClick()
        assertEquals(listOf(images[1].path to true), requests)

        compose.onNodeWithTag("fullSize").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("Not in your gallery, so it can't be added to favourites.", stateDescription(heart("Add to favourites")))
    }

    @Test
    fun `the not in gallery reason comes before the marked one, and a tap on the heart still explains`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = setOf(images[0].path), inGallery = { false })

        openFullSize("img1.jpg")
        compose.waitForIdle()
        heart("Add to favourites").performClick()

        assertEquals("Not in your gallery, so it can't be added to favourites.", stateDescription(heart("Add to favourites")))
        assertEquals("Not in your gallery, so it can't be added to favourites.", ShadowToast.getTextOfLatestToast())
        assertEquals(emptyList<Pair<String, Boolean>>(), requests)
    }

    @Test
    fun `a favourite that is marked for the trash keeps its filled heart, and it is off`() {
        val requests = mutableListOf<Pair<String, Boolean>>()
        heartScreen(requests, marked = setOf(images[0].path), start = favoritePage)

        openFullSize("img1.jpg")
        heart("Remove from favourites").assertIsNotEnabled().performClick()

        assertEquals(emptyList<Pair<String, Boolean>>(), requests)
    }

    @Test
    fun `a screen reader hears that a tile is a favourite`() {
        compose.setContent { CategoryScreen(favoritePage, 3, setOf(images[1].path), false, {}, { _, _ -> }, {}) }

        compose.onNodeWithContentDescription("${File(images[0].path).name}. 1.0 MB. Kept. Favourite").assertExists()
        compose.onNodeWithContentDescription("${File(images[1].path).name}. 1.0 MB. Marked for the trash. Favourite").assertExists()
        compose.onNodeWithContentDescription("${File(images[2].path).name}. 1.0 MB. Kept").assertExists()
        // Once: a description of the heart's own would be read after the tile's.
        val tile = compose.onNodeWithContentDescription(File(images[0].path).name, substring = true).fetchSemanticsNode()
        assertEquals(1, tile.config[SemanticsProperties.ContentDescription].size)
    }

    @Test
    fun `trashing a favourite asks in one dialog how many of the images are favourites, and cancelling trashes nothing`() {
        var applied = 0
        compose.setContent { CategoryScreen(favoritePage, 3, images.map { it.path }.toSet(), false, {}, { _, _ -> applied++ }, {}) }

        compose.onNodeWithText("Trash 3, keep 0").performClick()

        compose.onNodeWithText("2 of them are favourites in your gallery.", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, applied)

        compose.onNodeWithText("Trash 3, keep 0").performClick()
        compose.onNodeWithText("Move to trash anyway").performClick()
        assertEquals(1, applied)
    }

    @Test
    fun `a favourite kept on the page asks nothing and applies at once`() {
        var applied = 0
        compose.setContent { CategoryScreen(favoritePage, 3, setOf(images[2].path), false, {}, { _, _ -> applied++ }, {}) }

        compose.onNodeWithText("Trash 1, keep 2").performClick()

        compose.onAllNodesWithText("favourites in your gallery", substring = true).assertCountEquals(0)
        assertEquals(1, applied)
    }

    @Test
    fun `the favourite dialog promises the retention the user chose`() {
        compose.setContent { CategoryScreen(favoritePage, 3, images.map { it.path }.toSet(), false, {}, { _, _ -> }, {}, retentionDays = 7) }

        compose.onNodeWithText("Trash 3, keep 0").performClick()

        compose.onNodeWithText("You can restore anything from the trash for 7 days.", substring = true).assertExists()
    }

    @Test
    fun `the undo snackbar shows above the trash button, not over it`() {
        val snackbar = SnackbarHostState()
        compose.setContent { CategoryScreen(page, 3, images.map { it.path }.toSet(), false, {}, { _, _ -> }, {}, snackbar = snackbar) }

        compose.runOnIdle { scope.launch { snackbar.showSnackbar("3 images moved to the trash", "Undo") } }

        val message = compose.onNodeWithText("3 images moved to the trash").fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("Trash 3, keep 0").fetchSemanticsNode().boundsInRoot
        assertTrue("$message over $button", message.bottom <= button.top)
    }

    private fun haptics(page: List<ReviewGroup>, marked: Set<String>, act: () -> Unit): List<HapticFeedbackType> {
        val feedback = RecordingHaptics()
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                var now by remember { mutableStateOf(marked) }
                CategoryScreen(page, 3, now, false, { image ->
                    now = if (image.path in now) now - image.path else now + image.path
                }, { _, _ -> }, {}, onExcludeFolder = {})
            }
        }
        act()
        return feedback.types
    }

    @Test
    fun `selecting and unselecting an image gives a tick, and nothing else`() {
        val given = haptics(page, emptySet()) {
            tile("img1.jpg").performClick()
            tile("img1.jpg").performClick()
        }

        assertEquals(listOf(Haptic.TICK.type, Haptic.TICK.type), given)
    }

    @Test
    fun `skipping gives a tick`() {
        assertEquals(listOf(Haptic.TICK.type), haptics(page, emptySet()) { compose.onNodeWithText("Skip").performClick() })
    }

    @Test
    fun `trashing is a strong pulse`() {
        val given = haptics(page, images.map { it.path }.toSet()) {
            compose.onNodeWithText("Trash 3, keep 0").performClick()
        }

        assertEquals(listOf(Haptic.TRASH.type), given)
    }

    @Test
    fun `confirming a page with nothing to trash is a lighter confirm`() {
        val given = haptics(page, emptySet()) {
            compose.onNodeWithText("Trash 0, keep 3").performClick()
        }

        assertEquals(listOf(Haptic.KEEP.type), given)
    }

    @Test
    fun `excluding a folder is a lighter confirm`() {
        val given = haptics(page, emptySet()) {
            tile("img2.jpg").performTouchInput { longClick() }
            compose.onNodeWithContentDescription("More options").performClick()
            compose.onNodeWithText("Never suggest this folder or its subfolders").performClick()
        }

        // The long press that opens the image is the platform's own.
        assertEquals(listOf(HapticFeedbackType.LongPress, Haptic.KEEP.type), given)
    }

    @Test
    fun `tapping the switch in full size gives tick feedback`() {
        val given = haptics(page, setOf(images[0].path)) {
            tile("img1.jpg").performTouchInput { longClick() }
            keepChoice().performClick()
        }

        assertEquals(listOf(HapticFeedbackType.LongPress, Haptic.TICK.type), given)
    }

    /** A tile is found by what a screen reader says of it, which starts with the file name when nothing tells why it is here. */
    private fun tile(name: String) = compose.onAllNodesWithContentDescription(name, substring = true)[0]

    private fun trashChoice() = compose.onNodeWithText("Trash")

    private fun keepChoice() = compose.onNodeWithText("Keep")

    private fun customActions(tile: SemanticsNodeInteraction) = tile.fetchSemanticsNode().config[SemanticsActions.CustomActions]

    private fun perform(tile: SemanticsNodeInteraction, label: String) {
        val action = customActions(tile).first { it.label == label }
        compose.runOnUiThread { action.action() }
        compose.waitForIdle()
    }

    private fun togglingScreen(page: List<ReviewGroup>, marked: Set<String>) = compose.setContent {
        var now by remember { mutableStateOf(marked) }
        CategoryScreen(page, 3, now, false, { image -> now = if (image.path in now) now - image.path else now + image.path }, { _, _ -> }, {})
    }

    @Test
    fun `a tile says the strongest reason and how the image is marked`() {
        val dark = Signal("exposure", 1, Category.BAD_EXPOSURE, 1f, mapOf("case" to "dark"))
        val blurry = Signal("blur", 1, Category.BLURRY, 0.9f)
        val reasoned = ReviewItem(images[0], suggestTrash = true, isCandidate = true, reasons = listOf(dark, blurry))
        val best = ReviewItem(images[1], suggestTrash = false, isCandidate = false, isBest = true, reasons = listOf(Signal("exact", 1, Category.EXACT_DUPLICATE, 1f, mapOf(ROLE_KEY to Role.BEST.value))))
        val group = ReviewGroup("g", listOf(reasoned, best, ReviewItem(images[2], suggestTrash = true, isCandidate = true)))
        var grouped by mutableStateOf(false)
        compose.setContent { CategoryScreen(listOf(group), 3, setOf(images[0].path), grouped, {}, { _, _ -> }, {}) }

        compose.onNodeWithContentDescription("Too dark. 1.0 MB. Marked for the trash").assertExists()
        compose.onNodeWithContentDescription("img3.jpg. 1.0 MB. Kept").assertExists()

        // A copy is told apart from the others of its group instead.
        grouped = true
        compose.onNodeWithContentDescription("Copy 1 of 2, 1.0 MB. Marked for the trash").assertExists()
        compose.onNodeWithContentDescription("Best copy, 1.0 MB. Kept").assertExists()
    }

    @Test
    fun `a marked tile offers keep and open full size, a kept one offers mark for the trash`() {
        togglingScreen(page, setOf(images[0].path))

        assertEquals(listOf("Keep", "Open full size"), customActions(tile("img1.jpg")).map { it.label })
        assertEquals(listOf("Mark for the trash", "Open full size"), customActions(tile("img2.jpg")).map { it.label })
        // The tap and the long press say what they do, not the state.
        assertEquals("Keep", tile("img1.jpg").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        assertEquals("Open full size", tile("img1.jpg").fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
    }

    @Test
    fun `the keep and mark actions change the mark as a tap does`() {
        togglingScreen(page, setOf(images[0].path))

        perform(tile("img1.jpg"), "Keep")
        compose.onNodeWithContentDescription("img1.jpg. 1.0 MB. Kept").assertExists()
        perform(tile("img1.jpg"), "Mark for the trash")
        compose.onNodeWithContentDescription("img1.jpg. 1.0 MB. Marked for the trash").assertExists()
        compose.onNodeWithText("Trash 1, keep 2").assertExists()
    }

    @Test
    fun `the open full size action opens the image`() {
        compose.setContent { CategoryScreen(page, 3, emptySet(), false, {}, { _, _ -> }, {}) }

        perform(tile("img2.jpg"), "Open full size")

        compose.onNodeWithText("Album2").assertExists()
    }

    @Test
    fun `the keep action gives the tick of a tap`() {
        val given = haptics(page, images.map { it.path }.toSet()) { perform(tile("img1.jpg"), "Keep") }

        assertEquals(listOf(Haptic.TICK.type), given)
    }

    @Test
    fun `panning and zooming out on a crop-aligned best pane stays in the best pane's coordinates`() {
        val cropped = PhotoGeometry(aspect = 1f, copyAspect = .8f, box = CropBox(.2f, 0f, .8f, 1f))
        val position = mutableStateOf(PhotoPosition())
        compose.setContent {
            ZoomableImage("/sdcard/best.jpg", {}, position, cropped)
        }

        // Panning best (shown at 1.25x while copy is 1.0x) into the cropped-off left margin must not snap back on finger lift.
        compose.onNodeWithContentDescription("best.jpg").performTouchInput { swipeRight(startX = centerX - 40f, endX = centerX + 40f) }
        assertTrue(position.value.centerU < .5f)

        // Pinching out to fit on best must snap best to 1x rather than resetting to 1.25x.
        compose.onNodeWithContentDescription("best.jpg").performTouchInput {
            pinch(center - Offset(100f, 0f), center - Offset(50f, 0f), center + Offset(100f, 0f), center + Offset(50f, 0f))
        }
        val bounds = compose.onNodeWithContentDescription("best.jpg").fetchSemanticsNode().boundsInRoot
        val viewport = bounds.width / bounds.height
        val bestView = cropped.box.map(position.value, cropped.widthRatio(viewport)).visible(cropped.aspect, viewport)
        assertEquals(1f, bestView.scale, .001f)
    }

    @Test
    fun `pinching out to fit on a letterboxed best pane snaps to 1x`() {
        val letterboxed = PhotoGeometry(aspect = 1f, copyAspect = 1f, box = CropBox(-.25f, -.25f, 1.5f, 1.5f))
        val position = mutableStateOf(PhotoPosition(.5f, .5f, 1.8f)) // 1.2x on best
        compose.setContent {
            ZoomableImage("/sdcard/best.jpg", {}, position, letterboxed)
        }

        // Scale best by 100.5 / 120 -> 1.005x (below FIT_SNAP), while copy scale stays ~1.5075x.
        compose.onNodeWithContentDescription("best.jpg").performTouchInput {
            pinch(center - Offset(120f, 0f), center - Offset(100.5f, 0f), center + Offset(120f, 0f), center + Offset(100.5f, 0f))
        }
        val bounds = compose.onNodeWithContentDescription("best.jpg").fetchSemanticsNode().boundsInRoot
        val viewport = bounds.width / bounds.height
        val bestView = letterboxed.box.map(position.value, letterboxed.widthRatio(viewport)).visible(letterboxed.aspect, viewport)
        assertEquals(1f, bestView.scale, .001f)
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main)
}
