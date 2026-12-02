// A video the compress page lists, and the saving a batch under two caps would make of it (docs/design.md §8, §9). Android only.
package io.github.bert0ns.anteater.compress

import kotlin.math.max

/** A video is listed when its video bitrate is at least this many times the table's: the encoder overshoots its target by up to 1.27 times (#542). */
const val LIST_MARGIN = 1.5

/** What the encoder writes against its target in most encodes (#542), for the estimate. */
private const val TYPICAL_OVERSHOOT = 1.25

/** What the audio track takes, in bit/s: Samsung's AAC, copied as is. The file's bitrate counts it, the table's does not. */
private const val AUDIO_BITRATE = 256_000

/** A video the scan read as eligible, with what the page needs to list it and to estimate its saving. */
data class CompressibleVideo(
    val path: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val frameRate: Double,
    val transfer: HdrTransfer,
    val hasAudio: Boolean,
    val slowMotion: SlowMotion?,
    /** The file's modification time, for the tile's [io.github.bert0ns.anteater.model.MediaRef]: a moving tile whose file changed looks for its loop again. */
    val mtimeNs: Long = 0,
) {
    /** How a batch under the caps would encode it. */
    fun plan(resolution: ResolutionCap, frameRate: FrameRateCap) = planFor(VideoProbe("video/hevc", width, height, durationMs, 0, this.frameRate, transfer), slowMotion, resolution, frameRate)

    /** The bitrate of the video track, in bit/s: the file's, less the audio's. */
    val videoBitrate: Long get() = max(0L, size * 8000 / durationMs - if (hasAudio) AUDIO_BITRATE else 0)

    /** Whether the video is well above the table's bitrate for its output under the caps, so a copy is worth making. */
    fun listed(resolution: ResolutionCap, frameRate: FrameRateCap): Boolean = videoBitrate >= LIST_MARGIN * plan(resolution, frameRate).bitrate

    /** The bytes a copy under the caps would take, from the table's bitrate, the encoder's usual overshoot and the audio. */
    fun estimatedBytes(resolution: ResolutionCap, frameRate: FrameRateCap): Long {
        val plan = plan(resolution, frameRate)
        return ((plan.bitrate * TYPICAL_OVERSHOOT + if (hasAudio) AUDIO_BITRATE else 0) * plan.expectedDurationMs / 8000).toLong()
    }

    /** What the copy would save: nothing when it would not be smaller. */
    fun saving(resolution: ResolutionCap, frameRate: FrameRateCap): Long = (size - estimatedBytes(resolution, frameRate)).coerceAtLeast(0)
}
