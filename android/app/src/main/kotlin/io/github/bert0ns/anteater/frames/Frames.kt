// Frames sampled from a video, for the detectors images have (docs/design.md §5). Mirrors
// lab/src/anteater_lab/frames.py, which decodes the same times with FFmpeg.
package io.github.bert0ns.anteater.frames

import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import io.github.bert0ns.anteater.imaging.Argb
import io.github.bert0ns.anteater.metadata.UnreadableVideo
import io.github.bert0ns.anteater.model.FrameMeasures
import java.io.File
import java.io.IOException

const val FRAMES = 5

/** Bump it when the frames a video gives change, such as their times or their decoding, or what is kept of each frame (its measures): the frames stored at another version are taken again. */
const val FRAMES_VERSION = 5

/** Kept off each end, where a clip fades in, starts black or catches the hand on the button. */
const val MARGIN_MS = 500

/**
 * Longest side a sampled frame is decoded at (#483). Larger videos ask [MediaMetadataRetriever.getScaledFrameAtTime]
 * to fit within this box, avoiding a 33 MB 4K bitmap and copy while staying above every detector's input size; smaller
 * videos use [MediaMetadataRetriever.getFrameAtTime] so they are never upscaled.
 */
const val FRAME_MAX_SIDE = 1024

/**
 * How far from time 0 the first frame's keyframe may be. One further away is not what the video starts on: a gallery that trims a video
 * without encoding it again keeps the frames before the cut and tells the player to skip them, so its first keyframe is out of sight.
 */
const val FIRST_FRAME_MAX_MS = 100

/** A sampled frame as the frames step takes it: what the model reads, and what the detectors keep of it, since the frame itself is dropped. */
class SampledFrame(val input: FloatArray, val measures: FrameMeasures)

/**
 * The times to sample, in milliseconds: the middle of each of [FRAMES] equal slices of the video, [MARGIN_MS] off each
 * end, a quarter of the clip off each end when it is shorter than two margins. A clip too short for distinct times gets
 * fewer, and one with no duration its start.
 */
fun frameTimes(durationMs: Long?): List<Long> {
    val duration = durationMs ?: 0L
    val margin = minOf(MARGIN_MS.toLong(), duration / 4)
    val span = duration - 2 * margin
    return (0 until FRAMES).map { margin + span * (2 * it + 1) / (2 * FRAMES) }.distinct().sorted()
}

/**
 * The keyframe closest to each time ([MediaMetadataRetriever.OPTION_CLOSEST_SYNC]) by its time, upright, downscaled to fit
 * [FRAME_MAX_SIDE] when larger, and an HDR frame tone mapped by the platform (docs/design.md §5). Times that land on one
 * keyframe give it once, under the first of them. Each frame's pixels go to [block] and are dropped after it, so memory holds
 * one frame at a time. A time with no frame, or a blank one, marks the video unreadable at [FRAMES_VERSION].
 */
internal fun <T> readFrames(file: File, timesMs: List<Long>, block: (Argb) -> T): Map<Long, T> {
    val retriever = MediaMetadataRetriever()
    try {
        try {
            retriever.setDataSource(file.path)
        } catch (error: IllegalArgumentException) {
            throw UnreadableVideo(file, error)
        }
        val track = videoTrack(file, timesMs)
        val scale = maxOf(track.width, track.height) > FRAME_MAX_SIDE
        // The time in microseconds each frame is asked at: the keyframe's own, so one taken twice shows by its time.
        val asked = timesMs.zip(track.keyframeTimesUs).distinctBy { it.second }
        val taken = LinkedHashMap<Long, T>()
        for ((time, timeUs) in asked) {
            val raw = if (scale) {
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, FRAME_MAX_SIDE, FRAME_MAX_SIDE)
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            val bitmap = raw ?: throw UnreadableVideo(file)
            val pixels = try {
                // getPixels gives sRGB whatever the bitmap's config and color space.
                Argb(bitmap.width, bitmap.height, IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) })
            } finally {
                bitmap.recycle()
            }
            if (pixels.isBlank()) throw UnreadableVideo(file)
            taken[time] = block(pixels)
        }
        return taken
    } finally {
        retriever.release()
    }
}

/**
 * The frame a video starts on, handed to [block] as [readFrames] does, or null when its first keyframe is over
 * [FIRST_FRAME_MAX_MS] after time 0. One before time 0, hidden by a trim, throws as an unreadable video does.
 */
internal fun <T : Any> readFirstFrame(file: File, block: (Argb) -> T): T? {
    if (videoTrack(file, listOf(0)).keyframeTimesUs.single() > FIRST_FRAME_MAX_MS * 1000L) return null
    return readFrames(file, listOf(0), block).values.single()
}

private class VideoTrack(val width: Int, val height: Int, val keyframeTimesUs: List<Long>)

/**
 * The coded size and the time of the keyframe nearest each time, in microseconds, read from the extractor without decoding.
 * Its [MediaExtractor.SEEK_TO_CLOSEST_SYNC] seeks as the retriever's [MediaMetadataRetriever.OPTION_CLOSEST_SYNC] does,
 * through the same extractor: to the frame nearest the time, then to the keyframe nearest that frame, a tie going to the later.
 */
private fun videoTrack(file: File, timesMs: List<Long>): VideoTrack {
    val extractor = MediaExtractor()
    try {
        try {
            extractor.setDataSource(file.path)
        } catch (error: IOException) {
            throw UnreadableVideo(file, error)
        }
        val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw UnreadableVideo(file)
        val format = extractor.getTrackFormat(track)
        val width = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
        val height = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
        extractor.selectTrack(track)
        val keyframes = timesMs.map { time ->
            extractor.seekTo(time * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            extractor.sampleTime.takeIf { it >= 0 } ?: throw UnreadableVideo(file)
        }
        return VideoTrack(width, height, keyframes)
    } finally {
        extractor.release()
    }
}

/**
 * What a decoder that output nothing hands over: one flat color that is transparent, a buffer of zeros, or the green YUV of
 * zeros turns into, with no red or blue and a green of 77 to 136 through BT.601, BT.709 or BT.2020, in either range (0/135/0
 * for clip.webm's keyframe on the phone). Black, and a brighter green, are frames.
 */
private fun Argb.isBlank(): Boolean {
    val first = pixels.firstOrNull() ?: return true
    if (pixels.any { it != first }) return false
    return Color.alpha(first) == 0 || (Color.red(first) == 0 && Color.blue(first) == 0 && Color.green(first) in 70..140)
}
