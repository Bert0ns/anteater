// Decodes and encodes HEIC photos for the compressor (docs/design.md §9): BitmapFactory and HeifWriter on a phone.
package io.github.bert0ns.anteater.compress

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.heifwriter.HeifWriter
import java.io.File

/** How the compressor reads and writes a HEIC's pixels. A test swaps in a fake, since Robolectric has no HEVC codec. */
interface HeicCodec {
    /** Whether the phone has an encoder `HeifWriter` can use. */
    val available: Boolean

    /** The coded pixels at [sampleSize]. BitmapFactory leaves out the `irot` rotation (#220), so they are not turned. */
    fun decode(file: File, sampleSize: Int): Bitmap?

    /**
     * Writes [bitmap] to [out] as a still HEIC at [quality], with the container rotation [rotation] (degrees clockwise)
     * and, when not null, the [exif] block (`Exif\0\0`, then the TIFF data).
     */
    fun encode(bitmap: Bitmap, out: File, quality: Int, rotation: Int, exif: ByteArray?)
}

object PlatformHeicCodec : HeicCodec {
    override val available: Boolean by lazy { hasHeicEncoder() }

    override fun decode(file: File, sampleSize: Int): Bitmap? = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sampleSize })

    override fun encode(bitmap: Bitmap, out: File, quality: Int, rotation: Int, exif: ByteArray?) {
        HeifWriter.Builder(out.path, bitmap.width, bitmap.height, HeifWriter.INPUT_MODE_BITMAP)
            .setRotation(rotation)
            .setGridEnabled(true)
            .setQuality(quality)
            .setMaxImages(1)
            .build()
            .use { writer ->
                writer.start()
                writer.addBitmap(bitmap)
                exif?.let { writer.addExifData(0, it, 0, it.size) }
                writer.stop(STOP_TIMEOUT_MS)
            }
    }

    /** HeifWriter takes the HEIC image encoder when there is one, and the HEVC video encoder otherwise. */
    private fun hasHeicEncoder(): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
            codec.isEncoder && codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_IMAGE_ANDROID_HEIC, ignoreCase = true) || it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) }
        }
    }.getOrDefault(false)

    /** A 200 MP photo in 512-pixel tiles is about 800 frames for the encoder. */
    private const val STOP_TIMEOUT_MS = 120_000L
}
