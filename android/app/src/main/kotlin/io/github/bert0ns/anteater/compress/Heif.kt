// Header inspection and Anteater marker for HEIC/HEIF photos (docs/design.md §9). Reads the ISOBMFF boxes and the
// `meta` box's item tables, never the HEVC data in `mdat`. Android only.
package io.github.bert0ns.anteater.compress

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.UUID

/** What the compressor needs from a HEIC beyond [JpegInfo]: the coded size, the container rotation and the Exif. */
class Heif(
    val info: JpegInfo,
    /** The primary image's `ispe`: the coded size, before the rotation. 0 when the file does not parse. */
    val width: Int = 0,
    val height: Int = 0,
    /** The `irot` rotation in degrees clockwise, as `HeifWriter.Builder.setRotation` takes it. */
    val rotation: Int = 0,
    /** The Exif item's TIFF data (from the `II` or `MM` header on), or null when there is none. */
    val exif: ByteArray? = null,
)

/** Inspects a HEIC/HEIF file's boxes for the photo compression pipeline (§9). */
fun readHeif(bytes: Bytes): Heif = HeifReader(bytes).read()

/** The top-level box Anteater appends to a compressed HEIC: a `uuid` box with this id, then the marker payload. */
internal val ANTEATER_UUID: UUID = UUID.fromString("a7e3c1f0-5d2b-4e8a-9c61-616e74656174")

/**
 * [heic] with the Anteater marker appended as a top-level `uuid` box (§9). Readers skip a `uuid` box they do not know,
 * and `iloc` offsets count from the start of the file, so appending moves nothing. Refuses a file that already has a
 * marker or whose last box runs to the end of the file (size 0), which a box after it would cut.
 */
fun withHeifMarker(heic: ByteArray, level: CompressionLevel, compressedAt: Instant): ByteArray {
    val boxes = requireNotNull(topLevelBoxes(heic.asBytes())) { "not an ISOBMFF file" }
    require(boxes.firstOrNull()?.type == "ftyp") { "not a HEIF file" }
    require(boxes.none { it.type == "uuid" && uuidMarker(heic.asBytes(), it) != null }) { "the file already has a marker" }
    require(heic.be32(boxes.last().start.toInt()) != 0L) { "the last box has no size" }
    val payload = markerPayload(level, compressedAt)
    val box = ByteBuffer.allocate(8 + 16 + payload.size).order(ByteOrder.BIG_ENDIAN)
        .putInt(8 + 16 + payload.size).put("uuid".toByteArray(Charsets.US_ASCII))
        .putLong(ANTEATER_UUID.mostSignificantBits).putLong(ANTEATER_UUID.leastSignificantBits)
        .put(payload).array()
    return heic + box
}

/** The `Exif\0\0` APP1 payload HeifWriter's `addExifData` takes, around the TIFF data of an Exif item. */
internal fun exifBlock(tiff: ByteArray): ByteArray = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff

private class IsoBox(val type: String, val start: Long, val headerSize: Int, val end: Long) {
    val dataStart get() = start + headerSize
    val dataSize get() = end - dataStart
}

/** The box at [pos], or null when its header is not one or it does not fit before [end]. A size of 0 runs to [end]. */
private fun isoBoxAt(bytes: Bytes, pos: Long, end: Long): IsoBox? {
    if (end - pos < 8) return null
    val head = bytes.read(pos, 16)
    if (head.size < 8) return null
    val type = String(head, 4, 4, Charsets.ISO_8859_1)
    if (!type.all { it in ' '..'~' }) return null
    val (headerSize, size) = when (val size32 = head.be32(0)) {
        0L -> 8 to end - pos
        1L -> if (head.size < 16) return null else 16 to ByteBuffer.wrap(head, 8, 8).order(ByteOrder.BIG_ENDIAN).long
        else -> 8 to size32
    }
    if (size < headerSize || size > end - pos) return null
    return IsoBox(type, pos, headerSize, pos + size)
}

/** The boxes from [start] up to the first that does not parse, and whether they reach [end] exactly. */
private fun isoWalk(bytes: Bytes, start: Long, end: Long): Pair<List<IsoBox>, Boolean> {
    val boxes = mutableListOf<IsoBox>()
    var pos = start
    while (pos < end && boxes.size < MAX_BOXES) {
        val box = isoBoxAt(bytes, pos, end) ?: break
        boxes += box
        pos = box.end
    }
    return boxes to (pos == end)
}

/** The boxes from [start] to [end], or null when they do not fill it exactly. */
private fun isoBoxes(bytes: Bytes, start: Long, end: Long): List<IsoBox>? = isoWalk(bytes, start, end).let { (boxes, complete) -> boxes.takeIf { complete } }

private fun topLevelBoxes(bytes: Bytes): List<IsoBox>? = isoBoxes(bytes, 0, bytes.size)

private fun uuidMarker(bytes: Bytes, box: IsoBox): Marker? {
    if (box.dataSize < 16 || box.dataSize > 16 + 1024) return null
    val data = bytes.read(box.dataStart, box.dataSize.toInt())
    val id = ByteBuffer.wrap(data, 0, 16).order(ByteOrder.BIG_ENDIAN).let { UUID(it.long, it.long) }
    if (id != ANTEATER_UUID) return null
    return parseMarker(data.copyOfRange(16, data.size))
}

/** An item of the `iinf` box. */
private class Item(val id: Long, val type: String, val contentType: String?)

/** Where an item's bytes are: in the file (`construction_method` 0) or in `idat` (1), as extents. */
private class Location(val method: Int, val extents: List<Pair<Long, Long>>)

private class HeifReader(private val bytes: Bytes) {
    private var unsupported = false
    private var container = false
    private var gainMap = false

    fun read(): Heif {
        // Boxes that stop before the end of the file leave other bytes after the image, such as a SEF trailer.
        val (parsed, complete) = isoWalk(bytes, 0, bytes.size)
        if (parsed.isEmpty() || parsed.first().type != "ftyp") return unsupportedHeif()
        val brands = brands(parsed.first())
        if (parsed.any { it.type == "moov" } || brands.any { it in SEQUENCE_BRANDS }) return Heif(JpegInfo(JpegStatus.ANIMATED, format = PhotoFormat.HEIC))
        if (brands.none { it in IMAGE_BRANDS }) return unsupportedHeif()
        val metas = parsed.filter { it.type == "meta" }
        if (metas.size != 1) return unsupportedHeif()

        var marker: Marker? = null
        var trailing = !complete
        var motion = false
        for (box in parsed) {
            when (box.type) {
                "ftyp", "meta", "mdat", "free", "skip" -> Unit
                "uuid" -> {
                    val found = uuidMarker(bytes, box)
                    if (found == null) {
                        trailing = true
                    } else if (marker == null) {
                        marker = found
                    }
                }
                "mpvd" -> motion = true // Samsung's Motion Photo video, after the image
                else -> trailing = true
            }
        }
        val meta = meta(metas.single()) ?: return unsupportedHeif()
        val sefMotion = !complete && sef(bytes)?.names?.contains("MotionPhoto_Data") == true
        val xmp = meta.xmp
        gainMap = gainMap || HDRGM in xmp
        val status = when {
            unsupported -> JpegStatus.UNSUPPORTED
            motion || hasMotionXmp(xmp) -> JpegStatus.MOTION_PHOTO
            sefMotion -> JpegStatus.SEF_MOTION_PHOTO
            container || foreignContainerItem(xmp) -> JpegStatus.CONTAINER
            trailing -> JpegStatus.TRAILING_DATA
            else -> JpegStatus.ELIGIBLE
        }
        val info = JpegInfo(status, gainMap = gainMap, marker = marker, losses = Losses(xmp = meta.hasXmp), format = PhotoFormat.HEIC)
        return Heif(info, meta.width, meta.height, meta.rotation, meta.exif)
    }

    private fun unsupportedHeif() = Heif(JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.HEIC))

    private fun brands(ftyp: IsoBox): List<String> {
        if (ftyp.dataSize < 8 || ftyp.dataSize > 1024) return emptyList()
        val data = bytes.read(ftyp.dataStart, ftyp.dataSize.toInt())
        return listOf(String(data, 0, 4, Charsets.ISO_8859_1)) + (8..data.size - 4 step 4).map { String(data, it, 4, Charsets.ISO_8859_1) }
    }

    private class Meta(val width: Int, val height: Int, val rotation: Int, val exif: ByteArray?, val xmp: String, val hasXmp: Boolean)

    private fun meta(meta: IsoBox): Meta? {
        if (meta.dataSize < 4 || meta.dataSize > MAX_META_BYTES) return null
        val children = isoBoxes(bytes, meta.dataStart + 4, meta.end) ?: return null
        fun child(type: String) = children.filter { it.type == type }.let { if (it.size > 1) return null else it.firstOrNull() }
        val hdlr = child("hdlr") ?: return null
        if (String(bytes.read(hdlr.dataStart + 8, 4), Charsets.ISO_8859_1) != "pict") return null
        val primary = pitm(child("pitm") ?: return null) ?: return null
        val items = iinf(child("iinf") ?: return null) ?: return null
        val locations = child("iloc")?.let { iloc(it) ?: return null } ?: emptyMap()
        val refs = child("iref")?.let { iref(it) ?: return null } ?: emptyList()
        val iprp = child("iprp") ?: return null
        val (properties, associations) = iprp(iprp) ?: return null
        val idat = child("idat")

        val byId = items.associateBy { it.id }
        val first = byId[primary] ?: return null
        fun refsFrom(type: String, from: Long) = refs.filter { it.first == type && it.second == from }.flatMap { it.third }
        fun refsTo(type: String, to: Long) = refs.filter { it.first == type && to in it.third }.map { it.second }
        fun propertiesOf(id: Long) = associations[id].orEmpty().mapNotNull { (index, essential) -> properties.getOrNull(index - 1)?.let { it to essential } }

        // The primary image: one hvc1 item, or a grid of hvc1 tiles.
        val tiles = when (first.type) {
            "hvc1" -> emptyList()
            "grid" -> refsFrom("dimg", primary).also { ids -> if (ids.isEmpty() || ids.any { byId[it]?.type != "hvc1" }) unsupported = true }
            else -> {
                unsupported = true
                emptyList()
            }
        }
        val coded = if (tiles.isEmpty()) listOf(primary) else tiles
        var width = 0
        var height = 0
        var rotation = 0
        for ((box, essential) in propertiesOf(primary)) {
            when (box.type) {
                "ispe" -> bytes.read(box.dataStart + 4, 8).takeIf { it.size == 8 }?.let {
                    width = it.be32(0).toInt()
                    height = it.be32(4).toInt()
                }
                "irot" -> rotation = (4 - (bytes.read(box.dataStart, 1).u8(0) and 3)) % 4 * 90
                "colr" -> colour(box)
                "pixi" -> pixi(box)
                "hvcC" -> hvcC(box)
                "imir", "clap", "auxC" -> unsupported = true
                else -> if (essential) unsupported = true
            }
        }
        if (width <= 0 || height <= 0) unsupported = true
        for (tile in coded.filter { it != primary }) {
            for ((box, essential) in propertiesOf(tile)) {
                when (box.type) {
                    "hvcC" -> hvcC(box)
                    "colr" -> colour(box)
                    "pixi" -> pixi(box)
                    "ispe" -> Unit
                    else -> if (essential) unsupported = true
                }
            }
        }
        if (coded.any { id -> propertiesOf(id).none { it.first.type == "hvcC" } }) unsupported = true
        // A file cut short, or whose tables point past it, would not decode.
        if (coded.any { id -> locations[id]?.let { fits(it, idat) } != true }) unsupported = true

        // Every other item must be a thumbnail, metadata or a gain map of the primary; anything else would be lost.
        val accounted = mutableSetOf(primary).apply { addAll(tiles) }
        fun withTiles(id: Long) = listOf(id) + refsFrom("dimg", id)
        refsTo("thmb", primary).forEach { accounted += withTiles(it) }
        for (id in refsTo("auxl", primary)) {
            val auxType = propertiesOf(id).firstOrNull { it.first.type == "auxC" }?.first?.let(::auxType).orEmpty()
            if ("hdrgainmap" in auxType) gainMap = true else container = true
            accounted += withTiles(id)
        }
        for (item in items.filter { it.type == "tmap" }) {
            gainMap = true
            accounted += item.id
            refsFrom("dimg", item.id).forEach { accounted += withTiles(it) }
        }
        val exifItems = items.filter { it.type == "Exif" }
        val xmpItems = items.filter { it.type == "mime" && it.contentType?.trim()?.lowercase() == "application/rdf+xml" }
        accounted += exifItems.map { it.id }
        accounted += xmpItems.map { it.id }
        if (items.any { it.id !in accounted }) container = true

        val exif = exifItems.firstOrNull { primary in refsFrom("cdsc", it.id) } ?: exifItems.firstOrNull()
        val exifTiff = exif?.let { item -> locations[item.id]?.let { read(it, idat, MAX_EXIF_BYTES) }?.let(::tiffOf) ?: return null }
        val xmp = xmpItems.mapNotNull { item -> locations[item.id]?.let { read(it, idat, MAX_XMP_BYTES) }?.toString(Charsets.UTF_8) }.joinToString("")
        return Meta(width, height, rotation, exifTiff, xmp, xmpItems.isNotEmpty())
    }

    /** SDR colour only: an `nclx` with sRGB-like primaries and an SDR transfer, or an ICC profile with sRGB primaries. */
    private fun colour(box: IsoBox) {
        val head = bytes.read(box.dataStart, 4)
        if (head.size < 4) return run { unsupported = true }
        when (String(head, Charsets.ISO_8859_1)) {
            "nclx" -> {
                val nclx = bytes.read(box.dataStart + 4, 6)
                if (nclx.size < 6) return run { unsupported = true }
                val primaries = (nclx.u8(0) shl 8) or nclx.u8(1)
                val transfer = (nclx.u8(2) shl 8) or nclx.u8(3)
                if (primaries !in SDR_PRIMARIES || transfer !in SDR_TRANSFERS) unsupported = true
            }
            "prof", "rICC" -> if (box.dataSize - 4 > MAX_ICC_BYTES || !srgbIcc(bytes.read(box.dataStart + 4, (box.dataSize - 4).toInt()))) unsupported = true
            else -> unsupported = true
        }
    }

    private fun pixi(box: IsoBox) {
        val data = bytes.read(box.dataStart + 4, 1 + 16)
        if (data.isEmpty()) return run { unsupported = true }
        val channels = data.u8(0)
        if (data.size < 1 + channels || (1..channels).any { data.u8(it) != 8 }) unsupported = true
    }

    /** 8-bit 4:2:0 HEVC only: the encoder writes nothing else, and a 10-bit image would come out 8-bit. */
    private fun hvcC(box: IsoBox) {
        val data = bytes.read(box.dataStart, 19)
        if (data.size < 19) return run { unsupported = true }
        val chroma = data.u8(16) and 0x03
        val luma = data.u8(17) and 0x07
        val chromaDepth = data.u8(18) and 0x07
        if (chroma != 1 || luma != 0 || chromaDepth != 0) unsupported = true
    }

    private fun auxType(box: IsoBox): String {
        if (box.dataSize <= 4 || box.dataSize > 1024) return ""
        val data = bytes.read(box.dataStart + 4, (box.dataSize - 4).toInt())
        val end = data.indexOf(0).let { if (it < 0) data.size else it }
        return String(data, 0, end, Charsets.UTF_8)
    }

    private fun pitm(box: IsoBox): Long? {
        val data = bytes.read(box.dataStart, 8)
        if (data.size < 6) return null
        return if (data.u8(0) == 0) data.be16(4) else data.be32(4).takeIf { data.size >= 8 }
    }

    private fun iinf(box: IsoBox): List<Item>? {
        if (box.dataSize > MAX_META_BYTES) return null
        val head = bytes.read(box.dataStart, 8)
        if (head.size < 6) return null
        val countSize = if (head.u8(0) == 0) 2 else 4
        val children = isoBoxes(bytes, box.dataStart + 4 + countSize, box.end) ?: return null
        return children.filter { it.type == "infe" }.map { infe ->
            if (infe.dataSize > 4096) return null
            val data = bytes.read(infe.dataStart, infe.dataSize.toInt())
            val version = data.u8(0)
            if (version < 2 || data.size < 12) return null
            val idSize = if (version == 2) 2 else 4
            val id = if (idSize == 2) data.be16(4) else data.be32(4)
            val typeAt = 4 + idSize + 2
            if (data.size < typeAt + 4) return null
            val type = String(data, typeAt, 4, Charsets.ISO_8859_1)
            val contentType = if (type == "mime") {
                // item_name\0, then content_type\0
                val nameEnd = (typeAt + 4 until data.size).firstOrNull { data[it] == 0.toByte() } ?: return null
                val typeEnd = (nameEnd + 1 until data.size).firstOrNull { data[it] == 0.toByte() } ?: data.size
                String(data, nameEnd + 1, typeEnd - nameEnd - 1, Charsets.UTF_8)
            } else {
                null
            }
            Item(id, type, contentType)
        }
    }

    private fun iloc(box: IsoBox): Map<Long, Location>? {
        if (box.dataSize > MAX_META_BYTES) return null
        val data = ByteBuffer.wrap(bytes.read(box.dataStart, box.dataSize.toInt())).order(ByteOrder.BIG_ENDIAN)
        return try {
            val version = data.get().toInt() and 0xFF
            data.position(4)
            val sizes = data.short.toInt() and 0xFFFF
            val offsetSize = sizes shr 12 and 0xF
            val lengthSize = sizes shr 8 and 0xF
            val baseSize = sizes shr 4 and 0xF
            val indexSize = if (version == 1 || version == 2) sizes and 0xF else 0
            val count = if (version < 2) data.short.toLong() and 0xFFFF else data.int.toLong() and 0xFFFFFFFF
            if (count > MAX_ITEMS) return null
            (0 until count).associate {
                val id = if (version < 2) data.short.toLong() and 0xFFFF else data.int.toLong() and 0xFFFFFFFF
                val method = if (version == 1 || version == 2) data.short.toInt() and 0xF else 0
                data.short // data_reference_index
                val base = sized(data, baseSize)
                val extents = data.short.toInt() and 0xFFFF
                id to Location(
                    method,
                    (0 until extents).map {
                        sized(data, indexSize)
                        val offset = sized(data, offsetSize)
                        base + offset to sized(data, lengthSize)
                    },
                )
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun sized(data: ByteBuffer, size: Int): Long = when (size) {
        0 -> 0
        4 -> data.int.toLong() and 0xFFFFFFFF
        8 -> data.long.also { if (it < 0) throw IllegalArgumentException("offset too large") }
        else -> throw IllegalArgumentException("field size $size")
    }

    /** Each reference as (type, from item, to items). */
    private fun iref(box: IsoBox): List<Triple<String, Long, List<Long>>>? {
        val head = bytes.read(box.dataStart, 4)
        if (head.size < 4) return null
        val wide = head.u8(0) != 0
        val children = isoBoxes(bytes, box.dataStart + 4, box.end) ?: return null
        return children.map { ref ->
            if (ref.dataSize > MAX_META_BYTES) return null
            val data = ByteBuffer.wrap(bytes.read(ref.dataStart, ref.dataSize.toInt())).order(ByteOrder.BIG_ENDIAN)
            try {
                fun id() = if (wide) data.int.toLong() and 0xFFFFFFFF else data.short.toLong() and 0xFFFF
                val from = id()
                val count = data.short.toInt() and 0xFFFF
                Triple(ref.type, from, (0 until count).map { id() })
            } catch (_: RuntimeException) {
                return null
            }
        }
    }

    /** The properties of `ipco`, in order (index 1 is the first), and each item's (property index, essential) pairs. */
    private fun iprp(iprp: IsoBox): Pair<List<IsoBox>, Map<Long, List<Pair<Int, Boolean>>>>? {
        val children = isoBoxes(bytes, iprp.dataStart, iprp.end) ?: return null
        val ipco = children.singleOrNull { it.type == "ipco" } ?: return null
        val properties = isoBoxes(bytes, ipco.dataStart, ipco.end) ?: return null
        val associations = mutableMapOf<Long, MutableList<Pair<Int, Boolean>>>()
        for (ipma in children.filter { it.type == "ipma" }) {
            if (ipma.dataSize > MAX_META_BYTES) return null
            val data = ByteBuffer.wrap(bytes.read(ipma.dataStart, ipma.dataSize.toInt())).order(ByteOrder.BIG_ENDIAN)
            try {
                val version = data.get().toInt() and 0xFF
                val flags = (data.get().toInt() and 0xFF shl 16) or (data.short.toInt() and 0xFFFF)
                val count = data.int.toLong() and 0xFFFFFFFF
                if (count > MAX_ITEMS) return null
                repeat(count.toInt()) {
                    val id = if (version < 1) data.short.toLong() and 0xFFFF else data.int.toLong() and 0xFFFFFFFF
                    val n = data.get().toInt() and 0xFF
                    repeat(n) {
                        val (essential, index) = if (flags and 1 != 0) {
                            val v = data.short.toInt() and 0xFFFF
                            (v and 0x8000 != 0) to (v and 0x7FFF)
                        } else {
                            val v = data.get().toInt() and 0xFF
                            (v and 0x80 != 0) to (v and 0x7F)
                        }
                        if (index != 0) associations.getOrPut(id) { mutableListOf() } += index to essential
                    }
                }
            } catch (_: RuntimeException) {
                return null
            }
        }
        return properties to associations
    }

    /** Whether every extent of [location] lies within the file, or within `idat`. */
    private fun fits(location: Location, idat: IsoBox?): Boolean {
        if (location.extents.isEmpty()) return false
        val (base, end) = when (location.method) {
            0 -> 0L to bytes.size
            1 -> (idat ?: return false).let { it.dataStart to it.end }
            else -> return false
        }
        return location.extents.all { (offset, length) -> length > 0 && offset >= 0 && length <= end - base - offset }
    }

    /** An item's bytes, up to [limit], or null when they are elsewhere or larger. */
    private fun read(location: Location, idat: IsoBox?, limit: Int): ByteArray? {
        // A length of 0 means "to the end", which an Exif or XMP item never uses, so fits refuses it.
        if (!fits(location, idat) || location.extents.sumOf { it.second } > limit) return null
        val base = if (location.method == 1) idat!!.dataStart else 0L
        val out = ByteArrayOutputStream()
        for ((offset, length) in location.extents) out.write(bytes.read(base + offset, length.toInt()))
        return out.toByteArray()
    }
}

/** An Exif item: a 4-byte offset to the TIFF header, then the data (often `Exif\0\0` first). */
private fun tiffOf(item: ByteArray): ByteArray? {
    if (item.size < 4 + 8) return null
    val at = 4 + item.be32(0)
    if (at + 8 > item.size) return null
    val order = String(item, at.toInt(), 2, Charsets.ISO_8859_1)
    if (order != "II" && order != "MM") return null
    return item.copyOfRange(at.toInt(), item.size)
}

/**
 * An RGB ICC profile whose primaries are sRGB's (as D50 XYZ, ±0.01), so a profile Android decodes as sRGB. A Display P3
 * or Adobe RGB profile is not, and `HeifWriter` would write its pixels as sRGB.
 */
internal fun srgbIcc(icc: ByteArray): Boolean {
    if (icc.size < 132 || String(icc, 16, 4, Charsets.ISO_8859_1) != "RGB ") return false
    val count = icc.be32(128)
    if (count > 256 || 132 + count * 12 > icc.size) return false
    val tags = (0 until count.toInt()).associate { i ->
        val at = 132 + i * 12
        String(icc, at, 4, Charsets.ISO_8859_1) to (icc.be32(at + 4) to icc.be32(at + 8))
    }
    return SRGB_D50.all { (tag, expected) ->
        val (offset, size) = tags[tag] ?: return false
        if (size < 20 || offset + 20 > icc.size || String(icc, offset.toInt(), 4, Charsets.ISO_8859_1) != "XYZ ") return false
        expected.indices.all { k ->
            val value = ByteBuffer.wrap(icc, offset.toInt() + 8 + k * 4, 4).order(ByteOrder.BIG_ENDIAN).int / 65536.0
            kotlin.math.abs(value - expected[k]) <= 0.01
        }
    }
}

/** sRGB's primaries adapted to D50, as an ICC profile stores them. */
private val SRGB_D50 = mapOf(
    "rXYZ" to doubleArrayOf(0.4361, 0.2225, 0.0139),
    "gXYZ" to doubleArrayOf(0.3851, 0.7169, 0.0971),
    "bXYZ" to doubleArrayOf(0.1431, 0.0606, 0.7141),
)

/** ITU-T H.273 colour primaries close enough to sRGB that Android shows them as sRGB: BT.709, unspecified, BT.601. */
private val SDR_PRIMARIES = setOf(1, 2, 5, 6)

/** SDR transfer functions: BT.709, unspecified, gamma 2.2 and 2.8, BT.601, SMPTE 240M and sRGB. Not linear, PQ or HLG. */
private val SDR_TRANSFERS = setOf(1, 2, 4, 5, 6, 7, 13)

/** Brands of a still HEVC image. `heim`, `heis` (multi-layer, scalable) and `avif` are not among them. */
private val IMAGE_BRANDS = setOf("heic", "heix", "mif1", "mif2")

/** Brands of an image sequence, which keeps its frames in a `moov` track. */
private val SEQUENCE_BRANDS = setOf("msf1", "hevc", "hevx", "hevs", "avis")

private const val MAX_BOXES = 4096
private const val MAX_ITEMS = 65_536L
private const val MAX_META_BYTES = 4L * 1024 * 1024
private const val MAX_EXIF_BYTES = 1024 * 1024
private const val MAX_XMP_BYTES = 262_144
private const val MAX_ICC_BYTES = 1024L * 1024

private fun ByteArray.be16(i: Int): Long = ((u8(i) shl 8) or u8(i + 1)).toLong()

private fun ByteArray.be32(i: Int): Long = ByteBuffer.wrap(this, i, 4).order(ByteOrder.BIG_ENDIAN).int.toUInt().toLong()
