// Header inspection and Anteater marker read/write for WebP and PNG photos (docs/design.md §9). HEIC is in Heif.kt.
// Reads only container headers and metadata chunks, never pixel data. Android only.
package io.github.bert0ns.anteater.compress

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.zip.Inflater

private const val MAX_CHUNKS = 4096
private const val MAX_XMP_BYTES = 262_144

private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** Inspects a JPEG, WebP, PNG or HEIC file's headers for the photo compression pipeline (§9). */
fun readPhoto(file: File): JpegInfo = withBytes(file) { readPhoto(it) }

fun readPhoto(bytes: ByteArray): JpegInfo = readPhoto(bytes.asBytes())

fun readPhoto(bytes: Bytes): JpegInfo {
    val head = bytes.read(0, 12)
    return when {
        head.size >= 2 && head.u8(0) == 0xFF && head.u8(1) == 0xD8 -> readJpeg(bytes)
        head.startsWith(PNG_MAGIC) -> readPng(bytes)
        head.size >= 12 && ascii(head, 0, 4) == "RIFF" && ascii(head, 8, 4) == "WEBP" -> readWebp(bytes)
        head.size >= 8 && ascii(head, 4, 4) == "ftyp" -> readHeif(bytes).info
        else -> JpegInfo(JpegStatus.UNSUPPORTED)
    }
}

/**
 * Target path for a compressed photo: JPEG, WebP and HEIC keep their original path; PNG is re-encoded as lossy WebP
 * in the same folder with a `.webp` extension (§9).
 */
fun targetFileFor(original: File, format: PhotoFormat): File {
    if (format != PhotoFormat.PNG) return original
    val name = original.name
    val webpName = if (name.endsWith(".png", ignoreCase = true)) name.dropLast(4) + ".webp" else "$name.webp"
    return File(original.parentFile, webpName)
}

/** Best-effort target path from filename alone, for batch crash recovery (`swappedBefore`). */
internal fun targetFileForName(original: File): File = if (original.name.endsWith(".png", ignoreCase = true)) targetFileFor(original, PhotoFormat.PNG) else original

/** Inspects a PNG file's chunks up to IEND without reading IDAT pixel data (§9). */
fun readPng(bytes: Bytes): JpegInfo {
    if (bytes.size < 8 || !bytes.read(0, 8).startsWith(PNG_MAGIC)) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
    var pos = 8L
    var ihdrSeen = false
    var supported = true
    var animated = false
    var hasIdat = false
    var iendSeen = false
    var hasXmp = false
    val xmpParts = StringBuilder()

    var steps = 0
    while (steps++ < MAX_CHUNKS && pos < bytes.size) {
        if (bytes.size - pos < 12) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
        val header = bytes.read(pos, 8)
        val length = header.be32(0)
        val type = ascii(header, 4, 4)
        val dataStart = pos + 8
        // Guard against Long overflow on malformed chunk lengths.
        if (length > bytes.size - dataStart - 4) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
        val chunkEnd = dataStart + length + 4

        if (!ihdrSeen) {
            if (type != "IHDR" || length != 13L) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
            val ihdr = bytes.read(dataStart, 13)
            val w = ihdr.be32(0)
            val h = ihdr.be32(4)
            val bitDepth = ihdr.u8(8)
            if (w <= 0 || h <= 0 || bitDepth > 8) supported = false
            ihdrSeen = true
        } else {
            when (type) {
                "acTL" -> animated = true
                "cICP" -> if (length >= 4) {
                    val cicp = bytes.read(dataStart, 4)
                    val transfer = cicp.u8(1)
                    if (transfer == 16 || transfer == 18) supported = false
                }
                "iTXt" -> if (length <= MAX_XMP_BYTES) {
                    parsePngXmp(bytes.read(dataStart, length.toInt()))?.let {
                        hasXmp = true
                        xmpParts.append(it)
                    }
                }
                "IDAT" -> hasIdat = true
                "IEND" -> {
                    if (length != 0L) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
                    iendSeen = true
                    pos = chunkEnd
                    break
                }
            }
        }
        pos = chunkEnd
    }

    if (!ihdrSeen || !hasIdat || !iendSeen) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.PNG)
    val xmp = xmpParts.toString()
    val gainMap = HDRGM in xmp
    val status = when {
        !supported -> JpegStatus.UNSUPPORTED
        animated -> JpegStatus.ANIMATED
        hasMotionXmp(xmp) -> JpegStatus.MOTION_PHOTO
        foreignContainerItem(xmp) -> JpegStatus.CONTAINER
        pos != bytes.size -> JpegStatus.TRAILING_DATA
        else -> JpegStatus.ELIGIBLE
    }
    return JpegInfo(
        status = status,
        gainMap = gainMap,
        losses = Losses(xmp = hasXmp),
        format = PhotoFormat.PNG,
    )
}

private fun parsePngXmp(data: ByteArray): String? {
    val keywordEnd = data.indexOf(0)
    if (keywordEnd < 0 || ascii(data, 0, keywordEnd) != "XML:com.adobe.xmp") return null
    if (keywordEnd + 3 > data.size) return null
    val compressionFlag = data.u8(keywordEnd + 1)
    // Skip compressionFlag (1), compressionMethod (1), languageTag\0, translatedKeyword\0.
    var i = keywordEnd + 3
    while (i < data.size && data[i] != 0.toByte()) i++
    i++ // skip NUL
    while (i < data.size && data[i] != 0.toByte()) i++
    i++ // skip NUL
    if (i > data.size) return null
    return when (compressionFlag) {
        0 -> String(data, i, data.size - i, Charsets.UTF_8)
        1 -> inflateBounded(data, i, data.size - i, MAX_XMP_BYTES)?.toString(Charsets.UTF_8)
        else -> null
    }
}

private fun inflateBounded(input: ByteArray, offset: Int, length: Int, limit: Int): ByteArray? {
    val inflater = Inflater()
    return try {
        inflater.setInput(input, offset, length)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0) {
                if (inflater.needsInput() || inflater.needsDictionary()) break
            }
            if (out.size() + n > limit) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } catch (_: Exception) {
        null
    } finally {
        inflater.end()
    }
}

/** Inspects a WebP RIFF container without reading VP8/VP8L pixel data (§9). */
fun readWebp(bytes: Bytes): JpegInfo {
    if (bytes.size < 12) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
    val head = bytes.read(0, 12)
    if (ascii(head, 0, 4) != "RIFF" || ascii(head, 8, 4) != "WEBP") return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
    val riffSize = head.le32(4)
    if (riffSize < 4 || riffSize > bytes.size - 8) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
    val riffEnd = 8L + riffSize

    var pos = 12L
    var hasImage = false
    var animated = false
    var hasXmp = false
    var marker: Marker? = null
    val xmpParts = StringBuilder()

    var steps = 0
    while (steps++ < MAX_CHUNKS && pos < riffEnd) {
        if (riffEnd - pos < 8) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
        val header = bytes.read(pos, 8)
        val fourcc = ascii(header, 0, 4)
        val chunkSize = header.le32(4)
        val dataStart = pos + 8
        val pad = chunkSize and 1L
        // Guard against Long overflow on malformed chunk sizes.
        if (chunkSize > riffEnd - dataStart || pad > riffEnd - dataStart - chunkSize) {
            return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
        }

        when (fourcc) {
            "VP8 ", "VP8L" -> hasImage = true
            "VP8X" -> {
                if (chunkSize < 10) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
                val flags = bytes.read(dataStart, 1).u8(0)
                if (flags and 0x02 != 0) animated = true
            }
            "ANIM", "ANMF" -> animated = true
            "XMP " -> {
                hasXmp = true
                if (chunkSize <= MAX_XMP_BYTES) {
                    xmpParts.append(String(bytes.read(dataStart, chunkSize.toInt()), Charsets.UTF_8))
                }
            }
            "ANTR" -> if (marker == null && chunkSize <= 1024) {
                marker = parseMarker(bytes.read(dataStart, chunkSize.toInt()))
            }
        }
        pos = dataStart + chunkSize + pad
    }

    if (pos != riffEnd || !hasImage) return JpegInfo(JpegStatus.UNSUPPORTED, format = PhotoFormat.WEBP)
    val xmp = xmpParts.toString()
    val gainMap = HDRGM in xmp
    val status = when {
        animated -> JpegStatus.ANIMATED
        hasMotionXmp(xmp) -> JpegStatus.MOTION_PHOTO
        foreignContainerItem(xmp) -> JpegStatus.CONTAINER
        riffEnd != bytes.size -> JpegStatus.TRAILING_DATA
        else -> JpegStatus.ELIGIBLE
    }
    return JpegInfo(
        status = status,
        gainMap = gainMap,
        marker = marker,
        losses = Losses(xmp = hasXmp),
        format = PhotoFormat.WEBP,
    )
}

/**
 * [webp] with an Anteater `ANTR` RIFF chunk appended (§9). Upgrades a Simple WebP (`VP8 ` or `VP8L`) to Extended
 * `VP8X` using [width] and [height] so readers ignore the unknown chunk per RFC 9649. Refuses a file that already
 * has an Anteater or Cribrum marker.
 */
fun withWebpMarker(webp: ByteArray, level: CompressionLevel, compressedAt: Instant, width: Int, height: Int): ByteArray {
    require(webp.size >= 20 && ascii(webp, 0, 4) == "RIFF" && ascii(webp, 8, 4) == "WEBP") { "not a WebP" }
    require(readWebp(webp.asBytes()).marker == null) { "the file already has a marker" }
    val payload = markerPayload(level, compressedAt)
    val pad = if (payload.size and 1 != 0) byteArrayOf(0) else ByteArray(0)
    val antrChunk = "ANTR".toByteArray(Charsets.US_ASCII) + le32Bytes(payload.size) + payload + pad

    val firstFourcc = ascii(webp, 12, 4)
    val body = if (firstFourcc == "VP8X") {
        webp.copyOfRange(12, webp.size) + antrChunk
    } else {
        require(width in 1..0x1000000 && height in 1..0x1000000) { "invalid WebP dimensions: ${width}x$height" }
        val w = width - 1
        val h = height - 1
        val vp8x = "VP8X".toByteArray(Charsets.US_ASCII) + le32Bytes(10) + byteArrayOf(
            0, 0, 0, 0, // flags (no ICC/Alpha/EXIF/XMP/Anim) + reserved
            (w and 0xFF).toByte(), ((w shr 8) and 0xFF).toByte(), ((w shr 16) and 0xFF).toByte(),
            (h and 0xFF).toByte(), ((h shr 8) and 0xFF).toByte(), ((h shr 16) and 0xFF).toByte(),
        )
        vp8x + webp.copyOfRange(12, webp.size) + antrChunk
    }
    val riffSize = 4 + body.size
    return "RIFF".toByteArray(Charsets.US_ASCII) + le32Bytes(riffSize) + "WEBP".toByteArray(Charsets.US_ASCII) + body
}

private fun ascii(bytes: ByteArray, offset: Int, length: Int) = String(bytes, offset, length, Charsets.ISO_8859_1)

private fun ByteArray.be32(i: Int): Long = ByteBuffer.wrap(this, i, 4).order(ByteOrder.BIG_ENDIAN).int.toUInt().toLong()

private fun le32Bytes(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
