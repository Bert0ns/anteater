package io.github.bert0ns.anteater.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.zip.Deflater

class PhotoFormatsTest {
    private val now = Instant.parse("2026-12-04T15:30:45Z")

    // --- PNG ---

    @Test
    fun `static 8-bit PNG is eligible`() {
        val png = buildPng(width = 1080, height = 2400, bitDepth = 8, colorType = 6)
        val info = readPhoto(png)

        assertEquals(PhotoFormat.PNG, info.format)
        assertEquals(JpegStatus.ELIGIBLE, info.status)
        assertFalse(info.gainMap)
        assertTrue(info.compressible(30))
    }

    @Test
    fun `16-bit PNG is unsupported`() {
        val info = readPhoto(buildPng(width = 100, height = 100, bitDepth = 16, colorType = 6))
        assertEquals(PhotoFormat.PNG, info.format)
        assertEquals(JpegStatus.UNSUPPORTED, info.status)
        assertFalse(info.compressible(36))
    }

    @Test
    fun `animated PNG with acTL is excluded as animated`() {
        val info = readPhoto(buildPng(extraChunks = listOf("acTL" to ByteArray(8))))
        assertEquals(JpegStatus.ANIMATED, info.status)
        assertFalse(info.compressible(36))
    }

    @Test
    fun `HDR PNG with cICP PQ or HLG is unsupported`() {
        val pq = readPhoto(buildPng(extraChunks = listOf("cICP" to byteArrayOf(9, 16, 0, 1))))
        val hlg = readPhoto(buildPng(extraChunks = listOf("cICP" to byteArrayOf(9, 18, 0, 1))))
        val srgb = readPhoto(buildPng(extraChunks = listOf("cICP" to byteArrayOf(1, 13, 0, 1))))

        assertEquals(JpegStatus.UNSUPPORTED, pq.status)
        assertEquals(JpegStatus.UNSUPPORTED, hlg.status)
        assertEquals(JpegStatus.ELIGIBLE, srgb.status)
    }

    @Test
    fun `PNG with XMP MotionPhoto, gain map, or foreign container is detected for both plain and compressed iTXt`() {
        val motion = readPhoto(buildPng(extraChunks = listOf("iTXt" to pngItxt("""<x:xmpmeta Camera:MotionPhoto="1"/>""", compressed = false))))
        val motionZlib = readPhoto(buildPng(extraChunks = listOf("iTXt" to pngItxt("""<x:xmpmeta Camera:MotionPhoto="1"/>""", compressed = true))))
        val hdrgm = readPhoto(buildPng(extraChunks = listOf("iTXt" to pngItxt("""<x:xmpmeta xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"/>""", compressed = false))))
        val foreign = readPhoto(buildPng(extraChunks = listOf("iTXt" to pngItxt("""<Container:Directory><Item Semantic="Depth"/></Container:Directory>""", compressed = false))))

        assertEquals(JpegStatus.MOTION_PHOTO, motion.status)
        assertEquals(JpegStatus.MOTION_PHOTO, motionZlib.status)
        assertTrue(motion.losses.xmp)
        assertEquals(JpegStatus.ELIGIBLE, hdrgm.status)
        assertTrue(hdrgm.gainMap)
        assertFalse(hdrgm.compressible(36))
        assertEquals(JpegStatus.CONTAINER, foreign.status)
    }

    @Test
    fun `PNG with trailing data after IEND is excluded`() {
        val info = readPhoto(buildPng() + byteArrayOf(1, 2, 3))
        assertEquals(JpegStatus.TRAILING_DATA, info.status)
    }

    @Test
    fun `PNG with overflowing chunk length is unsupported`() {
        val malformed = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), // huge chunk length
            0x49, 0x48, 0x44, 0x52, // IHDR
            0, 0, 0, 0,
        )
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(malformed).status)
    }

    // --- WebP ---

    @Test
    fun `static simple and extended WebP are eligible`() {
        val simple = readPhoto(buildSimpleWebp("VP8 ", ByteArray(20)))
        val lossless = readPhoto(buildSimpleWebp("VP8L", ByteArray(20)))
        val extended = readPhoto(buildExtendedWebp(flags = 0x10, chunks = listOf("ALPH" to ByteArray(4), "VP8 " to ByteArray(20))))

        assertEquals(PhotoFormat.WEBP, simple.format)
        assertEquals(JpegStatus.ELIGIBLE, simple.status)
        assertEquals(JpegStatus.ELIGIBLE, lossless.status)
        assertEquals(JpegStatus.ELIGIBLE, extended.status)
        assertTrue(extended.compressible(30))
    }

    @Test
    fun `animated WebP is excluded via VP8X flag or ANIM chunk`() {
        val flagAnim = readPhoto(buildExtendedWebp(flags = 0x02, chunks = listOf("VP8 " to ByteArray(10))))
        val chunkAnim = readPhoto(buildExtendedWebp(flags = 0x00, chunks = listOf("ANIM" to ByteArray(6), "VP8 " to ByteArray(10))))

        assertEquals(JpegStatus.ANIMATED, flagAnim.status)
        assertEquals(JpegStatus.ANIMATED, chunkAnim.status)
    }

    @Test
    fun `WebP with XMP MotionPhoto, gain map, foreign container, or trailing bytes is detected`() {
        val motion = readPhoto(buildExtendedWebp(0x04, listOf("VP8 " to ByteArray(10), "XMP " to """<x:xmpmeta GCamera:MotionPhoto="1"/>""".toByteArray())))
        val hdrgm = readPhoto(buildExtendedWebp(0x04, listOf("VP8 " to ByteArray(10), "XMP " to """<x:xmpmeta xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"/>""".toByteArray())))
        val foreign = readPhoto(buildExtendedWebp(0x04, listOf("VP8 " to ByteArray(10), "XMP " to """<Container:Directory><Item Semantic="MotionPhoto"/></Container:Directory>""".toByteArray())))
        val trailing = readPhoto(buildSimpleWebp("VP8 ", ByteArray(10)) + byteArrayOf(0xAA.toByte()))

        assertEquals(JpegStatus.MOTION_PHOTO, motion.status)
        assertTrue(motion.losses.xmp)
        assertEquals(JpegStatus.ELIGIBLE, hdrgm.status)
        assertTrue(hdrgm.gainMap)
        assertFalse(hdrgm.compressible(36))
        assertEquals(JpegStatus.CONTAINER, foreign.status)
        assertEquals(JpegStatus.TRAILING_DATA, trailing.status)
    }

    @Test
    fun `WebP with overflowing RIFF or chunk size is unsupported`() {
        val hugeRiff = "RIFF".toByteArray() + byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()) + "WEBP".toByteArray() + ByteArray(8)
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(hugeRiff).status)

        val hugeChunk = "RIFF".toByteArray() + byteArrayOf(20, 0, 0, 0) + "WEBP".toByteArray() +
            "VP8 ".toByteArray() + byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()) + ByteArray(8)
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(hugeChunk).status)
    }

    @Test
    fun `WebP marker upgrades simple WebP to VP8X and appends ANTR, and reads back cleanly`() {
        val simple = buildSimpleWebp("VP8 ", ByteArray(15))
        val marked = withWebpMarker(simple, CompressionLevel.BALANCED, now, width = 800, height = 600)
        val info = readPhoto(marked)

        assertEquals(PhotoFormat.WEBP, info.format)
        assertEquals(JpegStatus.ELIGIBLE, info.status)
        assertEquals(Marker(1, "balanced", "2026-12-04T15:30:45Z"), info.marker)
        assertEquals("VP8X", String(marked, 12, 4, Charsets.US_ASCII))
        assertThrowsIllegalArgument { withWebpMarker(marked, CompressionLevel.SMALLEST, now, 800, 600) }
    }

    @Test
    fun `WebP marker on extended WebP preserves existing chunks and reads cribrum marker`() {
        val extended = buildExtendedWebp(flags = 0x10, chunks = listOf("ALPH" to ByteArray(4), "VP8 " to ByteArray(12)))
        val marked = withWebpMarker(extended, CompressionLevel.HIGH, now, 640, 480)
        assertEquals(Marker(1, "high", "2026-12-04T15:30:45Z"), readPhoto(marked).marker)

        val cribrumPayload = "cribrum\u0000version=1\nlevel=smallest\ncompressed_at=2026-01-01T00:00:00Z\n".toByteArray(Charsets.US_ASCII)
        val legacy = buildExtendedWebp(flags = 0, chunks = listOf("VP8 " to ByteArray(10), "ANTR" to cribrumPayload))
        assertEquals(Marker(1, "smallest", "2026-01-01T00:00:00Z"), readPhoto(legacy).marker)
    }

    // --- Target paths and saving estimates ---

    @Test
    fun `targetFileFor keeps JPEG and WebP paths and changes PNG extension to webp`() {
        assertEquals(File("/a/b.jpg"), targetFileFor(File("/a/b.jpg"), PhotoFormat.JPEG))
        assertEquals(File("/a/b.webp"), targetFileFor(File("/a/b.webp"), PhotoFormat.WEBP))
        assertEquals(File("/a/shot.webp"), targetFileFor(File("/a/shot.png"), PhotoFormat.PNG))
        assertEquals(File("/a/shot.webp"), targetFileFor(File("/a/shot.PNG"), PhotoFormat.PNG))
        assertEquals(File("/a/noext.webp"), targetFileFor(File("/a/noext"), PhotoFormat.PNG))
    }

    @Test
    fun `saving estimates scale by format and compression level`() {
        val pngInfo = JpegInfo(JpegStatus.ELIGIBLE, format = PhotoFormat.PNG)
        val webpInfo = JpegInfo(JpegStatus.ELIGIBLE, format = PhotoFormat.WEBP)

        val pngHigh = estimatedSaving(10_000_000, 1080, 2400, pngInfo, CompressionLevel.HIGH)
        val pngSmall = estimatedSaving(10_000_000, 1080, 2400, pngInfo, CompressionLevel.SMALLEST)
        val webpBalanced = estimatedSaving(10_000_000, 4000, 3000, webpInfo, CompressionLevel.BALANCED)

        assertTrue(pngHigh in 7_000_000..8_000_000)
        assertTrue(pngSmall > pngHigh)
        assertTrue(webpBalanced in 2_000_000..3_500_000)
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        val caught = runCatching(block).exceptionOrNull()
        assertNotNull(caught)
        assertTrue(caught is IllegalArgumentException)
    }
}

// --- Synthetic test builders ---

private fun pngChunk(type: String, data: ByteArray): ByteArray {
    val len = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(data.size).array()
    return len + type.toByteArray(Charsets.US_ASCII) + data + ByteArray(4) // CRC ignored by header reader
}

private fun buildPng(
    width: Int = 100,
    height: Int = 100,
    bitDepth: Int = 8,
    colorType: Int = 6,
    extraChunks: List<Pair<String, ByteArray>> = emptyList(),
): ByteArray {
    val ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN)
        .putInt(width).putInt(height).put(bitDepth.toByte()).put(colorType.toByte())
        .put(0).put(0).put(0).array()
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    out.write(pngChunk("IHDR", ihdr))
    for ((t, d) in extraChunks) out.write(pngChunk(t, d))
    out.write(pngChunk("IDAT", byteArrayOf(0x78, 0x9C.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x01)))
    out.write(pngChunk("IEND", ByteArray(0)))
    return out.toByteArray()
}

private fun pngItxt(xmp: String, compressed: Boolean): ByteArray {
    val raw = xmp.toByteArray(Charsets.UTF_8)
    val text = if (!compressed) {
        raw
    } else {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val buf = ByteArray(raw.size + 64)
        val n = deflater.deflate(buf)
        deflater.end()
        buf.copyOf(n)
    }
    return "XML:com.adobe.xmp\u0000".toByteArray(Charsets.US_ASCII) +
        byteArrayOf(if (compressed) 1 else 0, 0, 0, 0) +
        text
}

private fun riffChunk(fourcc: String, data: ByteArray): ByteArray {
    val len = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.size).array()
    val pad = if (data.size and 1 != 0) byteArrayOf(0) else ByteArray(0)
    return fourcc.toByteArray(Charsets.US_ASCII) + len + data + pad
}

private fun buildSimpleWebp(fourcc: String, payload: ByteArray): ByteArray {
    val body = riffChunk(fourcc, payload)
    val riffSize = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4 + body.size).array()
    return "RIFF".toByteArray() + riffSize + "WEBP".toByteArray() + body
}

private fun buildExtendedWebp(flags: Int, chunks: List<Pair<String, ByteArray>>): ByteArray {
    val vp8x = byteArrayOf(flags.toByte(), 0, 0, 0, 99, 0, 0, 99, 0, 0)
    val out = ByteArrayOutputStream()
    out.write(riffChunk("VP8X", vp8x))
    for ((f, d) in chunks) out.write(riffChunk(f, d))
    val body = out.toByteArray()
    val riffSize = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(4 + body.size).array()
    return "RIFF".toByteArray() + riffSize + "WEBP".toByteArray() + body
}
