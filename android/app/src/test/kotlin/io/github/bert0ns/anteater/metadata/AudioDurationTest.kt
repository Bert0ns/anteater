// The Ogg durations of fixtures/audio/durations.json, which the lab's tests/test_audio_duration.py checks too. The other
// formats go to MediaExtractor, which only a phone has: AudioDurationDeviceTest reads them there.
package io.github.bert0ns.anteater.metadata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AudioDurationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val fixtures = File("../../fixtures/audio")
    private val expected = JSONObject(File(fixtures, "durations.json").readText()).getJSONObject("audio")

    @Test
    fun `the ogg reader alone reads the ogg fixtures exactly and leaves the others`() {
        for (name in expected.keys()) {
            val want = expected.getJSONObject(name)
            val duration = if (want.getBoolean("ogg") && !want.isNull("duration_ms")) want.getLong("duration_ms") else null
            assertEquals(name, duration, oggDurationMs(File(fixtures, name)))
        }
    }

    @Test
    fun `an opus duration leaves out the pre-skip`() {
        // FFmpeg says 1506.5 ms: the 312 samples of pre-skip are never played.
        assertEquals(1500L, oggDurationMs(File(fixtures, "tone-1500ms.opus")))
    }

    @Test
    fun `bytes after the last page that look like one are not read as one`() {
        val original = File(fixtures, "tone-1500ms.opus")
        val copy = original.copyTo(File(folder.root, "PTT-20240101-WA0001.opus"))
        // A capture pattern, version 0 and the same serial, but a checksum that does not match.
        val head = original.readBytes().copyOf(27)
        val granule = ByteArray(8) { i -> (1_000_000_000L shr (8 * i)).toByte() }
        copy.appendBytes(head.copyOfRange(0, 6) + granule + head.copyOfRange(14, 27) + ByteArray(8))

        assertEquals(1500L, oggDurationMs(copy))
    }

    @Test
    fun `a file that is not audio has no duration`() {
        val notes = File(folder.root, "voice.mp3").apply { writeText("not audio at all") }

        assertNull(oggDurationMs(notes))
        assertNull(readAudioDurationMs(notes))
    }

    @Test
    fun `an ogg file cut after its headers has no duration`() {
        // Its two header pages hold position 0 and a good checksum: 0 ms would hide the file in the shortest band and skip the
        // fallback readers.
        val cut = File(folder.root, "cut.opus").apply { writeBytes(pages(File(fixtures, "tone-1500ms.opus")).take(2).join()) }

        assertNull(oggDurationMs(cut))
    }

    @Test
    fun `an ogg file whose audio pages are corrupt has no duration`() {
        val pages = pages(File(fixtures, "tone-1500ms.opus"))
        val body = pages.drop(2).join().map { (it.toInt() xor 0xFF).toByte() }.toByteArray()
        val corrupt = File(folder.root, "corrupt.opus").apply { writeBytes(pages.take(2).join() + body) }

        assertNull(oggDurationMs(corrupt))
    }

    @Test
    fun `two chained streams go to the fallback`() {
        // The last pages belong to the second stream, whose serial differs from the first's.
        val chained = File(folder.root, "chained.opus").apply { writeBytes(File(fixtures, "tone-1500ms.opus").readBytes() + File(fixtures, "tone-20s.opus").readBytes()) }

        assertNull(oggDurationMs(chained))
    }

    @Test
    fun `a stream that starts again goes to the fallback`() {
        // The same serial twice: the second stream's first page says it begins after the start.
        val once = File(fixtures, "tone-1500ms.opus").readBytes()
        val twice = File(folder.root, "twice.opus").apply { writeBytes(once + once) }

        assertNull(oggDurationMs(twice))
    }

    /** The Ogg pages of a whole file, in order. */
    private fun pages(file: File): List<ByteArray> {
        val data = file.readBytes()
        val pages = mutableListOf<ByteArray>()
        var at = 0
        while (at < data.size) {
            val body = at + 27 + (data[at + 26].toInt() and 0xFF)
            val end = body + (at + 27 until body).sumOf { data[it].toInt() and 0xFF }
            pages += data.copyOfRange(at, end)
            at = end
        }
        return pages
    }

    private fun List<ByteArray>.join() = fold(ByteArray(0)) { all, page -> all + page }
}
