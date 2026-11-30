// Small synthetic MP4s for the video rules: only the boxes the reader looks at, with a few filler bytes for the movie data.
package io.github.bert0ns.anteater.compress

import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun be(size: Int, block: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN).apply(block).array()

private fun le(size: Int, block: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(block).array()

fun box(type: String, vararg payload: ByteArray): ByteArray {
    val body = concat(payload.toList())
    return be(4) { putInt(8 + body.size) }.let { concat(listOf(it, ascii(type), body)) }
}

/** The same box with a 64-bit size, as Samsung writes its `mdat`. */
fun largeBox(type: String, vararg payload: ByteArray): ByteArray {
    val body = concat(payload.toList())
    return concat(listOf(be(4) { putInt(1) }, ascii(type), be(8) { putLong(16L + body.size) }, body))
}

fun ftyp(major: String = "mp42"): ByteArray = box("ftyp", ascii(major), ByteArray(4), ascii("isom"), ascii(major))

fun mdat(size: Int = 64): ByteArray = box("mdat", ByteArray(size) { 0x55 })

/** The transfer characteristics of `colr`: 16 is PQ, 18 is HLG, 1 is SDR. */
const val PQ = 16
const val HLG = 18
const val BT709 = 1

/** A video track whose sample entry carries a `colr nclx` with [transfer], or none when it is null. */
fun videoTrack(transfer: Int? = BT709): ByteArray {
    val colr = transfer?.let { box("colr", ascii("nclx"), be(7) { putShort(1).putShort(it.toShort()).putShort(1) }) } ?: ByteArray(0)
    val entry = box("hvc1", ByteArray(78), box("hvcC", ByteArray(23)), colr)
    return track("vide", box("stsd", ByteArray(4), be(4) { putInt(1) }, entry))
}

fun audioTrack(): ByteArray = track("soun", box("stsd", ByteArray(4), be(4) { putInt(1) }, box("mp4a", ByteArray(28))))

/** A track of any other kind, such as `meta` (timed metadata) or `tmcd` (timecode). */
fun otherTrack(handler: String): ByteArray = track(handler, box("stsd", ByteArray(4), be(4) { putInt(0) }))

/** A track of [handler] with this sample description. */
fun otherTrackWith(handler: String, stsd: ByteArray): ByteArray = track(handler, stsd)

private fun track(handler: String, stsd: ByteArray): ByteArray {
    val hdlr = box("hdlr", ByteArray(8), ascii(handler), ByteArray(13))
    return box("trak", box("tkhd", ByteArray(84)), box("mdia", box("mdhd", ByteArray(24)), hdlr, box("minf", box("stbl", stsd, box("stts", ByteArray(8))))))
}

fun moov(vararg tracks: ByteArray): ByteArray = box("moov", box("mvhd", ByteArray(100)), *tracks)

/** A camera video: one video track and one audio track, with the movie data first as Samsung writes it. */
fun cameraVideo(vararg after: ByteArray, transfer: Int? = BT709): ByteArray = concat(listOf(ftyp(), mdat(), moov(videoTrack(transfer), audioTrack())) + after)

/** One `SlowMotion_Data` entry: the type, the name and then the text, as Samsung's editor and camera write them. */
fun sefEntry(name: String, text: String, type: Int = 0x0890): Triple<Int, String, ByteArray> = Triple(type, name, ascii(text))

/**
 * A `sefd` box. The SEF data ends in `SEFT`, and the directory's offsets count back from the directory to each entry's data,
 * which is the type, the name's length, the name and the text.
 */
fun sefd(vararg entries: Triple<Int, String, ByteArray>): ByteArray {
    val blocks = entries.map { (type, name, text) -> le(8) { putShort(0).putShort(type.toShort()).putInt(name.length) } + ascii(name) + text }
    val starts = blocks.runningFold(0) { at, block -> at + block.size }
    val directory = le(12 + 12 * entries.size) {
        put(ascii("SEFH")).putInt(107).putInt(entries.size)
        entries.indices.forEach { putShort(0).putShort(entries[it].first.toShort()).putInt(starts.last() - starts[it]).putInt(blocks[it].size) }
    }
    return box("sefd", concat(blocks + listOf(directory, le(4) { putInt(directory.size) }, ascii("SEFT"))))
}
