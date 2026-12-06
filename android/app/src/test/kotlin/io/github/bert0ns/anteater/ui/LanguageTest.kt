package io.github.bert0ns.anteater.ui

import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.bert0ns.anteater.folders.HiddenFolderSummary
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.Coverage
import io.github.bert0ns.anteater.pipeline.FailedFile
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.ranker.THRESHOLDS
import io.github.bert0ns.anteater.review.CategorySummary
import io.github.bert0ns.anteater.review.ReviewGroup
import io.github.bert0ns.anteater.review.ReviewItem
import io.github.bert0ns.anteater.review.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The two languages (docs/design.md §8): Italian from `values-it`, and the entry that opens the system's language page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguageTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val nextStarted get() = shadowOf(compose.activity).nextStartedActivity

    @Test
    @Config(qualifiers = "it")
    fun `the home screen speaks Italian, with the plural forms`() {
        compose.setContent {
            CategoryList(listOf(CategorySummary(Category.BLURRY, 1, bytes = 1_000_000), CategorySummary(Category.DOCUMENT, 3, bytes = 3_000_000)), 0, {})
        }

        compose.onNodeWithText("Sfocate").assertExists()
        compose.onNodeWithText("1 immagine · 1,0 MB").assertExists()
        compose.onNodeWithText("3 immagini · 3,0 MB").assertExists()
        compose.onAllNodesWithText("Blurry").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "it")
    fun `a favourite video is Preferito, and its dialog agrees with video in the masculine`() {
        val clip = VideoItem(MediaRef("/sdcard/Movies/clip.mp4", 1_500_000_000, 0, MediaType.VIDEO), 61_000, unreadable = false, isFavorite = true)
        compose.setContent { CompositionLocalProvider(LocalPlayerFactory provides Players().factory) { VideosScreen(listOf(clip), setOf(clip.video.path), {}, { _, _ -> }) } }

        compose.onNodeWithContentDescription("clip.mp4. Video, 01:01, 1,5 GB. Selezionato. Preferito").assertExists()
        compose.onNode(hasText("Cestina 1 video", substring = true)).performClick()
        compose.onNodeWithText("1 di questi è tra i preferiti della galleria. Spostarlo comunque nel cestino?").assertExists()
        compose.onNodeWithText("In tutto 1,5", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "it")
    fun `forwarded agrees with what it lists, Inoltrate of photos and Inoltrati of videos`() {
        val forwarded = listOf(CategorySummary(Category.FORWARDED, 2, bytes = 2_000_000))
        var photos by mutableStateOf(true)
        compose.setContent { if (photos) CategoryList(forwarded, 0, {}) else VideosTab(emptyList(), indexed = true, onOpen = {}, categories = forwarded) }

        compose.onNodeWithText("Inoltrate").assertExists()
        photos = false
        compose.onNodeWithText("Inoltrati").assertExists()
        compose.onAllNodesWithText("Inoltrate").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "it")
    fun `a threshold is named by its category, without its value`() {
        compose.setContent { ThresholdsScreen(THRESHOLDS + (Category.BLURRY to 0.7f), emptyMap(), emptyMap(), { _, _ -> }, {}) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Sfocate"))
        compose.onNodeWithText("Sfocate").assertExists()
        compose.onNodeWithText("0,70", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "it")
    fun `the scan status rows read naturally in Italian, with the category names`() {
        val coverage = listOf(Coverage("embedding", 1, analysed = 90, needed = 100), Coverage("blur", 1, analysed = 0, needed = 1), Coverage("faces", 2, analysed = 1, needed = 2))
        val report = ScanReport(1_700_000_000_000, unreadable = 1, failures = mapOf("embedding" to 2), files = listOf(FailedFile("embedding", "a.jpg")))
        compose.setContent { SettingsScreen(coverage = coverage, lastScan = report) }

        for (text in listOf("Scansioni e archiviazione", "1 file illeggibile", "2 errori nell'ultima scansione", "Dati dell'analisi", "90 di 100 immagini analizzate", "Sfocate", "0 di 1 immagine analizzata", "Volti", "1 di 2 immagini analizzate", "2 file non analizzati nell'ultima scansione")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "it")
    fun `the file names of a scan read in Italian too`() {
        val report = ScanReport(1_700_000_000_000, unreadable = 1, failures = mapOf("metadata" to 1), files = listOf(FailedFile("metadata", "b.jpg")), unreadableFiles = listOf("foto.heic"))
        compose.setContent { SettingsScreen(coverage = emptyList(), lastScan = report) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("1 file illeggibile"))
        compose.onNodeWithText("1 file illeggibile").performClick()
        for (text in listOf("Tocca per mostrare o nascondere i nomi dei file.", "Illeggibile: foto.heic", "Metadati: b.jpg")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "it")
    fun `the hidden app folders block speaks Italian`() {
        val rules = listOf(
            HiddenFolderSummary("whatsapp_databases", 15, 620_000_000L),
            HiddenFolderSummary("whatsapp_backups", 1, 70_000L),
            HiddenFolderSummary("dot_folders", 58, 1_400_000L),
        )
        compose.setContent { SettingsScreen(hiddenFolders = rules) }

        for (text in listOf("Cartelle nascoste delle app", "Database di WhatsApp (backup delle chat)", "Backup di WhatsApp", "Cartelle che iniziano con un punto", "15 file", "1 file", "58 file")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
            compose.onNodeWithText(text, substring = true).assertExists()
        }
    }

    @Test
    @Config(qualifiers = "it")
    fun `the favourite dialog gives the chosen retention in Italian`() {
        val image = MediaRef("/sdcard/DCIM/a.jpg", 1, 0)
        val page = listOf(ReviewGroup("a", listOf(ReviewItem(image, suggestTrash = true, isCandidate = true, isFavorite = true))))
        var days by mutableIntStateOf(1)
        compose.setContent { CategoryScreen(page, 1, setOf(image.path), false, {}, { _, _ -> }, {}, retentionDays = days) }

        for ((count, unit) in listOf(1 to "1 giorno", 7 to "7 giorni")) {
            days = count
            compose.onNodeWithText("Cestina 1, tieni 0").performClick()
            compose.onNodeWithText("per $unit.", substring = true).assertExists()
            compose.onNodeWithText("Annulla").performClick()
        }
    }

    @Test
    fun `settings opens the system page of the app's language`() {
        compose.setContent { SettingsScreen() }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Language"))
        compose.onNodeWithText("Language").performClick()

        val started = nextStarted
        assertEquals(Settings.ACTION_APP_LOCALE_SETTINGS, started.action)
        assertEquals(Uri.parse("package:${compose.activity.packageName}"), started.data)
    }

    @Test
    @Config(sdk = [30])
    fun `settings hides the language entry below Android 13`() {
        compose.setContent { SettingsScreen() }

        compose.onAllNodesWithText("Language").assertCountEquals(0)
        assertNull(nextStarted)
    }

    @Test
    @Config(qualifiers = "it")
    fun `the scan status failure message reads in Italian`() {
        compose.setContent { SettingsScreen(coverage = emptyList(), lastScanFailed = true) }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("L'ultimo tentativo di scansione non è riuscito."))
        compose.onNodeWithText("L'ultimo tentativo di scansione non è riuscito.").assertExists()
    }

    @Test
    @Config(qualifiers = "it")
    fun `settings and licenses read in Italian`() {
        val sample = listOf(
            LicenseNotice("yunet", "YuNet", "OpenCV Zoo / Shiqi Yu", NoticeKind.MODEL, "MIT License", "MIT"),
            LicenseNotice("lib", "androidx.core:core", "1.18.0", NoticeKind.LIBRARY, "Apache License 2.0", "Apache"),
        )
        var showLicenses by mutableStateOf(false)
        compose.setContent {
            if (showLicenses) LicensesScreen(notices = sample) else SettingsScreen()
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Licenze open source"))
        compose.onNodeWithText("Licenze open source").assertExists()

        showLicenses = true
        compose.onNodeWithText("Modelli").assertExists()
        compose.onNodeWithText("Librerie").assertExists()
    }
}
