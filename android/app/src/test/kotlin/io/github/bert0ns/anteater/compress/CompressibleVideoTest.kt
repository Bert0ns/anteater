package io.github.bert0ns.anteater.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A video of [width] × [height] at [fps] and [durationMs] whose video track runs at [mbps], with a 256 kbit/s audio track as Samsung's. */
private fun video(width: Int, height: Int, fps: Double, mbps: Double, durationMs: Long = 10_000, audio: Boolean = true, slowMotion: SlowMotion? = null): CompressibleVideo {
    val bitrate = mbps * 1_000_000 + if (audio) 256_000 else 0
    return CompressibleVideo("/v/a.mp4", (bitrate * durationMs / 8000).toLong(), width, height, durationMs, fps, HdrTransfer.SDR, audio, slowMotion)
}

class CompressibleVideoTest {
    private val p1080 = ResolutionCap.P1080
    private val fps60 = FrameRateCap.FPS_60

    @Test
    fun `a video is listed at 1_5 times the table's bitrate and not below it`() {
        // 1080p60 takes 12 Mbit/s: 18 is the margin.
        assertTrue(video(1080, 1920, 60.0, 18.0).listed(ResolutionCap.ORIGINAL, fps60))
        assertFalse(video(1080, 1920, 60.0, 17.9).listed(ResolutionCap.ORIGINAL, fps60))
    }

    @Test
    fun `the audio track is not counted in the video bitrate`() {
        assertEquals(18_000_000, video(1080, 1920, 60.0, 18.0).videoBitrate)
        assertEquals(18_000_000, video(1080, 1920, 60.0, 18.0, audio = false).videoBitrate)
    }

    @Test
    fun `a lower cap lists more videos`() {
        val fourK = video(3840, 2160, 60.0, 50.0)
        // 2160p60 takes 40: the margin is 60. 1440p60 takes 20: 30. 1080p60 takes 12: 18.
        assertFalse(fourK.listed(ResolutionCap.ORIGINAL, fps60))
        assertTrue(fourK.listed(ResolutionCap.P1440, fps60))
        assertTrue(fourK.listed(ResolutionCap.P720, fps60))
    }

    @Test
    fun `a frame rate cap below the video's rate lists more, and one above it changes nothing`() {
        val fourK = video(3840, 2160, 60.0, 25.0)
        // 2160p30 takes 20: the margin is 30, and 25 is under it. 1080p30 takes 8, 12 at the margin.
        assertFalse(fourK.listed(ResolutionCap.ORIGINAL, FrameRateCap.FPS_30))
        assertTrue(fourK.listed(p1080, FrameRateCap.FPS_30))
        // A 30 fps video in a 60 fps batch is still a 30 fps one: 2160p30 again.
        assertFalse(video(3840, 2160, 30.0, 25.0).listed(ResolutionCap.ORIGINAL, fps60))
        assertTrue(video(3840, 2160, 30.0, 31.0).listed(ResolutionCap.ORIGINAL, fps60))
    }

    @Test
    fun `a video below the cap keeps its own size, so a small one is judged by its own row`() {
        // 720p30 takes 4: the margin is 6, whatever the cap.
        assertFalse(video(720, 1280, 30.0, 5.0).listed(p1080, fps60))
        assertTrue(video(720, 1280, 30.0, 6.0).listed(p1080, fps60))
    }

    @Test
    fun `a 30 fps video that reads 30_2 stays at 30`() {
        // The 30 fps column: 2160p takes 20, margin 30. The 60 fps column would be 60.
        assertTrue(video(3840, 2160, 30.2, 31.0).listed(ResolutionCap.ORIGINAL, FrameRateCap.FPS_30))
    }

    @Test
    fun `the estimated size is the table's bitrate with the encoder's usual overshoot, plus the audio`() {
        val long = video(3840, 2160, 60.0, 120.0, durationMs = 33_000)
        // 1080p60: 12 Mbit/s × 1.25 + 256 kbit/s for 33 s.
        assertEquals(((12_000_000 * 1.25 + 256_000) * 33 / 8).toLong(), long.estimatedBytes(p1080, fps60))
        assertEquals(long.size - long.estimatedBytes(p1080, fps60), long.saving(p1080, fps60))
        // 1080p30 from the same video: 8 Mbit/s.
        assertEquals(((8_000_000 * 1.25 + 256_000) * 33 / 8).toLong(), long.estimatedBytes(p1080, FrameRateCap.FPS_30))
    }

    @Test
    fun `a video with no audio track adds none`() {
        assertEquals((12_000_000 * 1.25 * 10 / 8).toLong(), video(1080, 1920, 60.0, 40.0, audio = false).estimatedBytes(p1080, fps60))
    }

    @Test
    fun `a copy that would not be smaller saves nothing`() {
        assertEquals(0, video(1080, 1920, 60.0, 5.0).saving(p1080, fps60))
    }

    @Test
    fun `a slow motion video is estimated on its flattened length`() {
        // 40 s of file, a 20 s segment at mode 3 (4 times slower): 20 + 20 / 4 = 25 s.
        val slow = video(3840, 2160, 30.0, 100.0, durationMs = 40_000, slowMotion = SlowMotion(0, 20_000, 3))
        assertEquals(((20_000_000 * 1.25 + 256_000) * 25 / 8).toLong(), slow.estimatedBytes(ResolutionCap.ORIGINAL, fps60))
    }
}
