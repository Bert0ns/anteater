// Re-encodes a video the user keeps into a smaller HEVC copy and swaps it in through the trash (docs/design.md §9,
// Compressing videos). Android only: the lab has no counterpart.
package io.github.bert0ns.anteater.compress

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderUtil
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.AppTrash
import io.github.bert0ns.anteater.trash.Swap
import io.github.bert0ns.anteater.trash.copyFileFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.abs
import kotlin.math.max

/** The resolution cap of a video batch, on the short side: a portrait 1080 × 1920 video is 1080p. Null keeps the original's. */
enum class ResolutionCap(val shortSide: Int?) {
    ORIGINAL(null),
    P1440(1440),
    P1080(1080),
    P720(720),
}

/** The frame rate cap of a video batch. There is no 24 fps cap (§9). */
enum class FrameRateCap(val fps: Int) {
    FPS_30(30),
    FPS_60(60),
}

/** Why a video was not compressed. The original is untouched, except with [LEFT_IN_TRASH]. */
enum class VideoRefusal : CompressRefusal {
    /** The file is not the one the scan read, or it is gone. */
    CHANGED,

    /** The video rules, read again from the file, do not take it (`VideoStatus`). */
    NOT_ELIGIBLE,

    /** A PQ video, HDR10 or HDR10+: re-encoding through GL would lose HDR10+'s dynamic metadata. */
    PQ,

    /** An HLG video on a phone with no hardware HEVC encoder that keeps HLG. */
    NO_HDR_ENCODER,

    /** The volume has no room for the copy next to the original. */
    LOW_SPACE,

    /** The copy is not smaller than the original. */
    NOT_SMALLER,

    /** The copy does not read back as the right video: format, transfer, length, frames, or its ends do not decode. */
    CHECK_FAILED,

    /** Anything else: the encode failed, or the file could not be read or swapped. */
    FAILED,

    /** The swap failed halfway and the original could not be put back: it is in the Anteater trash, to restore from there. */
    LEFT_IN_TRASH,
}

sealed interface VideoCompression {
    /** The copy, now at the original's path. The original is in the trash. [favorite]: the original was marked in the gallery, the copy is not. */
    data class Done(val copy: MediaRef, val favorite: Boolean = false) : VideoCompression

    data class Refused(val reason: VideoRefusal) : VideoCompression
}

/** What a video file reads back as: its first video track's format and frames, and the container's duration. */
data class VideoProbe(
    val mime: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val frames: Int,
    val frameRate: Double,
    val transfer: HdrTransfer,
)

/**
 * How one video is encoded, and what its copy must read back as. [shortSide] and [fps] are null when the video stays
 * at its own, below the caps.
 */
data class VideoPlan(
    val shortSide: Int?,
    val fps: Int?,
    val bitrate: Int,
    val flatten: Boolean,
    val expectedDurationMs: Long,
    val expectedFrames: Int,
) {
    /** Within 100 ms of the source, or 250 ms of the flattened length for slow motion, whose audio ends later (§9). */
    fun acceptsDuration(durationMs: Long) = abs(durationMs - expectedDurationMs) <= if (flatten) 250 else 100

    /** Within 1% and at least 2 frames: phone videos have a variable rate, and a first sample before 0 drops one. */
    fun acceptsFrames(frames: Int) = abs(frames - expectedFrames) <= max(2.0, expectedFrames * 0.01)
}

/** The target bitrate in bit/s for an output, from the table of §9: the row and column at or above it. */
fun targetBitrate(shortSide: Int, fps: Double): Int {
    val fps60 = fps > 30 + FPS_SLACK
    val mbps = when {
        shortSide <= 720 -> if (fps60) 6 else 4
        shortSide <= 1080 -> if (fps60) 12 else 8
        shortSide <= 1440 -> if (fps60) 20 else 12
        else -> if (fps60) 40 else 20
    }
    return mbps * 1_000_000
}

/** A variable rate a little over a cap is that rate: a 30 fps phone video reads 30.2. */
private const val FPS_SLACK = 0.5

fun planFor(source: VideoProbe, slowMotion: SlowMotion?, resolution: ResolutionCap, frameRate: FrameRateCap): VideoPlan {
    val sourceShort = minOf(source.width, source.height)
    val shortSide = resolution.shortSide?.takeIf { it < sourceShort }
    val fps = frameRate.fps.takeIf { it < source.frameRate - FPS_SLACK }
    val outFps = fps?.toDouble() ?: source.frameRate
    val durationMs = slowMotion?.let { flattenedDurationMs(source.durationMs, it) } ?: source.durationMs
    val frames = when {
        slowMotion != null -> (durationMs * outFps / 1000).toInt()
        fps != null -> (durationMs * fps / 1000).toInt()
        else -> source.frames
    }
    return VideoPlan(shortSide, fps, targetBitrate(shortSide ?: sourceShort, outFps), slowMotion != null, durationMs, frames)
}

/** Samsung stores slow motion already slowed: flattening plays the rest `2^(mode - 1)` times faster and keeps the segment. */
private fun flattenedDurationMs(durationMs: Long, slowMotion: SlowMotion): Long {
    // A segment that runs past the end of the file is slow up to the end only.
    val slow = minOf(slowMotion.endMs, durationMs) - minOf(slowMotion.startMs, durationMs)
    return slow + (durationMs - slow) / (1L shl (slowMotion.mode - 1))
}

/** Mode 10 is 512 times slower than real time, far past any camera's slow motion. */
private const val MAX_SLOW_MOTION_MODE = 10

/** The encoder overshoots its target by up to 1.27 times (#542). */
private const val OVERSHOOT = 1.3

/** Room for the audio track, copied as is or re-encoded to AAC. */
private const val AUDIO_BITRATE = 512_000

/** Left free on the volume after the copy, so the phone does not run out while the copy and the original sit side by side. */
private const val SPACE_HEADROOM = 256L * 1024 * 1024

private fun VideoPlan.estimatedCopyBytes(): Long = ((bitrate * OVERSHOOT + AUDIO_BITRATE) * expectedDurationMs / 8000).toLong()

/** What the compressor needs from the platform's codecs. Tests fake it, since Robolectric has no codec. */
interface VideoCodec {
    /** Whether the phone has a hardware HEVC encoder that keeps HLG. */
    fun encodesHlg(): Boolean

    fun probe(file: File): VideoProbe

    /** Encodes [source] into [copy] at [plan] and returns `ExportResult.videoFrameCount`. A cancel returns once the encode has stopped. */
    suspend fun encode(source: File, copy: File, plan: VideoPlan): Int

    /** Whether the copy's first frame decodes, and the frames from its last sync frame to its last one. */
    fun decodesEnds(file: File): Boolean
}

class VideoCompressor(
    private val trash: AppTrash,
    private val index: ImageIndex,
    private val codec: VideoCodec,
    private val usableSpace: (File) -> Long = File::getUsableSpace,
) {
    /**
     * Writes an HEVC copy of [video] next to it under the caps, checks it, then moves the original to the trash and the
     * copy to its path. The encode can be cancelled, and a cancel leaves the original and no copy. The swap and the index
     * record after it cannot: [onSwap] gets their outcome, since a cancel that came during them throws it away.
     */
    suspend fun compress(video: MediaRef, resolution: ResolutionCap, frameRate: FrameRateCap, onSwap: (VideoCompression) -> Unit = {}): VideoCompression = withContext(Dispatchers.IO) {
        val original = File(video.path)
        val copy = copyFileFor(original, MediaType.VIDEO)
        try {
            val refusal = try {
                write(original, video, copy, resolution, frameRate)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                VideoRefusal.FAILED
            }
            if (refusal != null) return@withContext VideoCompression.Refused(refusal)
            // The checks after the encode do not suspend: a cancel that came during them must stop short of the swap.
            ensureActive()
            withContext(NonCancellable) { swap(video, copy).also(onSwap) }
        } finally {
            // Gone already once it took the path or the swap discarded it.
            trash.discardCopy(copy)
        }
    }

    private suspend fun write(original: File, video: MediaRef, copy: File, resolution: ResolutionCap, frameRate: FrameRateCap): VideoRefusal? {
        if (runCatching { original.toMediaRef(MediaType.VIDEO) }.getOrNull() != video) return VideoRefusal.CHANGED
        val info = readVideo(original)
        if (info.status != VideoStatus.ELIGIBLE) return VideoRefusal.NOT_ELIGIBLE
        // A segment that runs backwards, or a mode outside Samsung's slow-down factors, would make the expected length nonsense.
        if (info.slowMotion?.let { it.mode !in 1..MAX_SLOW_MOTION_MODE || it.startMs > it.endMs } == true) return VideoRefusal.NOT_ELIGIBLE
        val source = codec.probe(original)
        // The scan reads the colour box and the codec the stream, so either saying HDR counts.
        if (info.transfer == HdrTransfer.PQ || source.transfer == HdrTransfer.PQ) return VideoRefusal.PQ
        val transfer = if (info.transfer == HdrTransfer.HLG || source.transfer == HdrTransfer.HLG) HdrTransfer.HLG else HdrTransfer.SDR
        if (transfer == HdrTransfer.HLG && !codec.encodesHlg()) return VideoRefusal.NO_HDR_ENCODER
        val plan = planFor(source, info.slowMotion, resolution, frameRate)
        if (usableSpace(original.parentFile!!) < plan.estimatedCopyBytes() + SPACE_HEADROOM) return VideoRefusal.LOW_SPACE

        val exportFrames = codec.encode(original, copy, plan)
        if (copy.length() >= video.size) return VideoRefusal.NOT_SMALLER
        // A copy that does not even read back fails the check like one that reads back wrong.
        val good = runCatching {
            val read = codec.probe(copy)
            read.mime == MimeTypes.VIDEO_H265 &&
                read.transfer == transfer &&
                plan.acceptsDuration(read.durationMs) &&
                plan.acceptsFrames(read.frames) &&
                read.frames == exportFrames &&
                codec.decodesEnds(copy)
        }.getOrDefault(false)
        if (!good) return VideoRefusal.CHECK_FAILED
        Files.setLastModifiedTime(copy.toPath(), FileTime.from(video.mtimeNs, TimeUnit.NANOSECONDS))
        return null
    }

    private suspend fun swap(video: MediaRef, copy: File): VideoCompression = when (val swap = trash.replaceWithCopy(video, copy)) {
        Swap.Untouched -> VideoCompression.Refused(VideoRefusal.FAILED)
        Swap.LeftInTrash -> {
            // Like any trashed file, so the next scan does not forget the row of a file it no longer finds.
            runCatching { index.setReviewState(video.path, ReviewState.TRASHED) }
            VideoCompression.Refused(VideoRefusal.LEFT_IN_TRASH)
        }
        is Swap.Swapped -> {
            // The files are swapped already. If the index cannot follow, the next scan records the copy.
            runCatching { index.record(swap.copy) }
            VideoCompression.Done(swap.copy, swap.favorite)
        }
    }

    companion object {
        fun forDevice(context: Context, trash: AppTrash, index: ImageIndex) = VideoCompressor(trash, index, TransformerCodec(context.applicationContext))
    }
}

/** The phone's codecs: Media3 Transformer on the hardware HEVC encoder, and MediaExtractor and MediaCodec to read the copy back. */
@OptIn(UnstableApi::class)
class TransformerCodec(private val context: Context) : VideoCodec {
    override fun encodesHlg(): Boolean = EncoderUtil.getSupportedEncodersForHdrEditing(MimeTypes.VIDEO_H265, HLG).any { EncoderUtil.isHardwareAccelerated(it, MimeTypes.VIDEO_H265) }

    override fun probe(file: File): VideoProbe {
        val durationMs = MediaMetadataRetriever().use {
            it.setDataSource(file.path)
            it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } ?: error("no duration")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            var frames = 0
            var first = Long.MAX_VALUE
            var last = Long.MIN_VALUE
            while (extractor.sampleTrackIndex >= 0) {
                frames++
                first = minOf(first, extractor.sampleTime)
                last = maxOf(last, extractor.sampleTime)
                extractor.advance()
            }
            val transfer = when (if (format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else null) {
                MediaFormat.COLOR_TRANSFER_HLG -> HdrTransfer.HLG
                MediaFormat.COLOR_TRANSFER_ST2084 -> HdrTransfer.PQ
                else -> HdrTransfer.SDR
            }
            return VideoProbe(
                format.getString(MediaFormat.KEY_MIME)!!,
                format.getInteger(MediaFormat.KEY_WIDTH),
                format.getInteger(MediaFormat.KEY_HEIGHT),
                durationMs,
                frames,
                if (frames > 1 && last > first) (frames - 1) * 1e6 / (last - first) else 0.0,
                transfer,
            )
        } finally {
            extractor.release()
        }
    }

    override suspend fun encode(source: File, copy: File, plan: VideoPlan): Int {
        val handler = Handler(thread)
        var transformer: Transformer? = null
        try {
            return suspendCancellableCoroutine { continuation ->
                handler.post {
                    if (!continuation.isActive) return@post
                    try {
                        val encoders = DefaultEncoderFactory.Builder(context)
                            .setVideoEncoderSelector { mime -> ImmutableList.copyOf(EncoderUtil.getSupportedEncoders(mime).filter { EncoderUtil.isHardwareAccelerated(it, mime) }) }
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.bitrate).build())
                            // An HLG video must never come out as SDR.
                            .setEnableFallback(false)
                            .build()
                        transformer = Transformer.Builder(context)
                            .setLooper(thread)
                            .setVideoMimeType(MimeTypes.VIDEO_H265)
                            .setEncoderFactory(encoders)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) = continuation.resume(exportResult.videoFrameCount)

                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) = continuation.resumeWithException(exportException)
                            })
                            .build()
                            .apply { start(composition(source, plan), copy.path) }
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            }
        } catch (e: CancellationException) {
            // Transformer.cancel() returns once the export's threads have let go of the codecs and the muxer.
            withContext(NonCancellable) {
                suspendCoroutine { done ->
                    handler.post {
                        runCatching { transformer?.cancel() }
                        done.resume(Unit)
                    }
                }
            }
            throw e
        }
    }

    private fun composition(source: File, plan: VideoPlan): Composition {
        val effects = listOfNotNull(
            plan.fps?.let { FrameDropEffect.createDefaultFrameDropEffect(it.toFloat()) },
            plan.shortSide?.let { Presentation.createForShortSide(it) },
        )
        // The audio is copied as is, unless flattening re-encodes it.
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
            .setFlattenForSlowMotion(plan.flatten)
            .setEffects(Effects(emptyList(), effects))
            .build()
        return Composition.Builder(EditedMediaItemSequence.Builder(item).build()).setHdrMode(Composition.HDR_MODE_KEEP_HDR).build()
    }

    /**
     * Decodes the first frame, then the frames from the sync frame before the last one, into a surface nobody draws, so no
     * frame is copied. A full decode took up to 22 s on a 4K copy (#542); this takes 50 to 400 ms.
     */
    override fun decodesEnds(file: File): Boolean {
        val extractor = MediaExtractor()
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            var lastUs = Long.MIN_VALUE
            while (extractor.sampleTrackIndex >= 0) {
                lastUs = maxOf(lastUs, extractor.sampleTime)
                extractor.advance()
            }
            extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            // Assigned before configure, so a decoder that fails to configure or start is still released.
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, surface, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val deadline = System.nanoTime() + DECODE_TIMEOUT_NS
            var inputDone = false
            var atEnd = false
            var frames = 0
            var lastOut = -1L
            while (System.nanoTime() < deadline) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                if (out < 0) continue
                if (info.size > 0) {
                    frames++
                    lastOut = info.presentationTimeUs
                }
                codec.releaseOutputBuffer(out, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return frames >= 2 && lastOut == lastUs
                if (!atEnd && frames > 0) {
                    // The first frame is out: jump to the sync frame before the last one.
                    atEnd = true
                    codec.flush()
                    extractor.seekTo(lastUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    inputDone = false
                }
            }
            return false
        } finally {
            // Each on its own, so a release that throws does not hold the others, a hardware decoder above all.
            runCatching { codec?.release() }
            runCatching { surface.release() }
            runCatching { texture.release() }
            runCatching { extractor.release() }
        }
    }

    private companion object {
        val HLG: ColorInfo = ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020).setColorRange(C.COLOR_RANGE_LIMITED).setColorTransfer(C.COLOR_TRANSFER_HLG).build()

        /** The thread every encode is built, started and told about on: Transformer needs a looper. */
        val thread: Looper by lazy { HandlerThread("VideoCompressor").apply { start() }.looper }

        val DECODE_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(30)
    }
}
