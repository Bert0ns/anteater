package io.github.bert0ns.anteater.ui

import android.media.MediaMetadataRetriever
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class TrashScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val trashed = listOf("a.jpg", "b.jpg").map {
        val trashedAt = Instant.now() - Duration.ofDays(3)
        TrashedImage(MediaRef("/sdcard/DCIM/$it", 1, 0), trashedAt, File("/sdcard/.anteater-trash/x/$it"), trashedAt + Duration.ofDays(30) - Duration.ofHours(12))
    }

    @Test
    fun `an image is restored in two taps`() {
        var restored = emptySet<String>()
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(trashed, selected, onSelect = { selected = selected + it.file.path }, onSelectAll = { _, _ -> }, onRestore = { restored = selected }, onDelete = {})
        }

        compose.onNodeWithText("Restore", substring = true).assertDoesNotExist() // nothing to restore yet
        compose.onNodeWithContentDescription("a.jpg. 27 days left").performClick()
        compose.onNodeWithText("Restore 1").performClick()

        assertEquals(setOf("/sdcard/.anteater-trash/x/a.jpg"), restored)
    }

    @Test
    fun `an empty trash says so, but not while its list is still being read`() {
        var loading by mutableStateOf(true)
        compose.setContent { TrashScreen(emptyList(), emptySet(), {}, { _, _ -> }, {}, {}, loading = loading) }

        compose.onNodeWithText("The trash is empty.").assertDoesNotExist()
        loading = false
        compose.onNodeWithText("The trash is empty.").assertExists()
    }

    @Test
    fun `the hint says how to select and how to see an image full size`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Tap to select, hold to see full size.").assertExists()
    }

    @Test
    fun `with nothing selected emptying the trash is the only button, and a selection brings Restore and Delete`() {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(trashed, selected, onSelect = { selected = selected + it.file.path }, onSelectAll = { _, _ -> }, onRestore = {}, onDelete = {})
        }

        compose.onNodeWithText("Empty trash").assertExists()
        compose.onNodeWithText("Restore", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("a.jpg. 27 days left").performClick()

        compose.onNodeWithText("Empty trash").assertDoesNotExist()
        compose.onNodeWithText("Restore 1").assertExists()
        compose.onNodeWithText("Delete 1").assertExists()
    }

    @Test
    fun `the full size checkbox selects the image, as a tap on its tile does`() {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(trashed, selected, onSelect = {
                selected = if (it.file.path in selected) selected - it.file.path else selected + it.file.path
            }, onSelectAll = { _, _ -> }, onRestore = {}, onDelete = {})
        }

        compose.onNodeWithContentDescription("a.jpg. 27 days left").performTouchInput { longClick() }
        compose.onNode(isToggleable()).assertIsOff().performClick().assertIsOn()
        compose.onNodeWithContentDescription("Close").performClick()

        compose.onNodeWithContentDescription("a.jpg. 27 days left").assertIsSelected()
        compose.onNodeWithText("Restore 1").assertExists()
    }

    @Test
    fun `the full size view of a trashed image has no share button`() {
        compose.setContent { TrashScreen(trashed, emptySet(), onSelect = {}, onSelectAll = { _, _ -> }, onRestore = {}, onDelete = {}) }

        compose.onNodeWithContentDescription("a.jpg. 27 days left").performTouchInput { longClick() }

        compose.onNodeWithContentDescription("Close").assertExists()
        compose.onAllNodesWithContentDescription("Share").assertCountEquals(0)
    }

    @Test
    fun `a screen reader hears which images are selected`() {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(trashed, selected, onSelect = { selected = selected + it.file.path }, onSelectAll = { _, _ -> }, onRestore = {}, onDelete = {})
        }

        compose.onNodeWithContentDescription("a.jpg. 27 days left").assertIsNotSelected()
        compose.onNodeWithContentDescription("a.jpg. 27 days left").performClick()
        compose.onNodeWithContentDescription("a.jpg. 27 days left").assertIsSelected()
        compose.onNodeWithContentDescription("b.jpg. 27 days left").assertIsNotSelected()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasContentDescription("a.jpg. 27 days left")).assertExists()
    }

    @Test
    fun `each image says the days before it is purged`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        assertEquals(2, compose.onAllNodes(hasContentDescription("27 days left", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun `a screen reader hears the days left once and not the file path`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        val tile = compose.onNodeWithContentDescription("a.jpg. 27 days left").fetchSemanticsNode()
        assertEquals(listOf("a.jpg. 27 days left"), tile.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(null, tile.config.getOrNull(SemanticsProperties.Text))
    }

    @Test
    fun `one day left is spoken in the singular`() {
        val at = Instant.now()
        val last = TrashedImage(MediaRef("/sdcard/DCIM/c.jpg", 1, 0), at, File("/sdcard/.anteater-trash/x/c.jpg"), at + Duration.ofHours(20))
        compose.setContent { TrashScreen(listOf(last), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("c.jpg. 1 day left").assertExists()
    }

    @Test
    fun `emptying the trash asks first and says the space it frees`() {
        var deleted: Set<String>? = null
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, onDelete = { deleted = it }) }

        compose.onNodeWithText("Empty trash").performClick()
        assertNull(deleted)
        compose.onNodeWithText("Delete 2 images for good?").assertExists()
        compose.onNodeWithText("This frees 2 B and cannot be undone.").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(trashed.map { it.file.path }.toSet(), deleted)
    }

    @Test
    fun `with a selection the button deletes only the selected images`() {
        var deleted: Set<String>? = null
        compose.setContent { TrashScreen(trashed, setOf(trashed[1].file.path), {}, { _, _ -> }, {}, onDelete = { deleted = it }) }

        compose.onNodeWithText("Empty trash").assertDoesNotExist()
        compose.onNodeWithText("Delete 1").performClick()
        compose.onNodeWithText("Delete 1 image for good?").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(setOf(trashed[1].file.path), deleted)
    }

    @Test
    fun `two items with the same path are selected and deleted one by one`() {
        val at = Instant.now() - Duration.ofDays(3)
        val original = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 9, 0), at, File("/sdcard/.anteater-trash/1/a.jpg"), at + Duration.ofDays(30))
        val copy = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 4, 1), at, File("/sdcard/.anteater-trash/2/a.jpg"), at + Duration.ofDays(30))
        var deleted: Set<String>? = null
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(listOf(original, copy), selected, onSelect = { selected = selected + it.file.path }, onSelectAll = { _, _ -> }, onRestore = {}, onDelete = { deleted = it })
        }

        compose.onAllNodesWithContentDescription("a.jpg", substring = true)[0].performClick()
        compose.onNodeWithText("Delete 1").performClick()
        compose.onNodeWithText("Delete 1 image for good?").assertExists()
        compose.onNodeWithText("Delete").performClick()

        assertEquals(setOf(original.file.path), deleted)
    }

    @Test
    fun `emptying the trash counts every item, also two with the same path`() {
        val at = Instant.now() - Duration.ofDays(3)
        val items = listOf(9L to 0L, 4L to 1L).mapIndexed { i, (size, mtime) -> TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", size, mtime), at, File("/sdcard/.anteater-trash/$i/a.jpg"), at + Duration.ofDays(30)) }
        compose.setContent { TrashScreen(items, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Empty trash").performClick()

        compose.onNodeWithText("Delete 2 images for good?").assertExists()
    }

    @Test
    fun `a favourite shows its heart at full size`() {
        val at = Instant.now() - Duration.ofDays(3)
        val favourite = TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 1, 0), at, File("/sdcard/.anteater-trash/x/a.jpg"), at + Duration.ofDays(30), favorite = true)
        compose.setContent { TrashScreen(listOf(favourite), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }

        compose.onNodeWithContentDescription("Favourite").assertExists()
    }

    @Test
    fun `holding an image opens it full size, with its days left`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("a.jpg. 27 days left").performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a swipe up in the trash names the file and the folder it was in`() {
        compose.setContent { TrashScreen(listOf(TrashedImage(MediaRef("/sdcard/DCIM/a.jpg", 1, 0), Instant.now(), File("/sdcard/.anteater-trash/x/123"), Instant.now() + Duration.ofDays(30))), emptySet(), {}, { _, _ -> }, {}, {}) }
        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").performTouchInput { swipeUp() }
        compose.waitForIdle()

        compose.onNodeWithText("File details").assertExists()
        compose.onNodeWithText("a.jpg").assertExists()
        compose.onNodeWithText("/sdcard/DCIM").assertExists()
    }

    private val sticker = TrashedImage(
        MediaRef("/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers/s.webp", 1, 0),
        Instant.now(),
        File("/sdcard/.anteater-trash/y/s.webp"),
        Instant.now() + Duration.ofDays(30),
    )

    @Test
    fun `stickers have their own tab, selected all at once`() {
        var chosen: List<TrashedImage> = emptyList()
        compose.setContent { TrashScreen(trashed + sticker, emptySet(), {}, { items, _ -> chosen = items }, {}, {}) }

        compose.onNodeWithText("2 images").assertExists()
        compose.onNodeWithContentDescription("s.webp", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Stickers").performScrollTo().performClick()
        compose.onNodeWithText("1 WhatsApp sticker").assertExists()
        compose.onNodeWithContentDescription("s.webp", substring = true).assertExists()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Select all").performClick()

        assertEquals(listOf(sticker), chosen)
    }

    @Test
    fun `select all in a tab acts on that tab only`() {
        val chosen = mutableListOf<List<TrashedImage>>()
        compose.setContent { TrashScreen(trashed + sticker, emptySet(), {}, { items, _ -> chosen += items }, {}, {}) }

        compose.onNodeWithText("Select all").performClick()

        assertEquals(listOf(trashed), chosen)
    }

    @Test
    fun `the trash opens on the first tab that has items`() {
        compose.setContent { TrashScreen(listOf(sticker), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("s.webp", substring = true).assertExists()
        compose.onNodeWithText("1 WhatsApp sticker").assertExists()
    }

    @Test
    fun `items that arrive after the trash opened land on the first tab that has items`() {
        val video = clip.copy(file = File("/sdcard/.anteater-trash/l/clip.mp4"))
        var items by mutableStateOf(emptyList<TrashedImage>())
        var loading by mutableStateOf(true)
        compose.setContent { TrashScreen(items, emptySet(), {}, { _, _ -> }, {}, {}, loading = loading) }
        compose.onNodeWithText("Photos").assertDoesNotExist() // no tabs while the list is still empty

        items = listOf(video)
        loading = false

        compose.onNodeWithContentDescription("clip.mp4", substring = true).assertExists()
        compose.onNodeWithText("1 video").assertExists()
    }

    @Test
    fun `a tab with nothing in it says so, and the bar still acts on the whole trash`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Videos").performClick()

        compose.onNodeWithText("No videos in the trash.").assertExists()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Select all").assertDoesNotExist()
        compose.onNodeWithText("Empty trash").assertExists()
        compose.onNodeWithText("Stickers").performScrollTo().performClick()
        compose.onNodeWithText("No stickers in the trash.").assertExists()
        compose.onNodeWithText("Photos").performScrollTo().performClick()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertExists()
    }

    @Test
    fun `an empty photos tab says so when the trash holds only videos and the user goes back to it`() {
        val video = clip.copy(file = File("/sdcard/.anteater-trash/e/clip.mp4"))
        compose.setContent { TrashScreen(listOf(video), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Photos").performClick()

        compose.onNodeWithText("No photos in the trash.").assertExists()
    }

    @Test
    fun `a selection holds across the tabs, and Restore and Delete act on all of it`() {
        var restored = emptySet<String>()
        var deleted: Set<String>? = null
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            TrashScreen(
                trashed + sticker,
                selected,
                onSelect = { selected = selected + it.file.path },
                onSelectAll = { _, _ -> },
                onRestore = { restored = selected },
                onDelete = { deleted = it },
            )
        }

        compose.onNodeWithContentDescription("a.jpg", substring = true).performClick()
        compose.onNodeWithText("Stickers").performScrollTo().performClick()
        compose.onNodeWithContentDescription("s.webp", substring = true).performClick()

        compose.onNodeWithText("Restore 2").performClick()
        assertEquals(setOf(trashed[0].file.path, sticker.file.path), restored)
        compose.onNodeWithText("Delete 2").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(setOf(trashed[0].file.path, sticker.file.path), deleted)
    }

    @Test
    fun `the full size view pages only through the tab it was opened from`() {
        compose.setContent { TrashScreen(trashed + sticker, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("b.jpg", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() } // b.jpg is the last photo: the sticker is not next
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
        compose.onNodeWithText("30 days left").assertDoesNotExist() // the sticker's bar
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    private val clip = run {
        val at = Instant.now() - Duration.ofDays(3)
        TrashedImage(MediaRef("/sdcard/DCIM/clip.mp4", 412_000_000, 0, MediaType.VIDEO), at, File("/sdcard/.anteater-trash/v/clip.mp4"), at + Duration.ofDays(30) - Duration.ofHours(12))
    }

    @Test
    fun `a trashed video has its own tab and shows its duration and size`() {
        // A trash file of its own: the lengths read are kept for the process, and the other tests read none for theirs.
        val clip = clip.copy(file = File("/sdcard/.anteater-trash/d/clip.mp4"))
        ShadowMediaMetadataRetriever.addMetadata(clip.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        compose.setContent { TrashScreen(trashed + clip, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("2 images").assertExists()
        compose.onNodeWithContentDescription("clip.mp4", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Videos").performClick()
        compose.onNodeWithText("1 video").assertExists()
        compose.onNodeWithContentDescription("clip.mp4. Video, 01:42, 412 MB. 27 days left").assertExists()
        compose.onNodeWithContentDescription("a.jpg", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a video whose frame cannot be decoded shows a placeholder and a note, not an empty tile`() {
        compose.setContent { TrashScreen(listOf(clip), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.waitUntil(5_000) { compose.onAllNodesWithText("Can't be read").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `a video whose duration cannot be read still says its size`() {
        compose.setContent { TrashScreen(listOf(clip), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("clip.mp4. Video, 412 MB. 27 days left").assertExists()
    }

    @Test
    fun `holding a video opens its frame full size, with its size and days left`() {
        compose.setContent { TrashScreen(listOf(clip), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("clip.mp4", substring = true).performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onNodeWithText("Video, 412 MB").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
    }

    @Test
    fun `a video in the trash plays when it opens at full size, and closing the view releases the player`() {
        val players = Players()
        // A path of its own: a video's length is cached by path for the whole run, and another test cached this clip's as unreadable.
        val clip = clip.copy(file = File("/sdcard/.anteater-trash/p/clip.mp4"))
        ShadowMediaMetadataRetriever.addMetadata(clip.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { TrashScreen(listOf(clip), emptySet(), {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithContentDescription("clip.mp4", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()

        assertEquals(listOf(clip.file.path), players.made.single().paths)
        assertTrue(players.made.single().playing)
        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()
        assertTrue(players.made.single().released)
    }

    @Test
    fun `the bar a playing video hid is back on the page after it`() {
        val players = Players()
        val video = clip.copy(file = File("/sdcard/.anteater-trash/q/clip.mp4"))
        val broken = clip.copy(MediaRef("/sdcard/DCIM/broken.mp4", 412_000_000, 0, MediaType.VIDEO), file = File("/sdcard/.anteater-trash/q/broken.mp4")) // no length: a placeholder that does not play
        ShadowMediaMetadataRetriever.addMetadata(video.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { TrashScreen(listOf(video, broken), emptySet(), {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithContentDescription("clip.mp4", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_200)
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertDoesNotExist() // the video's bar faded out

        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("27 days left").assertExists()
    }

    @Test
    fun `a tap on a photo hides the bar, and the next photo has it back`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }
        compose.onNodeWithContentDescription("a.jpg", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertDoesNotExist()
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText("27 days left").assertExists()
    }

    @Test
    fun `one swipe down closes the full screen photo`() {
        compose.setContent { TrashScreen(listOf(trashed[0]), emptySet(), {}, { _, _ -> }, {}, {}) }
        compose.onNodeWithContentDescription(trashed[0].file.name, substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("27 days left").assertExists()

        compose.onNodeWithTag("fullSize").performTouchInput { swipeDown() }
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").assertDoesNotExist()
    }

    @Test
    fun `a trashed video whose length cannot be read has the placeholder, no play button and no controls`() {
        val players = Players()
        val broken = clip.copy(MediaRef("/sdcard/DCIM/broken.mp4", 412_000_000, 0, MediaType.VIDEO), file = File("/sdcard/.anteater-trash/b/broken.mp4")) // no metadata, so the retriever fails
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { TrashScreen(listOf(broken), emptySet(), {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithContentDescription("broken.mp4", substring = true).performTouchInput { longClick() }

        compose.onNodeWithTag("fullSize").assertExists()
        compose.onAllNodesWithContentDescription("Play video").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Go to", substring = true).assertCountEquals(0)
        assertTrue(players.made.isEmpty())
    }

    @Test
    fun `a video that leaves the trash while it plays is stopped, and the page that takes its place plays`() {
        val players = Players()
        val first = clip.copy(MediaRef("/sdcard/DCIM/first.mp4", 412_000_000, 0, MediaType.VIDEO), file = File("/sdcard/.anteater-trash/1/first.mp4"))
        val second = clip.copy(MediaRef("/sdcard/DCIM/second.mp4", 412_000_000, 0, MediaType.VIDEO), file = File("/sdcard/.anteater-trash/2/second.mp4"))
        for (item in listOf(first, second)) ShadowMediaMetadataRetriever.addMetadata(item.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        var items by mutableStateOf(listOf(first, second))
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides players.factory) { TrashScreen(items, emptySet(), {}, { _, _ -> }, {}, {}) } }
        compose.onNodeWithContentDescription("first.mp4", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.waitForIdle()
        assertEquals(listOf(second.file.path), players.made.single().paths)

        items = listOf(first)
        compose.waitForIdle()

        // The page that takes its place plays, and the removed video is gone.
        assertEquals(listOf(first.file.path), players.made.single().paths)
    }

    private val pdf = run {
        val at = Instant.now() - Duration.ofDays(3)
        TrashedImage(MediaRef("/sdcard/Download/report.pdf", 412_000_000, 0, MediaType.FILE), at, File("/sdcard/.anteater-trash/f/report.pdf"), at + Duration.ofDays(30) - Duration.ofHours(12))
    }

    /** A WhatsApp sticker that is really a ZIP: the scan records it as a file. */
    private val stickerPack = sticker.copy(original = sticker.original.copy(path = sticker.original.path.replace("s.webp", "pack.webp"), mediaType = MediaType.FILE), file = File("/sdcard/.anteater-trash/z/pack.webp"))

    @Test
    fun `a trashed file is a row in the Files tab, with its name, size and days left`() {
        var held: TrashedImage? = null
        compose.setContent { TrashScreen(trashed + pdf, emptySet(), { held = it }, { _, _ -> }, {}, {}) }

        compose.onNodeWithContentDescription("report.pdf", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Files").performClick()
        compose.onNodeWithText("1 file").assertExists()
        compose.onNodeWithText("Tap to select, hold to see full size.").assertExists()
        compose.onNodeWithContentDescription("report.pdf. 412 MB. 27 days left").performClick()

        assertEquals(pdf, held)
    }

    @Test
    fun `trashed audio is a row in the Audio tab, is restored from there, and opens full size`() {
        val song = pdf.copy(original = MediaRef("/sdcard/Music/song.mp3", 412_000_000, 0, MediaType.AUDIO), file = File("/sdcard/.anteater-trash/a/song.mp3"))
        var held: TrashedImage? = null
        compose.setContent { TrashScreen(trashed + song, emptySet(), { held = it }, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithText("1 audio file").assertExists()
        compose.onNodeWithText("27 days left", substring = true).assertExists()
        compose.onNodeWithText("song.mp3").performClick()
        assertEquals(song, held)
        compose.onNodeWithText("song.mp3").performTouchInput { longClick() }

        compose.onAllNodesWithText("song.mp3").assertCountEquals(2) // the row and the view
        compose.onNodeWithText("Music").assertExists()
        compose.onNodeWithText("27 days left").assertExists()
        compose.onNodeWithContentDescription("Play audio").assertExists()
        compose.onNodeWithText("Open with").assertDoesNotExist()
    }

    @Test
    fun `a trashed audio row reads its duration from the trashed file`() {
        val trashFile = tmp.newFile("note.opus").apply { File("../../fixtures/audio/tone-20s.opus").copyTo(this, overwrite = true) }
        val note = pdf.copy(original = MediaRef("/sdcard/Music/note.opus", 15_000, 0, MediaType.AUDIO), file = trashFile)
        compose.setContent { TrashScreen(listOf(note), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.waitUntil(5_000) { compose.onAllNodesWithText("00:20 · 15 kB").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `trashed audio plays from its row in the mini-player, and a restore of it stops it`() {
        val song = pdf.copy(original = MediaRef("/sdcard/Music/song.mp3", 412_000_000, 0, MediaType.AUDIO), file = File("/sdcard/.anteater-trash/a/song.mp3"))
        val players = Players()
        var restored = false
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                TrashScreen(listOf(song), setOf(song.file.path), {}, { _, _ -> }, { restored = true }, {})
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
    fun `holding a file opens it full size with its days left, and nothing to open or exclude it with`() {
        var held: TrashedImage? = null
        compose.setContent { TrashScreen(listOf(pdf), emptySet(), { held = it }, { _, _ -> }, {}, {}) }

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
    fun `the tabs are Photos, Videos, Audio, Files and Stickers, in that order`() {
        compose.setContent { TrashScreen(trashed, emptySet(), {}, { _, _ -> }, {}, {}) }

        val tabs = listOf("Photos", "Videos", "Audio", "Files", "Stickers").map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.x }
        assertEquals(tabs.sorted(), tabs)
    }

    @Test
    fun `a sticker that is no image goes to Files, not Stickers`() {
        compose.setContent { TrashScreen(listOf(sticker, stickerPack), emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Files").performClick()
        compose.onNodeWithText("1 file").assertExists()
        compose.onNodeWithContentDescription("pack.webp", substring = true).assertExists()
        compose.onNodeWithText("Stickers").performScrollTo().performClick()
        compose.onNodeWithText("1 WhatsApp sticker").assertExists()
        compose.onNodeWithContentDescription("pack.webp", substring = true).assertDoesNotExist()
    }

    @Test
    fun `deleting a file for good counts files, not images`() {
        compose.setContent { TrashScreen(trashed + pdf, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Empty trash").performClick()

        compose.onNodeWithText("Delete 3 files for good?").assertExists()
    }

    @Test
    fun `deleting a video for good counts files, not images, also from another tab`() {
        compose.setContent { TrashScreen(trashed + clip, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("Empty trash").performClick()

        compose.onNodeWithText("Delete 3 files for good?").assertExists()
    }

    @Test
    fun `next to Empty trash the screen says how much space the trash still takes`() {
        compose.setContent { TrashScreen(trashed + clip, emptySet(), {}, { _, _ -> }, {}, {}) }

        compose.onNodeWithText("The trash still takes up 412 MB.").assertExists()
    }

    @Test
    fun `a video's length is read once, so a tile that comes back opens no new retriever`() {
        val again = clip.copy(file = File("/sdcard/.anteater-trash/w/clip.mp4"))
        ShadowMediaMetadataRetriever.addMetadata(again.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "102000")
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) TrashScreen(listOf(again), emptySet(), {}, { _, _ -> }, {}, {}) }
        compose.onNodeWithContentDescription("clip.mp4. Video, 01:42, 412 MB. 27 days left").assertExists()

        shown = false
        compose.waitForIdle()
        // A retriever opened again would read this.
        ShadowMediaMetadataRetriever.addMetadata(again.file.path, MediaMetadataRetriever.METADATA_KEY_DURATION, "5000")
        shown = true

        compose.onNodeWithContentDescription("clip.mp4. Video, 01:42, 412 MB. 27 days left").assertExists()
    }
}
