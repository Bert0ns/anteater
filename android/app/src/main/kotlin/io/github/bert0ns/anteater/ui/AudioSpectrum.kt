// The live spectrum of the audio full size view (docs/design.md §8, #635): the player's own decoded sound, never the microphone.
package io.github.bert0ns.anteater.ui

import android.provider.Settings
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import io.github.bert0ns.anteater.R
import kotlinx.coroutines.flow.first
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** The samples one spectrum is made of: 23 ms at 44.1 kHz. A power of two, for the FFT. */
internal const val SPECTRUM_SAMPLES = 1024

internal const val SPECTRUM_BARS = 32

/** The bars split this range on a log scale, as the ear hears it. */
private const val LOWEST_HZ = 60.0
private const val HIGHEST_HZ = 16_000.0

/** A bar is empty this many decibels under a full scale sine. */
private const val RANGE_DB = 60f

/** How fast a bar shown falls, in heights per second. It rises at once. */
private const val FALL_PER_SECOND = 2f

private val DARK_PRIMARY = darkColorScheme().primary

private val HANN = FloatArray(SPECTRUM_SAMPLES) { (0.5 - 0.5 * cos(2 * PI * it / (SPECTRUM_SAMPLES - 1))).toFloat() }

/**
 * The [SPECTRUM_BARS] bars of [samples] (mono, -1 to 1, [SPECTRUM_SAMPLES] of them) at [sampleRate], each from 0, silent or
 * [RANGE_DB] under, to 1, a full scale sine. A bar is the loudest FFT bin of its part of the range; a low bar narrower than a bin
 * takes the bin it falls in, so two of them can match.
 */
internal fun spectrumBars(samples: FloatArray, sampleRate: Int): FloatArray {
    val n = SPECTRUM_SAMPLES
    val re = FloatArray(n) { samples[it] * HANN[it] }
    val im = FloatArray(n)
    fft(re, im)
    val top = minOf(HIGHEST_HZ, sampleRate / 2.0)
    val step = ln(top / LOWEST_HZ) / SPECTRUM_BARS
    val binHz = sampleRate.toDouble() / n
    return FloatArray(SPECTRUM_BARS) { bar ->
        val from = (LOWEST_HZ * exp(step * bar) / binHz).toInt()
        val to = maxOf(from + 1, ceil(LOWEST_HZ * exp(step * (bar + 1)) / binHz).toInt()).coerceAtMost(n / 2)
        var loudest = 0f
        for (k in from until to) loudest = maxOf(loudest, sqrt(re[k] * re[k] + im[k] * im[k]))
        // A full scale sine peaks at n / 4: n / 2 for a real signal, halved by the window.
        val db = 20 * log10(loudest * 4 / n)
        ((db + RANGE_DB) / RANGE_DB).coerceIn(0f, 1f)
    }
}

/** An in-place radix-2 FFT of [re] and [im], whose size is a power of two. */
private fun fft(re: FloatArray, im: FloatArray) {
    val n = re.size
    var j = 0
    for (i in 1 until n) {
        var bit = n shr 1
        while (j and bit != 0) {
            j = j xor bit
            bit = bit shr 1
        }
        j = j xor bit
        if (i < j) {
            re[i] = re[j].also { re[j] = re[i] }
            im[i] = im[j].also { im[j] = im[i] }
        }
    }
    var len = 2
    while (len <= n) {
        val angle = -2 * PI / len
        for (start in 0 until n step len) {
            for (k in 0 until len / 2) {
                val wr = cos(angle * k).toFloat()
                val wi = sin(angle * k).toFloat()
                val a = start + k
                val b = a + len / 2
                val tr = re[b] * wr - im[b] * wi
                val ti = re[b] * wi + im[b] * wr
                re[b] = re[a] - tr
                im[b] = im[a] - ti
                re[a] += tr
                im[a] += ti
            }
        }
        len *= 2
    }
}

/** [shown] moved towards [target] over [seconds]: a bar rises at once and falls at [FALL_PER_SECOND], so it doesn't flicker. */
internal fun smoothBars(shown: FloatArray, target: FloatArray, seconds: Float) = FloatArray(shown.size) { maxOf(target[it], shown[it] - FALL_PER_SECOND * seconds) }

/** The windows a spectrum keeps ahead of the sound, about 1.5 s: more means the screen fell behind, and the oldest go. */
private const val MAX_AHEAD = 64

/**
 * What the player of the full size view hears, as its [TeeAudioProcessor] hands it over on the playback thread: the decoded PCM,
 * mixed to mono, makes the bars of each [SPECTRUM_SAMPLES] samples there, off the main thread. The player decodes ahead of the
 * sound, in bursts of a few hundred milliseconds, so the bars wait in a queue that the screen takes [next] from at the pace of
 * the sound. While the file is paused the player hands over nothing, so nothing runs.
 */
// The tee is marked unstable, though Media3 documents it as the way to read what a player plays.
@OptIn(UnstableApi::class)
internal class AudioSpectrum : TeeAudioProcessor.AudioBufferSink {
    private var channels = 0
    private var rate = 0
    private var encoding = C.ENCODING_INVALID
    private val window = FloatArray(SPECTRUM_SAMPLES)
    private var filled = 0
    private val ahead = ConcurrentLinkedQueue<FloatArray>()

    /** How long one window of bars lasts at normal speed. */
    @Volatile
    var windowSeconds = 0f
        private set

    /** Counts the buffers handed over: snapshot state, so a screen with nothing to show waits on it instead of on frames. */
    var arrivals by mutableIntStateOf(0)
        private set

    /** The bars of the next window of sound, or null when none has come yet. */
    fun next(): FloatArray? = ahead.poll()

    fun hasNext() = ahead.isNotEmpty()

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        rate = sampleRateHz
        channels = channelCount
        this.encoding = encoding
        windowSeconds = SPECTRUM_SAMPLES.toFloat() / sampleRateHz
        filled = 0
        ahead.clear()
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (channels == 0) return
        // The tee hands over a read-only copy, which is big endian whatever the PCM is.
        val pcm = buffer.order(ByteOrder.nativeOrder())
        val sample: () -> Float = when (encoding) {
            C.ENCODING_PCM_16BIT -> ({ pcm.short / 32_768f })
            C.ENCODING_PCM_FLOAT -> pcm::getFloat
            else -> return // the sink converts the rest to 16-bit before its processors
        }
        val frame = channels * if (encoding == C.ENCODING_PCM_16BIT) 2 else 4
        while (pcm.remaining() >= frame) {
            var mono = 0f
            repeat(channels) { mono += sample() }
            window[filled++] = mono / channels
            if (filled == SPECTRUM_SAMPLES) {
                ahead.add(spectrumBars(window, rate))
                if (ahead.size > MAX_AHEAD) ahead.poll()
                filled = 0
            }
        }
        arrivals++
    }
}

/**
 * The picture of an audio page: the bars of [spectrum] while the file is [playing], at its [speed], and the audio icon while it
 * is paused, stopped or can't play, and while the system removes animations. It is decorative, so it says nothing to TalkBack.
 */
@Composable
internal fun AudioPicture(playing: Boolean, spectrum: AudioSpectrum, speed: Float) {
    val context = LocalContext.current
    val animations = remember(context) { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
    if (playing && animations) {
        // The view is black in either theme, so the bars take the dark theme's primary.
        Spectrum(spectrum, speed, DARK_PRIMARY)
    } else {
        Icon(painterResource(R.drawable.ic_file_audio), null, Modifier.size(128.dp).testTag("audioIcon"), tint = Color.White)
    }
}

@Composable
private fun Spectrum(spectrum: AudioSpectrum, speed: Float, color: Color) {
    var shown by remember { mutableStateOf(FloatArray(SPECTRUM_BARS)) }
    val pace by rememberUpdatedState(speed)
    LaunchedEffect(spectrum) {
        var target = shown
        var last = 0L
        var owed = 0f // seconds of sound played that the bars have not shown yet
        while (true) {
            if (shown.contentEquals(target) && !spectrum.hasNext()) {
                // Nothing moves: wait for sound rather than run frames that draw the same bars.
                snapshotFlow { spectrum.arrivals }.first { spectrum.hasNext() }
                last = 0L
                owed = spectrum.windowSeconds
            }
            withFrameNanos { now ->
                val seconds = if (last == 0L) 0f else (now - last) / 1e9f
                last = now
                owed += seconds * pace
                while (owed >= spectrum.windowSeconds) {
                    target = spectrum.next() ?: break
                    owed -= spectrum.windowSeconds
                }
                owed = owed.coerceAtMost(spectrum.windowSeconds) // a gap in the sound is not made up for later
                shown = smoothBars(shown, target, seconds)
            }
        }
    }
    Canvas(Modifier.size(288.dp, 160.dp).testTag("audioSpectrum")) {
        val slot = size.width / SPECTRUM_BARS
        val width = slot * 0.6f
        val radius = CornerRadius(width / 2)
        shown.forEachIndexed { i, level ->
            // Centred on the middle line, and never shorter than a dot.
            val height = maxOf(width, level * size.height)
            drawRoundRect(color, Offset(i * slot + (slot - width) / 2, (size.height - height) / 2), Size(width, height), radius)
        }
    }
}
