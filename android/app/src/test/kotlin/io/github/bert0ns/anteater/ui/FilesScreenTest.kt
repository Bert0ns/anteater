package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.FileCount
import io.github.bert0ns.anteater.review.FileItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class FilesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val files = listOf(
        FileItem(MediaRef("/sdcard/Download/backup.zip", 1_500_000_000, 0, MediaType.FILE), FileKind.ARCHIVE),
        FileItem(MediaRef("/sdcard/Documents/report.pdf", 2_000_000, 0, MediaType.FILE), FileKind.DOCUMENT),
    )
    private val summary = mapOf(FileKind.ARCHIVE to FileCount(1, 1_500_000_000), FileKind.DOCUMENT to FileCount(1, 2_000_000))

    private class Applied(var paths: Set<String>? = null, var trash: Boolean? = null)

    private fun show(applied: Applied = Applied(), onKind: (FileKind?) -> Unit = {}) {
        compose.setContent {
            var selected by remember { mutableStateOf(emptySet<String>()) }
            FilesScreen(files, summary, null, 0, selected, onKind, {}, { selected = if (it in selected) selected - it else selected + it }, { paths, trash ->
                applied.paths = paths
                applied.trash = trash
            })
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
    fun `the tabs switch to Files`() {
        var tab = CleanTab.PHOTOS
        compose.setContent { CleanTabs(tab, { tab = it }) }

        compose.onNodeWithText("Files").performClick()

        assertEquals(CleanTab.FILES, tab)
    }
}
