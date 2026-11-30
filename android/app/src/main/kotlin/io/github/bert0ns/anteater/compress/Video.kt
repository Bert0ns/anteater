// What the compress page needs from a video: whether it can be compressed, its HDR transfer, its tracks and the slow
// motion segment (docs/design.md §9). It reads the boxes of an MP4 and never the movie data. Android only: the lab has
// no counterpart.
package io.github.bert0ns.anteater.compress

import java.io.File
import java.nio.ByteBuffer

/** Bump when the rules below change what they read from a file, so the next video scan reads every video again. */
const val VIDEO_RULES_VERSION = 1

/** Why a video is or is not compressible, the first rule it fails in the order of §9. */
enum class VideoStatus(val id: String) {
    ELIGIBLE("eligible"),

    /** Not a `.mp4` file with an MP4 brand. */
    NOT_MP4("not_mp4"),

    /** Not one video track and no audio track or one, or a track of another kind (timecode, timed metadata, gyro). */
    TRACKS("tracks"),

    /** A top-level box that is not one of [KNOWN_BOXES], such as WhatsApp's `beam`. */
    UNKNOWN_BOX("unknown_box"),

    /** Bytes outside a box: after the last one, or a box that does not fit in the file. */
    TRAILING_DATA("trailing_data"),

    /** A `sefd` box with an entry other than `SlowMotion_Data`, such as the ones Samsung's editor writes, or one that does not parse. */
    SEF_ENTRY("sef_entry"),
    ;

    companion object {
        fun of(id: String): VideoStatus = entries.first { it.id == id }
    }
}

/** The transfer function of the video track's colour box. [HLG] is the only HDR a copy keeps (§9). */
enum class HdrTransfer(val id: String) {
    SDR("sdr"),
    HLG("hlg"),
    PQ("pq"),
    ;

    companion object {
        fun of(id: String): HdrTransfer = entries.first { it.id == id }
    }
}

data class Tracks(val video: Int, val audio: Int, val other: Int)

/** Samsung's `SlowMotion_Data` entry, `start:end:mode`: the slow part of the clip in milliseconds of its own timeline, and the mode. */
data class SlowMotion(val startMs: Long, val endMs: Long, val mode: Int)

data class VideoInfo(
    val status: VideoStatus,
    val transfer: HdrTransfer = HdrTransfer.SDR,
    val tracks: Tracks = Tracks(1, 1, 0),
    val slowMotion: SlowMotion? = null,
)

fun readVideo(file: File): VideoInfo = withBytes(file) { readVideo(it, file.name) }

/** [name] is the file's, whose extension the rules look at. */
fun readVideo(bytes: Bytes, name: String): VideoInfo {
    val walk = walk(bytes, 0, bytes.size)
    val top = walk.boxes
    val brand = top.firstOrNull()?.takeIf { it.type == "ftyp" }?.let { text(bytes, it, 0) }
    val moovs = top.filter { it.type == "moov" }.map { walk(bytes, it.payload, it.end) }
    val traks = moovs.flatMap { it.boxes }.filter { it.type == "trak" }.map { it to handler(bytes, it) }
    val tracks = Tracks(traks.count { it.second == "vide" }, traks.count { it.second == "soun" }, traks.count { it.second != "vide" && it.second != "soun" })
    val transfer = traks.filter { it.second == "vide" }.firstNotNullOfOrNull { transfer(bytes, it.first) } ?: HdrTransfer.SDR
    // The entries of each `sefd` box with the box's bytes, which they point into, or null for a box that does not parse.
    val sefd = top.filter { it.type == "sefd" }.map { box ->
        val data = bytes.slice(box.payload, box.end - box.payload)
        sef(data)?.entries?.map { it to data }
    }
    val slowMotions = sefd.flatMap { entries -> entries.orEmpty().filter { (entry, _) -> entry.name == SLOW_MOTION }.map { (entry, data) -> slowMotion(entry, data) } }
    val status = when {
        !name.endsWith(".mp4", ignoreCase = true) || brand !in MP4_BRANDS -> VideoStatus.NOT_MP4
        // A moov that does not walk to its end may hide a track.
        tracks.video != 1 || tracks.audio > 1 || tracks.other > 0 || moovs.any { !it.clean } -> VideoStatus.TRACKS
        top.any { it.type !in KNOWN_BOXES } -> VideoStatus.UNKNOWN_BOX
        !walk.clean -> VideoStatus.TRAILING_DATA
        // Only SlowMotion_Data entries, at most one, and it parses.
        sefd.any { entries -> entries == null || entries.any { it.first.name != SLOW_MOTION } } || slowMotions.size > 1 || slowMotions.any { it == null } -> VideoStatus.SEF_ENTRY
        else -> VideoStatus.ELIGIBLE
    }
    return VideoInfo(status, transfer, tracks, slowMotions.firstOrNull())
}

/** The major brands of an MP4 file: the ISO base media ones and the two MP4 versions. A QuickTime `qt  ` is out. */
private val MP4_BRANDS = setOf("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1")

/** The top-level boxes a video may have, in any order (§9). */
private val KNOWN_BOXES = setOf("ftyp", "moov", "mdat", "free", "skip", "udta", "meta", "sefd")

private const val SLOW_MOTION = "SlowMotion_Data"

private val SLOW_MOTION_TEXT = Regex("""(\d+):(\d+):(\d+)""")

private fun slowMotion(entry: SefEntry, data: Bytes): SlowMotion? {
    if (entry.name != SLOW_MOTION || entry.payloadLength > MAX_SLOW_MOTION_TEXT) return null
    val text = String(data.read(entry.payloadAt, minOf(entry.payloadLength, MAX_SLOW_MOTION_TEXT).toInt()), Charsets.US_ASCII)
    val (start, end, mode) = SLOW_MOTION_TEXT.matchEntire(text.trimEnd('\u0000', ' '))?.destructured ?: return null
    return SlowMotion(start.toLongOrNull() ?: return null, end.toLongOrNull() ?: return null, mode.toIntOrNull() ?: return null)
}

private const val MAX_SLOW_MOTION_TEXT = 64L

/** A box: where its payload starts, after the 8 or 16 header bytes, and where it ends. */
private class Box(val type: String, val payload: Long, val end: Long)

/** The boxes that fit between two offsets, and whether they end exactly at [walk]'s end. */
private class Walk(val boxes: List<Box>, val clean: Boolean)

/** Camera videos have a handful of boxes at any level; a walk longer than this is a malformed file. */
private const val MAX_BOXES = 4096

private fun walk(bytes: Bytes, from: Long, to: Long): Walk {
    val boxes = mutableListOf<Box>()
    var at = from
    while (at < to) {
        val header = bytes.read(at, 16)
        if (header.size < 8 || boxes.size >= MAX_BOXES) return Walk(boxes, false)
        val buffer = ByteBuffer.wrap(header)
        val size = buffer.getInt(0).toUInt().toLong()
        val type = String(header, 4, 4, Charsets.ISO_8859_1)
        val headerSize = if (size == 1L) 16 else 8
        // A size of 0 is a box that runs to the end, and of 1 a 64-bit size follows the type.
        val length = when {
            size == 0L -> to - at
            size == 1L -> if (header.size < 16) return Walk(boxes, false) else buffer.getLong(8)
            else -> size
        }
        if (length < headerSize || length > to - at) return Walk(boxes, false)
        boxes += Box(type, at + headerSize, at + length)
        at += length
    }
    return Walk(boxes, true)
}

/** [count] bytes from [start], as a [Bytes] of their own: what a box's data is, whose offsets count from its end. */
private fun Bytes.slice(start: Long, count: Long): Bytes = object : Bytes {
    override val size = count
    override fun read(offset: Long, length: Int): ByteArray = this@slice.read(start + offset, minOf(length.toLong(), (count - offset).coerceAtLeast(0)).toInt())
}

private fun Box.child(bytes: Bytes, type: String): Box? = walk(bytes, payload, end).boxes.firstOrNull { it.type == type }

/** The handler type of a track, `vide` or `soun`, or a name that is neither, or empty when `hdlr` does not read. */
private fun handler(bytes: Bytes, trak: Box): String {
    val hdlr = trak.child(bytes, "mdia")?.child(bytes, "hdlr") ?: return ""
    // After the version and flags (4 bytes) and a reserved word (4 bytes).
    return text(bytes, hdlr, 8)
}

/** Four characters of [box]'s payload at [offset], or empty when the payload is shorter. */
private fun text(bytes: Bytes, box: Box, offset: Long): String = if (box.end - box.payload < offset + 4) "" else String(bytes.read(box.payload + offset, 4), Charsets.ISO_8859_1)

/** `colr nclx` in the track's first sample entry: HLG is 18 and PQ is 16, after the colour type and the primaries (6 bytes). */
private fun transfer(bytes: Bytes, trak: Box): HdrTransfer? {
    val stsd = trak.child(bytes, "mdia")?.child(bytes, "minf")?.child(bytes, "stbl")?.child(bytes, "stsd") ?: return null
    // After the version and flags (4 bytes) and the entry count (4 bytes) comes the sample entry, a box whose own boxes follow 78 bytes of video fields.
    val entry = walk(bytes, stsd.payload + 8, stsd.end).boxes.firstOrNull() ?: return null
    // A sample entry may hold an ICC `colr` (`prof`) beside the `nclx` one.
    return walk(bytes, entry.payload + 78, entry.end).boxes.filter { it.type == "colr" && it.end - it.payload >= 8 }.firstNotNullOfOrNull { colr ->
        val data = bytes.read(colr.payload, 8)
        if (data.size < 8 || String(data, 0, 4, Charsets.ISO_8859_1) != "nclx") return@firstNotNullOfOrNull null
        when (ByteBuffer.wrap(data).getShort(6).toInt()) {
            16 -> HdrTransfer.PQ
            18 -> HdrTransfer.HLG
            else -> HdrTransfer.SDR
        }
    }
}
