// Mirrors lab/tests/test_short_audio.py.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.IndexedMedia
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.ranker.AUDIO_THRESHOLDS
import io.github.bert0ns.anteater.ranker.Ranker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortAudioDetectorTest {
    private val detector = ShortAudioDetector()

    private fun ref(path: String = "/sdcard/WhatsApp/Media/WhatsApp Voice Notes/202401/PTT-20240101-WA0001.opus") = MediaRef(path, 1000, 0, MediaType.AUDIO)

    private fun analyze(durationMs: Long?, media: MediaRef = ref()) = runBlocking { detector.analyze(media, AnalysisContext(duration = { durationMs })) }

    private fun scores(durationMs: Long?, media: MediaRef = ref()) = analyze(durationMs, media).map {
        assertEquals(Category.SHORT_AUDIO, it.kind)
        Math.round(it.score * 10_000) / 10_000.0
    }

    @Test
    fun `audio under the cut scores higher the shorter it is`() {
        for ((duration, score) in listOf(1L to 0.9999, 900L to 0.9, 2250L to 0.75, 4499L to 0.5001)) {
            assertEquals("$duration ms", listOf(score), scores(duration))
        }
    }

    @Test
    fun `the cut is the maintainer's 4,5 seconds`() {
        assertEquals(4500, ShortAudioDetector.SHORT_AUDIO_MAX_MS)
        assertEquals(emptyList<Double>(), scores(4500))
        assertEquals(emptyList<Double>(), scores(60_000))
    }

    @Test
    fun `audio with no known duration gets no signal`() {
        assertEquals(emptyList<Double>(), scores(null))
        assertEquals(emptyList<Double>(), scores(0))
    }

    @Test
    fun `the evidence holds the duration`() {
        assertEquals(mapOf("duration_ms" to "1500"), analyze(1500).single().evidence)
    }

    @Test
    fun `ringtones, notifications and alarms are left alone`() {
        for (folder in listOf("Ringtones", "Notifications", "Alarms", "Music/ringtones")) {
            val sound = ref("/sdcard/$folder/ding.ogg")
            assertFalse(folder, detector.accepts(sound))
            assertEquals(folder, emptyList<Signal>(), analyze(800, sound))
        }
    }

    @Test
    fun `other folders are accepted`() {
        assertTrue(detector.accepts(ref()))
        assertTrue(detector.accepts(ref("/sdcard/Music/Ringtones of 2020.mp3")))
    }

    @Test
    fun `at the default threshold every signal is a candidate`() {
        val audio = IndexedMedia(ref(), signals = analyze(4499))

        assertTrue(Ranker().rank(listOf(audio)).single().isCandidate)
        assertEquals(0.5f, AUDIO_THRESHOLDS[Category.SHORT_AUDIO])
    }
}
