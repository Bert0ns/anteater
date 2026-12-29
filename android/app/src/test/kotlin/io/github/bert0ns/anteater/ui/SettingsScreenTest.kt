package io.github.bert0ns.anteater.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.pipeline.DailyScan
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        // App() schedules the daily scan on the home screen.
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp") // the bar takes room from the list
    fun `the gear opens Settings, in four groups, with About last`() {
        compose.setContent {
            App()
        }

        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Settings").performClick()

        // The view model changes screen on its own scope, after it has read the retention.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Suggestions").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Detection thresholds").assertIsDisplayed()
        for (text in listOf("Scan and trash", "Keep trashed files for 30 days", "Storage", "App", "Diagnostic report")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
            compose.onNode(hasText(text) and hasAnyAncestor(hasScrollAction())).assertExists()
        }
        // android/version.properties sets the version, so it can't be a literal here.
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Version $version, privacy, licenses"))
        compose.onNodeWithText("About").assertIsDisplayed()

        compose.onNodeWithContentDescription("Back").performClick()
        // Leaving settings reloads the home screen on the view model's own scope.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Scan now").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `each row of the list opens its page`() {
        val opened = mutableListOf<Screen>()
        val state = ReviewState(hiddenFolders = listOf(HiddenFolderSummary("dot_folders", 1, 10L)))
        compose.setContent { SettingsList(state, null, SettingsActions(onOpen = { opened += it })) }

        val rows = mapOf(
            "Detection thresholds" to Screen.Thresholds,
            "Excluded folders" to Screen.ExcludedFolders,
            "Hidden app folders" to Screen.HiddenFolders,
            "Daily scan" to Screen.DailyScan,
            "Scan status" to Screen.ScanStatus,
            "Keep trashed files for 30 days" to Screen.Retention,
            "Space freed" to Screen.SpaceFreed,
            "Organize Downloads" to Screen.OrganizeDownloads,
            "Anteater's data" to Screen.AppData,
            "Appearance" to Screen.Appearance,
            "Diagnostic report" to Screen.Diagnostics,
            "About" to Screen.About,
        )
        for (row in rows.keys) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(row))
            compose.onNodeWithText(row).performClick()
        }

        assertEquals(rows.values.toList(), opened)
    }

    @Test
    fun `the rows say what each setting is set to`() {
        val state = ReviewState(
            excludedFolders = listOf("/storage/emulated/0/Pictures/Family", "/storage/emulated/0/Memes"),
            hiddenFolders = listOf(HiddenFolderSummary("dot_folders", 1, 10L)),
        )
        compose.setContent { SettingsList(state, null, SettingsActions()) }

        for (text in listOf("Balanced sensitivity", "Pictures/Family and another", "1 hidden", "Off")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun `the daily scan row says what the night analyses and when`() {
        var state by mutableStateOf(ReviewState())
        compose.setContent { SettingsList(state, DailyScan(LocalTime.of(3, 0), charging = false), SettingsActions()) }

        for ((images, videos, start) in listOf(
            Triple(true, true, "Photos and videos, between"),
            Triple(true, false, "Photos, between"),
            Triple(false, true, "Videos, between"),
            Triple(false, false, "Trash only, between"),
        )) {
            state = ReviewState(imagesAtNight = images, videosAtNight = videos)
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(start, substring = true))
            compose.onNodeWithText(start, substring = true).assertExists()
        }
    }

    @Test
    fun `the user picks how many days the trash keeps images`() {
        var days = 30
        compose.setContent {
            var chosen by remember { mutableIntStateOf(days) }
            RetentionPage(chosen, null, SettingsActions(onRetention = { chosen = it.also { days = it } }))
        }

        compose.onNode(hasText("30 days") and isSelected()).assertExists()
        compose.onNode(hasText("7 days") and isSelected()).assertDoesNotExist()
        compose.onNodeWithText("7 days").performClick()

        assertEquals(7, days)
        compose.onNode(hasText("7 days") and isSelected()).assertExists()
        compose.onNodeWithText("Uninstalling keeps the trash folder, so empty it first.").assertIsDisplayed()
    }

    @Test
    fun `lowering the retention below some trashed images asks as a setting, and says what the next scan deletes`() {
        var confirmed = 0
        var cancelled = 0
        compose.setContent {
            RetentionPage(90, RetentionChange(days = 7, expiring = 3), SettingsActions(onConfirmRetention = { confirmed++ }, onCancelRetention = { cancelled++ }))
        }

        compose.onNodeWithText("Keep files only 7 days?").assertIsDisplayed()
        compose.onNodeWithText("The next scan permanently deletes the 3 files that have been in the trash for more than 7 days. This cannot be undone.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(0, 1), listOf(confirmed, cancelled))

        compose.onNodeWithText("Confirm").performClick()
        assertEquals(listOf(1, 1), listOf(confirmed, cancelled))
    }

    @Test
    fun `About opens the open-source licenses`() {
        var opened = 0
        compose.setContent { AboutPage(onLicenses = { opened++ }) }

        compose.onNodeWithText("Open-source licenses").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun `the haptic switch is on as set and reports a change`() {
        var enabled = true
        compose.setContent { SettingsList(ReviewState(hapticsEnabled = enabled), null, SettingsActions(onHaptics = { enabled = it })) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Haptic feedback"))
        compose.onNodeWithText("Haptic feedback").assertIsOn()
        compose.onNodeWithText("Haptic feedback").performClick()

        assertEquals(false, enabled)
    }

    @Test
    fun `the switch for videos at night is on as set and reports a change`() {
        var enabled = true
        compose.setContent { DailyScanPage(null, false, enabled, SettingsActions(onVideosAtNight = { enabled = it })) }

        compose.onNodeWithText("Videos").performScrollTo().assertIsOn()
        compose.onNodeWithText("Videos").performClick()

        assertEquals(false, enabled)
    }

    @Test
    fun `the daily scan switch is off as set and reports a change`() {
        var enabled = false
        compose.setContent { DailyScanPage(null, true, true, SettingsActions(onDaily = { enabled = it })) }

        compose.onNodeWithText("Daily scan").assertIsOff()
        compose.onNodeWithText("Daily scan").performClick()

        assertEquals(true, enabled)
    }

    @Test
    fun `the daily scan's window opens its time picker`() {
        var saved: Pair<LocalTime, Boolean>? = null
        compose.setContent { DailyScanPage(DailyScan(LocalTime.of(3, 15), charging = true), true, true, SettingsActions(onChangeDaily = { at, charging -> saved = at to charging })) }

        compose.onNodeWithText("while charging", substring = true).assertExists()
        compose.onNodeWithText("Change the time").performClick()
        compose.onNodeWithText("Save").performScrollTo().performClick()

        assertEquals(LocalTime.of(3, 15) to true, saved)
    }

    @Test
    fun `the switch for images at night is on as set and reports a change`() {
        var enabled = true
        compose.setContent { DailyScanPage(null, enabled, false, SettingsActions(onImagesAtNight = { enabled = it })) }

        compose.onNodeWithText("Images").performScrollTo().assertIsOn()
        compose.onNodeWithText("Images").performClick()

        assertEquals(false, enabled)
    }

    @Test
    fun `deleting the embeddings is a strong pulse once confirmed`() {
        val feedback = RecordingHaptics()
        val given = feedback.types
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                AppDataPage(5, null, scanning = false, onDelete = {})
            }
        }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Delete the analysis data"))
        compose.onNodeWithText("Delete the analysis data").performClick()
        assertEquals(emptyList<HapticFeedbackType>(), given)
        compose.onNodeWithText("Delete").performClick()

        assertEquals(listOf(Haptic.TRASH.type), given)
    }

    @Test
    fun `About opens the website, privacy policy and source links`() {
        val opened = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                opened.add(uri)
            }
        }

        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                AboutPage(onLicenses = {})
            }
        }

        val urls = listOf("https://anteater.bertons.me", "https://anteater.bertons.me/privacy/", "https://github.com/Bert0ns/anteater")
        for (url in urls) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(url))
            compose.onNodeWithText(url).performClick()
        }
        assertEquals(urls, opened)
    }

    @Test
    fun `the excluded folders are listed and one can be removed`() {
        val removed = mutableListOf<String>()
        compose.setContent {
            ExcludedFoldersPage(listOf("/storage/emulated/0/Pictures/Family", "/storage/1A2B-3C4D/Memes"), onRemove = { removed += it })
        }

        // From the storage root, which every folder on the phone shares.
        compose.onNodeWithText("Memes").assertExists()
        compose.onNodeWithText("Pictures/Family").assertExists()
        compose.onAllNodesWithContentDescription("Remove")[0].performClick()

        assertEquals(listOf("/storage/emulated/0/Pictures/Family"), removed)
    }

    @Test
    fun `the page says when no folder is excluded`() {
        compose.setContent { ExcludedFoldersPage(emptyList(), onRemove = {}) }

        compose.onNodeWithText("No folders are excluded. Exclude one from Folders in Storage, or from an image or video at full size.").assertExists()
    }

    @Test
    fun `deleting the embeddings asks first and says when they come back`() {
        var deleted = 0
        compose.setContent { AppDataPage(120, null, scanning = false, onDelete = { deleted++ }) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Delete the analysis data"))
        compose.onNodeWithText("Analysis data for 120 images and videos. Deleting it frees space, and the files stay.").assertIsDisplayed()
        compose.onNodeWithText("Delete the analysis data").performClick()

        compose.onNodeWithText("Delete the analysis data?").assertIsDisplayed()
        compose.onNodeWithText("Anteater keeps analysis data for each image and video to find copies, documents and forwarded images. The next scans compute it again, which takes about 15 to 20 minutes for 10,000 images, and longer for videos. Your images, videos, the trash and your decisions stay as they are.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, deleted)

        compose.onNodeWithText("Delete the analysis data").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(1, deleted)
    }

    @Test
    fun `deleting the embeddings is off while a scan runs and when none are stored`() {
        compose.setContent { AppDataPage(5, null, scanning = true, onDelete = {}) }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Delete the analysis data"))
        compose.onNodeWithText("Delete the analysis data").assertIsNotEnabled()
        compose.onNodeWithText("Wait for the scan to finish.").assertIsDisplayed()
    }

    @Test
    fun `settings says when no embeddings are stored`() {
        compose.setContent { AppDataPage(0, null, scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Delete the analysis data"))
        compose.onNodeWithText("No analysis data stored.").assertIsDisplayed()
        compose.onNodeWithText("Delete the analysis data").assertIsNotEnabled()
    }

    @Test
    fun `settings lists the four sizes and the embeddings next to their delete item`() {
        compose.setContent { AppDataPage(3, StorageUse(app = 20_000_000, cache = 3_000_000, index = 1_000_000, embeddings = 5_000_000, trash = 42_000_000, images = NO_MEDIA, videos = NO_MEDIA), scanning = false, onDelete = {}) }

        for ((label, bytes) in listOf("App" to 20_000_000L, "Cache" to 3_000_000L, "Scan data" to 1_000_000L, "Files in the trash" to 42_000_000L)) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(label))
            compose.onNodeWithText(label).assertExists()
            compose.onNodeWithText(Formatter.formatShortFileSize(context, bytes), substring = true).assertExists()
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Delete the analysis data"))
        compose.onNodeWithText("Analysis data for 3 images and videos. Deleting it frees space, and the files stay.").assertExists()
        compose.onNodeWithText(Formatter.formatShortFileSize(context, 5_000_000), substring = true).assertExists()
    }

    @Test
    fun `settings shows the indexed images and videos with their space`() {
        val storage = StorageUse(app = null, cache = null, index = 0, embeddings = 0, trash = 0, images = MediaTotal(9_568, 2_500_000_000L), videos = MediaTotal(1_419, 59_800_000_000L))
        compose.setContent { AppDataPage(0, storage, scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Indexed videos"))
        compose.onNodeWithText("Indexed images").assertExists()
        compose.onNodeWithText("9568 images · ${Formatter.formatShortFileSize(context, 2_500_000_000L)}").assertExists()
        compose.onNodeWithText("1419 videos · ${Formatter.formatShortFileSize(context, 59_800_000_000L)}").assertExists()
    }

    @Test
    fun `settings shows the indexed audio with its space and how much sits in hidden app folders`() {
        val storage = StorageUse(app = null, cache = null, index = 0, embeddings = 0, trash = 0, images = NO_MEDIA, videos = NO_MEDIA, audio = MediaTotal(24_012, 1_940_000_000L), hiddenAudio = 7)
        compose.setContent { AppDataPage(0, storage, scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Indexed audio"))
        compose.onNodeWithText("24012 audio files · 1.9 GB").assertExists()
        compose.onNodeWithText("7 in hidden app folders").assertExists()
    }

    @Test
    fun `settings shows the indexed files with their space and how many sit in hidden app folders`() {
        val storage = StorageUse(app = null, cache = null, index = 0, embeddings = 0, trash = 0, images = NO_MEDIA, videos = NO_MEDIA, files = MediaTotal(25_305, 3_200_000_000L), hiddenFiles = 24_049)
        compose.setContent { AppDataPage(0, storage, scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Indexed files"))
        compose.onNodeWithText("25305 files · ${Formatter.formatShortFileSize(context, 3_200_000_000L)}").assertExists()
        compose.onNodeWithText("24049 in hidden app folders").assertExists()
    }

    @Test
    fun `settings says nothing about hidden app folders when none holds a file`() {
        val storage = StorageUse(app = null, cache = null, index = 0, embeddings = 0, trash = 0, images = NO_MEDIA, videos = NO_MEDIA, files = MediaTotal(3, 300L))
        compose.setContent { AppDataPage(0, storage, scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Indexed files"))
        compose.onNodeWithText("3 files · ${Formatter.formatShortFileSize(context, 300L)}").assertExists()
        compose.onNodeWithText("in hidden app folders", substring = true).assertDoesNotExist()
    }

    @Test
    fun `settings hides the app and cache lines when Android does not say`() {
        compose.setContent { AppDataPage(0, StorageUse(app = null, cache = null, index = 1_000_000, embeddings = 0, trash = 0, images = NO_MEDIA, videos = NO_MEDIA), scanning = false, onDelete = {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Scan data"))
        compose.onNodeWithText("Scan data").assertExists()
        compose.onNodeWithText("App").assertDoesNotExist()
        compose.onNodeWithText("Cache").assertDoesNotExist()
    }

    @Test
    fun `the list hides the hidden app folders when no rule matches`() {
        compose.setContent { SettingsList(ReviewState(), null, SettingsActions()) }

        compose.onAllNodesWithText("Hidden app folders").assertCountEquals(0)
    }

    @Test
    fun `settings lists hidden app folders with counts, sizes and switches that start on`() {
        val rules = listOf(
            HiddenFolderSummary("whatsapp_databases", 15, 620_000_000L),
            HiddenFolderSummary("whatsapp_backups", 1, 70_000L),
            HiddenFolderSummary("dot_folders", 58, 1_400_000L),
        )
        compose.setContent {
            var shown by remember { mutableStateOf(emptySet<String>()) }
            HiddenFoldersPage(
                ReviewState(hiddenFolders = rules, shownHiddenFolders = shown),
                onChange = { rule, hidden -> shown = if (hidden) shown - rule else shown + rule },
            )
        }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("WhatsApp Databases (chat backups)"))
        compose.onNodeWithText("WhatsApp Databases (chat backups)").assertIsOn()
        compose.onNodeWithText("15 files · ${Formatter.formatShortFileSize(context, 620_000_000L)}").assertExists()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("WhatsApp Backups"))
        compose.onNodeWithText("WhatsApp Backups").assertIsOn()
        compose.onNodeWithText("1 file · ${Formatter.formatShortFileSize(context, 70_000L)}").assertExists()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Folders starting with a dot"))
        compose.onNodeWithText("Folders starting with a dot").assertIsOn()
        compose.onNodeWithText("58 files · ${Formatter.formatShortFileSize(context, 1_400_000L)}").assertExists()

        compose.onNodeWithText("WhatsApp Databases (chat backups)").performClick()
        compose.onNodeWithText("WhatsApp Databases (chat backups)").assertIsOff()
        compose.onNodeWithText("WhatsApp Backups").assertIsOn()
    }

    @Test
    fun `appearance page switches theme mode and toggles dynamic colors on Android 12+`() {
        var mode = ThemeMode.SYSTEM
        var dynamic = true
        compose.setContent {
            var currentMode by remember { mutableStateOf(mode) }
            var currentDynamic by remember { mutableStateOf(dynamic) }
            AppearancePage(
                themeMode = currentMode,
                dynamicColor = currentDynamic,
                onThemeMode = {
                    currentMode = it
                    mode = it
                },
                onDynamicColor = {
                    currentDynamic = it
                    dynamic = it
                },
            )
        }

        compose.onNodeWithText("System default").assertIsDisplayed()
        compose.onNodeWithText("Light").performClick()
        assertEquals(ThemeMode.LIGHT, mode)

        compose.onNodeWithText("Dark").performClick()
        assertEquals(ThemeMode.DARK, mode)

        compose.onNodeWithText("Dynamic colors").assertIsOn()
        compose.onNodeWithText("Dynamic colors").performClick()
        compose.onNodeWithText("Dynamic colors").assertIsOff()
        assertEquals(false, dynamic)
    }

    @Test
    @Config(sdk = [30])
    fun `appearance page hides dynamic colors on Android 11`() {
        compose.setContent {
            AppearancePage(
                themeMode = ThemeMode.SYSTEM,
                dynamicColor = true,
                onThemeMode = {},
                onDynamicColor = {},
            )
        }

        compose.onNodeWithText("System default").assertIsDisplayed()
        compose.onAllNodesWithText("Dynamic colors").assertCountEquals(0)
    }

    @Test
    fun `AnteaterTheme uses steel-blue fallback palette when dynamicColor is false`() {
        var lightPalette: Palette? = null
        var darkPalette: Palette? = null
        compose.setContent {
            AnteaterTheme(dark = false, dynamicColor = false) {
                lightPalette = LocalPalette.current
            }
            AnteaterTheme(dark = true, dynamicColor = false) {
                darkPalette = LocalPalette.current
            }
        }
        compose.waitForIdle()
        assertEquals(LightPalette, lightPalette)
        assertEquals(DarkPalette, darkPalette)
    }
}

private val NO_MEDIA = MediaTotal(0, 0L)
