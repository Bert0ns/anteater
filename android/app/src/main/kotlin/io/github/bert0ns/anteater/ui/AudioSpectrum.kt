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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.channels.Channel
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

/** The FFT's twiddle factors, e^(-2πik/n) for k under n / 2, worked out once. */
private val TWIDDLE_RE = FloatArray(SPECTRUM_SAMPLES / 2) { cos(-2 * PI * it / SPECTRUM_SAMPLES).toFloat() }
private val TWIDDLE_IM = FloatArray(SPECTRUM_SAMPLES / 2) { sin(-2 * PI * it / SPECTRUM_SAMPLES).toFloat() }

/**
 * The [SPECTRUM_BARS] bars of [samples] (mono, -1 to 1, [SPECTRUM_SAMPLES] of them) at [sampleRate], each from 0, silent or
 * [RANGE_DB] under, to 1, a full scale sine. A bar is the loudest FFT bin of its part of the range; a low bar narrower than a bin
 * takes the bin it falls in, so two of them can match. [re] and [im] are scratch space, which the sink reuses.
 */
internal fun spectrumBars(samples: FloatArray, sampleRate: Int, re: FloatArray = FloatArray(SPECTRUM_SAMPLES), im: FloatArray = FloatArray(SPECTRUM_SAMPLES)): FloatArray {
    val n = SPECTRUM_SAMPLES
    val top = minOf(HIGHEST_HZ, sampleRate / 2.0)
    if (top <= LOWEST_HZ) return FloatArray(SPECTRUM_BARS)
    for (i in 0 until n) {
        re[i] = samples[i] * HANN[i]
        im[i] = 0f
    }
    fft(re, im)
    val step = ln(top / LOWEST_HZ) / SPECTRUM_BARS
    val binHz = sampleRate.toDouble() / n
    return FloatArray(SPECTRUM_BARS) { bar ->
        // Bin 0 is the constant offset, not a sound: at a high sample rate the lowest bars would fall in it.
        val from = maxOf(1, (LOWEST_HZ * exp(step * bar) / binHz).toInt())
        val to = maxOf(from + 1, ceil(LOWEST_HZ * exp(step * (bar + 1)) / binHz).toInt()).coerceAtMost(n / 2)
        var loudest = 0f
        for (k in from until to) loudest = maxOf(loudest, sqrt(re[k] * re[k] + im[k] * im[k]))
        // A full scale sine peaks at n / 4: n / 2 for a real signal, halved by the window.
        val db = 20 * log10(loudest * 4 / n)
        ((db + RANGE_DB) / RANGE_DB).coerceIn(0f, 1f)
    }
}

/** An in-place radix-2 FFT of [re] and [im], [SPECTRUM_SAMPLES] long. */
private fun fft(re: FloatArray, im: FloatArray) {
    val n = SPECTRUM_SAMPLES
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
        val stride = n / len
        for (start in 0 until n step len) {
            for (k in 0 until len / 2) {
                val wr = TWIDDLE_RE[k * stride]
                val wi = TWIDDLE_IM[k * stride]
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
internal const val MAX_AHEAD = 64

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
    private val window = FloatArray(SPECTRUM_SAMPLES)
    private var filled = 0
    private val re = FloatArray(SPECTRUM_SAMPLES)
    private val im = FloatArray(SPECTRUM_SAMPLES)
    private val ahead = ConcurrentLinkedQueue<FloatArray>()

    /** Signalled when bars are queued, so a screen with nothing to show waits on it instead of on frames. */
    val queued = Channel<Unit>(Channel.CONFLATED)

    /** How long one window of bars lasts at normal speed. */
    @Volatile
    var windowSeconds = 0f
        private set

    /** The bars of the next window of sound, or null when none has come yet. */
    fun next(): FloatArray? = ahead.poll()

    fun hasNext() = ahead.isNotEmpty()

    /**
     * Forgets the sound queued, for a new file, a seek or a stop, and leaves one silent row so the bars shown fall to zero.
     * Called on the main thread, by [AudioPlayback].
     */
    fun clear() {
        ahead.clear()
        ahead.add(FloatArray(SPECTRUM_BARS))
        queued.trySend(Unit)
    }

    /**
     * A new format, and also the end of the file: Media3's tee flushes its sink when the decoder reaches the end of the stream,
     * while the last second of sound still plays, so the queue stays and only the window half filled goes.
     */
    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        // The sink hands its processors 16-bit PCM unless float output is on, which this player never turns on.
        val usable = sampleRateHz > 0 && channelCount > 0 && encoding == C.ENCODING_PCM_16BIT
        rate = if (usable) sampleRateHz else 0
        channels = if (usable) channelCount else 0
        if (usable) windowSeconds = SPECTRUM_SAMPLES.toFloat() / sampleRateHz
        filled = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (channels == 0) return
        // The copy the tee hands over keeps the PCM's order, the platform's, but set it rather than count on it.
        val pcm = buffer.order(ByteOrder.nativeOrder())
        var added = false
        while (pcm.remaining() >= channels * 2) {
            var mono = 0f
            repeat(channels) { mono += pcm.short / 32_768f }
            window[filled++] = mono / channels
            if (filled == SPECTRUM_SAMPLES) {
                ahead.add(spectrumBars(window, rate, re, im))
                if (ahead.size > MAX_AHEAD) ahead.poll()
                filled = 0
                added = true
            }
        }
        if (added) queued.trySend(Unit)
    }
}

/** Whether the system plays animations: off when "Remove animations" is on. Read when the screen opens. */
@Composable
internal fun rememberAnimations(): Boolean {
    val context = LocalContext.current
    return remember(context) { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
}

/**
 * The picture of an audio page: the bars of [spectrum] while the file is [playing], at its [speed], and the audio icon while it
 * is paused, stopped or can't play, and when there is no spectrum, as while the system removes animations. It is decorative,
 * so it says nothing to TalkBack.
 */
@Composable
internal fun AudioPicture(playing: Boolean, spectrum: AudioSpectrum?, speed: Float) {
    if (playing && spectrum != null) {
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
                while (!spectrum.hasNext()) spectrum.queued.receive()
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
