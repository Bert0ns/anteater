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
    fun `the sink mixes 16-bit stereo to mono and queues the bars of each full window`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 2, C.ENCODING_PCM_16BIT)
        val tone = sine(1_000.0, 44_100)
        // The tee hands over a read-only copy, whose order is big endian whatever the PCM's is.
        val pcm = ByteBuffer.allocate(SPECTRUM_SAMPLES * 4).order(ByteOrder.LITTLE_ENDIAN)
        tone.forEach { pcm.putShort((it * Short.MAX_VALUE).toInt().toShort()).putShort((it * Short.MAX_VALUE).toInt().toShort()) }
        pcm.flip()
        assertNull(spectrum.next())

        spectrum.handleBuffer(pcm.asReadOnlyBuffer())

        assertEquals(16, spectrum.next()!!.loudest())
        assertNull(spectrum.next())
    }

    @Test
    fun `the bars shown jump up and fall back slowly`() {
        val loud = smoothBars(FloatArray(SPECTRUM_BARS), FloatArray(SPECTRUM_BARS) { 1f }, 0.016f)
        assertEquals(1f, loud[0], 0f)

        assertTrue(smoothBars(loud, FloatArray(SPECTRUM_BARS), 0.1f)[0] in 0.1f..0.9f)
    }
}
