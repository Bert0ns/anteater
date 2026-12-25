package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.FileItem
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val files = listOf(
        FileItem(MediaRef("/sdcard/Download/backup.zip", 1_500_000_000, 0, MediaType.FILE), FileKind.ARCHIVE),
        FileItem(MediaRef("/sdcard/Documents/report.pdf", 2_000_000, 0, MediaType.FILE), FileKind.DOCUMENT),
    )
    private val summary = mapOf(FileKind.ARCHIVE to FileCount(1, 1_500_000_000), FileKind.DOCUMENT to FileCount(1, 2_000_000))

    private class Applied(var paths: Set<String>? = null, var trash: Boolean? = null)

    private fun show(applied: Applied = Applied(), onKind: (FileKind?) -> Unit = {}, onExclude: (MediaRef) -> Unit = {}, shown: List<FileItem> = files) {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            FilesScreen(shown, summary, null, 0, selected, onKind, {}, { selected = if (it in selected) selected - it else selected + it }, { paths, trash ->
                applied.paths = paths
                applied.trash = trash
            }, onExclude)
        }
    }

    @Test
    fun `a row shows the name, the folder and the size, and nothing is selected to begin with`() {
        show()

        compose.onNodeWithText("2 files · 1.5 GB").assertExists()
        compose.onNodeWithText("backup.zip").assertIsOff()
        compose.onNodeWithText("Download").assertExists()
        compose.onNodeWithText("2.0 MB").assertExists()
        compose.onNodeWithText("Keep").assertDoesNotExist()
    }

    @Test
    fun `a tap selects a row, and Keep applies the selection as a keep`() {
        val applied = Applied()
        show(applied)

        compose.onNodeWithText("report.pdf").performClick()
        compose.onNodeWithText("report.pdf").assertIsOn()
        compose.onNodeWithText("Keep").performClick()

        assertEquals(setOf("/sdcard/Documents/report.pdf"), applied.paths)
        assertEquals(false, applied.trash)
    }

    @Test
    fun `the main button says how many files and how much space it moves, and trashes the selection`() {
        val applied = Applied()
        show(applied)

        compose.onNodeWithText("backup.zip").performClick()
        compose.onNodeWithText("report.pdf").performClick()
        compose.onNodeWithText("Trash 2 files, 1.5\u00A0GB").performClick()

        assertEquals(setOf("/sdcard/Download/backup.zip", "/sdcard/Documents/report.pdf"), applied.paths)
        assertEquals(true, applied.trash)
    }

    @Test
    fun `a long press opens the file at full size, and its checkbox selects it`() {
        show()

        compose.onNodeWithText("report.pdf").performTouchInput { longClick() }

        compose.onAllNodesWithText("report.pdf").assertCountEquals(2) // the row and the view
        compose.onAllNodesWithText("Documents").assertCountEquals(3) // the chip, the row's folder and the view's
        compose.onNodeWithText("2.0 MB · ", substring = true).assertExists()
        compose.onNodeWithText("Open with").assertExists()
        compose.onNodeWithText("Selected").performClick()
        compose.onNodeWithText("Selected").assertIsOn()
        compose.onNodeWithText("Trash 1 file, 2.0\u00A0MB").assertExists()
    }

    @Test
    fun `a text file shows its text at full size`() {
        val note = folder.newFile("notes.txt").apply { writeText("buy milk") }
        show(shown = listOf(FileItem(MediaRef(note.path, 8, 0, MediaType.FILE), FileKind.DOCUMENT)))

        compose.onNodeWithText("notes.txt").performTouchInput { longClick() }

        compose.waitUntil { compose.onAllNodesWithText("buy milk").fetchSemanticsNodes().isNotEmpty() }
        // A screen reader reads the text on its own, not as the label of the tap that hides the bar.
        compose.onNodeWithText("buy milk").assertHasNoClickAction()
    }

    @Test
    fun `an APK has no Open with`() {
        show(shown = listOf(FileItem(MediaRef("/sdcard/Download/app.apk", 1_000, 0, MediaType.FILE), FileKind.APK)))

        compose.onNodeWithText("app.apk").performTouchInput { longClick() }

        compose.onNodeWithText("Selected").assertExists()
        compose.onNodeWithText("Open with").assertDoesNotExist()
    }

    @Test
    fun `excluding the folder from the full size view closes it`() {
        val excluded = mutableListOf<MediaRef>()
        show(onExclude = { excluded += it })

        compose.onNodeWithText("report.pdf").performTouchInput { longClick() }
        compose.onNodeWithText("Never suggest this folder or its subfolders").performClick()

        assertEquals(listOf(files[1].file), excluded)
        compose.onNodeWithText("Selected").assertDoesNotExist()
    }

    @Test
    fun `a chip filters by kind, and the chip already on does nothing`() {
        val kinds = mutableListOf<FileKind?>()
        show(onKind = { kinds += it })

        compose.onNodeWithText("All").performClick() // on already
        compose.onNodeWithText("Archives").performClick()

        assertEquals(listOf(FileKind.ARCHIVE), kinds)
    }

    @Test
    fun `the tab says files appear after the next scan until one is recorded, then opens the list`() {
        var indexed by mutableStateOf(false)
        var opened = false
        compose.setContent { FilesTab(summary, indexed, { opened = true }) }
        compose.onNodeWithText("Files appear after the next scan.").assertExists()

        indexed = true
        compose.onNodeWithText("Largest files").performClick()

        assertTrue(opened)
        compose.onNodeWithText("Up to 1.5 GB can be freed").assertExists()
    }

    @Test
    fun `the tab opens Organize Downloads, before the first scan too`() {
        var indexed by mutableStateOf(false)
        var opened = 0
        compose.setContent { FilesTab(summary, indexed, {}, onOpenOrganizeDownloads = { opened++ }) }
        compose.onNodeWithText("Organize Downloads").performClick()

        indexed = true
        compose.onNodeWithText("Organize Downloads").performClick()

        assertEquals(2, opened)
    }

    @Test
    fun `the tabs switch to Files`() {
        var tab = CleanTab.PHOTOS
        compose.setContent { CleanTabs(tab, { tab = it }) }

        compose.onNodeWithText("Files").performClick()

        assertEquals(CleanTab.FILES, tab)
    }

    @Test
    fun `the tab lists the file categories under Largest files, and opens one with files in it`() {
        val opened = mutableListOf<Category>()
        compose.setContent { FilesTab(summary, true, {}, categories = listOf(CategorySummary(Category.INSTALLED_APK, 2, bytes = 3_000_000)), onOpenCategory = { opened += it }) }

        compose.onNodeWithText("2 files · 3.0 MB").assertExists()
        compose.onNodeWithText("Installed APKs").performClick()

        assertEquals(listOf(Category.INSTALLED_APK), opened)
    }

    @Test
    fun `a file category with nothing to open is greyed out`() {
        compose.setContent { FilesTab(summary, true, {}, categories = listOf(CategorySummary(Category.INSTALLED_APK, 0))) }

        compose.onNodeWithText("Installed APKs").assertIsNotEnabled()
    }

    @Test
    fun `the review of a file category shows marked rows with their reason, and applies them`() {
        val apk = MediaRef("/sdcard/Download/chat.apk", 3_000_000, 0, MediaType.FILE)
        val reason = Signal("installed_apk", 1, Category.INSTALLED_APK, 1f, mapOf("version_code" to "5", "installed_version_code" to "9"))
        val page = listOf(ReviewGroup(apk.path, listOf(ReviewItem(apk, suggestTrash = true, isCandidate = true, score = 1f, reasons = listOf(reason)))))
        var trashed: Set<String>? = null
        compose.setContent {
            var marked by remember { mutableStateOf(setOf(apk.path)) }
            CategoryScreen(page, 1, marked, false, { marked = if (it.path in marked) marked - it.path else marked + it.path }, { toTrash, _ -> trashed = toTrash }, {}, mediaType = MediaType.FILE, category = Category.INSTALLED_APK)
        }

        compose.onNodeWithText("1 file · 3.0 MB").assertExists()
        compose.onNodeWithText("Installers of apps already on the phone. Those with the bin go to the trash, those with the check stay.").assertExists()
        compose.onNodeWithText("Download · A newer version is installed", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("chat.apk, 3.0 MB, Download folder, A newer version is installed. Marked for the trash").assertExists()
        compose.onNodeWithText("Trash 1, keep 0").performClick()

        assertEquals(setOf(apk.path), trashed)
    }

    @Test
    fun `a file duplicate group lists its best copy unmarked, and a long press opens it at full size`() {
        val best = MediaRef("/sdcard/Documents/report.pdf", 2_000_000, 0, MediaType.FILE)
        val copy = MediaRef("/sdcard/Download/report copy.pdf", 2_000_000, 0, MediaType.FILE)
        val duplicate = Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1f)
        val group = ReviewGroup(
            "g",
            listOf(
                ReviewItem(best, suggestTrash = false, isCandidate = false, isBest = true, reasons = listOf(duplicate)),
                ReviewItem(copy, suggestTrash = true, isCandidate = true, score = 1f, reasons = listOf(duplicate)),
            ),
        )
        compose.setContent {
            var marked by remember { mutableStateOf(setOf(copy.path)) }
            CategoryScreen(listOf(group), 1, marked, true, { marked = if (it.path in marked) marked - it.path else marked + it.path }, { _, _ -> }, {}, mediaType = MediaType.FILE, category = Category.EXACT_DUPLICATE)
        }

        compose.onNodeWithContentDescription("report copy.pdf, 2.0 MB, Download folder. Marked for the trash").assertExists()
        compose.onNodeWithContentDescription("report.pdf, 2.0 MB, Documents folder. Kept").performTouchInput { longClick() }

        compose.onNodeWithText("Open with").assertExists()
        compose.onNodeWithText("Selected").assertIsOff()
    }

    @Test
    fun `a group whose best copy is in a hidden app folder says so`() {
        val copy = ReviewItem(files[1].file, suggestTrash = false, isCandidate = true)
        compose.setContent {
            CategoryScreen(listOf(ReviewGroup("g", listOf(copy), hasHiddenBestCopy = true)), 1, emptySet(), grouped = true, onToggle = {}, onApply = { _, _ -> }, onSkip = {}, mediaType = MediaType.FILE)
        }

        compose.onNodeWithText("The best copy is in a hidden app folder").assertExists()
        compose.onNodeWithText("Nothing is marked: tap what should go to the trash.").assertExists()
    }

    @Test
    fun `a long press in a file category opens the file at full size with its reason, to unmark or exclude`() {
        val apk = MediaRef("/sdcard/Download/chat.apk", 3_000_000, 0, MediaType.FILE)
        val reason = Signal("installed_apk", 1, Category.INSTALLED_APK, 1f)
        val page = listOf(ReviewGroup(apk.path, listOf(ReviewItem(apk, suggestTrash = true, isCandidate = true, score = 1f, reasons = listOf(reason)))))
        val excluded = mutableListOf<MediaRef>()
        compose.setContent {
            var marked by remember { mutableStateOf(setOf(apk.path)) }
            CategoryScreen(page, 1, marked, false, { marked = if (it.path in marked) marked - it.path else marked + it.path }, { _, _ -> }, {}, onExcludeFolder = { excluded += it }, mediaType = MediaType.FILE, category = Category.INSTALLED_APK)
        }

        compose.onNodeWithContentDescription("chat.apk", substring = true).performTouchInput { longClick() }

        compose.onNodeWithText("Its app is installed").assertExists()
        compose.onNodeWithText("Open with").assertDoesNotExist() // an APK
        compose.onNodeWithText("Selected").assertIsOn()
        compose.onNodeWithText("Selected").performClick()
        compose.onNodeWithText("Trash 0, keep 1").assertExists()
        compose.onNodeWithText("Never suggest this folder or its subfolders").performClick()
        assertEquals(listOf(apk), excluded)
        compose.onNodeWithText("Selected").assertDoesNotExist()
    }
}
