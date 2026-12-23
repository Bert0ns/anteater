package io.github.bert0ns.anteater.compress

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant

class HeifTest {
    private val now = Instant.parse("2026-12-05T09:30:15Z")

    /** A little-endian TIFF with one tag, the orientation. */
    private val tiff = byteArrayOf(
        0x49, 0x49, 0x2A, 0, 8, 0, 0, 0,
        1, 0, 0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0,
        0, 0, 0, 0,
    )

    private fun read(spec: HeicSpec = HeicSpec()) = readHeif(buildHeic(spec).asBytes())

    private fun status(spec: HeicSpec) = read(spec).info.status

    private fun withHeifMarker(heic: ByteArray, level: CompressionLevel, at: Instant) = heic + heifMarkerBox(heic.asBytes(), level, at)

    /** [heic] with the byte [delta] bytes after the start of its `iloc` box set to [value]. */
    private fun patchIloc(heic: ByteArray, delta: Int, value: Int): ByteArray {
        val at = String(heic, Charsets.ISO_8859_1).indexOf("iloc") - 4
        return heic.copyOf().also { it[at + delta] = value.toByte() }
    }

    @Test
    fun `a still 8-bit HEIC is eligible, with its coded size and no rotation`() {
        val heif = read(HeicSpec(width = 4000, height = 3000))
        assertEquals(JpegStatus.ELIGIBLE, heif.info.status)
        assertEquals(PhotoFormat.HEIC, heif.info.format)
        assertEquals(4000 to 3000, heif.width to heif.height)
        assertEquals(0, heif.rotation)
        assertFalse(heif.info.gainMap)
        assertNull(heif.info.marker)
        assertNull(heif.exif)
    }

    @Test
    fun `readPhoto takes a HEIC by its ftyp box and leaves other ftyp files unsupported`() {
        assertEquals(PhotoFormat.HEIC, readPhoto(buildHeic(HeicSpec())).format)
        assertEquals(JpegStatus.ELIGIBLE, readPhoto(buildHeic(HeicSpec())).status)
        val mp4 = box("ftyp", "isom".toByteArray(), u32(0), "isom".toByteArray()) + box("mdat", ByteArray(16))
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(mp4).status)
    }

    @Test
    fun `irot counterclockwise quarter turns become clockwise degrees, as HeifWriter takes them`() {
        assertEquals(0, read(HeicSpec(irot = 0)).rotation)
        assertEquals(270, read(HeicSpec(irot = 1)).rotation)
        assertEquals(180, read(HeicSpec(irot = 2)).rotation)
        assertEquals(90, read(HeicSpec(irot = 3)).rotation)
    }

    @Test
    fun `a grid of 8-bit HEVC tiles is eligible, a tile in 10 bits is not`() {
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(grid = true, irot = 3)))
        assertEquals(90, read(HeicSpec(grid = true, irot = 3)).rotation)
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(grid = true, tileLumaBits = 10)))
    }

    @Test
    fun `10-bit, 4-2-2 and more than 8 bits per channel are unsupported`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(lumaBits = 10)))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(chromaFormat = 2)))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(pixiBits = 10)))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(pixiBits = 8)))
    }

    @Test
    fun `HDR and wide gamut nclx are unsupported, SDR nclx and no colr are eligible`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = nclx(9, 16)))) // BT.2020 PQ
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = nclx(9, 18)))) // BT.2020 HLG
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = nclx(12, 13)))) // Display P3
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = nclx(1, 8)))) // linear
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(colr = nclx(1, 13))))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(colr = nclx(2, 2, matrix = 2))))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(colr = nclx(6, 6, fullRange = false))))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(colr = null)))
    }

    @Test
    fun `an sRGB ICC profile is eligible, a Display P3 one is not`() {
        val srgb = iccProfile(SRGB_PRIMARIES.first, SRGB_PRIMARIES.second, SRGB_PRIMARIES.third)
        val p3 = iccProfile(P3_PRIMARIES.first, P3_PRIMARIES.second, P3_PRIMARIES.third)
        assertTrue(srgbIcc(srgb))
        assertFalse(srgbIcc(p3))
        assertFalse(srgbIcc(ByteArray(10)))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(colr = iccColr(srgb))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = iccColr(p3))))
    }

    @Test
    fun `a mirror, a crop or an unknown essential property is unsupported, an unknown optional one is not`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(box("imir", byteArrayOf(0)) to true))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(box("clap", ByteArray(32)) to true))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(box("lsel", u16(0)) to true))))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(primaryProperties = listOf(box("abcd", u16(0)) to false))))
    }

    @Test
    fun `an image sequence is animated`() {
        assertEquals(JpegStatus.ANIMATED, status(HeicSpec(brands = listOf("msf1", "msf1", "heic", "hevc"))))
        assertEquals(JpegStatus.ANIMATED, status(HeicSpec(after = listOf(box("moov", ByteArray(8))))))
    }

    @Test
    fun `an AVIF with an av01 primary item is unsupported whatever its brands`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(brands = listOf("avif", "avif", "mif1", "miaf"), primaryType = "av01")))
    }

    @Test
    fun `boxes too short for their fields are unsupported, never read past their end`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(extraInfes = listOf(box("infe")))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(box("irot") to true))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(fullBox("pixi", 0, 0, byteArrayOf(0)) to false))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(fullBox("pixi", 0, 0, byteArrayOf(3, 8)) to false))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(fullBox("ispe", 0, 0, u32(640)) to false))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(primaryProperties = listOf(box("hvcC", ByteArray(19)) to true))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = box("colr", "nclx".toByteArray(), u16(1), u16(13), u16(6)))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(colr = box("colr", "nc".toByteArray()))))
    }

    @Test
    fun `a file cut inside its item properties is unsupported`() {
        val heic = buildHeic(HeicSpec(irot = 1))
        for (type in listOf("irot", "ispe", "hvcC")) {
            val cut = heic.copyOf(String(heic, Charsets.ISO_8859_1).indexOf(type) + 4)
            assertEquals(type, JpegStatus.UNSUPPORTED, readPhoto(cut).status)
        }
    }

    @Test
    fun `infe versions other than 2 and 3, protected items and duplicate ids are unsupported`() {
        val v1 = fullBox("infe", 1, 0, u16(20), u16(0), "abc\u0000".toByteArray(), ByteArray(4))
        val protected = fullBox("infe", 2, 0, u16(20), u16(1), "hvc1".toByteArray(), byteArrayOf(0))
        val duplicate = fullBox("infe", 2, 0, u16(1), u16(0), "hvc1".toByteArray(), byteArrayOf(0))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(extraInfes = listOf(v1))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(extraInfes = listOf(protected))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(extraInfes = listOf(duplicate))))
    }

    @Test(timeout = 5_000)
    fun `an iloc of zero-sized extents is refused before it lists them`() {
        // 65,535 items of 65,535 extents whose fields take no bytes: 4 billion extents in 400 kB.
        val items = ByteArrayOutputStream().apply { for (id in 1..65_535) write(u16(id) + u16(0) + u16(0xFFFF)) }.toByteArray()
        val iloc = fullBox("iloc", 0, 0, u16(0x0000), u16(65_535), items)
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(iloc = iloc)))
    }

    @Test
    fun `an iloc pointing into another file, or of an unknown version, is unsupported`() {
        val heic = buildHeic(HeicSpec())
        assertEquals(JpegStatus.ELIGIBLE, readPhoto(heic).status)
        // box header (8), version and flags (4), sizes (2), item count (2), item_ID (2), construction_method (2), then data_reference_index
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(patchIloc(heic, 21, 1)).status)
        assertEquals(JpegStatus.UNSUPPORTED, readPhoto(patchIloc(heic, 8, 3)).status)
    }

    @Test
    fun `an XMP item that cannot be read as plain text is unsupported`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(xmp = "<x/>", xmpLocated = false)))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(xmp = "<x/>", xmpEncoding = "gzip")))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(xmp = "<x/>" + " ".repeat(300_000))))
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(xmp = "<x/>", xmpEncoding = "")))
    }

    @Test
    fun `AVIF and multi-layer HEIF are unsupported`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(brands = listOf("avif", "avif", "miaf"))))
        assertEquals(JpegStatus.UNSUPPORTED, status(HeicSpec(brands = listOf("heim", "heim"))))
    }

    @Test
    fun `Motion Photos are detected by their XMP and by Samsung's mpvd box`() {
        assertEquals(JpegStatus.MOTION_PHOTO, status(HeicSpec(xmp = """<x:xmpmeta GCamera:MotionPhoto="1"/>""")))
        assertEquals(JpegStatus.MOTION_PHOTO, status(HeicSpec(after = listOf(box("mpvd", ByteArray(100))))))
    }

    @Test
    fun `depth maps, alpha, extra images and foreign XMP containers are excluded as containers`() {
        assertEquals(JpegStatus.CONTAINER, status(HeicSpec(aux = "urn:mpeg:hevc:2015:auxid:2")))
        assertEquals(JpegStatus.CONTAINER, status(HeicSpec(aux = "urn:mpeg:hevc:2015:auxid:1")))
        assertEquals(JpegStatus.CONTAINER, status(HeicSpec(extraImage = true)))
        val foreign = """<Container:Directory><rdf:Seq><rdf:li Item:Semantic="Primary"/><rdf:li Item:Semantic="Depth"/></rdf:Seq></Container:Directory>"""
        assertEquals(JpegStatus.CONTAINER, status(HeicSpec(xmp = foreign)))
    }

    @Test
    fun `a thumbnail is no reason to exclude a photo, and an XMP item counts as a loss`() {
        val heif = read(HeicSpec(thumbnail = true, xmp = "<x:xmpmeta/>"))
        assertEquals(JpegStatus.ELIGIBLE, heif.info.status)
        assertTrue(heif.info.losses.xmp)
        assertFalse(read().info.losses.xmp)
    }

    @Test
    fun `a gain map, as an aux image, a tmap item or hdrgm XMP, is flagged and never compressible`() {
        for (spec in listOf(HeicSpec(aux = "urn:com:apple:photo:2020:aux:hdrgainmap"), HeicSpec(tmap = true), HeicSpec(xmp = "<x hdrgm:Version=\"1.0\" xmlns:hdrgm=\"$HDRGM\"/>"))) {
            val info = read(spec).info
            assertEquals(JpegStatus.ELIGIBLE, info.status)
            assertTrue(info.gainMap)
            assertFalse(info.compressible(36, heicEncoder = true))
        }
    }

    @Test
    fun `bytes after the boxes or an unknown top-level box are trailing data, a SEF Motion Photo is its own status`() {
        assertEquals(JpegStatus.TRAILING_DATA, status(HeicSpec(trailer = ByteArray(10) { 0x55 })))
        assertEquals(JpegStatus.TRAILING_DATA, status(HeicSpec(after = listOf(box("abcd", ByteArray(4))))))
        assertEquals(JpegStatus.SEF_MOTION_PHOTO, readPhoto(withSef(buildHeic(HeicSpec()), "MotionPhoto_Data")).status)
        assertEquals(JpegStatus.TRAILING_DATA, readPhoto(withSef(buildHeic(HeicSpec()), "Image_UTC_Data")).status)
        assertEquals(JpegStatus.ELIGIBLE, status(HeicSpec(after = listOf(box("free", ByteArray(4))))))
    }

    @Test
    fun `the Exif TIFF data is found with or without the Exif header, in mdat or in idat`() {
        assertArrayEquals(tiff, read(HeicSpec(exif = tiff)).exif)
        assertArrayEquals(tiff, read(HeicSpec(exif = tiff, exifPrefix = false)).exif)
        assertArrayEquals(tiff, read(HeicSpec(exif = tiff, exifInIdat = true)).exif)
        assertArrayEquals(tiff, read(HeicSpec(exif = tiff, xmp = "<x/>", grid = true)).exif)
    }

    @Test
    fun `a HEIC compressible only with a HEIC encoder`() {
        val info = read().info
        assertFalse(info.compressible(36))
        assertTrue(info.compressible(36, heicEncoder = true))
    }

    @Test
    fun `the marker is a uuid box at the end that reads back, and a second one is refused`() {
        val heic = buildHeic(HeicSpec(exif = tiff))
        val marked = withHeifMarker(heic, CompressionLevel.BALANCED, now)
        assertArrayEquals(heic, marked.copyOfRange(0, heic.size))
        val heif = readHeif(marked.asBytes())
        assertEquals(JpegStatus.ELIGIBLE, heif.info.status)
        assertEquals(Marker(1, "balanced", "2026-12-05T09:30:15Z"), heif.info.marker)
        assertArrayEquals(tiff, heif.exif)
        assertThrows(IllegalArgumentException::class.java) { withHeifMarker(marked, CompressionLevel.SMALLEST, now) }
    }

    @Test
    fun `the marker is refused after a box that runs to the end of the file`() {
        val heic = buildHeic(HeicSpec())
        val open = heic + byteArrayOf(0, 0, 0, 0) + "free".toByteArray() + ByteArray(4)
        assertThrows(IllegalArgumentException::class.java) { withHeifMarker(open, CompressionLevel.HIGH, now) }
    }

    @Test
    fun `a uuid box that is not Anteater's is trailing data`() {
        val other = box("uuid", ByteArray(16) { 7 }, ByteArray(8))
        assertEquals(JpegStatus.TRAILING_DATA, status(HeicSpec(after = listOf(other))))
    }

    @Test
    fun `a cut or damaged file never throws and is never eligible`() {
        val heic = buildHeic(HeicSpec(exif = tiff, xmp = "<x/>", grid = true, thumbnail = true, irot = 1))
        for (length in 0 until heic.size step 3) {
            val info = readPhoto(heic.copyOf(length))
            assertTrue("cut at $length", info.status != JpegStatus.ELIGIBLE)
        }
        for (at in 0 until heic.size step 7) {
            val damaged = heic.copyOf().also { it[at] = (it[at].toInt() xor 0xFF).toByte() }
            readPhoto(damaged) // must not throw
        }
    }
}
