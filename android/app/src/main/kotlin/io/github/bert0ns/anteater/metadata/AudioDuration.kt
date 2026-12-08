// Reads an audio file's duration without decoding it. Mirrors read_audio_duration_ms in lab/src/anteater_lab/metadata.py.
package io.github.bert0ns.anteater.metadata

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The bytes read from the end of an Ogg file to find its last page, the second when the first holds no whole page with a
 * position. A page is at most 65,307 bytes, and a voice note's are a few hundred, so the first nearly always does.
 */
internal val OGG_TAILS = listOf(8 * 1024, 128 * 1024)

/** The bytes read from the start of an Ogg file: the first page, which holds the codec's header. */
private const val OGG_HEAD = 512

/**
 * An audio file's duration in milliseconds, null when it does not read (docs/design.md §4). An Ogg Opus or Vorbis file, such
 * as a voice note, is read from its first and last pages with no decoder. Any other goes to [MediaExtractor], then to
 * [MediaMetadataRetriever]. A file that does not read is never unreadable: it only has no duration. An error that may pass,
 * such as a media server that died, is thrown, so the scan counts it as a failure and reads the file again next time.
 */
fun readAudioDurationMs(file: File): Long? = oggDurationMs(file) ?: extractorDurationMs(file) ?: retrieverDurationMs(file)

/** The longest track's duration the extractor gives, null for a file it cannot parse. */
private fun extractorDurationMs(file: File): Long? {
    val extractor = MediaExtractor()
    try {
        try {
            extractor.setDataSource(file.path)
        } catch (_: IOException) {
            return null // what the native layer throws for a format it does not know
        }
        return (0 until extractor.trackCount)
            .map { extractor.getTrackFormat(it) }
            .filter { it.containsKey(MediaFormat.KEY_DURATION) }
            .maxOfOrNull { it.getLong(MediaFormat.KEY_DURATION) }
            ?.let { (it + 500) / 1000 }
            ?.takeIf { it > 0 }
    } finally {
        extractor.release()
    }
}

/** The retriever's duration, for a file whose tracks give none, such as a MIDI file. */
private fun retrieverDurationMs(file: File): Long? = MediaMetadataRetriever().use { retriever ->
    try {
        retriever.setDataSource(file.path)
    } catch (_: IllegalArgumentException) {
        return null // what the native layer throws for a file it cannot parse
    }
    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
}

/**
 * The duration of an Ogg Opus or Vorbis file from the position of its last page, less the Opus pre-skip, null for any other
 * file, when no page past the headers reads, or when the file holds more than one stream, which the fallback reads. Mirrors
 * ogg_duration_ms in the lab.
 */
fun oggDurationMs(file: File): Long? = try {
    RandomAccessFile(file, "r").use { input ->
        val head = ByteArray(minOf(OGG_HEAD.toLong(), input.length()).toInt()).also { input.readFully(it) }
        val codec = oggCodec(head) ?: return null
        val size = input.length()
        for (tail in OGG_TAILS) {
            val start = maxOf(0L, size - tail)
            val data = ByteArray((size - start).toInt())
            input.seek(start)
            input.readFully(data)
            val granule = lastGranule(data, start, codec.serial)
            if (granule != null) return millis(granule - codec.preSkip, codec.rate)
            if (start == 0L) return null
        }
        null
    }
} catch (_: IOException) {
    null
}

private class OggCodec(val serial: Int, val rate: Long, val preSkip: Long)

/** The serial number, sample rate and pre-skip of the first page's stream, null when it is not the first page of Opus or Vorbis. */
private fun oggCodec(head: ByteArray): OggCodec? {
    if (head.size < 28 || !isCapture(head, 0) || head[4].toInt() != 0 || head[5].toInt() and 0x02 == 0) return null
    val packet = 27 + head.u8(26)
    fun startsWith(text: ByteArray) = head.size >= packet + text.size && text.indices.all { head[packet + it] == text[it] }
    return when {
        // Opus positions count at 48 kHz whatever the input rate was.
        startsWith(OPUS_HEAD) && head.size >= packet + 19 -> OggCodec(head.le(14, 4).toInt(), 48_000, head.le(packet + 10, 2))
        startsWith(VORBIS_HEAD) && head.size >= packet + 16 -> head.le(packet + 12, 4).takeIf { it > 0 }?.let { OggCodec(head.le(14, 4).toInt(), it, 0) }
        else -> null
    }
}

/**
 * Samples as milliseconds, rounded half up in integers as the lab does, with no product that could overflow. Null for no
 * sample: a file that plays nothing has no duration, not 0 ms.
 */
private fun millis(samples: Long, rate: Long): Long? {
    if (samples <= 0) return null
    return (samples / rate * 1000 + (samples % rate * 1000 + rate / 2) / rate).takeIf { it > 0 }
}

/**
 * The last positive position of a whole page in [data], the file's bytes from [start] on. Header pages hold position 0 and
 * pages on which no packet ends -1, so neither counts. Null when no page has one, or when a page is of another stream or
 * begins one after the file's first byte: a chained or multiplexed file goes to the fallback. A page counts only when its
 * checksum matches, so bytes inside a packet that look like a page header are skipped.
 */
private fun lastGranule(data: ByteArray, start: Long, serial: Int): Long? {
    var last: Long? = null
    for (at in data.size - 4 downTo 0) {
        if (!isCapture(data, at) || !isPage(data, at)) continue
        if (data.le(at + 14, 4).toInt() != serial || (data.u8(at + 5) and 0x02 != 0 && start + at > 0)) return null
        val granule = data.le(at + 6, 8)
        if (last == null && granule > 0) last = granule
    }
    return last
}

/** Whether a whole page starts at [at]: not cut off, and its checksum matches. */
private fun isPage(data: ByteArray, at: Int): Boolean {
    if (data.size - at < 27 || data[at + 4].toInt() != 0) return false
    val body = at + 27 + data.u8(at + 26)
    if (body > data.size) return false
    val end = body + (at + 27 until body).sumOf { data.u8(it) }
    if (end > data.size) return false
    var crc = 0
    for (i in at until end) {
        val byte = if (i in at + 22 until at + 26) 0 else data.u8(i)
        crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor byte) and 0xFF]
    }
    return crc == data.le(at + 22, 4).toInt()
}

private fun isCapture(data: ByteArray, at: Int) = at + 4 <= data.size && (0 until 4).all { data[at + it] == CAPTURE[it] }

private fun ByteArray.u8(at: Int) = this[at].toInt() and 0xFF

/** [count] bytes at [at] as a little-endian number. */
private fun ByteArray.le(at: Int, count: Int): Long = (0 until count).fold(0L) { value, i -> value or (u8(at + i).toLong() shl (8 * i)) }

private val CAPTURE = "OggS".toByteArray()
private val OPUS_HEAD = "OpusHead".toByteArray()
private val VORBIS_HEAD = byteArrayOf(1) + "vorbis".toByteArray()

/** Ogg's CRC-32: polynomial 0x04C11DB7, not reflected, starting at 0. */
private val CRC_TABLE = IntArray(256) { index ->
    var crc = index shl 24
    repeat(8) { crc = if (crc and Int.MIN_VALUE != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
    crc
}
