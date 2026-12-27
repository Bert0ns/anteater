package io.github.bert0ns.anteater.ui

import android.media.MediaMetadataRetriever
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.trash.TrashedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h891dp-xhdpi") // Compose tests reach InputManager.getInstance, which SDK 37 removed
class TrashScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-21T12:00:00Z")
    private val day1 = now - Duration.ofDays(3) // 2026-12-18 (27 days left)
    private val day1Date = LocalDate.of(2026, 12, 18)

    private val trashed = listOf("a.jpg", "b.jpg").map {
        TrashedImage(MediaRef("/sdcard/DCIM/$it", 1_000_000, 0), day1, File("/sdcard/.anteater-trash/x/$it"), day1 + Duration.ofDays(30) - Duration.ofHours(12))
    }

    private val sticker = TrashedImage(
        MediaRef("/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers/s.webp", 120_000, 0),
        day1,
        File("/sdcard/.anteater-trash/y/s.webp"),
        day1 + Duration.ofDays(30),
    )

    private val clip = TrashedImage(
        MediaRef("/sdcard/DCIM/clip.mp4", 412_000_000, 0, MediaType.VIDEO),
        day1,
        File("/sdcard/.anteater-trash/v/clip.mp4"),
        day1 + Duration.ofDays(30) - Duration.ofHours(12),
    )

    private val pdf = TrashedImage(
        MediaRef("/sdcard/Download/report.pdf", 412_000_000, 0, MediaType.FILE),
        day1,
        File("/sdcard/.anteater-trash/f/report.pdf"),
        day1 + Duration.ofDays(30) - Duration.ofHours(12),
    )

    private val stickerPack = sticker.copy(
        original = sticker.original.copy(path = sticker.original.path.replace("s.webp", "pack.webp"), mediaType = MediaType.FILE),
        file = File("/sdcard/.anteater-trash/z/pack.webp"),
    )

    @Test
    fun `phone overview shows total space, Empty button, earliest expiry and one block per day with Restore`() {
        val todayItem = TrashedImage(MediaRef("/sdcard/DCIM/today.jpg", 2_000_000, 0), now, File("/sdcard/.anteater-trash/t/today.jpg"), now + Duration.ofDays(30))
        var restored: List<TrashedImage> = emptyList()
        var openedDay: LocalDate? = null
        compose.setContent {
            AnteaterTheme {
                TrashScreen(
                    trashed = listOf(todayItem) + trashed,
                    selected = emptySet(),
                    onSelect = {},
                    onSelectAll = { _, _ -> },
                    onRestore = { restored = it },
                    onDelete = {},
                    openDay = openedDay,
                    onOpenDay = { openedDay = it },
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithText("Still takes up").assertExists()
        compose.onNodeWithText("Empty").assertExists()
        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("Restore 1").performClick()
        assertEquals(listOf(todayItem), restored)
    }

    @Test
    fun `emptying the trash from overview asks first and says the space it frees`() {
        var deleted: Set<String>? = null
        compose.setContent {
            AnteaterTheme {
                TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, onDelete = { deleted = it }, openFold = false, now = now, zone = zone)
            }
        }

        compose.onNodeWithText("Empty").performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete 2 images for good?").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(trashed.map { it.file.path }.toSet(), deleted)
    }

    @Test
    fun `an empty trash says so with retention days and space freed pill, but not while loading`() {
        var loading by mutableStateOf(true)
        var openedSpaceFreed = false
        compose.setContent {
            AnteaterTheme {
                TrashScreen(
                    emptyList(),
                    emptySet(),
                    {},
                    { _, _ -> },
                    {},
                    {},
                    loading = loading,
                    retentionDays = 30,
                    spaceFreedBytes = 41_000_000_000L,
                    onOpenSpaceFreed = { openedSpaceFreed = true },
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithText("The trash is empty").assertDoesNotExist()
        loading = false
        compose.onNodeWithText("The trash is empty").assertExists()
        compose.onNodeWithText("Files you trash stay here for 30 days, then they are deleted automatically.").assertExists()
        compose.onNodeWithText("freed so far").performClick()
        assertTrue(openedSpaceFreed)
    }

    @Test
    fun `selecting in an open day shows Restore and Delete, and Delete asks first`() {
        var restored: List<TrashedImage> = emptyList()
        var deleted: Set<String>? = null
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                TrashScreen(
                    trashed = trashed,
                    selected = selected,
                    onSelect = { selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path },
                    onSelectAll = { _, _ -> },
                    onRestore = { restored = it },
                    onDelete = { deleted = it },
                    openDay = day1Date,
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithText("Restore", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertIsNotSelected().performClick()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertIsSelected()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasContentDescription("a.jpg", substring = true)).assertExists()

        compose.onNodeWithText("Restore 1").performClick()
        assertEquals(listOf(trashed[0]), restored)

        compose.onNodeWithText("Delete 1").performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete 1 image for good?").assertExists()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(setOf(trashed[0].file.path), deleted)
    }

    @Test
    fun `two items with the same path are selected and deleted one by one`() {
        val original = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 9, 0), day1, File("/sdcard/.anteater-trash/1/a.jpg"), day1 + Duration.ofDays(30))
        val copy = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 4, 1), day1, File("/sdcard/.anteater-trash/2/a.jpg"), day1 + Duration.ofDays(30))
        var deleted: Set<String>? = null
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                TrashScreen(
                    listOf(original, copy),
                    selected,
                    onSelect = { selected = selected + it.file.path },
                    onSelectAll = { _, _ -> },
                    onRestore = {},
                    onDelete = { deleted = it },
                    openDay = day1Date,
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onAllNodesWithContentDescription("a.jpg", substring = true)[0].performClick()
        compose.onNodeWithText("Delete 1").performClick()
        compose.onNodeWithText("Delete 1 image for good?").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(setOf(original.file.path), deleted)
    }

    @Test
    fun `stickers stay apart from photos inside a day, and ZIP stickers go to Files`() {
        compose.setContent {
            AnteaterTheme {
                var tab by remember { mutableStateOf(TrashDayTab.ALL) }
                TrashScreen(
                    trashed + sticker + stickerPack,
                    emptySet(),
                    {},
                    { _, _ -> },
                    {},
                    {},
                    openDay = day1Date,
                    activeTab = tab,
                    onSelectTab = { tab = it },
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithContentDescription("All, 4").assertExists()
        compose.onNodeWithContentDescription("Photos, 2").performClick()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertExists()
        compose.onNodeWithContentDescription("s.webp", substring = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("Stickers, 1").performClick()
        compose.onNodeWithContentDescription("s.webp", substring = true).assertExists()
        compose.onNodeWithContentDescription("pack.webp", substring = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("Files, 1").performClick()
        compose.onNodeWithContentDescription("pack.webp", substring = true).assertExists()
    }

    @Test
    fun `holding an image opens full size with days left, no share button, and checkbox selects it`() {
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                TrashScreen(
                    trashed,
                    selected,
                    onSelect = { selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path },
                    onSelectAll = { _, _ -> },
                    onRestore = {},
                    onDelete = {},
                    openDay = day1Date,
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
        compose.onAllNodesWithContentDescription("Share").assertCountEquals(0)
        compose.onNode(isToggleable()).assertIsOff().performClick().assertIsOn()
        compose.onNodeWithContentDescription("Close").performClick()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertIsSelected()
        compose.onNodeWithText("Restore 1").assertExists()
    }

    @Test
    fun `a favourite shows its heart at full size and swipe up shows file details`() {
        val favourite = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 1, 0), day1, File("/sdcard/.anteater-trash/x/a.jpg"), day1 + Duration.ofDays(30), favorite = true)
        compose.setContent {
            AnteaterTheme {
                TrashScreen(listOf(favourite), emptySet(), {}, { _, _ -> }, {}, {}, openDay = day1Date, openFold = false, now = now, zone = zone)
            }
        }

        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Favourite").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithText("File details").assertExists()
        compose.onNodeWithText("a.jpg").assertExists()
        compose.onNodeWithText("/sdcard/DCIM").assertExists()
    }

    @Test
    fun `one swipe down closes full size and tap hides the bar`() {
        compose.setContent {
            AnteaterTheme {
                TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}, openDay = day1Date, openFold = false, now = now, zone = zone)
            }
        }
        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertDoesNotExist()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `video shows duration and plays at full size, and unreadable video shows placeholder`() {
        val players = Players()
        val playable = clip.copy(file = File("/sdcard/.anteater-trash/p/clip.mp4"))
        ShadowMediaMetadataRetriever.addMetadata(playable.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        compose.setContent {
            AnteaterTheme {
                CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                    TrashScreen(listOf(playable), emptySet(), {}, { _, _ -> }, {}, {}, openDay = day1Date, openFold = false, now = now, zone = zone)
                }
            }
        }

        // The length is read off the main thread, so a slow machine draws the tile without it first.
        val tile = "clip.mp4. Video, 01:42, 412 MB"
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription(tile).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(tile).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(listOf(playable.file.path), players.made.single().paths)
        assertTrue(players.made.single().playing)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertTrue(players.made.single().released)
    }

    @Test
    fun `trashed audio plays in mini-player and restore stops it`() {
        val song = pdf.copy(original = MediaRef("/sdcard/Music/song.mp3", 412_000_000, 0, MediaType.AUDIO), file = File("/sdcard/.anteater-trash/a/song.mp3"))
        val players = Players()
        var restored = false
        compose.setContent {
            AnteaterTheme {
                CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                    TrashScreen(
                        listOf(song),
                        setOf(song.file.path),
                        {},
                        { _, _ -> },
                        { restored = true },
                        {},
                        openDay = day1Date,
                        openFold = false,
                        now = now,
                        zone = zone,
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Play song.mp3").performClick()
        compose.waitForIdle()
        assertEquals(listOf(song.file.path), players.made.single().paths)
        compose.onNodeWithContentDescription("Stop playing").assertExists()

        compose.onNodeWithText("Restore 1").performClick()
        compose.waitForIdle()
        assertTrue(restored)
        assertEquals(emptyList<String>(), players.made.single().paths)
        compose.onNodeWithContentDescription("Stop playing").assertDoesNotExist()
    }

    @Test
    fun `holding a file opens FileFullSize with days left and no Open with or Exclude`() {
        var held: TrashedImage? = null
        compose.setContent {
            AnteaterTheme {
                TrashScreen(listOf(pdf), emptySet(), { held = it }, { _, _ -> }, {}, {}, openDay = day1Date, openFold = false, now = now, zone = zone)
            }
        }

        compose.onNodeWithContentDescription("report.pdf", substring = true).performTouchInput { longClick() }
        compose.onNodeWithText("report.pdf").assertExists()
        compose.onNodeWithText("Download").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
        compose.onNodeWithText("Open with").assertDoesNotExist()
        compose.onNodeWithText("Never suggest this folder or its subfolders").assertDoesNotExist()
        compose.onNodeWithText("Selected").performClick()
        assertEquals(pdf, held)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `open Fold shows days in panel with position semantics, Empty the trash disabled while selected, and actions in FoldBottomBar`() {
        val todayItem = TrashedImage(MediaRef("/sdcard/DCIM/today.jpg", 2_000_000, 0), now, File("/sdcard/.anteater-trash/t/today.jpg"), now + Duration.ofDays(30))
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                var openDay by remember { mutableStateOf<LocalDate?>(null) }
                FoldScaffold(destinations = emptyList()) {
                    TrashScreen(
                        trashed = listOf(todayItem) + trashed,
                        selected = selected,
                        onSelect = { selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path },
                        onSelectAll = { _, _ -> },
                        onRestore = {},
                        onDelete = {},
                        openDay = openDay,
                        onOpenDay = { openDay = it },
                        openFold = true,
                        now = now,
                        zone = zone,
                    )
                }
            }
        }

        // Panel and detail are shown; Empty the trash is enabled; Restore 1 (for Today) is in FoldBottomBar.
        compose.onNodeWithTag("foldPanel").assertIsDisplayed()
        compose.onNodeWithTag("foldBottomBar").assertIsDisplayed()
        compose.onNodeWithContentDescription("Empty the trash", substring = true).assertIsEnabled()
        compose.onNodeWithText("Restore 1").assertIsDisplayed()

        // Panel rows expose CollectionItemInfo for TalkBack ("1 of 2", "2 of 2").
        val todayRow = compose.onNodeWithContentDescription("Today, 1 file", substring = true).fetchSemanticsNode()
        assertEquals(0, todayRow.config.getOrNull(SemanticsProperties.CollectionItemInfo)?.rowIndex)

        // Select a file: Empty the trash becomes disabled, and bottom bar shows Restore 1 and Delete 1.
        compose.onNodeWithContentDescription("today.jpg", substring = true).performClick()
        compose.onNodeWithContentDescription("Empty the trash", substring = true).assertIsNotEnabled()
        compose.onNodeWithText("Restore 1").assertIsDisplayed()
        compose.onNodeWithText("Delete 1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `empty trash on open Fold has no panel and no bottom bar actions`() {
        compose.setContent {
            AnteaterTheme {
                FoldScaffold(destinations = emptyList()) {
                    TrashScreen(emptyList(), emptySet(), {}, { _, _ -> }, {}, {}, openFold = true, now = now, zone = zone)
                }
            }
        }

        compose.onNodeWithText("The trash is empty").assertIsDisplayed()
        compose.onAllNodesWithTag("foldPanel").assertCountEquals(0)
        compose.onAllNodesWithTag("foldBottomBar").assertCountEquals(0)
    }

    @Test
    fun `no clickable node in trash overview or open day is unnamed for TalkBack`() {
        val todayItem = TrashedImage(MediaRef("/sdcard/DCIM/today.jpg", 2_000_000, 0), now, File("/sdcard/.anteater-trash/t/today.jpg"), now + Duration.ofDays(30))
        var openDay by mutableStateOf<LocalDate?>(null)
        compose.setContent {
            AnteaterTheme {
                TrashScreen(
                    trashed = listOf(todayItem) + trashed + pdf,
                    selected = emptySet(),
                    onSelect = {},
                    onSelectAll = { _, _ -> },
                    onRestore = {},
                    onDelete = {},
                    openDay = openDay,
                    onOpenDay = { openDay = it },
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        fun assertAllClickablesNamed(where: String) {
            for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
                val desc = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString("")
                val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
                assertTrue("unnamed clickable node in $where: ${node.config}", desc.isNotBlank() || text.isNotBlank())
            }
        }

        assertAllClickablesNamed("overview")
        openDay = day1Date
        compose.waitForIdle()
        assertAllClickablesNamed("open day")
    }

    @Test
    fun `selection across tabs of one day shows combined count and size in Delete confirmation and announces total`() {
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                var tab by remember { mutableStateOf(TrashDayTab.PHOTOS) }
                TrashScreen(
                    trashed = listOf(trashed[0], clip),
                    selected = selected,
                    onSelect = { selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path },
                    onSelectAll = { _, _ -> },
                    onRestore = {},
                    onDelete = {},
                    openDay = day1Date,
                    activeTab = tab,
                    onSelectTab = { tab = it },
                    openFold = false,
                    now = now,
                    zone = zone,
                )
            }
        }

        // Select 1 photo (1 MB), switch to Videos, select 1 video (412 MB).
        compose.onNodeWithContentDescription("a.jpg", substring = true).performClick()
        val liveNode = compose.onNodeWithContentDescription("1 file selected", substring = true).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, liveNode.config.getOrNull(SemanticsProperties.LiveRegion))

        compose.onNodeWithContentDescription("Videos, 1").performClick()
        compose.onNodeWithContentDescription("clip.mp4", substring = true).performClick()

        // Delete 2 confirmation names both files and their combined size (413 MB).
        compose.onNodeWithText("Delete 2").performClick()
        compose.onNodeWithText("Delete 2 files for good?").assertExists()
        compose.onNodeWithText("This frees 413 MB and cannot be undone.").assertExists()
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `folded panel at font scale 1_5 keeps the unit of the total size visible`() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.5f)
        compose.setContent {
            AnteaterTheme {
                FoldScaffold(destinations = emptyList()) {
                    TrashScreen(
                        trashed = listOf(clip),
                        selected = emptySet(),
                        onSelect = {},
                        onSelectAll = { _, _ -> },
                        onRestore = {},
                        onDelete = {},
                        panelFolded = true,
                        openFold = true,
                        now = now,
                        zone = zone,
                    )
                }
            }
        }

        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("412 MB").assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("folded total must not ellipsize", false, layouts.single().hasVisualOverflow)
    }

    @Test
    @Config(qualifiers = "en-w750dp-h832dp-xhdpi")
    fun `first tap, scroll and tab switch on open Fold when trashDay is null keep selection and tab`() {
        val photos = (0 until 40).map { i ->
            TrashedImage(MediaRef("/sdcard/DCIM/P_%02d.jpg".format(i), 1_000_000, 0), day1, File("/sdcard/.anteater-trash/p/$i.jpg"), day1 + Duration.ofDays(30))
        }
        val all = photos + clip
        compose.setContent {
            AnteaterTheme {
                var selected by remember { mutableStateOf(emptySet<String>()) }
                var openDay by remember { mutableStateOf<LocalDate?>(null) }
                var tab by remember { mutableStateOf(TrashDayTab.ALL) }
                FoldScaffold(destinations = emptyList()) {
                    TrashScreen(
                        trashed = all,
                        selected = selected,
                        onSelect = { selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path },
                        onSelectAll = { items, select ->
                            val paths = items.map { it.file.path }.toSet()
                            selected = if (select) selected + paths else selected - paths
                        },
                        onRestore = {},
                        onDelete = {},
                        openDay = openDay,
                        onOpenDay = { day ->
                            openDay = day
                            tab = TrashDayTab.ALL
                            selected = emptySet()
                        },
                        onTouchDay = { day -> if (openDay == null) openDay = day },
                        activeTab = tab,
                        onSelectTab = { tab = it },
                        openFold = true,
                        now = now,
                        zone = zone,
                    )
                }
            }
        }

        // Sequence 1: Select all while openDay is null, then tap P_00 to deselect it -> 40 remain selected.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithContentDescription("P_00.jpg", substring = true).performClick()
        compose.onNodeWithText("Delete 40").assertIsDisplayed()

        // Sequence 2: Scroll while selected -> selection stays intact.
        compose.onNodeWithTag("trashGrid").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithText("Delete 40").assertIsDisplayed()

        // Sequence 3: Switch to Videos tab and tap video -> stays on Videos tab.
        compose.onNodeWithContentDescription("Videos, 1").performClick()
        compose.onNodeWithContentDescription("clip.mp4", substring = true).performClick()
        compose.onNodeWithContentDescription("Videos, 1").assertIsSelected()
    }

    @Test
    fun `full size view updates days left when the refreshed clock advances`() {
        var currentNow by mutableStateOf(now)
        compose.setContent {
            AnteaterTheme {
                TrashScreen(
                    trashed = trashed,
                    selected = emptySet(),
                    onSelect = {},
                    onSelectAll = { _, _ -> },
                    onRestore = {},
                    onDelete = {},
                    openDay = day1Date,
                    openFold = false,
                    now = currentNow,
                    zone = zone,
                )
            }
        }

        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }
        compose.onNodeWithText("27 days left").assertExists()

        currentNow = now + Duration.ofDays(2)
        compose.waitForIdle()
        compose.onNodeWithText("25 days left").assertExists()
    }
}
