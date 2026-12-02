package io.github.bert0ns.anteater.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.util.TimeZone

/** A MediaStore with one row, the same whatever the path, with its columns, or one that throws when [failing]. */
class DetailsMediaStore : ContentProvider() {
    companion object {
        var row: Map<String, Any> = emptyMap()
        var failing = false
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        if (failing) throw SecurityException("The volume is gone")
        val columns = projection!!
        return MatrixCursor(columns).apply {
            if (row.isNotEmpty()) addRow(columns.map { if (it == MediaStore.MediaColumns._ID) 1L else row[it] })
        }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}

/** What the sheet of a file's details reads (#568): the file, the index and MediaStore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FileDetailsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val resolver get() = context.contentResolver
    private lateinit var index: ImageIndex
    private lateinit var zone: TimeZone

    @Before
    fun setUp() {
        zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        index = ImageIndex.open(context, "details.sqlite")
        DetailsMediaStore.row = emptyMap()
        DetailsMediaStore.failing = false
        Robolectric.setupContentProvider(DetailsMediaStore::class.java, MediaStore.AUTHORITY)
    }

    @After
    fun tearDown() {
        index.close()
        TimeZone.setDefault(zone)
    }

    private fun file(name: String) = folder.newFile(name).apply {
        writeBytes(ByteArray(1234))
        setLastModified(1_700_000_000_000)
    }

    private fun details(file: File, original: File = file) = runBlocking { readFileDetails(file.path, original.path, index, resolver) }

    @Test
    fun `a photo the index has read says its size, type, sides and both dates`() {
        val photo = file("a.jpg")
        runBlocking {
            index.record(photo.toMediaRef())
            index.setMetadata(photo.path, ImageMetadata(4000, 3000, "image/jpeg", capturedAt = LocalDateTime.of(2024, 5, 1, 10, 20, 30)))
        }

        assertEquals(FileDetails(1234, 1_700_000_000_000, "image/jpeg", 4000, 3000, null, 1_714_558_830_000), details(photo))
    }

    @Test
    fun `a video the index has read says its length, and its type by its name`() {
        val video = file("a.mp4")
        runBlocking {
            index.record(video.toMediaRef(MediaType.VIDEO))
            index.setVideoMetadata(video.path, VideoMetadata(1920, 1080, 61_000, 30.0, 1, true, "video/avc", false))
        }

        assertEquals(FileDetails(1234, 1_700_000_000_000, "video/mp4", 1920, 1080, 61_000, null), details(video))
    }

    @Test
    fun `a video's date taken is its instant, whatever zone the phone is in now`() {
        val video = file("a.mp4")
        runBlocking {
            index.record(video.toMediaRef(MediaType.VIDEO))
            // Read two hours east of the UTC the phone is in now.
            index.setVideoMetadata(video.path, VideoMetadata(1920, 1080, 61_000, 30.0, 1, true, "video/avc", false, LocalDateTime.of(2024, 5, 1, 12, 20, 30), 1_714_558_830_000))
        }

        assertEquals(1_714_558_830_000, details(video).takenMillis)
    }

    @Test
    fun `a blank type and sides of zero count as unknown`() {
        val photo = file("a.jpg")
        runBlocking {
            index.record(photo.toMediaRef())
            index.setMetadata(photo.path, ImageMetadata(4000, 0, ""))
        }
        DetailsMediaStore.row = mapOf(MediaStore.MediaColumns.MIME_TYPE to " ", MediaStore.MediaColumns.WIDTH to 800, MediaStore.MediaColumns.HEIGHT to 600)

        assertEquals(FileDetails(1234, 1_700_000_000_000, "image/jpeg", 800, 600), details(photo))
    }

    @Test
    fun `MediaStore gives the length of a video no scan has read`() {
        DetailsMediaStore.row = mapOf(MediaStore.MediaColumns.DURATION to 61_000)

        assertEquals(61_000L, details(file("a.mp4")).durationMs)
    }

    @Test
    fun `the sheet shows the resolution, the length and the dates, and no line for what nothing knows`() {
        val known = FileDetails(modifiedMillis = 1_700_000_000_000, width = 4000, height = 3000, durationMs = 61_000, takenMillis = 1_714_558_830_000)
        compose.setContent {
            CompositionLocalProvider(LocalFileDetails provides { _, _ -> known }) { FileDetailsSheet("/sdcard/DCIM/a.mp4", "/sdcard/DCIM/a.mp4") {} }
        }
        compose.waitForIdle()

        compose.onNodeWithText("4000 × 3000").assertExists()
        compose.onNodeWithText("01:01").assertExists()
        compose.onNodeWithText("May 1, 2024", substring = true).assertExists()
        compose.onNodeWithText("Nov 14, 2023", substring = true).assertExists()
        compose.onNodeWithText("Size").assertDoesNotExist()
        compose.onNodeWithText("Type").assertDoesNotExist()
    }

    @Test
    fun `a file in the trash reads the index under its original path, and not the row of a compressed copy there`() {
        val original = file("a.jpg")
        val trashed = file("trashed.jpg")
        runBlocking {
            index.record(original.toMediaRef())
            index.setMetadata(original.path, ImageMetadata(4000, 3000, "image/jpeg"))
        }
        assertEquals(4000, details(trashed, original).width)

        original.writeBytes(ByteArray(99)) // a compressed copy took the path
        runBlocking {
            index.record(original.toMediaRef())
            index.setMetadata(original.path, ImageMetadata(2000, 1500, "image/jpeg"))
        }

        assertEquals(FileDetails(1234, 1_700_000_000_000, "image/jpeg"), details(trashed, original))
    }

    @Test
    fun `MediaStore fills what the index lacks, with the sides turned as the file is shown`() {
        DetailsMediaStore.row = mapOf(
            MediaStore.MediaColumns.MIME_TYPE to "image/heic",
            MediaStore.MediaColumns.WIDTH to 4000,
            MediaStore.MediaColumns.HEIGHT to 3000,
            MediaStore.MediaColumns.ORIENTATION to 90,
            MediaStore.MediaColumns.DATE_TAKEN to 1_600_000_000_000,
        )

        assertEquals(FileDetails(1234, 1_700_000_000_000, "image/heic", 3000, 4000, null, 1_600_000_000_000), details(file("a.heic")))
    }

    @Test
    fun `a MediaStore that fails leaves what the file says`() {
        DetailsMediaStore.failing = true

        assertEquals(FileDetails(1234, 1_700_000_000_000, "image/jpeg"), details(file("a.jpg")))
    }

    @Test
    fun `a file that is gone says nothing but the type of its name`() {
        assertEquals(FileDetails(mime = "image/jpeg"), details(File(folder.root, "gone.jpg")))
    }
}
