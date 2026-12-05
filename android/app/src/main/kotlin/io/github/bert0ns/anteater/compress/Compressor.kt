// Recompresses a JPEG, WebP, PNG or HEIC photo the user keeps and swaps it in through the trash (docs/design.md §9).
package io.github.bert0ns.anteater.compress

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.metadata.readMetadata
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.tracing.traceSuspend
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Swap
import io.github.bert0ns.anteater.trash.copyFileFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Why a photo was not compressed at a level, for the UI to say. The original is untouched, except with [LEFT_IN_TRASH]. */
enum class Refusal : CompressRefusal {
    /** The new file is not smaller than the original. */
    NOT_SMALLER,

    /** The phone has too little free memory for this photo at this level. */
    LOW_MEMORY,

    /** The photo has a gain map the decoded or scaled bitmap or the written copy lost, so it would come out as SDR. */
    GAIN_MAP_LOST,

    /** Anything else: the file could not be read, written or swapped, or it changed since its scan. */
    FAILED,

    /** The swap failed halfway and the original could not be put back: it is in the Anteater trash, to restore from there. */
    LEFT_IN_TRASH,
}

sealed interface Compression {
    /** The compressed copy, now at the target path. The original is in the trash. [favorite]: the original was marked in the gallery, the copy is not. */
    data class Done(val copy: MediaRef, val favorite: Boolean = false) : Compression

    data class Refused(val reason: Refusal) : Compression
}

class Compressor(
    private val trash: AppTrash,
    private val index: ImageIndex,
    /** `availMem − threshold` from `ActivityManager.getMemoryInfo`, read for each photo. */
    private val freeMemory: () -> Long,
    private val clock: Clock = Clock.systemUTC(),
) {
    /** Robolectric decodes no gain map, so a test swaps this to reach the check on the written copy. */
    internal var bitmapKeepsGainMap: (Bitmap) -> Boolean = { it.keepsGainMap() }

    /** Robolectric has no HEVC codec, so a test swaps this for a fake. */
    internal var heicCodec: HeicCodec = PlatformHeicCodec

    /**
     * Writes a compressed copy of [image] next to it, then moves the original to the trash and the copy to its target
     * path (the original's path for JPEG, WebP and HEIC, or `.webp` in the same folder for PNG).
     * The index keeps the row's review state and drops its signals, so the next scan analyzes the copy again.
     * Not cancellable, so the files and the index always change together.
     */
    suspend fun compress(image: MediaRef, level: CompressionLevel): Compression = withContext(Dispatchers.IO + NonCancellable) {
        val original = File(image.path)
        val info = runCatching { readPhoto(original) }.getOrNull() ?: return@withContext Compression.Refused(Refusal.FAILED)
        if (info.status != JpegStatus.ELIGIBLE) return@withContext Compression.Refused(Refusal.FAILED)
        if (info.gainMap && info.format != PhotoFormat.JPEG) return@withContext Compression.Refused(Refusal.GAIN_MAP_LOST)

        val target = targetFileFor(original, info.format)
        if (target != original && target.exists()) return@withContext Compression.Refused(Refusal.FAILED)

        val copy = copyFileFor(original, extension = outputExtension(info.format))
        val refusal = try {
            write(original, image, info, copy, level) ?: Refusal.NOT_SMALLER.takeIf { copy.length() >= image.size }
        } catch (_: OutOfMemoryError) {
            Refusal.LOW_MEMORY
        } catch (_: Exception) {
            Refusal.FAILED
        }
        if (refusal != null) {
            trash.discardCopy(copy)
            return@withContext Compression.Refused(refusal)
        }
        when (val swap = trash.replaceWithCopy(image, copy, target)) {
            Swap.Untouched -> Compression.Refused(Refusal.FAILED)
            Swap.LeftInTrash -> {
                // Like any trashed image, so the next scan does not forget the row of a file it no longer finds.
                runCatching { index.setReviewState(image.path, ReviewState.TRASHED) }
                Compression.Refused(Refusal.LEFT_IN_TRASH)
            }
            is Swap.Swapped -> {
                // The files are swapped already. If the index cannot follow, the next scan records the copy.
                runCatching {
                    if (swap.copy.path == image.path) {
                        index.record(swap.copy)
                    } else {
                        index.replaceCompressedPath(image.path, swap.copy)
                    }
                    showBeforeScan(index, swap.copy.path)
                }
                Compression.Done(swap.copy, swap.favorite)
            }
        }
    }

    /**
     * Compresses [original] at [level] into [out] the way [compress] would, with the EXIF and SEF trailer but no marker,
     * and touches nothing else: the original, the trash and the index stay as they are. For the compress summary's
     * before and after. One at a time, like a compression. Cancellable between the decode, the scale and the
     * encode, since the bitmap calls themselves cannot be interrupted. [out] is deleted, through the trash, when
     * the preview refuses, fails or is cancelled, so it must be named by [copyFileFor].
     */
    suspend fun preview(original: File, level: CompressionLevel, out: File): Refusal? = previews.withLock {
        // Inside the lock, so the section is the work and not the wait for the preview before it.
        traceSuspend("Compressor.preview") {
            withContext(Dispatchers.IO) {
                // Until it ends well, [out] is not worth keeping: a throw or a cancel leaves this as it is.
                var refusal: Refusal? = Refusal.FAILED
                try {
                    refusal = try {
                        val info = readPhoto(original)
                        if (info.status != JpegStatus.ELIGIBLE) {
                            Refusal.FAILED
                        } else if (info.gainMap && info.format != PhotoFormat.JPEG) {
                            Refusal.GAIN_MAP_LOST
                        } else {
                            val encoded = encode(original, info, out, level) { ensureActive() }
                            if (encoded.refusal != null) {
                                encoded.refusal
                            } else if (info.format == PhotoFormat.HEIC && !looksAlike(out, encoded)) {
                                Refusal.FAILED
                            } else {
                                ensureActive()
                                // A HEIC's Exif goes in with the encode, since ExifInterface cannot save a HEIC.
                                if (info.format != PhotoFormat.HEIC) copyExif(original, out, encoded.width, encoded.height, strict = info.format == PhotoFormat.JPEG)
                                if (info.format == PhotoFormat.JPEG) appendSef(original, out, encoded.sameSize)
                                Refusal.NOT_SMALLER.takeIf { out.length() >= original.length() }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: OutOfMemoryError) {
                        Refusal.LOW_MEMORY
                    } catch (_: Exception) {
                        Refusal.FAILED
                    }
                    refusal
                } finally {
                    if (refusal != null) trash.discardCopy(out)
                }
            }
        }
    }

    private val previews = Mutex()

    private fun write(original: File, image: MediaRef, info: JpegInfo, copy: File, level: CompressionLevel): Refusal? {
        val encoded = encode(original, info, copy, level)
        if (encoded.refusal != null) return encoded.refusal
        when (info.format) {
            PhotoFormat.JPEG -> {
                copyExif(original, copy, encoded.width, encoded.height, strict = true)
                copy.writeBytes(withMarker(copy.readBytes(), markerSegment(level, clock.instant())))
                appendSef(original, copy, encoded.sameSize)
                if (!decodeBoundsOk(copy, encoded.width, encoded.height)) return Refusal.FAILED
                val written = readPhoto(copy)
                if (written.status != JpegStatus.ELIGIBLE || written.marker == null) return Refusal.FAILED
                if (info.gainMap && !written.gainMap) return Refusal.GAIN_MAP_LOST
            }
            PhotoFormat.WEBP, PhotoFormat.PNG -> {
                copyExif(original, copy, encoded.width, encoded.height, strict = false)
                copy.writeBytes(withWebpMarker(copy.readBytes(), level, clock.instant(), encoded.width, encoded.height))
                if (!decodeBoundsOk(copy, encoded.width, encoded.height)) return Refusal.FAILED
                val written = readPhoto(copy)
                if (written.status != JpegStatus.ELIGIBLE || written.marker == null) return Refusal.FAILED
            }
            PhotoFormat.HEIC -> {
                // encodeHeic wrote the Exif and checked the size and the rotation. The decode is checked on the
                // file as it will take the path, marker included.
                copy.appendBytes(withBytes(copy) { heifMarkerBox(it, level, clock.instant()) })
                val written = readPhoto(copy)
                if (written.status != JpegStatus.ELIGIBLE || written.marker == null) return Refusal.FAILED
                if (!looksAlike(copy, encoded)) return Refusal.FAILED
            }
        }
        Files.setLastModifiedTime(copy.toPath(), FileTime.from(image.mtimeNs, TimeUnit.NANOSECONDS))
        return null
    }

    /** What [encode] wrote: its size and whether it is the original's, or the reason it did not. */
    private class Encoded(val width: Int = 0, val height: Int = 0, val sameSize: Boolean = false, val refusal: Refusal? = null, val colors: FloatArray? = null)

    /** Decodes [original] at [level]'s size and writes the encoded image to [copy], with gain map checks. */
    private fun encode(original: File, info: JpegInfo, copy: File, level: CompressionLevel, checkActive: () -> Unit = {}): Encoded {
        if (info.format == PhotoFormat.HEIC) return encodeHeic(original, copy, level, checkActive)
        val gainMap = info.gainMap
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(original.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Encoded(refusal = Refusal.FAILED)
        val target = target(bounds.outWidth, bounds.outHeight, level)
        val sample = target.sampleSize
        val decodedBytes = ceilDiv(bounds.outWidth, sample).toLong() * ceilDiv(bounds.outHeight, sample) * 4
        if (decodedBytes * 5 / 2 > freeMemory()) return Encoded(refusal = Refusal.LOW_MEMORY)

        var bitmap = BitmapFactory.decodeFile(original.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return Encoded(refusal = Refusal.FAILED)
        val width: Int
        val height: Int
        try {
            checkActive()
            if (gainMap && !bitmapKeepsGainMap(bitmap)) return Encoded(refusal = Refusal.GAIN_MAP_LOST)
            if (bitmap.width != target.width || bitmap.height != target.height) {
                val scaled = bitmap.scale(target.width, target.height)
                bitmap.recycle()
                bitmap = scaled
                checkActive()
                if (gainMap && !bitmapKeepsGainMap(bitmap)) return Encoded(refusal = Refusal.GAIN_MAP_LOST)
            }
            width = bitmap.width
            height = bitmap.height
            checkActive()
            val compressFormat = if (info.format == PhotoFormat.JPEG) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.WEBP_LOSSY
            if (!copy.outputStream().use { bitmap.compress(compressFormat, level.quality, it) }) return Encoded(refusal = Refusal.FAILED)
        } finally {
            bitmap.recycle()
        }
        if (gainMap && !readPhoto(copy).gainMap) return Encoded(refusal = Refusal.GAIN_MAP_LOST)
        return Encoded(width, height, sameSize = width == bounds.outWidth && height == bounds.outHeight)
    }

    /**
     * Decodes the HEIC [original]'s coded pixels at [level]'s size and writes them to [copy] as a HEIC with the
     * original's `irot` rotation and Exif (§9). Refuses unless the copy reads back as an eligible HEIC of that size
     * and rotation and keeps the Exif it was given. Returns the [colorGrid] of the bitmap it encoded, for [looksAlike].
     */
    private fun encodeHeic(original: File, copy: File, level: CompressionLevel, checkActive: () -> Unit): Encoded {
        val codec = heicCodec
        val heif = withBytes(original) { readHeif(it) }
        if (!codec.available || heif.info.status != JpegStatus.ELIGIBLE || heif.info.gainMap) return Encoded(refusal = Refusal.FAILED)
        val target = target(heif.width, heif.height, level)
        // HEVC codes 4:2:0 in pairs of pixels, so an odd side would need a crop the encoder may not write.
        val width = target.width and 1.inv()
        val height = target.height and 1.inv()
        if (width <= 0 || height <= 0) return Encoded(refusal = Refusal.FAILED)
        val sample = target.sampleSize
        val decodedBytes = ceilDiv(heif.width, sample).toLong() * ceilDiv(heif.height, sample) * 4
        if (decodedBytes * 5 / 2 > freeMemory()) return Encoded(refusal = Refusal.LOW_MEMORY)

        var bitmap = codec.decode(original, sample) ?: return Encoded(refusal = Refusal.FAILED)
        val colors: FloatArray
        val exif: ByteArray?
        try {
            checkActive()
            // A decoder that applied the irot would turn the copy twice; one that kept a wide gamut would lose it.
            val landscape = heif.width >= heif.height
            if ((bitmap.width >= bitmap.height) != landscape && heif.width != heif.height) return Encoded(refusal = Refusal.FAILED)
            if (bitmap.colorSpace?.isSrgb == false) return Encoded(refusal = Refusal.FAILED)
            if (bitmap.width != width || bitmap.height != height) {
                val scaled = bitmap.scale(width, height)
                bitmap.recycle()
                bitmap = scaled
            }
            checkActive()
            colors = colorGrid(bitmap)
            exif = heif.exif?.let { heicExif(it, copy, width, height) }
            checkActive()
            codec.encode(bitmap, copy, level.quality, heif.rotation, exif)
        } finally {
            bitmap.recycle()
        }
        val written = withBytes(copy) { readHeif(it) }
        if (written.info.status != JpegStatus.ELIGIBLE || written.width != width || written.height != height || written.rotation != heif.rotation) return Encoded(refusal = Refusal.FAILED)
        if (exif != null && written.exif == null) return Encoded(refusal = Refusal.FAILED)
        return Encoded(width, height, sameSize = width == heif.width && height == heif.height, colors = colors)
    }

    /**
     * The Exif block HeifWriter takes, from the original's Exif [tiff]: copied as [copyExif] copies a JPEG's, through
     * two scratch JPEGs next to [near], since ExifInterface cannot save a HEIC. Null when it holds no tag to copy.
     */
    private fun heicExif(tiff: ByteArray, near: File, width: Int, height: Int): ByteArray? {
        val source = copyFileFor(near, extension = "jpg")
        val target = copyFileFor(near, extension = "jpg")
        try {
            val blank = blankJpeg()
            source.writeBytes(withExifApp1(blank, tiff))
            target.writeBytes(blank)
            if (!copyExif(source, target, width, height, strict = true)) return null
            return checkNotNull(withBytes(target) { exifApp1(it) }) { "the Exif was not saved" }
        } finally {
            trash.discardCopy(source)
            trash.discardCopy(target)
        }
    }

    /**
     * Decodes the HEIC [copy] small and compares its colours with those of the bitmap [encoded] was written from,
     * which catches an encoder that turns, shifts or garbles them, and a copy that does not decode at all.
     */
    private fun looksAlike(copy: File, encoded: Encoded): Boolean {
        val expected = encoded.colors ?: return false
        var sample = 1
        while (minOf(encoded.width, encoded.height) / (sample * 2) >= CHECK_SIDE) sample *= 2
        val decoded = heicCodec.decode(copy, sample) ?: return false
        try {
            if (decoded.width < 1 || decoded.height < 1) return false
            val colors = colorGrid(decoded)
            return colors.indices.sumOf { abs(colors[it] - expected[it]).toDouble() } / colors.size <= MAX_COLOR_DIFFERENCE
        } finally {
            decoded.recycle()
        }
    }

    companion object {
        fun forDevice(context: Context, trash: AppTrash, index: ImageIndex): Compressor {
            val activities = context.getSystemService(ActivityManager::class.java)
            return Compressor(trash, index, freeMemory = {
                val memory = ActivityManager.MemoryInfo().also(activities::getMemoryInfo)
                memory.availMem - memory.threshold
            })
        }
    }
}

private fun outputExtension(format: PhotoFormat): String = when (format) {
    PhotoFormat.JPEG -> "jpg"
    PhotoFormat.WEBP, PhotoFormat.PNG -> "webp"
    PhotoFormat.HEIC -> "heic"
}

/** The side, in pixels, the copy's check decodes at least: enough that a grid cell averages many pixels. */
private const val CHECK_SIDE = 256

/** Cells per side of [colorGrid]. */
private const val GRID = 16

/**
 * The most the mean colour of a grid cell may differ, averaged over the cells and channels, out of 255. Re-encoding
 * moves a 16 × 16 grid's means by a level or two; a turned, mirrored, range-shifted or garbled image by far more.
 */
private const val MAX_COLOR_DIFFERENCE = 8.0

/** The mean red, green and blue of each cell of a [GRID] × [GRID] grid over [bitmap], row by row. */
internal fun colorGrid(bitmap: Bitmap): FloatArray {
    val width = bitmap.width
    val height = bitmap.height
    val sums = DoubleArray(GRID * GRID * 3)
    val counts = IntArray(GRID * GRID)
    val row = IntArray(width)
    for (y in 0 until height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        val cellRow = y * GRID / height * GRID
        for (x in 0 until width) {
            val cell = cellRow + x * GRID / width
            val c = row[x]
            sums[cell * 3] += (c shr 16 and 0xFF).toDouble()
            sums[cell * 3 + 1] += (c shr 8 and 0xFF).toDouble()
            sums[cell * 3 + 2] += (c and 0xFF).toDouble()
            counts[cell]++
        }
    }
    return FloatArray(sums.size) { if (counts[it / 3] == 0) 0f else (sums[it] / counts[it / 3]).toFloat() }
}

/** A small JPEG with no Exif, to hold a HEIC's Exif while ExifInterface edits it. */
private fun blankJpeg(): ByteArray {
    val bitmap = createBitmap(8, 8)
    return try {
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 50, it) }.toByteArray()
    } finally {
        bitmap.recycle()
    }
}

internal fun decodeBoundsOk(file: File, expectedWidth: Int, expectedHeight: Int): Boolean {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return bounds.outWidth == expectedWidth && bounds.outHeight == expectedHeight
}

/**
 * Appends to [copy] the SEF entries of [original] that it keeps (§9), last, after the marker and any gain map: the
 * trailer's offsets count from its own directory, and MPF's from its own segment, so neither moves the other.
 */
private fun appendSef(original: File, copy: File, sameSize: Boolean) {
    withBytes(original) { bytes -> sefTrailer(bytes) { keepsSefEntry(it, sameSize) } }?.let(copy::appendBytes)
}

/**
 * Reads the headers and the resolution of the file the app has just put at [path], a compressed copy or a restored
 * original, so the compress page lists it before a scan reads it (docs/design.md §9). Only an eligible photo gets a
 * row, since the page lists no other. The next scan still reads the file as a changed one.
 */
suspend fun showBeforeScan(index: ImageIndex, path: String) {
    val file = File(path)
    val (info, metadata) = withContext(Dispatchers.IO) {
        val info = readPhoto(file)
        if (info.status == JpegStatus.ELIGIBLE) info to readMetadata(file) else null
    } ?: return
    index.setJpegBeforeScan(path, info, metadata.width, metadata.height)
}

/**
 * Copies every tag ExifInterface knows from [from] to [to], except the structural ones and the XMP, then sets the
 * pixel size tags the original has to the new size. [to] keeps the XMP `Bitmap.compress` wrote, which describes
 * the new gain map of an Ultra HDR photo. When [strict] is true (JPEG), a broken source EXIF throws; when false
 * (WebP/PNG, where EXIF is optional), a missing/unreadable source EXIF is skipped. Returns true when any tag was written.
 */
internal fun copyExif(from: File, to: File, width: Int, height: Int, strict: Boolean = true): Boolean {
    // Release builds keep the TAG_ fields with a rule in proguard-rules.pro. Without them no tag would be copied.
    check(COPIED_TAGS.size > 100) { "ExifInterface tags not found: ${COPIED_TAGS.size}" }
    val source = if (strict) ExifInterface(from) else runCatching { ExifInterface(from) }.getOrNull() ?: return false
    val target = ExifInterface(to)
    var copied = false
    for (tag in COPIED_TAGS) {
        source.getAttribute(tag)?.let {
            target.setAttribute(tag, it)
            copied = true
        }
    }
    // ExifInterface drops this tag when the camera stored it in another TIFF format, and without it a depth reads as a height.
    if (source.getAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF) == null) {
        rawGpsAltitudeRef(from)?.let {
            target.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, it.toString())
            copied = true
        }
    }
    for ((tag, value) in listOf(
        ExifInterface.TAG_IMAGE_WIDTH to width,
        ExifInterface.TAG_IMAGE_LENGTH to height,
        ExifInterface.TAG_PIXEL_X_DIMENSION to width,
        ExifInterface.TAG_PIXEL_Y_DIMENSION to height,
    )) {
        if (source.getAttribute(tag) != null) {
            target.setAttribute(tag, value.toString())
            copied = true
        }
    }
    if (copied) target.saveAttributes()
    return copied
}

/** The pixel size, the thumbnail (with the Compression tag, which in a JPEG's Exif describes it) and the strips, and the XMP. */
private val NOT_COPIED = setOf(
    ExifInterface.TAG_IMAGE_WIDTH,
    ExifInterface.TAG_IMAGE_LENGTH,
    ExifInterface.TAG_PIXEL_X_DIMENSION,
    ExifInterface.TAG_PIXEL_Y_DIMENSION,
    ExifInterface.TAG_COMPRESSION,
    ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT,
    ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH,
    ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH,
    ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
    "ThumbnailOrientation", // TAG_THUMBNAIL_ORIENTATION is restricted to the library
    ExifInterface.TAG_STRIP_OFFSETS,
    ExifInterface.TAG_STRIP_BYTE_COUNTS,
    ExifInterface.TAG_ROWS_PER_STRIP,
    ExifInterface.TAG_NEW_SUBFILE_TYPE,
    ExifInterface.TAG_SUBFILE_TYPE,
    ExifInterface.TAG_ORF_THUMBNAIL_IMAGE,
    ExifInterface.TAG_ORF_PREVIEW_IMAGE_START,
    ExifInterface.TAG_ORF_PREVIEW_IMAGE_LENGTH,
    ExifInterface.TAG_RW2_JPG_FROM_RAW,
    ExifInterface.TAG_XMP,
    // How the original's pixels were encoded, which the new encode decides again.
    ExifInterface.TAG_Y_CB_CR_SUB_SAMPLING,
    ExifInterface.TAG_BITS_PER_SAMPLE,
    ExifInterface.TAG_PHOTOMETRIC_INTERPRETATION,
    ExifInterface.TAG_SAMPLES_PER_PIXEL,
    ExifInterface.TAG_PLANAR_CONFIGURATION,
    // Raw formats only.
    ExifInterface.TAG_DNG_VERSION,
    ExifInterface.TAG_DEFAULT_CROP_SIZE,
    ExifInterface.TAG_ORF_ASPECT_FRAME,
    ExifInterface.TAG_RW2_SENSOR_BOTTOM_BORDER,
    ExifInterface.TAG_RW2_SENSOR_LEFT_BORDER,
    ExifInterface.TAG_RW2_SENSOR_RIGHT_BORDER,
    ExifInterface.TAG_RW2_SENSOR_TOP_BORDER,
    ExifInterface.TAG_RW2_ISO,
)

private val COPIED_TAGS: List<String> = ExifInterface::class.java.fields
    .filter { it.name.startsWith("TAG_") && it.type == String::class.java && Modifier.isStatic(it.modifiers) }
    .map { it.get(null) as String }
    .filterNot { it in NOT_COPIED }
    .distinct()

/** Below API 34 `Bitmap` has no gain map, and `Bitmap.compress` writes SDR. */
private fun Bitmap.keepsGainMap() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasGainmap()

private fun ceilDiv(value: Int, divisor: Int) = (value + divisor - 1) / divisor
