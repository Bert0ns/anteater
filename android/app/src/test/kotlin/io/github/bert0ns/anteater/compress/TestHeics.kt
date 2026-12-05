package io.github.bert0ns.anteater.compress

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** A synthetic HEIF file: real ISOBMFF boxes and item tables around a placeholder image payload. */
internal data class HeicSpec(
    val width: Int = 640,
    val height: Int = 480,
    /** The `irot` angle in quarter turns counterclockwise, or null for no `irot`. */
    val irot: Int? = null,
    val grid: Boolean = false,
    /** The primary item's type when it is not a grid, such as `av01` for an AVIF. */
    val primaryType: String = "hvc1",
    val chromaFormat: Int = 1,
    val lumaBits: Int = 8,
    val tileLumaBits: Int = lumaBits,
    val colr: ByteArray? = nclx(1, 13),
    val pixiBits: Int? = null,
    /** The Exif TIFF data (from `II`/`MM`), or null for no Exif item. */
    val exif: ByteArray? = null,
    /** Whether the Exif item starts with `Exif\0\0`, as Apple and MPEG4Writer write it, or with the TIFF header. */
    val exifPrefix: Boolean = true,
    val exifInIdat: Boolean = false,
    val xmp: String? = null,
    /** The XMP item's `content_encoding`, such as `gzip`, or null for none. */
    val xmpEncoding: String? = null,
    /** Whether `iloc` says where the XMP item is. */
    val xmpLocated: Boolean = true,
    /** More `infe` boxes, as they are. */
    val extraInfes: List<ByteArray> = emptyList(),
    /** An `iloc` box to use instead of the one built from the items. */
    val iloc: ByteArray? = null,
    val thumbnail: Boolean = false,
    /** An auxiliary image of the primary with this `auxC` type. */
    val aux: String? = null,
    val tmap: Boolean = false,
    val extraImage: Boolean = false,
    /** More properties of the primary item, each as its box and whether it is essential. */
    val primaryProperties: List<Pair<ByteArray, Boolean>> = emptyList(),
    val brands: List<String> = listOf("heic", "mif1", "heic"),
    /** What stands in for the HEVC data: the fake codec puts a JPEG or PNG here. */
    val payload: ByteArray = ByteArray(64) { it.toByte() },
    /** Top-level boxes after the media data. */
    val after: List<ByteArray> = emptyList(),
    /** Bytes after the last box. */
    val trailer: ByteArray = ByteArray(0),
)

internal fun fullBox(type: String, version: Int, flags: Int, vararg parts: ByteArray): ByteArray = box(type, byteArrayOf(version.toByte(), (flags shr 16).toByte(), (flags shr 8).toByte(), flags.toByte()), *parts)

internal fun u32(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

internal fun u16(value: Int): ByteArray = byteArrayOf((value shr 8).toByte(), value.toByte())

internal fun nclx(primaries: Int, transfer: Int, matrix: Int = 6, fullRange: Boolean = true): ByteArray = box("colr", "nclx".toByteArray(Charsets.ISO_8859_1), u16(primaries), u16(transfer), u16(matrix), byteArrayOf(if (fullRange) 0x80.toByte() else 0))

internal fun iccColr(icc: ByteArray): ByteArray = box("colr", "prof".toByteArray(Charsets.ISO_8859_1), icc)

/** An RGB ICC profile with these D50 primaries, as `rXYZ`, `gXYZ` and `bXYZ`. */
internal fun iccProfile(red: DoubleArray, green: DoubleArray, blue: DoubleArray): ByteArray {
    val header = ByteArray(128).also { "RGB ".toByteArray(Charsets.ISO_8859_1).copyInto(it, 16) }
    val tags = listOf("rXYZ" to red, "gXYZ" to green, "bXYZ" to blue)
    val dataAt = 128 + 4 + tags.size * 12
    val table = u32(tags.size) + tags.mapIndexed { i, (sig, _) -> sig.toByteArray(Charsets.ISO_8859_1) + u32(dataAt + i * 20) + u32(20) }.reduce { a, b -> a + b }
    val data = tags.map { (_, xyz) -> "XYZ ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4) + xyz.map { u32((it * 65536).toInt()) }.reduce { a, b -> a + b } }.reduce { a, b -> a + b }
    return header + table + data
}

internal val SRGB_PRIMARIES = Triple(doubleArrayOf(0.4361, 0.2225, 0.0139), doubleArrayOf(0.3851, 0.7169, 0.0971), doubleArrayOf(0.1431, 0.0606, 0.7141))
internal val P3_PRIMARIES = Triple(doubleArrayOf(0.5151, 0.2412, -0.0011), doubleArrayOf(0.2919, 0.6922, 0.0419), doubleArrayOf(0.1572, 0.0666, 0.7841))

private fun hvcC(lumaBits: Int, chromaFormat: Int): ByteArray {
    val config = ByteArray(23)
    config[0] = 1
    config[1] = if (lumaBits > 8) 2 else 1 // general_profile_idc: Main or Main 10
    config[16] = (0xFC or chromaFormat).toByte()
    config[17] = (0xF8 or (lumaBits - 8)).toByte()
    config[18] = (0xF8 or (lumaBits - 8)).toByte()
    return box("hvcC", config)
}

private fun ispe(width: Int, height: Int) = fullBox("ispe", 0, 0, u32(width), u32(height))

private fun infe(id: Int, type: String, contentType: String? = null, contentEncoding: String? = null): ByteArray {
    val name = byteArrayOf(0)
    val extra = listOfNotNull(contentType, contentEncoding).fold(ByteArray(0)) { acc, it -> acc + it.toByteArray(Charsets.US_ASCII) + byteArrayOf(0) }
    return fullBox("infe", 2, 0, u16(id), u16(0), type.toByteArray(Charsets.ISO_8859_1), name, extra)
}

/** Item ids of [buildHeic]. */
private const val ITEM_PRIMARY = 1
private const val ITEM_EXIF = 2
private const val ITEM_XMP = 3
private const val ITEM_THUMBNAIL = 4
private const val ITEM_AUX = 5
private const val ITEM_TMAP = 6
private const val ITEM_GAIN_MAP = 7
private const val ITEM_EXTRA = 8
private const val ITEM_TILE_1 = 10
private const val ITEM_TILE_2 = 11

internal fun buildHeic(spec: HeicSpec): ByteArray {
    val ftyp = box("ftyp", spec.brands[0].toByteArray(Charsets.ISO_8859_1), u32(0), *spec.brands.drop(1).map { it.toByteArray(Charsets.ISO_8859_1) }.toTypedArray())
    val exifData = spec.exif?.let { if (spec.exifPrefix) u32(6) + "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + it else u32(0) + it }
    val xmpData = spec.xmp?.toByteArray(Charsets.UTF_8)

    // Items, as (id, type, content type, location) where the location is (in idat, offset in its area, length).
    val images = buildList {
        if (spec.grid) {
            add(ITEM_TILE_1)
            add(ITEM_TILE_2)
        } else {
            add(ITEM_PRIMARY)
        }
        if (spec.thumbnail) add(ITEM_THUMBNAIL)
        if (spec.aux != null) add(ITEM_AUX)
        if (spec.tmap) add(ITEM_GAIN_MAP)
        if (spec.extraImage) add(ITEM_EXTRA)
    }

    fun meta(payloadAt: Int, dataAt: Int): ByteArray {
        val infes = mutableListOf(infe(ITEM_PRIMARY, if (spec.grid) "grid" else spec.primaryType))
        if (spec.grid) infes += listOf(infe(ITEM_TILE_1, "hvc1"), infe(ITEM_TILE_2, "hvc1"))
        if (exifData != null) infes += infe(ITEM_EXIF, "Exif")
        if (xmpData != null) infes += infe(ITEM_XMP, "mime", "application/rdf+xml", spec.xmpEncoding)
        if (spec.thumbnail) infes += infe(ITEM_THUMBNAIL, "hvc1")
        if (spec.aux != null) infes += infe(ITEM_AUX, "hvc1")
        if (spec.tmap) infes += listOf(infe(ITEM_TMAP, "tmap"), infe(ITEM_GAIN_MAP, "hvc1"))
        if (spec.extraImage) infes += infe(ITEM_EXTRA, "hvc1")
        infes += spec.extraInfes
        val iinf = fullBox("iinf", 0, 0, u16(infes.size), *infes.toTypedArray())

        // iloc version 1: offset, length and base offset of 4 bytes, no index.
        val locations = mutableListOf<Triple<Int, Int, Pair<Int, Int>>>() // id, method, (offset, length)
        images.forEach { locations += Triple(it, 0, payloadAt to spec.payload.size) }
        var dataPos = 0
        exifData?.let {
            locations += if (spec.exifInIdat) Triple(ITEM_EXIF, 1, 0 to it.size) else Triple(ITEM_EXIF, 0, dataAt to it.size)
            if (!spec.exifInIdat) dataPos += it.size
        }
        xmpData?.takeIf { spec.xmpLocated }?.let { locations += Triple(ITEM_XMP, 0, dataAt + dataPos to it.size) }
        val iloc = spec.iloc ?: fullBox(
            "iloc",
            1,
            0,
            u16(0x4440),
            u16(locations.size),
            *locations.map { (id, method, extent) -> u16(id) + u16(method) + u16(0) + u32(0) + u16(1) + u32(extent.first) + u32(extent.second) }.toTypedArray(),
        )

        val refs = mutableListOf<ByteArray>()
        if (spec.grid) refs += box("dimg", u16(ITEM_PRIMARY), u16(2), u16(ITEM_TILE_1), u16(ITEM_TILE_2))
        if (exifData != null) refs += box("cdsc", u16(ITEM_EXIF), u16(1), u16(ITEM_PRIMARY))
        if (xmpData != null) refs += box("cdsc", u16(ITEM_XMP), u16(1), u16(ITEM_PRIMARY))
        if (spec.thumbnail) refs += box("thmb", u16(ITEM_THUMBNAIL), u16(1), u16(ITEM_PRIMARY))
        if (spec.aux != null) refs += box("auxl", u16(ITEM_AUX), u16(1), u16(ITEM_PRIMARY))
        if (spec.tmap) refs += box("dimg", u16(ITEM_TMAP), u16(2), u16(ITEM_PRIMARY), u16(ITEM_GAIN_MAP))
        val iref = fullBox("iref", 0, 0, *refs.toTypedArray())

        // Properties, 1-based.
        val properties = mutableListOf<ByteArray>()
        fun property(box: ByteArray): Int {
            properties += box
            return properties.size
        }
        val hvcC = property(hvcC(spec.lumaBits, spec.chromaFormat))
        val tileHvcC = property(hvcC(spec.tileLumaBits, spec.chromaFormat))
        val ispe = property(ispe(spec.width, spec.height))
        val tileIspe = property(ispe(spec.width / 2, spec.height))
        val smallIspe = property(ispe(160, 120))
        val irot = spec.irot?.let { property(box("irot", byteArrayOf(it.toByte()))) }
        val colr = spec.colr?.let { property(it) }
        val pixi = spec.pixiBits?.let { property(fullBox("pixi", 0, 0, byteArrayOf(3, it.toByte(), it.toByte(), it.toByte()))) }
        val auxC = spec.aux?.let { property(fullBox("auxC", 0, 0, it.toByteArray(Charsets.US_ASCII) + byteArrayOf(0))) }
        val extras = spec.primaryProperties.map { (box, essential) -> property(box) to essential }

        val associations = mutableListOf<Pair<Int, List<Pair<Int, Boolean>>>>()
        val primary = mutableListOf(ispe to false)
        if (!spec.grid) primary.add(0, hvcC to true)
        irot?.let { primary += it to true }
        colr?.let { primary += it to false }
        pixi?.let { primary += it to false }
        primary += extras
        associations += ITEM_PRIMARY to primary
        if (spec.grid) listOf(ITEM_TILE_1, ITEM_TILE_2).forEach { associations += it to listOf(tileHvcC to true, tileIspe to false) }
        listOf(ITEM_THUMBNAIL, ITEM_GAIN_MAP, ITEM_EXTRA).filter { it in images }.forEach { associations += it to listOf(hvcC to true, smallIspe to false) }
        if (spec.aux != null) associations += ITEM_AUX to listOf(hvcC to true, smallIspe to false, auxC!! to true)
        val ipma = fullBox(
            "ipma",
            0,
            0,
            u32(associations.size),
            *associations.map { (id, list) -> u16(id) + byteArrayOf(list.size.toByte()) + list.map { (index, essential) -> byteArrayOf(((if (essential) 0x80 else 0) or index).toByte()) }.reduce { a, b -> a + b } }.toTypedArray(),
        )
        val iprp = box("iprp", box("ipco", *properties.toTypedArray()), ipma)

        val hdlr = fullBox("hdlr", 0, 0, u32(0), "pict".toByteArray(Charsets.ISO_8859_1), ByteArray(12), byteArrayOf(0))
        val pitm = fullBox("pitm", 0, 0, u16(ITEM_PRIMARY))
        val idat = if (spec.exifInIdat && exifData != null) box("idat", exifData) else ByteArray(0)
        return fullBox("meta", 0, 0, hdlr, pitm, iloc, iinf, iref, iprp, idat)
    }

    val metaSize = meta(0, 0).size
    val payloadAt = ftyp.size + metaSize + 8
    val mdat = box("mdat", spec.payload)
    val data = (if (spec.exifInIdat) ByteArray(0) else exifData ?: ByteArray(0)) + (xmpData ?: ByteArray(0))
    val dataAt = ftyp.size + metaSize + mdat.size + 8
    val out = ByteArrayOutputStream()
    out.write(ftyp)
    out.write(meta(payloadAt, dataAt))
    out.write(mdat)
    if (data.isNotEmpty()) out.write(box("mdat", data))
    spec.after.forEach(out::write)
    out.write(spec.trailer)
    return out.toByteArray()
}

/** The payload of the first `mdat` box, where [buildHeic] puts the image. */
internal fun firstMdat(heic: ByteArray): ByteArray {
    var pos = 0
    while (pos + 8 <= heic.size) {
        val size = ByteBuffer.wrap(heic, pos, 4).int
        if (String(heic, pos + 4, 4, Charsets.ISO_8859_1) == "mdat") return heic.copyOfRange(pos + 8, pos + size)
        pos += size
    }
    error("no mdat")
}
