package io.github.bert0ns.anteater.compress

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JpegTest {
    private fun status(bytes: ByteArray) = readJpeg(bytes).status

    @Test
    fun `a plain 8-bit baseline jpeg is eligible, with no marker and nothing to lose`() {
        val info = readJpeg(jpeg(EXIF))

        assertEquals(JpegStatus.ELIGIBLE, info.status)
        assertFalse(info.gainMap)
        assertNull(info.marker)
        assertEquals(Losses(), info.losses)
        assertTrue(info.compressible(30))
    }

    @Test
    fun `extended and progressive 8-bit jpegs are eligible, a 12-bit or lossless one is not`() {
        assertEquals(JpegStatus.ELIGIBLE, status(jpeg(sof = sof(0xC1))))
        assertEquals(JpegStatus.ELIGIBLE, status(jpeg(sof = sof(0xC2))))
        assertEquals(JpegStatus.UNSUPPORTED, status(jpeg(sof = sof(0xC1, precision = 12))))
        assertEquals(JpegStatus.UNSUPPORTED, status(jpeg(sof = sof(0xC3))))
        assertEquals(JpegStatus.UNSUPPORTED, status(jpeg(sof = sof(0xC9))))
    }

    @Test
    fun `bytes that are not a jpeg are unsupported, whatever the name`() {
        assertEquals(JpegStatus.UNSUPPORTED, status(ascii("\u0089PNG\r\n\u001a\n") + ByteArray(32)))
        assertEquals(JpegStatus.UNSUPPORTED, status(ByteArray(0)))
    }

    @Test
    fun `the motion photo flag is found as an attribute and as an element, under any prefix`() {
        val flags = listOf(
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MotionPhoto="1"/>""",
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MicroVideo='1'/>""",
            """<rdf:Description xmlns:Cam="http://ns.google.com/photos/1.0/camera/"><Cam:MotionPhoto>1</Cam:MotionPhoto></rdf:Description>""",
            """<rdf:Description xmlns:x1="http://ns.google.com/photos/1.0/camera/"><x1:MicroVideo> 1 </x1:MicroVideo></rdf:Description>""",
        )
        for (flag in flags) assertEquals(flag, JpegStatus.MOTION_PHOTO, status(jpeg(EXIF, xmp(rdf(flag)))))
    }

    @Test
    fun `a motion photo flag set to 0, or a key that only starts like one, is not a motion photo`() {
        val others = listOf(
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MotionPhoto="0"/>""",
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MotionPhotoVersion="1"/>""",
            """<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"><GCamera:MicroVideoOffset>1</GCamera:MicroVideoOffset></rdf:Description>""",
        )
        for (other in others) assertEquals(other, JpegStatus.ELIGIBLE, status(jpeg(EXIF, xmp(rdf(other)))))
    }

    @Test
    fun `a SEF trailer with MotionPhoto_Data is a motion photo, and one without it is eligible`() {
        assertEquals(JpegStatus.SEF_MOTION_PHOTO, status(withSef(jpeg(EXIF), "Image_UTC_Data", "MotionPhoto_Data")))
        assertEquals(JpegStatus.ELIGIBLE, status(withSef(jpeg(EXIF), "Image_UTC_Data", "MCC_Data", "Camera_Capture_Mode_Info")))
    }

    @Test
    fun `an Ultra HDR file is eligible, but compressible only from API 34`() {
        for (file in listOf(ultraHdr(), ultraHdr(iso = true))) {
            val info = readJpeg(file)

            assertEquals(JpegStatus.ELIGIBLE, info.status)
            assertTrue(info.gainMap)
            assertFalse(info.compressible(33))
            assertTrue(info.compressible(34))
        }
    }

    @Test
    fun `an Ultra HDR file with a SEF trailer after the gain map is eligible`() {
        assertEquals(JpegStatus.ELIGIBLE, status(withSef(ultraHdr(), "Image_UTC_Data")))
    }

    @Test
    fun `the gain map markers without an MPF APP2 are no gain map`() {
        assertFalse(readJpeg(jpeg(EXIF, ISO_21496)).gainMap)
    }

    @Test
    fun `a container item that is neither Primary nor GainMap is not eligible, under any prefix`() {
        val directory = """<rdf:Description xmlns:GContainer="http://ns.google.com/photos/1.0/container/" xmlns:GItem="http://ns.google.com/photos/1.0/container/item/"><GContainer:Directory><rdf:Seq>""" +
            """<rdf:li rdf:parseType="Resource"><GContainer:Item GItem:Semantic="Primary" GItem:Mime="image/jpeg"/></rdf:li>""" +
            """<rdf:li rdf:parseType="Resource"><GContainer:Item><GItem:Semantic>Depth</GItem:Semantic></GContainer:Item></rdf:li>""" +
            """</rdf:Seq></GContainer:Directory></rdf:Description>"""

        assertEquals(JpegStatus.CONTAINER, status(jpeg(EXIF, xmp(rdf(directory)))))
    }

    @Test
    fun `unknown data after the image is not eligible`() {
        assertEquals(JpegStatus.TRAILING_DATA, status(jpeg(EXIF) + ascii("ftypmp42") + ByteArray(100)))
        // still ends in EOI, but MPF's last image does not end there
        assertEquals(JpegStatus.TRAILING_DATA, status(ultraHdr() + jpeg()))
        // a SEF trailer cut off leaves bytes that do not end in EOI
        assertEquals(JpegStatus.TRAILING_DATA, status(withSef(jpeg(EXIF) + ByteArray(10), "Image_UTC_Data")))
        // SEFT at the end with no directory to cut it off at
        assertEquals(JpegStatus.TRAILING_DATA, status(jpeg(EXIF) + ascii("\u0004\u0000\u0000\u0000SEFT")))
    }

    @Test
    fun `a header walk that never reaches SOS is unsupported, so nothing behind a broken segment is missed`() {
        val noSos = concat(listOf(ascii("\u00FF\u00D8"), EXIF, sof(), ByteArray(64) { 0x55 }, ascii("\u00FF\u00D9")))
        assertEquals(JpegStatus.UNSUPPORTED, status(noSos))
        val motionBehindJunk = jpeg(EXIF, byteArrayOf(0, 0), xmp(rdf("""<rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MotionPhoto="1"/>""")))
        assertEquals(JpegStatus.UNSUPPORTED, status(motionBehindJunk))
        // thousands of empty segments before SOS: the walk gives up instead of reading them all
        assertEquals(JpegStatus.UNSUPPORTED, status(jpeg(*Array(5_000) { segment(0xFE, ByteArray(0)) })))
    }

    @Test
    fun `an MPF that does not parse cannot vouch for data after the image`() {
        val broken = mpf(listOf(0 to 0, 0 to 0)).also {
            it[8] = 'X'.code.toByte()
            it[9] = 'X'.code.toByte()
        }

        assertEquals(JpegStatus.TRAILING_DATA, status(jpeg(EXIF, broken) + jpeg()))
    }

    @Test
    fun `a SEF directory that claims too many entries is not read`() {
        val image = jpeg(EXIF)
        val directory = ascii("SEFH") + byteArrayOf(107, 0, 0, 0) + byteArrayOf(0xD0.toByte(), 0x07, 0, 0) + ByteArray(12 * 2_000)
        val file = image + directory + byteArrayOf((directory.size and 0xFF).toByte(), (directory.size shr 8 and 0xFF).toByte(), (directory.size shr 16).toByte(), 0) + ascii("SEFT")

        assertEquals(JpegStatus.TRAILING_DATA, status(file))
    }

    @Test
    fun `tables no IJG quality matches give no quality, as in ImageMagick`() {
        // natural positions 2 and 53 of the luma table, 0 and 63 of the chroma one, set to 1 in zigzag order
        val luma = ByteArray(64) { if (it == 5 || it == 56) 1 else 0xFF.toByte() }
        val chroma = ByteArray(64) { if (it == 0 || it == 63) 1 else 0xFF.toByte() }
        val dqt = segment(0xDB, byteArrayOf(0) + luma + byteArrayOf(1) + chroma)

        assertNull(readJpeg(jpeg(dqt = dqt)).quality)
    }

    @Test
    fun `the marker is read with its keys, wherever it sits before SOS`() {
        val marker = app15("anteater\u0000version=1\nlevel=balanced\ncompressed_at=2026-11-03T10:15:30Z\n")

        assertEquals(Marker(1, "balanced", "2026-11-03T10:15:30Z"), readJpeg(jpeg(EXIF, marker)).marker)
        assertEquals(Marker(1, "balanced", "2026-11-03T10:15:30Z"), readJpeg(jpeg(marker, EXIF, xmp(rdf("")))).marker)
    }

    @Test
    fun `a foreign APP15 is ignored, and the first Anteater one is read`() {
        val foreign = app15("Q\u0000\u0001GraphicConverter")

        assertNull(readJpeg(jpeg(EXIF, foreign)).marker)
        val first = app15("anteater\u0000version=1\nlevel=high\ncompressed_at=2026-01-01T00:00:00Z\n")
        val second = app15("anteater\u0000version=1\nlevel=smallest\ncompressed_at=2026-02-01T00:00:00Z\n")
        assertEquals("high", readJpeg(jpeg(EXIF, foreign, first, second)).marker!!.level)
    }

    @Test
    fun `a photo compressed before the rename has the cribrum marker, which is still read`() {
        val old = app15("cribrum\u0000version=1\nlevel=high\ncompressed_at=2026-11-03T10:15:30Z\n")

        assertEquals(Marker(1, "high", "2026-11-03T10:15:30Z"), readJpeg(jpeg(EXIF, old)).marker)
        assertEquals(Marker(null, null, null), readJpeg(jpeg(EXIF, app15("cribrum\u0000"))).marker)
    }

    @Test
    fun `a photo with the cribrum marker gets no second marker`() {
        val old = jpeg(EXIF, app15("cribrum\u0000version=1\nlevel=high\ncompressed_at=2026-11-03T10:15:30Z\n"))

        assertThrows(IllegalArgumentException::class.java) { withMarker(old, markerSegment(CompressionLevel.HIGH, Instant.EPOCH)) }
    }

    @Test
    fun `a marker without keys still marks the file as compressed`() {
        assertEquals(Marker(null, null, null), readJpeg(jpeg(EXIF, app15("anteater\u0000"))).marker)
    }

    @Test
    fun `the marker segment is the ASCII lines of design md, about 70 bytes`() {
        val segment = markerSegment(CompressionLevel.BALANCED, Instant.parse("2026-11-03T10:15:30.123Z"))

        val expected = ascii("anteater\u0000version=1\nlevel=balanced\ncompressed_at=2026-11-03T10:15:30Z\n")
        assertArrayEquals(segment(0xEF, expected), segment)
        assertEquals(73, segment.size)
    }

    @Test
    fun `the marker goes right after the Exif APP1 and reads back`() {
        val original = jpeg(EXIF, xmp(rdf("")))
        val marker = markerSegment(CompressionLevel.HIGH, Instant.parse("2026-11-03T10:15:30Z"))

        val marked = withMarker(original, marker)

        assertArrayEquals(concat(listOf(original.copyOfRange(0, 2 + EXIF.size), marker, original.copyOfRange(2 + EXIF.size, original.size))), marked)
        assertEquals(Marker(1, "high", "2026-11-03T10:15:30Z"), readJpeg(marked).marker)
        assertEquals(readJpeg(original).copy(marker = readJpeg(marked).marker), readJpeg(marked))
    }

    @Test
    fun `without Exif the marker goes after SOI, or after an APP0 JFIF that follows it`() {
        val marker = markerSegment(CompressionLevel.SMALLEST, Instant.parse("2026-11-03T10:15:30Z"))

        val bare = jpeg()
        assertArrayEquals(concat(listOf(bare.copyOfRange(0, 2), marker, bare.copyOfRange(2, bare.size))), withMarker(bare, marker))
        val jfif = jpeg(JFIF)
        val at = 2 + JFIF.size
        assertArrayEquals(concat(listOf(jfif.copyOfRange(0, at), marker, jfif.copyOfRange(at, jfif.size))), withMarker(jfif, marker))
    }

    @Test
    fun `the marker stays before the MPF APP2, and an Ultra HDR file keeps its gain map and stays eligible`() {
        val marked = withMarker(ultraHdr(), markerSegment(CompressionLevel.HIGH, Instant.parse("2026-11-03T10:15:30Z")))

        val info = readJpeg(marked)
        assertEquals("high", info.marker!!.level)
        assertTrue(info.gainMap)
        // MPF counts the gain map's offset from its own segment, so a segment before MPF does not move it
        assertEquals(JpegStatus.ELIGIBLE, info.status)
    }

    @Test
    fun `a marker that would land behind the MPF APP2 is refused`() {
        val mpfFirst = jpeg(mpf(listOf(0 to 0)), EXIF)

        assertThrows(IllegalArgumentException::class.java) { withMarker(mpfFirst, markerSegment(CompressionLevel.HIGH, Instant.EPOCH)) }
    }

    @Test
    fun `a file that already has an Anteater marker gets no second one`() {
        val marked = withMarker(jpeg(EXIF), markerSegment(CompressionLevel.HIGH, Instant.EPOCH))

        assertThrows(IllegalArgumentException::class.java) { withMarker(marked, markerSegment(CompressionLevel.SMALLEST, Instant.EPOCH)) }
    }

    @Test
    fun `the loss flags name re-edit data, a depth map, XMP and C2PA`() {
        val c2pa = segment(0xEB, ascii("JP") + ByteArray(8))
        val file = withSef(jpeg(EXIF, xmp(rdf("")), c2pa), "PhotoEditor_Re_Edit_Data", "DualShot_DepthMap_1")

        assertEquals(Losses(reEdit = true, depthMap = true, xmp = true, c2pa = true), readJpeg(file).losses)
        assertEquals(Losses(), readJpeg(withSef(jpeg(EXIF), "Image_UTC_Data")).losses)
    }

    @Test
    fun `a 20 MB file is read from its headers and its last bytes only, skipping the Exif and ICC payloads`() {
        val exif = segment(0xE1, ascii("Exif\u0000\u0000") + ByteArray(60_000))
        val icc = segment(0xE2, ascii("ICC_PROFILE\u0000\u0001\u0001") + ByteArray(30_000))
        val file = withSef(jpeg(exif, xmp(rdf("")), icc, entropy = 20_000_000), "Image_UTC_Data")
        var read = 0L
        val counting = object : Bytes {
            override val size = file.size.toLong()
            override fun read(offset: Long, length: Int) = file.asBytes().read(offset, length).also { read += it.size }
        }

        assertEquals(JpegStatus.ELIGIBLE, readJpeg(counting).status)
        assertTrue("read $read bytes", read < 2_000)
    }

    private val samsungEntries = listOf(
        "Image_UTC_Data" to ascii("1714558830123"),
        "PhotoEditor_Re_Edit_Data" to ByteArray(40) { it.toByte() },
        "MCC_Data" to ascii("222"),
        "DualShot_Meta_Info" to ByteArray(12) { 7 },
        "DualShot_DepthMap_1" to ByteArray(300) { (it * 3).toByte() },
        "Camera_Capture_Mode_Info" to ascii("{\"mode\":\"night\"}"),
        "Watermark_Info" to ascii("x"),
        "MotionPhoto_Data" to ByteArray(64) { 1 },
    )

    /** The entries of a SEF trailer that follows a plain image, as (name, payload) pairs. */
    private fun entries(trailer: ByteArray): List<Pair<String, List<Byte>>> {
        val file = jpeg(EXIF) + trailer
        val bytes = file.asBytes()
        return sef(bytes)!!.entries.map { it.name to bytes.read(it.payloadAt, it.payloadLength.toInt()).toList() }
    }

    @Test
    fun `a copy keeps the capture info at any size, Revert and Live focus only at the same size, and nothing else`() {
        val tied = listOf("SingeShot_DepthMap_1", "SingleShot_Meta_Info", "Original_Path_Hash_Key", "Copy_Available_Edit_Info", "Dual_Relighting_Bokeh_Info", "Single_Relighting_Bokeh_Info")
        val names = samsungEntries.map { it.first } + tied
        assertEquals(
            listOf("Image_UTC_Data", "PhotoEditor_Re_Edit_Data", "MCC_Data", "DualShot_Meta_Info", "DualShot_DepthMap_1", "Camera_Capture_Mode_Info") + tied,
            names.filter { keepsSefEntry(it, sameSize = true) },
        )
        assertEquals(listOf("Image_UTC_Data", "MCC_Data", "Camera_Capture_Mode_Info"), names.filter { keepsSefEntry(it, sameSize = false) })
        assertFalse(keepsSefEntry("MotionPhoto_Data", sameSize = true))
    }

    @Test
    fun `a rebuilt SEF trailer copies the picked entries byte for byte under a new directory`() {
        val original = withSefEntries(ultraHdr(), samsungEntries)
        val kept = samsungEntries.filter { keepsSefEntry(it.first, sameSize = true) }

        val trailer = sefTrailer(original.asBytes()) { keepsSefEntry(it, sameSize = true) }!!

        assertEquals(kept.map { (name, data) -> name to data.toList() }, entries(trailer))
        val types = sef((jpeg(EXIF) + trailer).asBytes())!!.entries.map { it.record.toList() }
        assertEquals(samsungEntries.indices.filter { keepsSefEntry(samsungEntries[it].first, sameSize = true) }.map { listOf<Byte>(0, 0, (0x01 + it).toByte(), 0x0A) }, types)
        assertEquals(listOf<Byte>(107, 0, 0, 0), sef((jpeg(EXIF) + trailer).asBytes())!!.version.toList())
    }

    @Test
    fun `a scaled copy's trailer holds the capture info only, and a Motion Photo's video is never copied`() {
        val original = withSefEntries(jpeg(EXIF), samsungEntries)

        val trailer = sefTrailer(original.asBytes()) { keepsSefEntry(it, sameSize = false) }!!

        assertEquals(listOf("Image_UTC_Data", "MCC_Data", "Camera_Capture_Mode_Info"), entries(trailer).map { it.first })
        assertTrue(entries(sefTrailer(original.asBytes()) { keepsSefEntry(it, sameSize = true) }!!).none { it.first == "MotionPhoto_Data" })
    }

    @Test
    fun `no trailer is written when there is none, none is kept or it does not parse`() {
        assertNull(sefTrailer(jpeg(EXIF).asBytes()) { true })
        assertNull(sefTrailer(withSef(jpeg(EXIF), "Watermark_Info").asBytes()) { keepsSefEntry(it, sameSize = true) })
        // A block whose size, the last field of the directory, runs past the directory.
        val broken = withSef(jpeg(EXIF), "Image_UTC_Data").also { it[it.size - 9] = 0x7F }
        assertNull(sefTrailer(broken.asBytes()) { true })
    }

    @Test
    fun `a copy with a rebuilt trailer after its gain map and marker reads as an eligible Ultra HDR photo with those entries`() {
        val original = withSefEntries(ultraHdr(), samsungEntries)
        val trailer = sefTrailer(original.asBytes()) { keepsSefEntry(it, sameSize = true) }!!
        val copy = withMarker(ultraHdr(), markerSegment(CompressionLevel.HIGH, Instant.EPOCH)) + trailer

        val info = readJpeg(copy)

        assertEquals(JpegStatus.ELIGIBLE, info.status)
        assertTrue(info.gainMap)
        assertEquals("high", info.marker?.level)
        assertEquals(Losses(reEdit = true, depthMap = true, xmp = true), info.losses)
    }
}
