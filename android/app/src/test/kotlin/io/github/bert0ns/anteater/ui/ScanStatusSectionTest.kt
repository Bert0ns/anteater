package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.FailedFile
import io.github.bert0ns.anteater.pipeline.ScanReport
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScanStatusSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private val coverage = listOf(Coverage("embedding", 1, analysed = 90, needed = 100), Coverage("blur", 1, analysed = 120, needed = 120))

    private fun show(coverage: List<Coverage>?, lastScan: ScanReport?) = compose.setContent { SettingsScreen(coverage = coverage, lastScan = lastScan) }

    private fun scrollTo(text: String, substring: Boolean = false) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = substring))
        compose.onNodeWithText(text, substring = substring).assertIsDisplayed()
    }

    @Test
    fun `only a step still missing images has a row, with no version`() {
        show(coverage, null)

        scrollTo("Analysis data")
        scrollTo("90 of 100 images analysed")
        compose.onNodeWithText("Blurry").assertDoesNotExist()
        compose.onNodeWithText("120 of 120", substring = true).assertDoesNotExist()
        compose.onNodeWithText("• version", substring = true).assertDoesNotExist()
    }

    @Test
    fun `when every step is done one row says so`() {
        show(listOf(Coverage("embedding", 1, analysed = 100, needed = 100), Coverage("blur", 1, analysed = 120, needed = 120)), null)

        scrollTo("Every step has analysed all its images")
        compose.onNodeWithText("Analysis data").assertDoesNotExist()
    }

    @Test
    fun `the analysis data can be deleted right after the steps`() {
        show(coverage, null)

        scrollTo("Delete the analysis data")
        val row = compose.onNodeWithText("90 of 100 images analysed").fetchSemanticsNode().boundsInRoot
        val delete = compose.onNodeWithText("Delete the analysis data").fetchSemanticsNode().boundsInRoot
        // Right under the step, with nothing between them but the row's own height.
        assertTrue(delete.top >= row.bottom && delete.top - row.bottom < 200)
    }

    @Test
    fun `a step with no name for the user has no row`() {
        show(coverage + Coverage("new-detector", 1, analysed = 0, needed = 1), null)

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("90 of 100 images analysed"))
        compose.onNodeWithText("new-detector").assertDoesNotExist()
    }

    @Test
    fun `a failure of the trash's purge says what failed`() {
        val report = ScanReport(1_700_000_000_000, unreadable = 0, failures = mapOf("trash" to 1), files = listOf(FailedFile("trash", "")))
        show(coverage, report)

        scrollTo("1 failure in the last scan")
        compose.onNodeWithText("1 failure in the last scan").performClick()
        scrollTo("Clearing the expired trash")
    }

    @Test
    fun `a failure of a file detector goes by its category's name`() {
        val report = ScanReport(1_700_000_000_000, unreadable = 0, failures = mapOf("installed_apk" to 1), files = listOf(FailedFile("installed_apk", "broken.apk")))
        show(coverage, report)

        scrollTo("1 failure in the last scan")
        compose.onNodeWithText("1 failure in the last scan").performClick()
        scrollTo("Installed APKs", substring = true)
    }

    @Test
    fun `before a scan finishes it says so`() {
        show(coverage, null)

        scrollTo("No scan has finished since this version.")
    }

    @Test
    fun `the last scan shows its unreadable files and its failures by step, and the file names on a tap`() {
        val report = ScanReport(1_700_000_000_000, unreadable = 3, failures = mapOf("embedding" to 2), files = listOf(FailedFile("embedding", "a.jpg"), FailedFile("embedding", "b.jpg")))
        show(coverage, report)

        scrollTo("3 unreadable files")
        scrollTo("2 failed in the last scan")
        scrollTo("2 failures in the last scan")
        compose.onNodeWithText("2 failures in the last scan").assertHasClickAction()
        compose.onNode(hasText("2 failures in the last scan") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertExists()
        compose.onNode(hasText("2 failures in the last scan") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "File names hidden")).assertExists()
        compose.onNodeWithText("2 failures in the last scan").performClick()
        compose.onNode(hasText("2 failures in the last scan") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "File names shown")).assertExists()
        scrollTo("Analysis data: a.jpg")
        scrollTo("Analysis data: b.jpg")
    }

    @Test
    fun `the unreadable file names are one tap away, and a hint says so`() {
        show(coverage, ScanReport(1_700_000_000_000, unreadable = 2, failures = mapOf("metadata" to 1), files = listOf(FailedFile("metadata", "c.jpg")), unreadableFiles = listOf("a.heic", "b.avif")))

        scrollTo("2 unreadable files")
        scrollTo("Tap to show or hide their file names.")
        compose.onNodeWithText("2 unreadable files").assertHasClickAction()
        compose.onNodeWithText("2 unreadable files").performClick()
        scrollTo("Unreadable: a.heic")
        scrollTo("Unreadable: b.avif")
        scrollTo("Metadata: c.jpg")
    }

    @Test
    fun `the last scan shows how long it took`() {
        show(coverage, ScanReport(1_700_000_000_000, unreadable = 0, failures = emptyMap(), files = emptyList(), durationMs = 3_723_400))

        scrollTo("Took 1:02:03")
    }

    @Test
    fun `a scan under a minute shows its seconds`() {
        show(coverage, ScanReport(1_700_000_000_000, unreadable = 0, failures = emptyMap(), files = emptyList(), durationMs = 45_900))

        scrollTo("Took 45 s")
    }

    @Test
    fun `a report saved before the times were kept shows no time`() {
        show(coverage, ScanReport(1_700_000_000_000, unreadable = 0, failures = emptyMap(), files = emptyList()))

        compose.onNodeWithText("Took", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the last scan says which scan it was`() {
        val photos = ScanReport(1_700_000_000_000, unreadable = 0, failures = emptyMap(), files = emptyList())
        var report by mutableStateOf(photos)
        compose.setContent { SettingsScreen(coverage = coverage, lastScan = report) }

        scrollTo("Photo scan · ", substring = true)
        report = photos.copy(images = false, videos = true)
        scrollTo("Video scan · ", substring = true)
        report = photos.copy(videos = true)
        scrollTo("Photo and video scan · ", substring = true)
    }

    @Test
    fun `a clean scan says there were no failures`() {
        show(coverage, ScanReport(1_700_000_000_000, unreadable = 1, failures = emptyMap(), files = emptyList()))

        scrollTo("1 unreadable file")
        scrollTo("No failures in the last scan")
    }

    @Test
    fun `when the last scan attempt failed it displays the failure message`() {
        compose.setContent { SettingsScreen(coverage = coverage, lastScan = null, lastScanFailed = true) }

        scrollTo("The last scan attempt failed.")
    }
}
