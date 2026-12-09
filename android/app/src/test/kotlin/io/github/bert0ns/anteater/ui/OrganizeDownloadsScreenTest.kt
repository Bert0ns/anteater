package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class OrganizeDownloadsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val files = listOf(
        MediaRef("/sdcard/Download/a.jpg", 1000, 0, MediaType.IMAGE),
        MediaRef("/sdcard/Download/b.jpg", 1000, 0, MediaType.IMAGE),
        MediaRef("/sdcard/Download/report.pdf", 1000, 0, MediaType.FILE),
    )

    private var moves = 0
    private var opened: String? = null

    private fun show(busy: Boolean = false, moving: Boolean = false) = compose.setContent {
        var selected by remember { mutableStateOf(emptySet<String>()) }
        OrganizeDownloads(
            files,
            selected,
            { paths, select -> selected = if (select) selected + paths else selected - paths },
            { moves++ },
            { opened = it },
            busy,
            moving,
        )
    }

    @Test
    fun `only the folders with files show, and nothing is selected to begin with`() {
        show()
        compose.onNodeWithText("Pictures/").assertExists()
        compose.onNodeWithText("2 files").assertExists()
        compose.onNodeWithText("Documents/").assertExists()
        compose.onNodeWithText("Movies/").assertDoesNotExist()
        compose.onNodeWithText("Music/").assertDoesNotExist()
        compose.onNodeWithText("a.jpg", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Move", substring = true).assertDoesNotExist()
    }

    @Test
    fun `select all selects the section and moves it`() {
        show()
        // Pictures/ comes first.
        compose.onAllNodesWithText("Select all")[0].performClick()
        compose.onNodeWithText("Deselect all").assertExists()
        compose.onNodeWithText("Select all").assertExists()
        compose.onNodeWithText("Move 2 files").performClick()
        assertEquals(1, moves)
        compose.onNodeWithText("Deselect all").performClick()
        compose.onNodeWithText("Move", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a tap selects a row and a hold opens it`() {
        show()
        val row = compose.onNodeWithText("report.pdf")
        row.assertIsOff()
        row.performClick()
        row.assertIsOn()
        compose.onNodeWithText("Move 1 file").assertIsEnabled()
        row.performTouchInput { longClick() }
        assertEquals("/sdcard/Download/report.pdf", opened)
    }

    @Test
    fun `move is off while a scan or compression runs`() {
        show(busy = true)
        compose.onNodeWithText("report.pdf").performClick()
        compose.onNodeWithText("Move 1 file").assertIsNotEnabled()
        compose.onNodeWithText("Wait for the scan or compression to finish before moving.").assertExists()
    }

    @Test
    fun `move is off while a move runs, without the wait for a scan`() {
        show(moving = true)
        compose.onNodeWithText("report.pdf").performClick()
        compose.onNodeWithText("Move 1 file").assertIsNotEnabled()
        compose.onNodeWithText("Wait for the scan or compression to finish before moving.").assertDoesNotExist()
    }

    @Test
    fun `an empty Download says so`() {
        compose.setContent { OrganizeDownloads(emptyList(), emptySet(), { _, _ -> }, {}, {}, busy = false, moving = false) }
        compose.onNodeWithText("Nothing in Download to move").assertExists()
    }
}
