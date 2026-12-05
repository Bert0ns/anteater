package io.github.bert0ns.anteater.compress

import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val ELIGIBLE = JpegInfo(JpegStatus.ELIGIBLE, quality = 95)

@RunWith(RobolectricTestRunner::class)
class CompressIndexTest {
    private val index = memoryIndex()

    @After
    fun close() = index.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    private suspend fun photo(path: String, size: Long, info: JpegInfo? = ELIGIBLE, mime: String = "image/jpeg"): MediaRef {
        val image = MediaRef(path, size, 1)
        index.record(image)
        index.setMetadata(path, ImageMetadata(4000, 3000, mime))
        if (info != null) index.setJpeg(path, info)
        return image
    }

    private suspend fun listed(sdk: Int = 34) = index.compressible(sdk).map { it.path }

    @Test
    fun `the compress list is largest first and keeps what the scan read`() = test {
        photo("/p/small.jpg", 1_000)
        val marker = Marker(1, "balanced", "2026-11-03T10:15:30Z")
        val losses = Losses(reEdit = true, depthMap = false, xmp = true, c2pa = true)
        photo("/p/large.jpg", 9_000, JpegInfo(JpegStatus.ELIGIBLE, gainMap = true, quality = 92, marker = marker, losses = losses))
        photo("/p/middle.jpg", 5_000)

        assertEquals(listOf("/p/large.jpg", "/p/middle.jpg", "/p/small.jpg"), listed())
        val large = index.compressible(34).first()
        assertEquals(CompressibleImage("/p/large.jpg", 9_000, 4000, 3000, JpegInfo(JpegStatus.ELIGIBLE, true, 92, marker, losses)), large)
    }

    @Test
    fun `the list leaves out ineligible, trashed, unreadable and excluded photos, and Ultra HDR below API 34`() = test {
        photo("/p/a.jpg", 10)
        photo("/p/motion.jpg", 20, JpegInfo(JpegStatus.MOTION_PHOTO))
        photo("/p/trashed.jpg", 30)
        index.setReviewState("/p/trashed.jpg", ReviewState.TRASHED)
        photo("/p/hidden/b.jpg", 40)
        index.excludeFolder("/p/hidden")
        photo("/p/hdr.jpg", 50, JpegInfo(JpegStatus.ELIGIBLE, gainMap = true, quality = 95))
        photo("/p/unreadable.jpg", 60)
        index.setUnreadable("/p/unreadable.jpg")

        assertEquals(listOf("/p/a.jpg"), listed(sdk = 33))
        assertEquals(listOf("/p/hdr.jpg", "/p/a.jpg"), listed(sdk = 34))
    }

    @Test
    fun `only supported photo formats not read yet are to read, and a changed file is read again`() = test {
        photo("/p/read.jpg", 10)
        photo("/p/new.jpg", 10, info = null)
        photo("/p/a.png", 10, info = null, mime = "image/png")
        photo("/p/b.webp", 10, info = null, mime = "image/webp")
        photo("/p/c.heic", 10, info = null, mime = "image/heic")
        photo("/p/c2.heic", 10, info = null, mime = "image/heif")
        photo("/p/d.gif", 10, info = null, mime = "image/gif")
        photo("/p/e.avif", 10, info = null, mime = "image/avif")

        assertEquals(listOf("/p/a.png", "/p/b.webp", "/p/c.heic", "/p/c2.heic", "/p/new.jpg"), index.jpegsToRead().map { it.path })
        index.record(MediaRef("/p/read.jpg", 11, 2))
        index.setMetadata("/p/read.jpg", ImageMetadata(4000, 3000, "image/jpeg"))
        assertEquals(listOf("/p/a.png", "/p/b.webp", "/p/c.heic", "/p/c2.heic", "/p/new.jpg", "/p/read.jpg"), index.jpegsToRead().map { it.path })
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun `non-JPEG photos with gain maps stay excluded even on API 34+`() = test {
        photo("/p/hdr.jpg", 50, JpegInfo(JpegStatus.ELIGIBLE, gainMap = true, quality = 95, format = PhotoFormat.JPEG))
        photo("/p/hdr.webp", 60, JpegInfo(JpegStatus.ELIGIBLE, gainMap = true, format = PhotoFormat.WEBP), mime = "image/webp")
        photo("/p/sdr.webp", 30, JpegInfo(JpegStatus.ELIGIBLE, format = PhotoFormat.WEBP), mime = "image/webp")
        photo("/p/sdr.png", 20, JpegInfo(JpegStatus.ELIGIBLE, format = PhotoFormat.PNG), mime = "image/png")

        assertEquals(listOf("/p/hdr.jpg", "/p/sdr.webp", "/p/sdr.png"), listed(sdk = 34))
        assertEquals(listOf("/p/sdr.webp", "/p/sdr.png"), listed(sdk = 33))
    }

    @Test
    fun `HEIC photos are listed only when the phone has a HEIC encoder, and never with a gain map`() = test {
        photo("/p/a.heic", 30, JpegInfo(JpegStatus.ELIGIBLE, format = PhotoFormat.HEIC), mime = "image/heif")
        photo("/p/hdr.heic", 40, JpegInfo(JpegStatus.ELIGIBLE, gainMap = true, format = PhotoFormat.HEIC), mime = "image/heif")
        photo("/p/b.jpg", 20)

        assertEquals(listOf("/p/b.jpg"), listed(sdk = 36))
        assertEquals(listOf("/p/a.heic", "/p/b.jpg"), index.compressible(36, heicEncoder = true).map { it.path })
        assertEquals(PhotoFormat.HEIC, index.compressible(36, heicEncoder = true).first().info.format)
    }

    @Test
    fun `a video is neither read as a JPEG nor listed, whatever the index holds for it`() = test {
        photo("/p/a.jpg", 10)
        index.record(MediaRef("/p/clip.mp4", 900, 1, MediaType.VIDEO))
        index.setMetadata("/p/clip.mp4", ImageMetadata(4000, 3000, "image/jpeg"))
        assertEquals(emptyList<String>(), index.jpegsToRead().map { it.path })
        index.setJpeg("/p/clip.mp4", ELIGIBLE)

        assertEquals(listOf("/p/a.jpg"), listed())
    }
}

@RunWith(RobolectricTestRunner::class)
class CompressVideoIndexTest {
    private val index = memoryIndex()

    @After
    fun close() = index.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    private suspend fun video(path: String, size: Long, info: VideoInfo? = VideoInfo(VideoStatus.ELIGIBLE), metadata: Boolean = true) {
        index.record(MediaRef(path, size, 1, MediaType.VIDEO))
        if (metadata) index.setVideoMetadata(path, VideoMetadata(3840, 2160, 30_000, 59.94, size * 8000 / 30_000, true, "video/hevc", true))
        if (info != null) index.setVideo(path, info)
    }

    @Test
    fun `the videos are not listed, and not even known, before a video scan has filled the table`() = test {
        video("/v/a.mp4", 100, info = null)

        assertNull(index.compressibleVideos())
    }

    @Test
    fun `the list is largest first and keeps what the scan read, with the file's mtime`() = test {
        video("/v/small.mp4", 1_000, VideoInfo(VideoStatus.ELIGIBLE, HdrTransfer.SDR, Tracks(1, 0, 0)))
        video("/v/large.mp4", 9_000, VideoInfo(VideoStatus.ELIGIBLE, HdrTransfer.HLG, slowMotion = SlowMotion(268, 18_900, 3)))

        assertEquals(
            listOf(
                CompressibleVideo("/v/large.mp4", 9_000, 3840, 2160, 30_000, 59.94, HdrTransfer.HLG, true, SlowMotion(268, 18_900, 3), mtimeNs = 1),
                CompressibleVideo("/v/small.mp4", 1_000, 3840, 2160, 30_000, 59.94, HdrTransfer.SDR, false, null, mtimeNs = 1),
            ),
            index.compressibleVideos(),
        )
    }

    @Test
    fun `the list leaves out ineligible, trashed, unreadable and excluded videos, those with no metadata yet, and a slow motion segment the compressor refuses`() = test {
        video("/v/ok.mp4", 10)
        video("/v/unknown.mp4", 20, VideoInfo(VideoStatus.UNKNOWN_BOX))
        video("/v/trashed.mp4", 30)
        index.setReviewState("/v/trashed.mp4", ReviewState.TRASHED)
        video("/v/hidden/b.mp4", 40)
        index.excludeFolder("/v/hidden")
        video("/v/unreadable.mp4", 50)
        index.setUnreadable("/v/unreadable.mp4")
        video("/v/nometa.mp4", 60, metadata = false)
        video("/v/backwards.mp4", 70, VideoInfo(VideoStatus.ELIGIBLE, slowMotion = SlowMotion(900, 100, 3)))
        video("/v/mode.mp4", 80, VideoInfo(VideoStatus.ELIGIBLE, slowMotion = SlowMotion(0, 100, 11)))

        assertEquals(listOf("/v/ok.mp4"), index.compressibleVideos()?.map { it.path })
    }
}
