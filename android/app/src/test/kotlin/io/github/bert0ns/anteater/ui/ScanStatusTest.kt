package io.github.bert0ns.anteater.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class ScanStatusTest {
    @get:Rule
    val compose = createComposeRule()

    private val hot = "The phone is hot, so the scan is slower"

    private fun showSheet(
        progress: ScanProgress? = null,
        heat: Heat? = null,
        compressing: Boolean = false,
        imagesLastScanAt: Long? = null,
        videosLastScanAt: Long? = null,
        scheduled: List<ScheduledScan> = emptyList(),
        daily: DailyScan? = null,
        onScanImages: () -> Unit = {},
        onScanVideos: () -> Unit = {},
        onStop: () -> Unit = {},
        onSchedule: (ScanKind, LocalTime, Boolean) -> Unit = { _, _, _ -> },
        onCancelSchedule: (ScanKind) -> Unit = {},
        onToggleDaily: (Boolean) -> Unit = {},
        onOpenDaily: () -> Unit = {},
    ) {
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = progress,
                    heat = heat,
                    compressing = compressing,
                    imagesLastScanAt = imagesLastScanAt,
                    videosLastScanAt = videosLastScanAt,
                    scheduled = scheduled,
                    daily = daily,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = onScanImages,
                    onScanVideos = onScanVideos,
                    onStop = onStop,
                    onSchedule = onSchedule,
                    onCancelSchedule = onCancelSchedule,
                    onToggleDaily = onToggleDaily,
                    onOpenDaily = onOpenDaily,
                )
            }
        }
    }

    @Test
    fun `an empty index points to Scan now on Clean, which starts a scan`() {
        val scans = mutableListOf<ScanKind>()
        compose.setContent {
            AnteaterTheme {
                CleanScreen(
                    state = ReviewState(cleanLoaded = true, indexEmpty = true),
                    progress = null,
                    heat = null,
                    compressing = false,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onSelectTab = {},
                    onOpenCategory = { _, _ -> },
                    onScanImages = { scans += ScanKind.IMAGES },
                    onScanVideos = { scans += ScanKind.VIDEOS },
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

        compose.onNodeWithText("Scan now").performClick()
        assertEquals(listOf(ScanKind.IMAGES), scans)
    }

    @Test
    fun `Scan now and Scan videos wait while a compression runs`() {
        showSheet(compressing = true)

        compose.onNodeWithText("Scan now").assertIsNotEnabled()
        compose.onNodeWithText("Scan videos").assertIsNotEnabled()
        compose.onNodeWithText("A compression is running. Scan now comes back when it ends.").assertExists()
    }

    @Test
    fun `the scan sheet starts both photo and video scans, and shows progress while running`() {
        var imageScans = 0
        var videoScans = 0
        var progress by mutableStateOf<ScanProgress?>(null)
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = progress,
                    heat = null,
                    compressing = false,
                    imagesLastScanAt = null,
                    videosLastScanAt = null,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = { imageScans++ },
                    onScanVideos = { videoScans++ },
                    onStop = {},
                    onSchedule = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                )
            }
        }

        compose.onNodeWithText("Scan now").assertIsEnabled().performClick()
        compose.onNodeWithText("Scan videos").assertIsEnabled().performClick()
        assertEquals(1, imageScans)
        assertEquals(1, videoScans)

        progress = ScanProgress("detectors", 12, 100)

        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        compose.onNodeWithText("Analyzing the images, stage 3 of 5").assertExists()
        compose.onNodeWithText("12 of 100", substring = true).assertExists()
        compose.onNodeWithText("Stop scanning").assertExists()
    }

    @Test
    fun `a running video scan shows its phases and video-specific hint`() {
        var progress by mutableStateOf(ScanProgress("scan", 300, 0, kind = ScanKind.VIDEOS))
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = progress,
                    heat = null,
                    compressing = false,
                    imagesLastScanAt = null,
                    videosLastScanAt = null,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = {},
                    onScanVideos = {},
                    onStop = {},
                    onSchedule = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                )
            }
        }

        compose.onAllNodesWithText("Videos").assertCountEquals(2) // the running scan and the card that schedules the next
        compose.onNodeWithText("Looking for videos, stage 1 of 4").assertExists()
        compose.onNodeWithText("Files found: 300 so far").assertExists()
        compose.onNodeWithText("You can leave the app or review what it already found.").assertExists()

        progress = ScanProgress(VIDEO_METADATA_STEP, 40, 1_400, kind = ScanKind.VIDEOS)

        compose.onNodeWithText("Reading the videos, stage 2 of 4").assertExists()
        compose.onNodeWithText("40 of 1,400", substring = true).assertExists()
        compose.onNodeWithText("Stop scanning").assertExists()

        progress = ScanProgress(VIDEO_FRAMES_STEP, 3, 1_400, kind = ScanKind.VIDEOS)

        compose.onNodeWithText("Looking at the frames, stage 3 of 4").assertExists()
        compose.onNodeWithText("3 of 1,400", substring = true).assertExists()
    }

    @Test
    fun `a video scan that waits to start shows as starting with its Stop`() {
        showSheet(progress = ScanProgress("", 0, 0, kind = ScanKind.VIDEOS, waiting = true))

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("Starting…").assertExists()
        compose.onNodeWithText("Stop scanning").assertExists()
    }

    @Test
    fun `a running scan can be stopped from the scan sheet in every phase`() {
        var stops = 0
        var progress by mutableStateOf(ScanProgress("scan", 300, 0))
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = progress,
                    heat = null,
                    compressing = false,
                    imagesLastScanAt = null,
                    videosLastScanAt = null,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = {},
                    onScanVideos = {},
                    onStop = { stops++ },
                    onSchedule = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                )
            }
        }

        compose.onNodeWithText("Stop scanning").performClick()
        progress = ScanProgress("detectors", 12, 100)
        compose.onNodeWithText("Stop scanning").performClick()

        assertEquals(2, stops)
    }

    @Test
    fun `the next scan of either kind can be scheduled while a scan runs, but not started`() {
        val scheduled = mutableListOf<ScanKind>()
        showSheet(progress = ScanProgress("detectors", 12, 100), onSchedule = { kind, _, _ -> scheduled += kind })

        compose.onNodeWithText("Scan now").assertDoesNotExist()
        compose.onNodeWithText("Scan videos").assertDoesNotExist()
        for (card in 0..1) {
            compose.onAllNodesWithText("Schedule")[card].performScrollTo().performClick()
            compose.onNodeWithText("Schedule the scan").performScrollTo().performClick()
        }

        assertEquals(listOf(ScanKind.IMAGES, ScanKind.VIDEOS), scheduled)
    }

    @Test
    fun `a scheduled scan shows with its Cancel while another scan runs`() {
        val cancelled = mutableListOf<ScanKind>()
        showSheet(
            progress = ScanProgress("detectors", 12, 100),
            scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.VIDEOS, charging = false)),
            onCancelSchedule = { cancelled += it },
        )

        compose.onNodeWithContentDescription("Cancel the scheduled video scan").performScrollTo().performClick()

        assertEquals(listOf(ScanKind.VIDEOS), cancelled)
    }

    @Test
    fun `a scheduled photo scan leaves the videos their Schedule`() {
        showSheet(scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false)))

        compose.onAllNodesWithText("Schedule").assertCountEquals(1)
        compose.onNodeWithContentDescription("Cancel the scheduled video scan").assertDoesNotExist()
    }

    @Test
    fun `no stop shows while no scan runs`() {
        showSheet(progress = null)

        compose.onNodeWithText("Stop scanning").assertDoesNotExist()
    }

    @Test
    fun `the time left shows rounded to the minute, hours, or under a minute`() {
        var progress by mutableStateOf(ScanProgress("detectors", 12, 100, leftMs = 12 * 60_000L + 29_000))
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = progress,
                    heat = null,
                    compressing = false,
                    imagesLastScanAt = null,
                    videosLastScanAt = null,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = {},
                    onScanVideos = {},
                    onStop = {},
                    onSchedule = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                )
            }
        }

        compose.onNodeWithText("about 12 min for this step", substring = true).assertExists()

        progress = ScanProgress("embedded_detectors", 12, 100, leftMs = 95 * 60_000L)
        compose.onNodeWithText("about 1 h 35 min for this step", substring = true).assertExists()

        progress = ScanProgress("detectors", 99, 100, leftMs = 59_000)
        compose.onNodeWithText("< 1 min for this step", substring = true).assertExists()

        progress = ScanProgress("detectors", 1, 100)
        compose.onNodeWithText("left", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a hot phone says the scan is slower with no number, while light heat shows nothing`() {
        var heat by mutableStateOf<Heat?>(Heat(HeatLevel.MODERATE, 12))
        compose.setContent {
            AnteaterTheme {
                ScanSheet(
                    progress = ScanProgress("scan", 300, 0),
                    heat = heat,
                    compressing = false,
                    imagesLastScanAt = null,
                    videosLastScanAt = null,
                    scheduled = emptyList(),
                    daily = null,
                    openFold = false,
                    onDismiss = {},
                    onScanImages = {},
                    onScanVideos = {},
                    onStop = {},
                    onSchedule = { _, _, _ -> },
                    onCancelSchedule = {},
                    onToggleDaily = {},
                    onOpenDaily = {},
                )
            }
        }

        compose.onNodeWithText(hot).assertExists()
        compose.onNodeWithText("12", substring = true).assertDoesNotExist()

        heat = Heat(HeatLevel.SEVERE, null)
        compose.onNodeWithText(hot).assertExists()

        heat = Heat(HeatLevel.LIGHT, 20)
        compose.onNodeWithText(hot).assertDoesNotExist()

        heat = null
        compose.onNodeWithText(hot).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "it")
    fun `the heat shows in Italian`() {
        showSheet(progress = ScanProgress("scan", 300, 0), heat = Heat(HeatLevel.MODERATE, 12))

        compose.onNodeWithText("Il telefono è caldo, quindi la scansione è più lenta").assertExists()
        compose.onNodeWithText("Ricerca di immagini, fase 1 di 5").assertExists()
    }

    @Test
    fun `the time of the last scan shows in the scan sheet, or never done before the first scan`() {
        val at = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 3, 3, 12) }.timeInMillis
        showSheet(imagesLastScanAt = at, videosLastScanAt = null)

        compose.onNodeWithText("Last scan: Nov 3", substring = true).assertExists()
        compose.onNodeWithText("Last scan: never done", substring = true).assertExists()
    }

    @Test
    fun `Schedule opens a sheet whose confirm schedules the scan at 23 by default and supports the charger switch`() {
        val scheduled = mutableListOf<Triple<ScanKind, LocalTime, Boolean>>()
        showSheet(onSchedule = { kind, at, charging -> scheduled += Triple(kind, at, charging) })

        compose.onAllNodesWithText("Schedule")[0].performClick()
        compose.onNodeWithText("Schedule a photo scan").assertExists()
        compose.onNodeWithText("Wait for the charger").performScrollTo().performClick()
        compose.onNodeWithText("Schedule the scan").performScrollTo().performClick()

        assertEquals(listOf(Triple(ScanKind.IMAGES, LocalTime.of(23, 0), true)), scheduled)
        compose.onNodeWithText("Schedule a photo scan").assertDoesNotExist()
    }

    @Test
    fun `a scheduled scan shows its time and Cancel in place of Schedule, and both schedules can cancel independently`() {
        val cancels = mutableListOf<ScanKind>()
        showSheet(
            scheduled = listOf(
                ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = true),
                ScheduledScan(LocalTime.of(7, 30), ScanKind.VIDEOS, charging = false),
            ),
            onCancelSchedule = { cancels += it },
        )

        compose.onNodeWithText("Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("Scheduled after 7:30", substring = true).assertExists()
        compose.onNodeWithText("Schedule").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cancel the scheduled video scan").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Cancel the scheduled photo scan").performScrollTo().performClick()

        assertEquals(listOf(ScanKind.VIDEOS, ScanKind.IMAGES), cancels)
    }

    @Test
    fun `a scheduled scan stays visible while a compression runs`() {
        showSheet(
            compressing = true,
            scheduled = listOf(ScheduledScan(LocalTime.of(23, 0), ScanKind.IMAGES, charging = false)),
        )

        compose.onNodeWithText("Scheduled after 11:00", substring = true).assertExists()
        compose.onNodeWithContentDescription("Cancel the scheduled photo scan").assertExists()
    }

    @Test
    fun `the daily scan row shows its window, toggles off, and opens the daily scan page on tap`() {
        val toggles = mutableListOf<Boolean>()
        var opened = 0
        showSheet(
            daily = DailyScan(LocalTime.of(3, 15), charging = true),
            onToggleDaily = { toggles += it },
            onOpenDaily = { opened++ },
        )

        compose.onNodeWithText("3:15", substring = true).assertExists()
        compose.onNodeWithText("7:15", substring = true).assertExists()
        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithContentDescription("Daily scan").performScrollTo().performClick()
        assertEquals(listOf(false), toggles)

        compose.onNodeWithText("Daily scan").performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
