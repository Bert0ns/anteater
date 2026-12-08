package io.github.bert0ns.anteater.ui

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class AudioSpectrumTest {
    private fun sine(hz: Double, rate: Int, amplitude: Double = 0.5) = FloatArray(SPECTRUM_SAMPLES) { (amplitude * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun FloatArray.loudest() = indices.maxBy { this[it] }

    /** [samples] as the sink gets them: 16-bit PCM in the platform's order, the same on every channel, as a read-only copy. */
    private fun pcm(samples: FloatArray, channels: Int = 1): ByteBuffer {
        val pcm = ByteBuffer.allocate(samples.size * 2 * channels).order(ByteOrder.nativeOrder())
        samples.forEach { sample -> repeat(channels) { pcm.putShort((sample * Short.MAX_VALUE).toInt().toShort()) } }
        pcm.flip()
        return pcm.asReadOnlyBuffer().order(ByteOrder.nativeOrder())
    }

    private fun AudioSpectrum.feed(samples: FloatArray, times: Int = 1) = repeat(times) { handleBuffer(pcm(samples)) }

    @Test
    fun `silence gives zero bars`() {
        assertArrayEquals(FloatArray(SPECTRUM_BARS), spectrumBars(FloatArray(SPECTRUM_SAMPLES), 44_100), 0f)
    }

    @Test
    fun `a sine lights the bar of its frequency`() {
        // The bars split 60 Hz to 16 kHz into 32 equal steps on a log scale: 1 kHz is in bar 16 (980 to 1166 Hz).
        val kilohertz = spectrumBars(sine(1_000.0, 44_100), 44_100)
        assertEquals(16, kilohertz.loudest())
        assertTrue(kilohertz[16] > 0.8f)
        assertTrue(kilohertz[0] < 0.1f && kilohertz[SPECTRUM_BARS - 1] < 0.1f)

        // 9 kHz is in bar 28 (7.96 to 9.48 kHz).
        assertEquals(28, spectrumBars(sine(9_000.0, 48_000), 48_000).loudest())
    }

    @Test
    fun `a sample rate too low for the range gives zero bars rather than failing`() {
        assertArrayEquals(FloatArray(SPECTRUM_BARS), spectrumBars(sine(20.0, 100), 100), 0f)
    }

    @Test
    fun `the sink mixes 16-bit stereo to mono and queues the bars of each full window`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        assertNull(spectrum.next())

        spectrum.handleBuffer(pcm(sine(1_000.0, 44_100), channels = 2))

        assertEquals(16, spectrum.next()!!.loudest())
        assertNull(spectrum.next())
    }

    @Test
    fun `the flush at the end of a file keeps the bars still to play, and a clear leaves one silent row`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 1, C.ENCODING_PCM_16BIT)
        spectrum.feed(sine(1_000.0, 44_100), times = 3)

        // Media3's tee flushes its sink when the decoder reaches the end, while the last of the sound still plays.
        spectrum.flush(44_100, 1, C.ENCODING_PCM_16BIT)
        repeat(3) { assertEquals(16, spectrum.next()!!.loudest()) }

        spectrum.feed(sine(1_000.0, 44_100), times = 2)
        spectrum.clear()
        assertArrayEquals(FloatArray(SPECTRUM_BARS), spectrum.next(), 0f)
        assertNull(spectrum.next())
    }

    @Test
    fun `the queue keeps the newest windows when the screen falls behind`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 1, C.ENCODING_PCM_16BIT)
        spectrum.feed(FloatArray(SPECTRUM_SAMPLES), times = 2)
        spectrum.feed(sine(1_000.0, 44_100), times = MAX_AHEAD)

        repeat(MAX_AHEAD) { assertEquals(16, spectrum.next()!!.loudest()) }
        assertNull(spectrum.next())
    }

    @Test
    fun `a file at another sample rate puts its bars at its own frequencies`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        spectrum.handleBuffer(pcm(sine(1_000.0, 44_100), channels = 2))
        spectrum.clear()

        spectrum.flush(48_000, 1, C.ENCODING_PCM_16BIT)
        spectrum.feed(sine(9_000.0, 48_000))

        spectrum.next() // the silent row of the clear
        assertEquals(28, spectrum.next()!!.loudest())
    }

    @Test
    fun `a format with no channels or no rate hands over nothing`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(0, 0, C.ENCODING_PCM_16BIT)
        spectrum.feed(sine(1_000.0, 44_100))

        assertNull(spectrum.next())
    }

    @Test
    fun `the bars shown jump up and fall back slowly`() {
        val loud = smoothBars(FloatArray(SPECTRUM_BARS), FloatArray(SPECTRUM_BARS) { 1f }, 0.016f)
        assertEquals(1f, loud[0], 0f)

        assertTrue(smoothBars(loud, FloatArray(SPECTRUM_BARS), 0.1f)[0] in 0.1f..0.9f)
    }
}
