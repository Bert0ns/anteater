package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.bert0ns.anteater.pipeline.DailyScan
import io.github.bert0ns.anteater.pipeline.ScanKind
import io.github.bert0ns.anteater.pipeline.ScanProgress
import io.github.bert0ns.anteater.pipeline.ScheduledScan
import io.github.bert0ns.anteater.pipeline.VIDEO_FRAMES_STEP
import io.github.bert0ns.anteater.pipeline.VIDEO_METADATA_STEP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class ScanStatusTest {
    @get:Rule
    val compose = createComposeRule()

    private val empty = "No images found yet. Tap Scan now to look for them. The first time takes about 15 to 20 minutes for 10,000 images, and you can leave the app. Then Anteater scans again every day at the time shown below, unless you turn that off."
    private val hot = "The phone is hot, so the scan is slower"

    @Test
    fun `an empty index points to Scan now, which starts a scan`() {
        var scans = 0
        compose.setContent { ScanStatus(progress = null, onScan = { scans++ }, indexEmpty = true) }

        compose.onNodeWithText(empty).assertExists()
        compose.onNodeWithText("Scan now").performClick()
        assertTrue(scans == 1)
    }

    @Test
    fun `Scan now waits while a compression runs`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, compressing = true) }

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("A compression is running. Scan now comes back when it ends.").assertExists()
    }

    @Test
    fun `the Videos tab offers Scan videos, and a running photo scan takes its place with its Stop`() {
        var scans = 0
        var progress by mutableStateOf<ScanProgress?>(null)
        compose.setContent { ScanStatus(progress, onScan = { scans++ }, kind = ScanKind.VIDEOS) }

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("Scan videos").performClick()
        assertEquals(1, scans)

        progress = ScanProgress("detectors", 12, 100)

        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        compose.onNodeWithText("Photo scan · Phase 3 of 5").assertExists()
        compose.onNodeWithText("Analyzing the images: 12 of 100").assertExists()
        compose.onNodeWithText("Stop scanning").assertExists()
    }

    @Test
    fun `a running video scan shows on the Photos tab instead of Scan now, and says it is the video scan`() {
        var progress by mutableStateOf(ScanProgress("scan", 300, 0, kind = ScanKind.VIDEOS))
        compose.setContent { ScanStatus(progress, onScan = {}) }

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("Video scan · Phase 1 of 4").assertExists()
        compose.onNodeWithText("Photos and videos found: 300 so far").assertExists()

        progress = ScanProgress(VIDEO_METADATA_STEP, 40, 1_400, kind = ScanKind.VIDEOS)

        compose.onNodeWithText("Video scan · Phase 2 of 4").assertExists()
        compose.onNodeWithText("Reading the videos: 40 of 1400").assertExists()
        compose.onNodeWithText("Stop scanning").assertExists()

        progress = ScanProgress(VIDEO_FRAMES_STEP, 3, 1_400, kind = ScanKind.VIDEOS)

        compose.onNodeWithText("Video scan · Phase 3 of 4").assertExists()
        compose.onNodeWithText("Looking at the frames: 3 of 1400").assertExists()
    }

    @Test
    fun `a video scan that waits to start shows on the Photos tab as starting, with its Stop`() {
        compose.setContent { ScanStatus(ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true), onScan = {}) }

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("Video scan · Starting…").assertExists()
        compose.onNodeWithText("Video scan · Phase 1 of 4").assertDoesNotExist()
        compose.onNodeWithText("Stop scanning").assertExists()
    }

    @Test
    fun `Scan videos waits while a compression runs`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, compressing = true, kind = ScanKind.VIDEOS) }

        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        compose.onNodeWithText("A compression is running. Scan videos comes back when it ends.").assertExists()
    }

    @Test
    fun `an index with images says nothing about being empty`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, indexEmpty = false) }

        compose.onNodeWithText(empty).assertDoesNotExist()
    }

    @Test
    fun `a running scan shows its progress and not the empty message`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}, indexEmpty = true) }

        compose.onNodeWithText("Analyzing the images: 12 of 100").assertExists()
        compose.onNodeWithText(empty).assertDoesNotExist()
    }

    @Test
    fun `a running scan can be stopped from the app, in every phase`() {
        var stops = 0
        var progress by mutableStateOf(ScanProgress("scan", 300, 0))
        compose.setContent { ScanStatus(progress, onScan = {}, onStop = { stops++ }) }

        compose.onNodeWithText("Stop scanning").performClick()
        progress = ScanProgress("detectors", 12, 100)
        compose.onNodeWithText("Stop scanning").performClick()

        assertEquals(2, stops)
    }

    @Test
    fun `no stop shows while no scan runs`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}) }

        compose.onNodeWithText("Stop scanning").assertDoesNotExist()
    }

    @Test
    fun `a running scan says which phase it is in out of the total`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}) }

        compose.onNodeWithText("Photo scan · Phase 3 of 5").assertExists()
    }

    @Test
    fun `the phase number shows while the scan looks for images too`() {
        compose.setContent { ScanStatus(ScanProgress("scan", 300, 0), onScan = {}) }

        compose.onNodeWithText("Photo scan · Phase 1 of 5").assertExists()
    }

    @Test
    fun `a scan that has reported nothing yet is in the first phase`() {
        compose.setContent { ScanStatus(ScanProgress("", 0, 0), onScan = {}) }

        compose.onNodeWithText("Photo scan · Phase 1 of 5").assertExists()
    }

    @Test
    fun `the phase number keeps its own line beside the time left`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100, leftMs = 12 * 60_000L), onScan = {}) }

        compose.onNodeWithText("Photo scan · Phase 3 of 5").assertExists()
    }

    @Test
    fun `the time left shows rounded to the minute`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100, leftMs = 12 * 60_000L + 29_000), onScan = {}) }

        compose.onNodeWithText("About 12 min left in this step").assertExists()
    }

    @Test
    fun `a time left over an hour shows in hours and minutes`() {
        compose.setContent { ScanStatus(ScanProgress("embedded_detectors", 12, 100, leftMs = 95 * 60_000L), onScan = {}) }

        compose.onNodeWithText("About 1 h 35 min left in this step").assertExists()
    }

    @Test
    fun `under a minute it says less than a minute`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 99, 100, leftMs = 59_000), onScan = {}) }

        compose.onNodeWithText("Less than a minute left in this step").assertExists()
    }

    @Test
    fun `with no estimate yet no time left shows`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 1, 100), onScan = {}) }

        compose.onNodeWithText("left", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a hot phone says the scan is slower, with no number`() {
        compose.setContent { ScanStatus(ScanProgress("scan", 300, 0), onScan = {}, heat = Heat(HeatLevel.MODERATE, 12)) }

        compose.onNodeWithText(hot).assertExists()
        compose.onNodeWithText("12", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Photo scan · Phase 1 of 5").assertExists()
    }

    @Test
    fun `a severe heat says the same`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}, heat = Heat(HeatLevel.SEVERE, null)) }

        compose.onNodeWithText(hot).assertExists()
    }

    @Test
    fun `a light heat that does not slow the scan shows nothing`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}, heat = Heat(HeatLevel.LIGHT, 20)) }

        compose.onNodeWithText(hot).assertDoesNotExist()
    }

    @Test
    fun `with no reading no heat shows`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}, heat = null) }

        compose.onNodeWithText(hot).assertDoesNotExist()
    }

    @Test
    fun `the heat line does not push the rest down`() {
        var heat by mutableStateOf<Heat?>(null)
        compose.setContent { ScanStatus(ScanProgress("scan", 300, 0), onScan = {}, heat = heat) }
        val before = compose.onNodeWithText("Finding images", substring = true).fetchSemanticsNode().boundsInRoot.top

        heat = Heat(HeatLevel.SEVERE, 0)
        compose.waitForIdle()

        compose.onNodeWithText(hot).assertExists()
        assertEquals(before, compose.onNodeWithText("Finding images", substring = true).fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    @Config(qualifiers = "it")
    fun `the heat shows in Italian`() {
        compose.setContent { ScanStatus(ScanProgress("scan", 300, 0), onScan = {}, heat = Heat(HeatLevel.MODERATE, 12)) }

        compose.onNodeWithText("Il telefono è caldo, quindi la scansione è più lenta").assertExists()
        compose.onNodeWithText("Scansione delle foto · Fase 1 di 5").assertExists()
    }

    @Test
    fun `the time of the last scan shows beside Scan now`() {
        val at = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.NOVEMBER, 3, 3, 12) }.timeInMillis
        compose.setContent { ScanStatus(progress = null, onScan = {}, lastScanAt = at) }

        compose.onNodeWithText("Last scan: Nov 3", substring = true).assertExists()
        compose.onNodeWithText("Scan now").assertExists()
    }

    @Test
    fun `no time shows before the first scan`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, indexEmpty = true) }

        compose.onNodeWithText("Last scan", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Schedule opens a sheet whose confirm schedules the tab's scan, at 23 by default and without the charger`() {
        val scheduled = mutableListOf<Pair<LocalTime, Boolean>>()
        compose.setContent { ScanStatus(progress = null, onScan = {}, onSchedule = { at, charging -> scheduled += at to charging }, kind = ScanKind.VIDEOS) }

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Schedule a video scan").assertExists()
        compose.onNodeWithText("Schedule the scan").performScrollTo().performClick()

        assertEquals(listOf(LocalTime.of(23, 0) to false), scheduled)
        compose.onNodeWithText("Schedule a video scan").assertDoesNotExist()
    }

    @Test
    fun `the charger switch makes the schedule wait for the charger`() {
        val scheduled = mutableListOf<Pair<LocalTime, Boolean>>()
        compose.setContent { ScanStatus(progress = null, onScan = {}, onSchedule = { at, charging -> scheduled += at to charging }) }

        compose.onNodeWithText("Schedule").performClick()
        compose.onNodeWithText("Schedule a photo scan").assertExists()
        compose.onNodeWithText("Wait for the charger").performScrollTo().performClick()
        compose.onNodeWithText("Schedule the scan").performScrollTo().performClick()

        assertEquals(listOf(LocalTime.of(23, 0) to true), scheduled)
    }

    @Test
    fun `a scheduled scan shows its time and Cancel in place of Schedule, and Scan now stays`() {
        var cancels = 0
        compose.setContent { ScanStatus(progress = null, onScan = {}, scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = true)), onCancelSchedule = { cancels++ }) }

        compose.onNodeWithText("Photo scan · Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("Scan now").assertExists()
        compose.onNodeWithText("Schedule").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cancel the scheduled photo scan").performClick()
        assertEquals(1, cancels)
    }

    @Test
    fun `a scheduled photo scan leaves Schedule on the Videos tab, and both schedules show with a Cancel each`() {
        val cancels = mutableListOf<ScanKind>()
        compose.setContent {
            ScanStatus(
                progress = null,
                onScan = {},
                kind = ScanKind.VIDEOS,
                scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false), ScheduledScan(LocalTime.of(7, 30), ScanKind.VIDEOS, charging = true)),
                onCancelSchedule = { cancels += it },
            )
        }

        compose.onNodeWithText("Photo scan · Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithText("Video scan · Scheduled after 7:30", substring = true).assertExists()
        compose.onNodeWithText("Schedule").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cancel the scheduled video scan").performClick()
        assertEquals(listOf(ScanKind.VIDEOS), cancels)
    }

    @Test
    fun `a scheduled photo scan leaves Schedule on the Videos tab`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, kind = ScanKind.VIDEOS, scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false))) }

        compose.onNodeWithText("Schedule").assertExists()
    }

    @Test
    fun `a scheduled video scan shows on the Photos tab too`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, scheduled = listOf(ScheduledScan(LocalTime.of(7, 30), ScanKind.VIDEOS, charging = false))) }

        compose.onNodeWithText("Video scan · Scheduled after 7:30", substring = true).assertExists()
        compose.onNodeWithText("while charging", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Schedule waits while a compression runs, as Scan now does`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, compressing = true) }

        compose.onNodeWithText("Schedule").assertDoesNotExist()
    }

    @Test
    fun `Schedule hides while a scan runs`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}) }

        compose.onNodeWithText("Schedule").assertDoesNotExist()
    }

    @Test
    fun `a scheduled scan stays visible while a compression runs`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, compressing = true, scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false))) }

        compose.onNodeWithText("Photo scan · Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithContentDescription("Cancel the scheduled photo scan").assertExists()
    }

    @Test
    fun `Schedule shows on an empty index beside Scan now`() {
        compose.setContent { ScanStatus(progress = null, onScan = {}, indexEmpty = true) }

        compose.onNodeWithText("Scan now").assertExists()
        compose.onNodeWithText("Schedule").assertExists()
    }

    @Test
    fun `the daily scan shows its window on both tabs, beside a one-time schedule, and Turn off turns it off`() {
        var offs = 0
        compose.setContent {
            ScanStatus(
                progress = null,
                onScan = {},
                kind = ScanKind.VIDEOS,
                scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false)),
                daily = DailyScan(LocalTime.of(2, 0), charging = true),
                onTurnOffDaily = { offs++ },
            )
        }

        compose.onNodeWithText("Daily scan · Every day between 2:00", substring = true).assertExists()
        compose.onNodeWithText("and 6:00", substring = true).assertExists()
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("Photo scan · Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithText("Scan videos").assertExists()
        compose.onNodeWithContentDescription("Turn off the daily scan").performClick()
        assertEquals(1, offs)
    }

    @Test
    fun `Change opens the daily scan's sheet at its time and charger, and Save keeps what it shows`() {
        val changes = mutableListOf<Pair<LocalTime, Boolean>>()
        compose.setContent { ScanStatus(progress = null, onScan = {}, daily = DailyScan(LocalTime.of(3, 15), charging = false), onChangeDaily = { at, charging -> changes += at to charging }) }

        compose.onNodeWithContentDescription("Change the daily scan").performClick()
        compose.onNodeWithText("Every day, the scan starts", substring = true).assertExists()
        compose.onNodeWithText("Save").performScrollTo().performClick()

        assertEquals(listOf(LocalTime.of(3, 15) to false), changes)
    }

    @Test
    fun `the daily scan hides while a scan runs`() {
        compose.setContent { ScanStatus(ScanProgress("detectors", 12, 100), onScan = {}, daily = DailyScan(LocalTime.of(2, 0), charging = true)) }

        compose.onNodeWithText("Daily scan", substring = true).assertDoesNotExist()
    }
}
