// Runs the HEIC compressor with the phone's own HeifWriter and decoders (#588), on synthetic files in the app's cache.
package io.github.bert0ns.anteater.compress

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.index.IndexDatabase
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.AppTrash
import kotlinx.coroutines.runBlocking
import org.hamcrest.CoreMatchers.equalTo
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ErrorCollector
import java.io.File
import java.util.Random

private const val TAG = "anteater-heic-compress"

/** Rows of quadrants, so a turn, a mirror or a colour shift shows in what a decoder sees. */
private val QUADRANTS = listOf("RG", "BW")
private val COLORS = mapOf('R' to Color.RED, 'G' to Color.GREEN, 'B' to Color.BLUE, 'W' to Color.WHITE)

private class Case(val name: String, val width: Int, val height: Int, val rotation: Int, val grid: Boolean)

private val CASES = listOf(
    Case("plain", 1280, 960, 0, grid = false),
    Case("irot90", 1280, 960, 90, grid = true),
    Case("irot180", 1280, 960, 180, grid = true),
    Case("irot270-odd", 1281, 961, 270, grid = true),
)

/**
 * Whether a HEIC written by the phone's HeifWriter reads as eligible, and whether the compressor's copy keeps the
 * rotation, the Exif and the colours (#588). Writes synthetic HEICs into the app's cache, compresses each at High
 * quality, compares what ImageDecoder shows of the original and the copy, then restores the original from the trash.
 * It touches no file of the user. Run it by hand, as `HeicRotationDeviceTest` says, with this class name:
 *
 *     ./gradlew -PapplicationIdSuffix=.heiccheck assembleDebug assembleDebugAndroidTest
 *     adb install -t app/build/outputs/apk/debug/app-debug.apk
 *     adb install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 *     adb shell am instrument -w -e class io.github.bert0ns.anteater.compress.HeicCompressorDeviceTest \
 *         io.github.bert0ns.anteater.heiccheck.test/androidx.test.runner.AndroidJUnitRunner
 *     adb logcat -d -s anteater-heic-compress:I
 */
class HeicCompressorDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val volume = File(context.cacheDir, "heic-compress-test").apply { mkdirs() }
    private val index = ImageIndex(Room.inMemoryDatabaseBuilder(context, IndexDatabase::class.java).build())
    private val trash = AppTrash({ listOf(volume) })
    private val compressor = Compressor(trash, index, { Long.MAX_VALUE })

    @get:Rule
    val errors = ErrorCollector()

    @After
    fun cleanUp() {
        index.close()
        volume.deleteRecursively()
    }

    @Test
    fun compressesHeic() = runBlocking {
        Log.i(TAG, "device ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, encoder ${PlatformHeicCodec.available}")
        assumeTrue(PlatformHeicCodec.available)
        for (case in CASES) {
            val file = File(volume, "${case.name}.heic")
            write(case, file)
            val heif = readHeif(file)
            Log.i(TAG, "${case.name} | written ${heif.info.status} ${heif.width}x${heif.height} rot ${heif.rotation} exif ${heif.exif?.size}")
            errors.checkThat("${case.name} written", heif.info.status, equalTo(JpegStatus.ELIGIBLE))
            if (heif.info.status != JpegStatus.ELIGIBLE) continue
            val before = displayed(file)
            val original = file.toMediaRef()

            val result = compressor.compress(original, CompressionLevel.HIGH)
            Log.i(TAG, "${case.name} | $result ${original.size} -> ${File(original.path).length()}")
            errors.checkThat("${case.name} compressed", result is Compression.Done, equalTo(true))
            if (result !is Compression.Done) continue

            val copy = readHeif(file)
            val after = displayed(file)
            val exif = ExifInterface(file)
            Log.i(TAG, "${case.name} | copy ${copy.width}x${copy.height} rot ${copy.rotation} marker ${copy.info.marker} | before $before after $after | taken ${exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)}")
            errors.checkThat("${case.name} rotation", copy.rotation, equalTo(heif.rotation))
            // An odd side loses its last pixel, so only the quadrants must match.
            errors.checkThat("${case.name} display", after.substringAfter(' '), equalTo(before.substringAfter(' ')))
            errors.checkThat("${case.name} exif", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), equalTo("2025:08:15 14:30:00"))
            errors.checkThat("${case.name} marker", copy.info.marker?.level, equalTo("high"))

            errors.checkThat("${case.name} undo", trash.restore(listOf(original)), equalTo(listOf(original)))
        }
    }

    /** Writes the quadrants, with some noise so a re-encode at High quality is smaller, as a HEIC at quality 100. */
    private fun write(case: Case, file: File) {
        val bitmap = Bitmap.createBitmap(case.width, case.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (y in 0..1) {
            for (x in 0..1) {
                val paint = Paint().apply { color = COLORS.getValue(QUADRANTS[y][x]) }
                canvas.drawRect(x * case.width / 2f, y * case.height / 2f, (x + 1) * case.width / 2f, (y + 1) * case.height / 2f, paint)
            }
        }
        val random = Random(1)
        for (i in 0 until case.width * case.height / 8) {
            val x = random.nextInt(case.width)
            val y = random.nextInt(case.height)
            bitmap.setPixel(x, y, bitmap.getPixel(x, y) xor 0x00101010)
        }
        val exif = exif()
        HeifWriter.Builder(file.path, case.width, case.height, HeifWriter.INPUT_MODE_BITMAP).setRotation(case.rotation).setGridEnabled(case.grid).setQuality(100).build().use {
            it.start()
            it.addBitmap(bitmap)
            it.addExifData(0, exif, 0, exif.size)
            it.stop(30_000)
        }
        bitmap.recycle()
    }

    /** An Exif block with a capture time, made by ExifInterface in a scratch JPEG. */
    private fun exif(): ByteArray {
        val jpeg = File(volume, "exif.jpg")
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        jpeg.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        ExifInterface(jpeg).apply { setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2025:08:15 14:30:00") }.saveAttributes()
        return exifApp1(jpeg.readBytes().asBytes())!!.also { jpeg.delete() }
    }

    /** What a gallery built on ImageDecoder shows: the size and the quadrant at the center of each. */
    private fun displayed(file: File): String {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        val layout = listOf(1, 3).joinToString("/") { y ->
            listOf(1, 3).joinToString("") { x ->
                val color = bitmap.getColor(bitmap.width * x / 4, bitmap.height * y / 4).convert(srgb)
                COLORS.minBy { (_, c) -> distance(color, c) }.key.toString()
            }
        }
        return "${bitmap.width}x${bitmap.height} $layout".also { bitmap.recycle() }
    }

    private fun distance(color: Color, other: Int): Float {
        val r = color.red() * 255 - Color.red(other)
        val g = color.green() * 255 - Color.green(other)
        val b = color.blue() * 255 - Color.blue(other)
        return r * r + g * g + b * b
    }
}

private fun readHeif(file: File): Heif = withBytes(file) { readHeif(it) }
