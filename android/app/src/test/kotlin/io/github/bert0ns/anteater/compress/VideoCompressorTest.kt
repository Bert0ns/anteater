package io.github.bert0ns.anteater.compress

import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import io.github.bert0ns.anteater.trash.AppTrash
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit

private const val MTIME_NS = 1_714_558_830_123_456_789L

/** A camera video with movie data large enough that the fake copy is smaller. */
private fun mp4(transfer: Int = BT709, vararg after: ByteArray) = concat(listOf(ftyp(), mdat(2000), moov(videoTrack(transfer), audioTrack())) + after)

private fun probe(width: Int = 3840, height: Int = 2160, fps: Double = 60.0, durationMs: Long = 33_000, frames: Int = 1980, transfer: HdrTransfer = HdrTransfer.SDR, mime: String = "video/hevc") = VideoProbe(mime, width, height, durationMs, frames, fps, transfer)

class VideoPlanTest {
    @Test
    fun `the bitrate is the table's for the output's short side and frame rate`() {
        val mbps = mapOf(
            (2160 to 60.0) to 40,
            (2160 to 30.0) to 20,
            (1440 to 60.0) to 20,
            (1440 to 30.0) to 12,
            (1080 to 60.0) to 12,
            (1080 to 30.0) to 8,
            (720 to 60.0) to 6,
            (720 to 30.0) to 4,
        )
        for ((output, expected) in mbps) assertEquals("$output", expected * 1_000_000, targetBitrate(output.first, output.second))
    }

    @Test
    fun `a size or rate between the table's takes the row and column above it`() {
        assertEquals(4_000_000, targetBitrate(480, 30.0))
        assertEquals(12_000_000, targetBitrate(1200, 30.0))
        assertEquals(20_000_000, targetBitrate(3024, 30.0))
        assertEquals(8_000_000, targetBitrate(1080, 24.0))
        assertEquals(8_000_000, targetBitrate(1080, 30.3))
        assertEquals(12_000_000, targetBitrate(1080, 50.0))
    }

    @Test
    fun `a 4K60 video at 1080p and 30 fps is scaled, its frames dropped, at 8 Mbit's`() {
        val plan = planFor(probe(), null, ResolutionCap.P1080, FrameRateCap.FPS_30)

        assertEquals(1080, plan.shortSide)
        assertEquals(30, plan.fps)
        assertEquals(8_000_000, plan.bitrate)
        assertFalse(plan.flatten)
        assertEquals(33_000, plan.expectedDurationMs)
        assertEquals(990, plan.expectedFrames)
    }

    @Test
    fun `nothing is scaled up and no frame is invented`() {
        val portrait = planFor(probe(1080, 1920, 30.0, frames = 990), null, ResolutionCap.P1440, FrameRateCap.FPS_60)
        assertNull(portrait.shortSide)
        assertNull(portrait.fps)
        assertEquals(8_000_000, portrait.bitrate)
        assertEquals(990, portrait.expectedFrames)

        val small = planFor(probe(640, 480, 24.0, frames = 792), null, ResolutionCap.P720, FrameRateCap.FPS_30)
        assertNull(small.shortSide)
        assertNull(small.fps)
        assertEquals(4_000_000, small.bitrate)
    }

    @Test
    fun `a variable rate a little over the cap keeps its frames`() {
        val plan = planFor(probe(1920, 1080, 30.2, frames = 997), null, ResolutionCap.ORIGINAL, FrameRateCap.FPS_30)

        assertNull(plan.fps)
        assertEquals(997, plan.expectedFrames)
        assertEquals(8_000_000, plan.bitrate)
    }

    @Test
    fun `slow motion is flattened, and its copy is the segment plus the rest at real time`() {
        // The test clip of #542: 42.70 s, segment 268 to 18900 ms at mode 3, a copy of 24.66 s with 736 frames.
        val plan = planFor(probe(1920, 1080, 30.0, 42_700, 1281), SlowMotion(268, 18_900, 3), ResolutionCap.ORIGINAL, FrameRateCap.FPS_60)

        assertTrue(plan.flatten)
        assertEquals(24_649, plan.expectedDurationMs)
        assertTrue(plan.acceptsDuration(24_660))
        assertTrue(plan.acceptsDuration(24_899))
        assertFalse(plan.acceptsDuration(24_398))
        assertEquals(739, plan.expectedFrames)
        assertTrue(plan.acceptsFrames(736))
    }

    @Test
    fun `a slow motion segment that runs past the end counts up to the end only`() {
        val plan = planFor(probe(1920, 1080, 30.0, 10_000, 300), SlowMotion(5_000, 15_000, 3), ResolutionCap.ORIGINAL, FrameRateCap.FPS_60)

        assertEquals(6_250, plan.expectedDurationMs)
    }

    @Test
    fun `a copy's duration is within 100 ms`() {
        val plan = planFor(probe(), null, ResolutionCap.ORIGINAL, FrameRateCap.FPS_60)

        assertTrue(plan.acceptsDuration(33_100))
        assertTrue(plan.acceptsDuration(32_900))
        assertFalse(plan.acceptsDuration(33_101))
        assertFalse(plan.acceptsDuration(32_899))
    }

    @Test
    fun `a copy's frames are within 1 percent, and at least 2 frames`() {
        val long = planFor(probe(frames = 1000), null, ResolutionCap.ORIGINAL, FrameRateCap.FPS_60)
        assertTrue(long.acceptsFrames(990))
        assertTrue(long.acceptsFrames(1010))
        assertFalse(long.acceptsFrames(989))
        assertFalse(long.acceptsFrames(1011))

        // A first sample before time 0 gives one frame fewer (434 of 435 in #542).
        val short = planFor(probe(frames = 100), null, ResolutionCap.ORIGINAL, FrameRateCap.FPS_60)
        assertTrue(short.acceptsFrames(98))
        assertTrue(short.acceptsFrames(102))
        assertFalse(short.acceptsFrames(97))
    }
}

// Robolectric: the trash and the index trace their calls.
@RunWith(RobolectricTestRunner::class)
class VideoCompressorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val volume by lazy { folder.newFolder("storage") }
    private val camera by lazy { File(volume, "DCIM/Camera").apply { mkdirs() } }
    private val trash by lazy { AppTrash({ listOf(volume) }) }
    private val index = memoryIndex()
    private var space = Long.MAX_VALUE
    private val codec = FakeCodec()
    private val compressor by lazy { VideoCompressor(trash, index, codec) { space } }

    /** A video codec that writes [copyBytes] and reads back what the test sets. */
    private class FakeCodec : VideoCodec {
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

        override fun probe(file: File): VideoProbe = if (file.name.startsWith(".pending-anteater-")) copy(lastPlan!!) else source

        override suspend fun encode(source: File, copy: File, plan: VideoPlan): Int {
            plans += plan
            lastPlan = plan
            encode(copy)
            return exportFrames?.invoke(plan) ?: copy(plan).frames
        }

        override fun decodesEnds(file: File) = decodes()
    }

    private fun video(name: String = "clip.mp4", bytes: ByteArray = mp4()): MediaRef {
        val file = File(camera, name)
        file.writeBytes(bytes)
        Files.setLastModifiedTime(file.toPath(), FileTime.from(MTIME_NS, TimeUnit.NANOSECONDS))
        return file.toMediaRef(MediaType.VIDEO)
    }

    private fun compress(video: MediaRef, resolution: ResolutionCap = ResolutionCap.P1080, frameRate: FrameRateCap = FrameRateCap.FPS_30) = runBlocking { compressor.compress(video, resolution, frameRate) }

    private fun assertUntouched(video: MediaRef, bytes: ByteArray) {
        assertEquals(video, File(video.path).toMediaRef(MediaType.VIDEO))
        assertArrayEquals(bytes, File(video.path).readBytes())
        assertEquals(emptyList<String>(), camera.list()!!.filter { it.startsWith(".pending-") })
        assertTrue(runBlocking { trash.trashed() }.isEmpty())
    }

    private fun assertRefused(reason: VideoRefusal, bytes: ByteArray = mp4(), name: String = "clip.mp4") {
        val clip = video(name, bytes)
        assertEquals(VideoCompression.Refused(reason), compress(clip))
        assertUntouched(clip, bytes)
    }

    @Test
    fun `a video is encoded at its plan and its copy takes its path with its mtime, as a video`() {
        val clip = video()

        val done = compress(clip) as VideoCompression.Done

        assertEquals(planFor(codec.source, null, ResolutionCap.P1080, FrameRateCap.FPS_30), codec.plans.single())
        assertEquals(MediaRef(clip.path, 100, MTIME_NS, MediaType.VIDEO), done.copy)
        assertArrayEquals(codec.copyBytes, File(clip.path).readBytes())
        assertEquals(listOf("clip.mp4"), camera.list()!!.toList())
        val item = runBlocking { trash.trashed() }.single()
        assertEquals(clip, item.original)
        assertEquals(done.copy, item.compressedCopy)
        assertEquals(listOf(done.copy), runBlocking { index.images() })
    }

    @Test
    fun `a video that changed since its scan is refused`() {
        val clip = video()
        File(clip.path).appendBytes(ByteArray(1))

        assertEquals(VideoCompression.Refused(VideoRefusal.CHANGED), compress(clip))
        assertTrue(codec.plans.isEmpty())
    }

    @Test
    fun `a video gone since its scan is refused as changed`() {
        val clip = video()
        File(clip.path).delete()

        assertEquals(VideoCompression.Refused(VideoRefusal.CHANGED), compress(clip))
    }

    @Test
    fun `a video that is not eligible, read again from the file, is refused`() {
        assertRefused(VideoRefusal.NOT_ELIGIBLE, mp4(BT709, box("beam", ByteArray(8))))
        assertRefused(VideoRefusal.NOT_ELIGIBLE, name = "clip.mov")
        assertTrue(codec.plans.isEmpty())
    }

    @Test
    fun `a PQ video is refused`() {
        assertRefused(VideoRefusal.PQ, mp4(PQ))
        codec.source = probe(transfer = HdrTransfer.PQ)
        assertRefused(VideoRefusal.PQ)
        assertTrue(codec.plans.isEmpty())
    }

    @Test
    fun `an HLG video is refused on a phone with no HDR encoder, and kept HLG on one with`() {
        codec.source = probe(transfer = HdrTransfer.HLG)
        codec.hlg = false
        assertRefused(VideoRefusal.NO_HDR_ENCODER, mp4(HLG))

        codec.hlg = true
        assertTrue(compress(video("hlg.mp4", mp4(HLG))) is VideoCompression.Done)
    }

    @Test
    fun `a video is refused when the volume cannot hold its estimated copy and the headroom`() {
        // 33 s at 8 Mbit/s with the encoder's overshoot and the audio is about 45 MB.
        space = 100L * 1024 * 1024
        assertRefused(VideoRefusal.LOW_SPACE)
        assertTrue(codec.plans.isEmpty())

        space = 400L * 1024 * 1024
        assertTrue(compress(video("roomy.mp4")) is VideoCompression.Done)
    }

    @Test
    fun `a copy that is not smaller is refused and discarded`() {
        codec.copyBytes = ByteArray(5000)
        assertRefused(VideoRefusal.NOT_SMALLER)
    }

    @Test
    fun `a copy that does not read back as the source's HEVC at its length and frames is refused and discarded`() {
        val good = codec.copy
        val wrong = listOf<(VideoPlan) -> VideoProbe>(
            { good(it).copy(mime = "video/avc") },
            { good(it).copy(transfer = HdrTransfer.HLG) },
            { good(it).copy(durationMs = it.expectedDurationMs + 101) },
            { good(it).copy(frames = it.expectedFrames - 20) },
        )
        for (copy in wrong) {
            codec.copy = copy
            assertRefused(VideoRefusal.CHECK_FAILED)
        }
    }

    @Test
    fun `a copy whose frames do not match the export's, or whose ends do not decode, is refused`() {
        codec.exportFrames = { it.expectedFrames + 1 }
        assertRefused(VideoRefusal.CHECK_FAILED)

        codec.exportFrames = null
        codec.decodes = { false }
        assertRefused(VideoRefusal.CHECK_FAILED)
    }

    @Test
    fun `a copy that cannot be read back is refused as failing the check`() {
        codec.decodes = { error("the decoder stopped") }
        assertRefused(VideoRefusal.CHECK_FAILED)

        codec.decodes = { true }
        codec.exportFrames = { it.expectedFrames }
        codec.copy = { error("no duration") }
        assertRefused(VideoRefusal.CHECK_FAILED)
    }

    @Test
    fun `an HLG video by its colour box alone must come out HLG`() {
        // The scan reads HLG in the colour box, and the codec reads no transfer from the stream.
        val good = codec.copy
        codec.copy = { good(it).copy(transfer = HdrTransfer.SDR) }
        assertRefused(VideoRefusal.CHECK_FAILED, mp4(HLG))

        codec.copy = { good(it).copy(transfer = HdrTransfer.HLG) }
        assertTrue(compress(video("hlg.mp4", mp4(HLG))) is VideoCompression.Done)
    }

    @Test
    fun `a slow motion segment that does not make sense is refused`() {
        assertRefused(VideoRefusal.NOT_ELIGIBLE, mp4(BT709, sefd(sefEntry("SlowMotion_Data", "268:18900:0"))))
        assertRefused(VideoRefusal.NOT_ELIGIBLE, mp4(BT709, sefd(sefEntry("SlowMotion_Data", "18900:268:3"))))
        assertTrue(codec.plans.isEmpty())
    }

    @Test
    fun `a video that changes during its encode is not swapped`() {
        val clip = video()
        codec.encode = { copy ->
            copy.writeBytes(codec.copyBytes)
            File(clip.path).appendBytes(ByteArray(1))
        }

        assertEquals(VideoCompression.Refused(VideoRefusal.FAILED), compress(clip))
        assertEquals(emptyList<String>(), camera.list()!!.filter { it.startsWith(".pending-") })
        assertTrue(runBlocking { trash.trashed() }.isEmpty())
    }

    @Test
    fun `a swap that cannot put the original back says it is in the trash`() {
        val clip = video()
        trash.mover = { _, _ -> throw IOException("simulated") }

        assertEquals(VideoCompression.Refused(VideoRefusal.LEFT_IN_TRASH), compress(clip))
        assertEquals(clip, runBlocking { trash.trashed() }.single().original)
        assertEquals(emptyList<String>(), camera.list()!!.filter { it.startsWith(".pending-") })
    }

    @Test
    fun `a cancel after the encode, before the swap, leaves the original`() = runBlocking {
        val clip = video()
        val bytes = File(clip.path).readBytes()
        codec.encode = { copy ->
            copy.writeBytes(codec.copyBytes)
            currentCoroutineContext().cancel()
        }

        val job = async(Dispatchers.Default) { compressor.compress(clip, ResolutionCap.P1080, FrameRateCap.FPS_30) }
        job.join()

        assertTrue(job.isCancelled)
        assertUntouched(clip, bytes)
    }

    @Test
    fun `an encode that fails leaves the original and no copy`() {
        codec.encode = { copy ->
            copy.writeBytes(ByteArray(10))
            error("the encoder stopped")
        }
        assertRefused(VideoRefusal.FAILED)
    }

    @Test
    fun `a slow motion video is flattened and checked against its flattened length`() {
        codec.source = probe(1920, 1080, 30.0, 42_700, 1281)
        val clip = video(bytes = mp4(BT709, sefd(sefEntry("SlowMotion_Data", "268:18900:3"))))

        assertTrue(compress(clip, ResolutionCap.ORIGINAL, FrameRateCap.FPS_60) is VideoCompression.Done)
        assertTrue(codec.plans.single().flatten)
        assertEquals(24_649, codec.plans.single().expectedDurationMs)
    }

    @Test
    fun `a cancelled encode stops, and leaves the original and no copy`() = runBlocking {
        val clip = video()
        val bytes = File(clip.path).readBytes()
        val started = CompletableDeferred<Unit>()
        codec.encode = { copy ->
            copy.writeBytes(ByteArray(10))
            started.complete(Unit)
            awaitCancellation()
        }

        val job = async(Dispatchers.Default) { compressor.compress(clip, ResolutionCap.P1080, FrameRateCap.FPS_30) }
        withTimeout(10_000) { started.await() }
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertUntouched(clip, bytes)
    }
}
