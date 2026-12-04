package io.github.bert0ns.anteater.compress

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.review.Review
import io.github.bert0ns.anteater.trash.AppTrash
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Properties
import java.util.Random
import java.util.concurrent.TimeUnit

private const val TAKEN = "2025:08:15 14:30:00"
private const val MTIME_NS = 1_755_268_200_123_456_789L

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MultiFormatCompressorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val volume by lazy { folder.newFolder("storage") }
    private val pictures by lazy { File(volume, "Pictures").apply { mkdirs() } }
    private val now = Instant.parse("2026-12-04T16:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val told = mutableListOf<List<String>>()
    private val trash by lazy { AppTrash({ listOf(volume) }, clock) { paths -> told += paths } }
    private val index = memoryIndex()

    @After
    fun close() = index.close()

    private fun noisyBitmap(width: Int, height: Int, withAlpha: Boolean = false): Bitmap {
        val random = Random(42)
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val a = if (withAlpha && x < width / 2) 128 else 255
            val r = (x * 255 / width + random.nextInt(32)).coerceIn(0, 255)
            val g = (y * 255 / height + random.nextInt(32)).coerceIn(0, 255)
            val b = (random.nextInt(64) + 64).coerceIn(0, 255)
            Color.argb(a, r, g, b)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun writePng(name: String, width: Int = 600, height: Int = 400, withAlpha: Boolean = false): MediaRef {
        val file = File(pictures, name)
        val bitmap = noisyBitmap(width, height, withAlpha)
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        Files.setLastModifiedTime(file.toPath(), FileTime.from(MTIME_NS, TimeUnit.NANOSECONDS))
        return file.toMediaRef()
    }

    private fun writeWebp(name: String, width: Int = 600, height: Int = 400, withAlpha: Boolean = false, exif: Map<String, String> = emptyMap()): MediaRef {
        val file = File(pictures, name)
        val bitmap = noisyBitmap(width, height, withAlpha)
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, it) }
        } finally {
            bitmap.recycle()
        }
        if (exif.isNotEmpty()) {
            ExifInterface(file).apply { exif.forEach(::setAttribute) }.saveAttributes()
        }
        Files.setLastModifiedTime(file.toPath(), FileTime.from(MTIME_NS, TimeUnit.NANOSECONDS))
        return file.toMediaRef()
    }

    @Test
    fun `WebP compresses in place, keeps EXIF, alpha, mtime, writes ANTR marker, and Undo restores original`() = runBlocking {
        val original = writeWebp(
            "photo.webp",
            withAlpha = true,
            exif = mapOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to TAKEN,
                ExifInterface.TAG_MAKE to "TestCam",
                ExifInterface.TAG_ORIENTATION to ExifInterface.ORIENTATION_ROTATE_90.toString(),
            ),
        )
        val originalBytes = File(original.path).readBytes()
        index.record(original)
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)

        val done = compressor.compress(original, CompressionLevel.SMALLEST) as Compression.Done
        assertEquals(original.path, done.copy.path)
        assertTrue(done.copy.size < original.size)
        assertEquals(MTIME_NS, done.copy.mtimeNs)

        val info = readPhoto(File(done.copy.path))
        assertEquals(PhotoFormat.WEBP, info.format)
        assertEquals(JpegStatus.ELIGIBLE, info.status)
        assertEquals(Marker(1, "smallest", "2026-12-04T16:00:00Z"), info.marker)

        val exif = ExifInterface(File(done.copy.path))
        assertEquals(TAKEN, exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("TestCam", exif.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1))

        val decoded = BitmapFactory.decodeFile(done.copy.path)!!
        try {
            assertEquals(600, decoded.width)
            assertEquals(400, decoded.height)
            assertTrue("alpha should be preserved on left half", Color.alpha(decoded.getPixel(10, 10)) < 200)
            assertEquals(255, Color.alpha(decoded.getPixel(500, 10)))
        } finally {
            decoded.recycle()
        }

        val review = Review(index, trash)
        assertEquals(listOf(original), review.restore(listOf(original)))
        assertArrayEquals(originalBytes, File(original.path).readBytes())
        assertEquals(MTIME_NS, File(original.path).toMediaRef().mtimeNs)
    }

    @Test
    fun `PNG compresses to sibling WebP preserving alpha, mtime, and review state, and Undo restores PNG`() = runBlocking {
        val original = writePng("screenshot.png", withAlpha = true)
        val originalBytes = File(original.path).readBytes()
        index.record(original)
        index.setReviewState(original.path, ReviewState.KEPT)
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)

        val done = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        val expectedWebp = File(pictures, "screenshot.webp")
        assertEquals(expectedWebp.path, done.copy.path)
        assertFalse(File(original.path).exists())
        assertTrue(expectedWebp.exists())
        assertTrue(done.copy.size < original.size)
        assertEquals(MTIME_NS, done.copy.mtimeNs)

        assertEquals(listOf(listOf(original.path, expectedWebp.path)), told)

        val info = readPhoto(expectedWebp)
        assertEquals(PhotoFormat.WEBP, info.format)
        assertEquals(Marker(1, "balanced", "2026-12-04T16:00:00Z"), info.marker)
        assertEquals(ReviewState.KEPT, index.reviewState(expectedWebp.path))
        assertEquals(listOf(expectedWebp.path), index.compressible(36).map { it.path })

        val decoded = BitmapFactory.decodeFile(expectedWebp.path)!!
        try {
            assertEquals(600, decoded.width)
            assertEquals(400, decoded.height)
            assertTrue(Color.alpha(decoded.getPixel(10, 10)) < 200)
        } finally {
            decoded.recycle()
        }

        // Verify compressed_path round-trips through origin.properties on disk.
        val trashed = trash.trashed().single()
        val originProps = Properties().apply { File(trashed.file.parentFile, "origin.properties").inputStream().use(::load) }
        assertEquals(expectedWebp.path, originProps.getProperty("compressed_path"))
        val reloaded = AppTrash({ listOf(volume) }, clock).trashed().single()
        assertEquals(original, reloaded.original)
        assertEquals(done.copy, reloaded.compressedCopy)

        val review = Review(index, trash)
        assertEquals(listOf(original), review.restore(listOf(original)))
        assertTrue(File(original.path).exists())
        assertFalse(expectedWebp.exists())
        assertArrayEquals(originalBytes, File(original.path).readBytes())
        assertEquals(ReviewState.KEPT, index.reviewState(original.path))
        assertEquals(ReviewState.TRASHED, index.reviewState(expectedWebp.path))
        assertEquals(listOf(original.path), index.compressible(36).map { it.path })
    }

    @Test
    fun `PNG compression refuses when sibling WebP already exists`() = runBlocking {
        val original = writePng("dup.png")
        val existing = File(pictures, "dup.webp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)

        val result = compressor.compress(original, CompressionLevel.BALANCED)
        assertEquals(Compression.Refused(Refusal.FAILED), result)
        assertTrue(File(original.path).exists())
        assertArrayEquals(byteArrayOf(1, 2, 3), existing.readBytes())
        assertTrue(trash.trashed().isEmpty())
    }

    @Test
    fun `restoring a PNG whose sibling WebP was edited is refused and leaves both untouched`() = runBlocking {
        val original = writePng("edited.png")
        index.record(original)
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)

        val done = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        val webp = File(done.copy.path)
        val editedBytes = webp.readBytes() + byteArrayOf(0x01, 0x02)
        webp.writeBytes(editedBytes)

        assertEquals(emptyList<MediaRef>(), trash.restore(listOf(original)))
        assertFalse(File(original.path).exists())
        assertArrayEquals(editedBytes, webp.readBytes())
        assertEquals(1, trash.trashed().size)
    }

    @Test
    fun `restoring a PNG when the PNG path is already taken is refused and puts the WebP copy back`() = runBlocking {
        val original = writePng("taken.png")
        index.record(original)
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)

        val done = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        val webp = File(done.copy.path)
        val webpBytes = webp.readBytes()
        val newcomer = byteArrayOf(9, 8, 7, 6)
        File(original.path).writeBytes(newcomer)

        assertEquals(emptyList<MediaRef>(), trash.restore(listOf(original)))
        assertArrayEquals(newcomer, File(original.path).readBytes())
        assertTrue(webp.exists())
        assertArrayEquals(webpBytes, webp.readBytes())
        assertEquals(1, trash.trashed().size)
    }

    @Test
    fun `cross-path swappedBefore accepts a marked sibling WebP and rejects an unrelated WebP without a marker`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val worker = TestListenableWorkerBuilder<CompressWorker>(context).build()
        val pngPath = File(pictures, "crash.png").path
        val webpFile = File(pictures, "crash.webp")
        val original = MediaRef(pngPath, size = 500_000, mtimeNs = MTIME_NS)
        val kind = BatchKind.Photos(CompressionLevel.BALANCED)

        val empty = BatchResult(total = 1, compressed = 0, refused = emptyMap(), savedBytes = 0, originals = emptyList())

        // Unrelated smaller WebP without an Anteater marker must NOT be treated as already compressed.
        val unmarked = writeWebp("crash.webp", width = 100, height = 100)
        assertTrue(unmarked.size < original.size)
        val rejected = worker.swappedBefore(original, empty, kind)
        assertNotNull(rejected)
        assertEquals(0, rejected!!.compressed)
        assertEquals(mapOf(Refusal.FAILED to 1), rejected.refused)

        // Smaller WebP with an Anteater marker IS recognized as an already-completed swap.
        webpFile.writeBytes(withWebpMarker(webpFile.readBytes(), CompressionLevel.BALANCED, now, 100, 100))
        val accepted = worker.swappedBefore(original, empty, kind)
        assertNotNull(accepted)
        assertEquals(1, accepted!!.compressed)
        assertEquals(original.size - webpFile.length(), accepted.savedBytes)
        assertEquals(listOf(original), accepted.originals)
    }

    @Test
    fun `compressing a PNG, undoing it, and compressing it again keeps the WebP row and review state`() = runBlocking {
        val original = writePng("recompress.png")
        index.record(original)
        index.setReviewState(original.path, ReviewState.KEPT)
        val compressor = Compressor(trash, index, { Long.MAX_VALUE }, clock)
        val review = Review(index, trash)

        val first = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        val restored = review.restore(listOf(original))
        assertEquals(listOf(original), restored)
        assertEquals(ReviewState.TRASHED, index.reviewState(first.copy.path))

        val second = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        assertEquals(first.copy.path, second.copy.path)

        assertTrue(runCatching { index.reviewState(original.path) }.exceptionOrNull() is NoSuchElementException)
        assertEquals(ReviewState.KEPT, index.reviewState(second.copy.path))

        val listed = index.compressible(36)
        assertEquals(listOf(second.copy.path), listed.map { it.path })
        assertNotNull(listed.single().info.marker)
    }
}
