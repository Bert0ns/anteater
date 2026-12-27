package io.github.bert0ns.anteater.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelectable
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.JpegInfo
import io.github.bert0ns.anteater.compress.JpegStatus
import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import io.github.bert0ns.anteater.review.ReviewOrder
import io.github.bert0ns.anteater.review.VideoItem
import io.github.bert0ns.anteater.trash.Freed
import io.github.bert0ns.anteater.trash.FreedKind
import io.github.bert0ns.anteater.trash.TrashedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Touch targets and large font scale (docs/design.md §8). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp") // a phone's width, so the font scale has something to break
class AccessibilityTest {
    @get:Rule
    val compose = createComposeRule()

    private val images = (1..3).map { MediaRef("/sdcard/DCIM/img$it.jpg", 1_000_000, 0) }
    private val page = images.map { ReviewGroup(it.path, listOf(ReviewItem(it, suggestTrash = true, isCandidate = true))) }
    private val marked = images.map { it.path }.toSet()

    /**
     * Every control that takes a tap or a drag is at least 48 dp wide and high, with the space a
     * finger gets around it. A control cut by the edge of the screen is measured once scrolled in.
     * A slider is only checked for width: Material makes its handle 44 dp high.
     */
    private fun assertTouchTargets(screen: String) {
        val minimum = with(compose.density) { 48.dp.toPx() } - 1f // layout rounds to whole pixels
        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().last().boundsInRoot // a dialog is the last root
        val controls = compose.onAllNodes(hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNodes()
            .filter { it.touchBoundsInRoot.top > root.top && it.touchBoundsInRoot.bottom < root.bottom }
        assertTrue("$screen has no control", controls.isNotEmpty())
        for (control in controls) {
            val bounds = control.touchBoundsInRoot
            val slider = SemanticsActions.SetProgress in control.config
            assertTrue(
                "$screen: ${control.config.getOrNull(SemanticsProperties.Text)} ${control.config.getOrNull(SemanticsProperties.ContentDescription)} is ${bounds.width} x ${bounds.height} px, under 48 dp",
                bounds.width >= minimum && (slider || bounds.height >= minimum),
            )
        }
    }

    @Test
    fun `the home screen has targets of 48 dp`() {
        val state = ReviewState(
            cleanLoaded = true,
            categories = listOf(CategorySummary(Category.BLURRY, 3, bytes = 3_000_000), CategorySummary(Category.DOCUMENT, 0)),
            freeableBytes = 3_000_000,
        )
        compose.setContent {
            AnteaterTheme {
                CleanScreen(state, null, null, false, emptyList(), null, false, {}, { _, _ -> }, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {})
            }
        }

        assertTouchTargets("home")
    }

    @Test
    fun `the category screen has targets of 48 dp`() {
        compose.setContent { CategoryScreen(page, 3, marked, false, {}, { _, _ -> }, {}) }

        assertTouchTargets("category")
    }

    @Test
    fun `the full size view has targets of 48 dp`() {
        compose.setContent { CategoryScreen(page, 3, marked, false, {}, { _, _ -> }, {}) }
        compose.onAllNodesWithContentDescription("img1.jpg", substring = true)[0].performTouchInput { longClick() }

        compose.onNodeWithText("Keep").assertExists()
        assertTouchTargets("full size")
    }

    @Test
    fun `the date menu has a target of 48 dp`() {
        compose.setContent { Box(Modifier.padding(16.dp)) { ReviewOrderMenu(ReviewOrder.OFF, ReviewOrder.entries) {} } }

        assertTouchTargets("date menu")
    }

    private val settings = ReviewState(
        excludedFolders = listOf("/sdcard/Download"),
        hiddenFolders = listOf(HiddenFolderSummary("whatsapp_databases", 15, 620_000_000L), HiddenFolderSummary("dot_folders", 58, 1_400_000L)),
        embeddingCount = 3,
    )

    @Test
    fun `the settings list has targets of 48 dp`() {
        compose.setContent { AnteaterTheme { SettingsList(settings, null, SettingsActions()) } }

        assertTouchTargets("settings")
        for (item in listOf("Hidden app folders", "Scan status", "Space freed", "Haptic feedback", "About")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(item))
            assertTouchTargets("settings, at $item")
        }
    }

    @Test
    fun `the pages of Settings have targets of 48 dp`() {
        var page by mutableIntStateOf(0)
        val pages = listOf<Pair<String, @Composable () -> Unit>>(
            "excluded folders" to { ExcludedFoldersPage(settings.excludedFolders, {}) },
            "hidden folders" to { HiddenFoldersPage(settings, { _, _ -> }) },
            "daily scan" to { DailyScanPage(DailyScan(LocalTime.of(3, 0), charging = true), true, false, SettingsActions()) },
            "time in the trash" to { RetentionPage(30, null, SettingsActions()) },
            "Anteater's data" to { AppDataPage(3, null, scanning = false, onDelete = {}) },
            "language" to { LanguagePage() },
            "haptics" to { HapticsPage(true, {}) },
            "about" to { AboutPage({}) },
        )
        // Off the very edge, where a control is taken for one cut by the screen.
        compose.setContent { AnteaterTheme { Box(Modifier.padding(16.dp)) { pages[page].second() } } }

        for ((index, entry) in pages.withIndex()) {
            page = index
            compose.waitForIdle()
            assertTouchTargets(entry.first)
        }
    }

    private val freed = listOf(Freed(LocalDate.of(2026, 12, 1), FreedKind.DELETED_PHOTOS, 40_000_000))

    @Test
    fun `the space freed screen has targets of 48 dp`() {
        compose.setContent { SpaceFreedScreen(freed, today = LocalDate.of(2026, 12, 4)) }

        assertTouchTargets("space freed")
    }

    @Test
    fun `the space freed screen still works at twice the font size, in Italian`() {
        RuntimeEnvironment.setQualifiers("+it")
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { SpaceFreedScreen(freed, today = LocalDate.of(2026, 12, 4)) }

        for (period in listOf("7 giorni", "30 giorni", "Da sempre")) {
            compose.onAllNodesWithText(period)[0].assertExists()
        }
        compose.onNode(hasText("30 giorni")).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("negli ultimi 30 giorni", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Video compressi").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the thresholds screen has targets of 48 dp`() {
        compose.setContent { ThresholdsScreen(THRESHOLDS, emptyMap(), emptyMap(), { _, _ -> }, {}) }

        assertTouchTargets("thresholds")
    }

    @Test
    fun `the diagnostic report can be shared at twice the font size, in Italian`() {
        RuntimeEnvironment.setQualifiers("+it")
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { DiagnosticsScreen("Anteater diagnostic report\n".repeat(40)) }

        compose.onNodeWithText("Condividi").assertIsDisplayed()
        assertTouchTargets("diagnostic report")
    }

    @Test
    fun `the licenses screen has targets of 48 dp`() {
        compose.setContent { LicensesScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("PE-Core-T16").fetchSemanticsNodes().isNotEmpty() }

        assertTouchTargets("licenses")
    }

    @Test
    fun `the trash has targets of 48 dp`() {
        val at = Instant.now() - Duration.ofDays(3)
        val trashed = listOf(TrashedImage(images[0], at, File("/sdcard/.anteater-trash/x/img1.jpg"), at + Duration.ofDays(30)))
        compose.setContent { AnteaterTheme { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}, openFold = false) } }

        assertTouchTargets("trash")
    }

    @Test
    fun `the category screen still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var applied = 0
        compose.setContent { CategoryScreen(page, 3, marked, false, {}, { _, _ -> applied++ }, {}) }

        // Both buttons stay on the screen, side by side, and nothing is hidden.
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Skip").assertIsDisplayed()
        val trash = compose.onNodeWithText("Trash 3, keep 0").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val skip = compose.onNodeWithText("Skip").fetchSemanticsNode().boundsInRoot
        assertTrue("$skip right of $trash", skip.left >= trash.right)
        assertTrue("$skip inside the screen", skip.right <= screen.right)
        // The hint and the images are there, and the trash button still works.
        compose.onNodeWithText("Those with the bin go to the trash", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("img1.jpg", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Trash 3, keep 0").performClick()
        assertEquals(1, applied)
    }

    @Test
    fun `the home screen still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var opened: Category? = null
        val state = ReviewState(
            cleanLoaded = true,
            categories = listOf(CategorySummary(Category.BLURRY, 3, bytes = 3_000_000)),
            freeableBytes = 3_000_000,
        )
        compose.setContent {
            AnteaterTheme {
                CleanScreen(state, null, null, false, emptyList(), null, false, {}, { cat, _ -> opened = cat }, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}, {}, {})
            }
        }

        compose.onNodeWithText("Blurry").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(Category.BLURRY, opened)
    }

    @Test
    fun `settings still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var opened: Screen? = null
        compose.setContent { AnteaterTheme { SettingsList(settings, null, SettingsActions(onOpen = { opened = it })) } }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Detection thresholds"))
        compose.onNodeWithText("Detection thresholds").assertIsDisplayed().performClick()
        assertEquals(Screen.Thresholds, opened)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Anteater's data"))
        compose.onNodeWithText("Anteater's data").assertIsDisplayed().performClick()
        assertEquals(Screen.AppData, opened)
    }

    @Test
    fun `the daily scan page still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var videos = true
        compose.setContent { AnteaterTheme { DailyScanPage(null, true, videos, SettingsActions(onVideosAtNight = { videos = it })) } }

        compose.onNodeWithText("Videos").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(false, videos)
    }

    @Test
    fun `the thresholds screen still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var reset = 0
        compose.setContent { ThresholdsScreen(THRESHOLDS, emptyMap(), emptyMap(), { _, _ -> }, { reset++ }) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Reset to defaults"))
        compose.onNodeWithText("Reset to defaults").assertIsDisplayed().performClick()
        assertEquals(1, reset)
    }

    @Test
    fun `the licenses screen still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { LicensesScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("YuNet").fetchSemanticsNodes().isNotEmpty() }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("YuNet"))
        compose.onNodeWithText("YuNet").assertIsDisplayed().performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Permission is hereby granted", substring = true))
        compose.onNodeWithText("Permission is hereby granted", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the trash still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        val at = Instant.now() - Duration.ofDays(3)
        val day = at.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val trashed = listOf(TrashedImage(images[0], at, File("/sdcard/.anteater-trash/x/img1.jpg"), at + Duration.ofDays(30)))
        var restored = 0
        compose.setContent {
            AnteaterTheme {
                TrashScreen(trashed, trashed.map { it.file.path }.toSet(), {}, { _, _ -> }, { restored++ }, {}, openDay = day, openFold = false)
            }
        }

        // Both buttons stay on the screen, and nothing is hidden.
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Restore 1").assertIsDisplayed()
        val delete = compose.onNodeWithText("Delete 1").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("$delete inside the screen", delete.right <= screen.right)
        compose.onNodeWithContentDescription("img1.jpg", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Restore 1").performClick()
        assertEquals(1, restored)
        compose.onNodeWithText("Delete 1").performClick()
        compose.onNodeWithText("Delete 1 image for good?").assertIsDisplayed()
    }

    @Test
    fun `the tabs of Clean scroll into reach at twice the font size, each label on one line and with targets of 48 dp`() {
        RuntimeEnvironment.setFontScale(2f)
        val tabs = listOf(
            SizeTab("Photos", "2.8 GB"),
            SizeTab("Videos", "to scan"),
            SizeTab("Audio", "30 MB"),
            SizeTab("Files", "212 MB"),
        )
        compose.setContent { AnteaterTheme { Box(Modifier.padding(16.dp)) { SizeTabs(tabs, 0, {}) } } }

        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        for (tab in listOf("Photos", "Videos", "Audio", "Files")) {
            val node = compose.onNodeWithText(tab).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
            val bounds = node.boundsInRoot
            assertTrue("$tab inside the screen: $bounds", bounds.left >= screen.left && bounds.right <= screen.right)
            assertEquals("$tab is not cut", node.size.width.toFloat(), bounds.width, 1f)
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(tab, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals("$tab is on one line", 1, layouts.single().lineCount)
        }
        assertTouchTargets("the tabs of Clean, at twice the font size")
    }

    @Test
    fun `the audio of Storage still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        val song = MediaRef("/sdcard/Music/a rather long name of a song.mp3", 5_000_000, 0, MediaType.AUDIO)
        val page = StorageHarness(listOf(storageFile(song.path, song.size, MediaType.AUDIO, source = AudioSource.OTHER)), StorageTab.AUDIO)
        page.model.toggle(song.path)
        compose.setContent { page.Page() }

        compose.onNodeWithText("Keep 1").assertIsDisplayed()
        compose.onNodeWithContentDescription("a rather long name", substring = true).assertIsDisplayed()
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val keep = compose.onNodeWithText("Keep 1").fetchSemanticsNode().boundsInRoot
        assertTrue("$keep inside the screen", keep.right <= screen.right && keep.bottom <= screen.bottom)
        assertTouchTargets("the audio of Storage, at twice the font size")
        compose.onNodeWithText("Keep 1").performClick()
        assertEquals(true, page.applied != null && page.trashed == false)
    }

    @Test
    fun `the tabs of the trash scroll into reach at twice the font size, whole and with targets of 48 dp`() {
        RuntimeEnvironment.setFontScale(2f)
        val at = Instant.now() - Duration.ofDays(3)
        val day = at.atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val trashed = listOf(
            TrashedImage(images[0], at, File("/sdcard/.anteater-trash/x/img1.jpg"), at + Duration.ofDays(30)),
            TrashedImage(MediaRef("/sdcard/DCIM/v.mp4", 1000, 0, MediaType.VIDEO), at, File("/sdcard/.anteater-trash/x/v.mp4"), at + Duration.ofDays(30)),
            TrashedImage(MediaRef("/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers/s.webp", 100, 0), at, File("/sdcard/.anteater-trash/x/s.webp"), at + Duration.ofDays(30)),
            TrashedImage(MediaRef("/sdcard/Music/a.mp3", 1000, 0, MediaType.AUDIO), at, File("/sdcard/.anteater-trash/x/a.mp3"), at + Duration.ofDays(30)),
            TrashedImage(MediaRef("/sdcard/Download/f.pdf", 1000, 0, MediaType.FILE), at, File("/sdcard/.anteater-trash/x/f.pdf"), at + Duration.ofDays(30)),
        )
        compose.setContent {
            AnteaterTheme {
                var tab by remember { mutableStateOf(TrashDayTab.ALL) }
                TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}, openDay = day, activeTab = tab, onSelectTab = { tab = it }, openFold = false)
            }
        }

        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        for (label in listOf("All, 5", "Photos, 1", "Videos, 1", "Stickers, 1", "Audio, 1", "Files, 1")) {
            val node = compose.onNodeWithContentDescription(label).performScrollTo().assertIsDisplayed().fetchSemanticsNode()
            val bounds = node.boundsInRoot
            assertTrue("$label inside the screen: $bounds", bounds.left >= screen.left && bounds.right <= screen.right)
            assertEquals("$label is not cut", node.size.width.toFloat(), bounds.width, 1f)
        }
        assertTouchTargets("trash tabs, at twice the font size")
        compose.onNodeWithContentDescription("Stickers, 1").performClick()
        compose.onNodeWithContentDescription("s.webp", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a video's full size view with a screen reader keeps its speed buttons at 48 dp, and they work, at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        val players = Players()
        val video = VideoItem(MediaRef("/sdcard/Movies/one.mp4", 1_000_000, 0, MediaType.VIDEO), 61_000, false, false)
        val page = StorageHarness(listOf(video.stored()), StorageTab.VIDEOS)
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { page.Page() } }
        compose.onNodeWithTag("one.mp4").performTouchInput { longClick() }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Faster").assertIsDisplayed()
        assertTouchTargets("video full size, screen reader")
        compose.onNodeWithContentDescription("Faster").performClick()
        compose.onNodeWithText("Speed 1.25x").assertIsDisplayed()
        assertEquals(1.25f, players.made.last().playbackSpeed, 0f)
    }

    private val photo = CompressibleImage("/sdcard/DCIM/img1.jpg", 6_200_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, quality = 92))

    @Test
    fun `the compare page and the queue have targets of 48 dp, and each compared photo is one stop`() {
        val state = CompressState(loaded = true, photos = listOf(photo, photo.copy(path = "/sdcard/DCIM/img3.jpg", size = 5_000_000)), selected = setOf(photo.path, "/sdcard/DCIM/img3.jpg"))
        val samples = state.comparedPhotos.map { Sample(it, SampleResult.Ready(File("/none.jpg"))) }
        var queue by mutableStateOf(false)
        compose.setContent {
            if (queue) {
                CompressionsContent(listOf(Batch(1, MediaType.IMAGE, BatchState.Paused(1, 3, 1_000))), state, null, BatchActions(), {}, {})
            } else {
                CompareContent(state.copy(summary = Summary(CompressionLevel.BALANCED, samples)), busy = false, CompareActions())
            }
        }

        compose.onNodeWithContentDescription("Photo 2 of 2", substring = true).assertIsSelectable()
        compose.onNodeWithContentDescription("Close").assertExists()
        assertTouchTargets("compare")

        queue = true
        compose.onNodeWithText("Compressions").assertExists()
        assertTouchTargets("the queue")
    }

    @Test
    fun `a running batch and its result have targets of 48 dp`() {
        var batch by mutableStateOf<BatchState>(BatchState.Running(1, 4, 1_000))
        compose.setContent { CompressionsContent(listOf(Batch(1, MediaType.IMAGE, batch)), CompressState(loaded = true), null, BatchActions(), {}, {}) }
        assertTouchTargets("compress progress")

        batch = BatchState.Paused(1, 3, 1_000)
        compose.waitForIdle()
        assertTouchTargets("compression paused")
    }

    @Test
    fun `the compare page still works at twice the font size`() {
        RuntimeEnvironment.setFontScale(2f)
        var confirmed = 0
        val state = CompressState(loaded = true, photos = listOf(photo), selected = setOf(photo.path))
        val summary = Summary(CompressionLevel.BALANCED, listOf(Sample(photo, SampleResult.Ready(File("/none.jpg")))))
        compose.setContent { AnteaterTheme { CompareContent(state.copy(summary = summary), busy = false, CompareActions(onConfirm = { confirmed++ })) } }

        // The button is pinned below the page, so it needs no scroll.
        compose.onNode(hasText("Compress 1 photo") and hasClickAction()).assertIsDisplayed().performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun `PhotoLabel keeps both lines by default and stays single-line when maxLines is 1`() {
        RuntimeEnvironment.setFontScale(1.5f)
        compose.setContent {
            AnteaterTheme {
                Column(Modifier.width(76.dp)) {
                    PhotoLabel("12 MP\n4.1 MB")
                    PhotoLabel("Compressa", maxLines = 1)
                }
            }
        }

        val multi = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("12 MP\n4.1 MB").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(multi) }
        assertEquals(2, multi.single().lineCount)

        val single = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Compressa").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(single) }
        assertEquals(1, single.single().lineCount)
    }

    @Test
    fun `type tabs expose collection info for TalkBack`() {
        val tabs = listOf(
            SizeTab("Photos", "2.8 GB"),
            SizeTab("Videos", "61 GB"),
            SizeTab("Audio", "30 MB"),
            SizeTab("Files", "212 MB"),
        )
        compose.setContent { AnteaterTheme { SizeTabs(tabs, 1, {}) } }

        val group = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)).fetchSemanticsNodes().single()
        val info = group.config[SemanticsProperties.CollectionInfo]
        assertEquals(1, info.rowCount)
        assertEquals(4, info.columnCount)
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionItemInfo)).fetchSemanticsNodes()
        assertEquals(4, nodes.size)
        assertEquals(listOf(0, 1, 2, 3), nodes.map { it.config[SemanticsProperties.CollectionItemInfo].columnIndex })
    }

    @Test
    fun `full size viewer exposes MarkChoice collection info and Show the best live region on toggle`() {
        val best = ReviewItem(images[0], suggestTrash = false, isCandidate = false, isBest = true)
        val copy = ReviewItem(images[1], suggestTrash = true, isCandidate = true)
        val groups = listOf(ReviewGroup("g1", listOf(best, copy)))
        compose.setContent {
            AnteaterTheme {
                ReviewViewer(groups, copy.image, setOf(copy.image.path), {}, LoopPlayers(), {}, { _, _ -> }, {})
            }
        }

        val collections = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)).fetchSemanticsNodes()
        assertTrue(collections.any { it.config[SemanticsProperties.CollectionInfo].let { info -> info.rowCount == 1 && info.columnCount == 2 } })
        assertEquals(0, compose.onNodeWithText("Keep").fetchSemanticsNode().config[SemanticsProperties.CollectionItemInfo].columnIndex)
        assertEquals(1, compose.onNodeWithText("Trash").fetchSemanticsNode().config[SemanticsProperties.CollectionItemInfo].columnIndex)

        val showBest = compose.onNodeWithText("Show the best")
        assertEquals(null, showBest.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        showBest.performClick()
        val showingBest = compose.onNodeWithText("You are seeing the best").assertIsDisplayed()
        assertTrue(showingBest.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion) != null)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w750dp-h840dp-night")
    fun `the open Fold bottom bar keeps all destinations and actions inside the screen at twice the font size`() {
        RuntimeEnvironment.setQualifiers("+it")
        RuntimeEnvironment.setFontScale(2f)
        val actions = listOf(
            PageAction("Cestina 45, tieni 3") {},
            PageAction("Salta", ActionStyle.OTHER) {},
        )
        compose.setContent {
            AnteaterTheme {
                val destinations = Destination.entries.mapIndexed { index, destination ->
                    FoldDestination(destination.label(), destination.icon, index == 0) {}
                }
                FoldBottomBar(destinations, actions)
            }
        }

        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val destBounds = listOf("Pulisci", "Spazio", "Cestino", "Opzioni").map { label ->
            val bounds = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$label inside screen: $bounds", bounds.left >= screen.left && bounds.right <= screen.right)
            bounds
        }
        for (i in 0 until destBounds.lastIndex) {
            assertTrue("destinations do not overlap: ${destBounds[i]} vs ${destBounds[i + 1]}", destBounds[i].right <= destBounds[i + 1].left)
        }
        val actionBounds = listOf("Cestina 45, tieni 3", "Salta").map { text ->
            val bounds = compose.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$text inside screen: $bounds", bounds.left >= destBounds.last().right && bounds.right <= screen.right)
            bounds
        }
        assertTrue("actions do not overlap: ${actionBounds[0]} vs ${actionBounds[1]}", actionBounds[0].right <= actionBounds[1].left)
        assertTouchTargets("open Fold bottom bar at 2x")
    }
}
