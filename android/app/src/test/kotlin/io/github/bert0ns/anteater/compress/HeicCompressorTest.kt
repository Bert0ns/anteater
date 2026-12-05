package io.github.bert0ns.anteater.compress

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Random
import java.util.concurrent.TimeUnit

private const val TAKEN = "2025:08:15 14:30:00"
private const val MTIME_NS = 1_755_268_200_123_456_789L

/**
 * Stands in for BitmapFactory and HeifWriter: the image is a JPEG or PNG in the first `mdat`, and [encode] writes what
 * HeifWriter would around it, an `irot` for the rotation and an Exif item behind `Exif\0\0`. The switches break it
 * the ways a real encoder could.
 */
private class FakeHeicCodec : HeicCodec {
    override var available = true
    var invertColors = false
    var dropRotation = false
    var dropExif = false

    /** A decoder that cannot read the file once the marker is appended. */
    var failMarked = false
    var encodes = 0

    override fun decode(file: File, sampleSize: Int): Bitmap? {
        val bytes = file.readBytes()
        if (failMarked && readHeif(bytes.asBytes()).info.marker != null) return null
        val payload = firstMdat(bytes)
        return BitmapFactory.decodeByteArray(payload, 0, payload.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }

    override fun encode(bitmap: Bitmap, out: File, quality: Int, rotation: Int, exif: ByteArray?) {
        encodes++
        val pixels = if (invertColors) invert(bitmap) else bitmap
        val jpeg = ByteArrayOutputStream().also { pixels.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        if (pixels !== bitmap) pixels.recycle()
        val irot = if (rotation == 0 || dropRotation) null else (4 - rotation / 90) % 4
        val tiff = exif?.takeUnless { dropExif }?.let {
            assertTrue("HeifWriter takes Exif\\0\\0 first", it.copyOfRange(0, 6).contentEquals("Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
            it.copyOfRange(6, it.size)
        }
        out.writeBytes(buildHeic(HeicSpec(width = bitmap.width, height = bitmap.height, irot = irot, exif = tiff, payload = jpeg, colr = nclx(2, 2), brands = listOf("heic", "mif1", "heic"))))
    }

    private fun invert(bitmap: Bitmap): Bitmap {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        for (i in pixels.indices) pixels[i] = pixels[i] xor 0x00FFFFFF
        return Bitmap.createBitmap(pixels, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class HeicCompressorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val volume by lazy { folder.newFolder("storage") }
    private val pictures by lazy { File(volume, "DCIM").apply { mkdirs() } }
    private val now = Instant.parse("2026-12-05T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val trash by lazy { AppTrash({ listOf(volume) }, clock) { } }
    private val index = memoryIndex()
    private val codec = FakeHeicCodec()
    private val compressor by lazy { Compressor(trash, index, { Long.MAX_VALUE }, clock).also { it.heicCodec = codec } }

    @After
    fun close() = index.close()

    /** Exif TIFF data with these tags, made by ExifInterface in a JPEG. */
    private fun tiff(tags: Map<String, String>): ByteArray {
        val jpeg = File(folder.root, "exif-${tags.hashCode()}.jpg")
        jpeg.writeBytes(encodedJpeg(16, 16, 90))
        ExifInterface(jpeg).apply { tags.forEach(::setAttribute) }.saveAttributes()
        val app1 = exifApp1(jpeg.readBytes().asBytes())!!
        return app1.copyOfRange(6, app1.size)
    }

    /** Reads the Exif of a HEIC by putting its TIFF data back in a JPEG. */
    private fun exifOf(file: File): ExifInterface {
        val heif = readHeif(file.readBytes().asBytes())
        return ExifInterface(ByteArrayInputStream(withExifApp1(encodedJpeg(16, 16, 90), heif.exif!!)))
    }

    /** A HEIC whose image is a lossless PNG of noise, so a lossy re-encode is smaller. */
    private fun writeHeic(name: String, width: Int = 600, height: Int = 400, irot: Int? = null, exif: ByteArray? = null, xmp: String? = null): MediaRef {
        val random = Random(7)
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            Color.rgb((x * 255 / width + random.nextInt(24)).coerceIn(0, 255), (y * 255 / height + random.nextInt(24)).coerceIn(0, 255), 96 + random.nextInt(48))
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bitmap.recycle()
        val file = File(pictures, name)
        file.writeBytes(buildHeic(HeicSpec(width = width, height = height, irot = irot, exif = exif, xmp = xmp, payload = png, thumbnail = true)))
        Files.setLastModifiedTime(file.toPath(), FileTime.from(MTIME_NS, TimeUnit.NANOSECONDS))
        return file.toMediaRef()
    }

    private fun pending() = pictures.listFiles().orEmpty().filter { it.name.startsWith(".pending-") }

    @Test
    fun `a HEIC compresses in place as a HEIC with its rotation, Exif, mtime and marker, and Undo restores it`() = runBlocking {
        val exif = tiff(
            mapOf(
                ExifInterface.TAG_DATETIME_ORIGINAL to TAKEN,
                ExifInterface.TAG_MAKE to "samsung",
                ExifInterface.TAG_ORIENTATION to ExifInterface.ORIENTATION_ROTATE_90.toString(),
                ExifInterface.TAG_PIXEL_X_DIMENSION to "600",
                ExifInterface.TAG_PIXEL_Y_DIMENSION to "400",
                ExifInterface.TAG_GPS_LATITUDE to "45/1,27/1,0/1",
                ExifInterface.TAG_GPS_LATITUDE_REF to "N",
                ExifInterface.TAG_GPS_LONGITUDE to "9/1,11/1,0/1",
                ExifInterface.TAG_GPS_LONGITUDE_REF to "E",
            ),
        )
        val original = writeHeic("20251115_143000.heic", irot = 3, exif = exif)
        val originalBytes = File(original.path).readBytes()
        index.record(original)
        index.setReviewState(original.path, ReviewState.KEPT)

        val done = compressor.compress(original, CompressionLevel.HIGH) as Compression.Done
        assertEquals(original.path, done.copy.path)
        assertTrue(done.copy.size < original.size)
        assertEquals(MTIME_NS, done.copy.mtimeNs)
        assertEquals(1, codec.encodes)
        assertEquals(emptyList<File>(), pending())

        val heif = readHeif(File(done.copy.path).readBytes().asBytes())
        assertEquals(JpegStatus.ELIGIBLE, heif.info.status)
        assertEquals(PhotoFormat.HEIC, heif.info.format)
        assertEquals(Marker(1, "high", "2026-12-05T10:00:00Z"), heif.info.marker)
        assertEquals(600 to 400, heif.width to heif.height)
        assertEquals(90, heif.rotation)

        val copied = exifOf(File(done.copy.path))
        assertEquals(TAKEN, copied.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("samsung", copied.getAttribute(ExifInterface.TAG_MAKE))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, copied.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1))
        assertEquals("N", copied.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF))
        assertEquals(45.45, copied.latLong!![0], 0.01)
        assertEquals(9.18, copied.latLong!![1], 0.01)

        val trashed = trash.trashed().single()
        assertEquals(original, trashed.original)
        assertEquals(done.copy, trashed.compressedCopy)

        assertEquals(listOf(original), Review(index, trash).restore(listOf(original)))
        assertArrayEquals(originalBytes, File(original.path).readBytes())
        assertEquals(MTIME_NS, File(original.path).toMediaRef().mtimeNs)
        assertEquals(ReviewState.KEPT, index.reviewState(original.path))
        assertNull(readPhoto(File(original.path)).marker)
    }

    @Test
    fun `an odd size is rounded down to even and the Exif pixel size follows it`() = runBlocking {
        val original = writeHeic("odd.heic", width = 601, height = 401, exif = tiff(mapOf(ExifInterface.TAG_PIXEL_X_DIMENSION to "601", ExifInterface.TAG_PIXEL_Y_DIMENSION to "401")))

        val done = compressor.compress(original, CompressionLevel.BALANCED) as Compression.Done
        val heif = readHeif(File(done.copy.path).readBytes().asBytes())
        assertEquals(600 to 400, heif.width to heif.height)
        val exif = exifOf(File(done.copy.path))
        assertEquals(600, exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, -1))
        assertEquals(400, exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, -1))
    }

    @Test
    fun `a HEIC with no Exif compresses with none`() = runBlocking {
        val original = writeHeic("plain.heic")
        val done = compressor.compress(original, CompressionLevel.SMALLEST) as Compression.Done
        assertNull(readHeif(File(done.copy.path).readBytes().asBytes()).exif)
        assertEquals(Marker(1, "smallest", "2026-12-05T10:00:00Z"), readPhoto(File(done.copy.path)).marker)
    }

    @Test
    fun `an encoder that shifts the colours, drops the rotation or drops the Exif is refused and nothing moves`() = runBlocking {
        val exif = tiff(mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to TAKEN))
        for (breakIt in listOf<FakeHeicCodec.() -> Unit>({ invertColors = true }, { dropRotation = true }, { dropExif = true })) {
            val codec = FakeHeicCodec().apply(breakIt)
            compressor.heicCodec = codec
            val original = writeHeic("broken.heic", irot = 1, exif = exif)
            val bytes = File(original.path).readBytes()

            assertEquals(Compression.Refused(Refusal.FAILED), compressor.compress(original, CompressionLevel.HIGH))
            assertEquals(1, codec.encodes)
            assertArrayEquals(bytes, File(original.path).readBytes())
            assertTrue(trash.trashed().isEmpty())
            assertEquals(emptyList<File>(), pending())
        }
    }

    @Test
    fun `a copy that no longer decodes once the marker is appended is refused and nothing moves`() = runBlocking {
        codec.failMarked = true
        val original = writeHeic("marked.heic", exif = tiff(mapOf(ExifInterface.TAG_DATETIME_ORIGINAL to TAKEN)))
        val bytes = File(original.path).readBytes()

        assertEquals(Compression.Refused(Refusal.FAILED), compressor.compress(original, CompressionLevel.HIGH))
        assertEquals(1, codec.encodes)
        assertArrayEquals(bytes, File(original.path).readBytes())
        assertEquals(MTIME_NS, File(original.path).toMediaRef().mtimeNs)
        assertTrue(trash.trashed().isEmpty())
        assertEquals(emptyList<File>(), pending())
    }

    @Test
    fun `without a HEIC encoder nothing is written`() = runBlocking {
        codec.available = false
        val original = writeHeic("no-encoder.heic")
        assertEquals(Compression.Refused(Refusal.FAILED), compressor.compress(original, CompressionLevel.HIGH))
        assertEquals(0, codec.encodes)
        assertTrue(File(original.path).exists())
        assertEquals(emptyList<File>(), pending())
    }

    @Test
    fun `a HEIC with a gain map is refused before any encode`() = runBlocking {
        val file = File(pictures, "hdr.heic").apply { writeBytes(buildHeic(HeicSpec(tmap = true))) }
        assertEquals(Compression.Refused(Refusal.GAIN_MAP_LOST), compressor.compress(file.toMediaRef(), CompressionLevel.HIGH))
        assertEquals(0, codec.encodes)
    }

    @Test
    fun `compressing a compressed HEIC again writes a fresh file with one marker`() = runBlocking {
        val original = writeHeic("twice.heic")
        val first = compressor.compress(original, CompressionLevel.HIGH) as Compression.Done
        val second = compressor.compress(first.copy, CompressionLevel.SMALLEST) as Compression.Done

        val bytes = File(second.copy.path).readBytes()
        assertEquals("smallest", readPhoto(File(second.copy.path)).marker?.level)
        assertEquals(1, String(bytes, Charsets.ISO_8859_1).windowed(9).count { it == "anteater\u0000" })
    }

    @Test
    fun `the preview writes a HEIC without a marker and leaves the original and the trash alone`() = runBlocking {
        val original = writeHeic("preview.heic", irot = 2, exif = tiff(mapOf(ExifInterface.TAG_MAKE to "samsung")))
        val bytes = File(original.path).readBytes()
        val out = File(folder.newFolder("cache"), ".pending-anteater-00000000-0000-0000-0000-000000000000.jpg")

        assertNull(compressor.preview(File(original.path), CompressionLevel.BALANCED, out))
        val heif = readHeif(out.readBytes().asBytes())
        assertEquals(JpegStatus.ELIGIBLE, heif.info.status)
        assertNull(heif.info.marker)
        assertEquals(180, heif.rotation)
        assertEquals("samsung", exifOf(out).getAttribute(ExifInterface.TAG_MAKE))
        assertArrayEquals(bytes, File(original.path).readBytes())
        assertTrue(trash.trashed().isEmpty())
    }

    @Test
    fun `the scan reads a compressed HEIC as compressed and the page lists it only with an encoder`() = runBlocking {
        val original = writeHeic("listed.heic")
        val done = compressor.compress(original, CompressionLevel.HIGH) as Compression.Done
        val info = readPhoto(File(done.copy.path))
        index.setJpeg(done.copy.path, info)
        index.setMetadata(done.copy.path, io.github.bert0ns.anteater.metadata.ImageMetadata(600, 400, "image/heif"))

        assertEquals(emptyList<String>(), index.compressible(36).map { it.path })
        val listed = index.compressible(36, heicEncoder = true).single()
        assertEquals(done.copy.path, listed.path)
        assertEquals("high", listed.info.marker?.level)
    }
}
