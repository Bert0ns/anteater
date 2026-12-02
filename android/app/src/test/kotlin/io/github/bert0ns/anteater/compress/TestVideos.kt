// A fake video codec and the videos it works on, for the compressor's and the batch's tests: Robolectric has no codec.
package io.github.bert0ns.anteater.compress

import java.io.File

/** A camera video with movie data large enough that the fake copy is smaller. */
fun mp4(transfer: Int = BT709, vararg after: ByteArray) = concat(listOf(ftyp(), mdat(2000), moov(videoTrack(transfer), audioTrack())) + after)

fun probe(width: Int = 3840, height: Int = 2160, fps: Double = 60.0, durationMs: Long = 33_000, frames: Int = 1980, transfer: HdrTransfer = HdrTransfer.SDR, mime: String = "video/hevc") = VideoProbe(mime, width, height, durationMs, frames, fps, transfer)

/** A video codec that writes [copyBytes] and reads back what the test sets. */
class FakeVideoCodec : VideoCodec {
    var source = probe()
    var hlg = true
    var copyBytes = ByteArray(100) { 1 }

    /** What the copy reads back as, from the plan by default: what a good encode gives. */
    var copy: (VideoPlan) -> VideoProbe = { plan ->
        probe(durationMs = plan.expectedDurationMs, frames = plan.expectedFrames, transfer = source.transfer)
    }
    var exportFrames: ((VideoPlan) -> Int)? = null
    var decodes: () -> Boolean = { true }
    var encode: suspend (File) -> Unit = { it.writeBytes(copyBytes) }
    val plans = mutableListOf<VideoPlan>()
    private var lastPlan: VideoPlan? = null

    override fun encodesHlg() = hlg

    /** Where the keyframe lookup lands, the time asked for by default, and every time asked for. */
    var keyframe: (Long) -> Long = { it }
    val keyframeLookups = mutableListOf<Long>()

    /** The source's frames in a clip, at its average rate by default. */
    var framesInClip: (ClipWindow) -> Int = { ((it.endMs - it.startMs) * source.frameRate / 1000).toInt() }

    override fun probe(file: File): VideoProbe = if (file.name.startsWith(".pending-anteater-")) copy(lastPlan!!) else source

    override fun keyframeBefore(file: File, ms: Long): Long {
        keyframeLookups += ms
        return keyframe(ms)
    }

    override fun framesIn(file: File, clip: ClipWindow) = framesInClip(clip)

    override suspend fun encode(source: File, copy: File, plan: VideoPlan): Int {
        plans += plan
        lastPlan = plan
        encode(copy)
        return exportFrames?.invoke(plan) ?: copy(plan).frames
    }

    override fun decodesEnds(file: File) = decodes()
}
