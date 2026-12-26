package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.FileCount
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

/** The files of Storage, the file category reviews and the Files tab of Clean. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp") // Compose tests reach InputManager.getInstance, which SDK 37 removed
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val files = listOf(
        storageFile("/sdcard/Download/backup.zip", 1_500_000_000, MediaType.FILE, kind = FileKind.ARCHIVE),
        storageFile("/sdcard/Documents/report.pdf", 2_000_000, MediaType.FILE, kind = FileKind.DOCUMENT),
    )
    private val summary = mapOf(FileKind.ARCHIVE to FileCount(1, 1_500_000_000), FileKind.DOCUMENT to FileCount(1, 2_000_000))
    private lateinit var page: StorageHarness
    private val excluded = mutableListOf<MediaRef>()
    private var organized = 0

    private fun show(shown: List<StorageItem> = files): StorageHarness {
        page = StorageHarness(shown, StorageTab.FILES)
        val actions = page.actions.copy(onExcludeFolder = { excluded += it }, onOrganizeDownloads = { organized++ })
        compose.setContent { page.Page(actions) }
        return page
    }

    private fun row(name: String) = compose.onNodeWithTag(name)

    @Test
    fun `a row says the name, the size, the folder and the kind, and nothing is selected to begin with`() {
        show()

        compose.onNodeWithContentDescription("Files, 1.5\u00A0GB").assertExists() // the tab
        compose.onNodeWithContentDescription("backup.zip, 1.5 GB, Download folder, Archives. Not selected").assertExists()
        row("backup.zip").assertIsNotSelected()
        compose.onNodeWithText("Keep", substring = true).assertDoesNotExist()
    }

    @Test
    fun `an installer of an app already on the phone says so`() {
        show(listOf(storageFile("/sdcard/Download/chat.apk", 1_000, MediaType.FILE, kind = FileKind.APK, installedApk = true)))

        compose.onNodeWithContentDescription("APK, already installed", substring = true).assertExists()
    }

    @Test
    fun `a tap selects a row, and Keep applies the selection as a keep`() {
        show()

        row("report.pdf").performClick()
        row("report.pdf").assertIsSelected()
        compose.onNodeWithText("Keep 1").performClick()

        assertEquals(setOf("/sdcard/Documents/report.pdf"), page.applied)
        assertEquals(false, page.trashed)
    }

    @Test
    fun `the buttons say how many files and how much space they move, and trash the selection`() {
        show()

        row("backup.zip").performClick()
        row("report.pdf").performClick()
        compose.onNodeWithText("2 files · 1.5\u00A0GB").assertExists()
        compose.onNodeWithText("Trash 2").performClick()

        assertEquals(setOf("/sdcard/Download/backup.zip", "/sdcard/Documents/report.pdf"), page.applied)
        assertEquals(true, page.trashed)
    }

    @Test
    fun `a long press opens the file at full size, and its checkbox selects it`() {
        show()

        row("report.pdf").performTouchInput { longClick() }

        compose.onNodeWithText("2.0 MB · ", substring = true).assertExists()
        compose.onNodeWithText("Open with").assertExists()
        compose.onNodeWithText("Selected").performClick()
        compose.onNodeWithText("Selected").assertIsOn()
        assertEquals(setOf("/sdcard/Documents/report.pdf"), page.state.selected)
    }

    @Test
    fun `a text file shows its text at full size`() {
        val note = folder.newFile("notes.txt").apply { writeText("buy milk") }
        show(listOf(storageFile(note.path, 8, MediaType.FILE, kind = FileKind.DOCUMENT)))

        row("notes.txt").performTouchInput { longClick() }

        compose.waitUntil { compose.onAllNodesWithText("buy milk").fetchSemanticsNodes().isNotEmpty() }
        // A screen reader reads the text on its own, not as the label of the tap that hides the bar.
        compose.onNodeWithText("buy milk").assertHasNoClickAction()
    }

    @Test
    fun `an APK has no Open with`() {
        show(listOf(storageFile("/sdcard/Download/app.apk", 1_000, MediaType.FILE, kind = FileKind.APK)))

        row("app.apk").performTouchInput { longClick() }

        compose.onNodeWithText("Selected").assertExists()
        compose.onNodeWithText("Open with").assertDoesNotExist()
    }

    @Test
    fun `excluding the folder from the full size view closes it`() {
        show()

        row("report.pdf").performTouchInput { longClick() }
        compose.onNodeWithText("Never suggest this folder or its subfolders").performClick()

        assertEquals(listOf(files[1].file), excluded)
        compose.onNodeWithText("Selected").assertDoesNotExist()
    }

    @Test
    fun `the chip filters by kind, and says which one is on`() {
        show()

        compose.onNodeWithContentDescription("Filter: All, 1.5\u00A0GB").performClick()
        compose.onNodeWithText("Archives").performClick()

        compose.onNodeWithContentDescription("Filter: Archives, 1.5\u00A0GB, on").assertExists()
        row("report.pdf").assertDoesNotExist()
        row("backup.zip").assertExists()
    }

    @Test
    fun `the files of Storage lead to Organize Downloads, until files are selected`() {
        show()

        compose.onNodeWithText("Organize Downloads").performClick()
        row("report.pdf").performClick()

        assertEquals(1, organized)
        compose.onNodeWithText("Organize Downloads").assertDoesNotExist()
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
        compose.onNodeWithText("A newer version is installed", useUnmergedTree = true).assertExists()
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
