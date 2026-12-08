// Playing audio (docs/design.md §8, #624): the one Media3 player of an audio list or of AudioFullSize, and what its controls show.
package io.github.bert0ns.anteater.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.tracing.trace
import java.io.File

/** The speeds the speed button goes through, in turn. */
internal val AUDIO_SPEEDS = listOf(1f, 1.5f, 2f)

/** Extensions `media3-exoplayer` core has no extractor or decoder for: they show "Can't play" without trying. */
private val UNPLAYABLE_AUDIO = setOf("wma", "mid", "midi")

/** Whether the player can be asked to play [path] at all. A file it then fails on still ends up [AudioPlayback.failed]. */
internal fun canPlayAudio(path: String): Boolean = File(path).extension.lowercase() !in UNPLAYABLE_AUDIO

private val AUDIO_SOUND = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()

/**
 * The one player of an audio list (the mini-player) or of an [AudioFullSize] view. It makes the player when a file first
 * plays, plays one file at a time with audio focus, never loops, and [release]s it when its screen leaves. The speed is the
 * session's: it stays across files until the playback is released. With [advance], a file that ends starts the next playable
 * one of the [queue], as a list does; without it, as in the full size view, a file that ends stays at its end.
 * [onReset] runs when what the player hears no longer follows on from before: a new file, a seek or a stop.
 * Everything runs on the main thread, where the player is made.
 */
internal class AudioPlayback(private val advance: Boolean, private val onReset: () -> Unit = {}, private val create: () -> Player) {
    private var player: Player? = null

    /** The paths the list shows, in order, which a file that ends advances through. */
    var queue: List<String> = emptyList()
        private set

    /** The path the player holds, playing, paused or ended, or null when it holds none. */
    var loaded by mutableStateOf<String?>(null)
        private set

    /** The path whose play failed or that the player cannot play, which the controls say with "Can't play". */
    var failed by mutableStateOf<String?>(null)
        private set

    /** The file the controls are about: the one loaded, or the one that could not play. */
    val current get() = loaded ?: failed

    /** Whether the file is playing, or would be once it has buffered. */
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0)
        private set

    /** The length the player reads, 0 until it has. */
    var durationMs by mutableLongStateOf(0)
        private set

    /** One of [AUDIO_SPEEDS]. */
    var speed by mutableFloatStateOf(1f)
        private set

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync()
            // Only a file that played to its end advances: a paused one seeked to its end, or one a pause reached in the same batch, stays.
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_ENDED && player.playWhenReady) ended()
        }

        override fun onPlayerError(error: PlaybackException) {
            val path = loaded
            stop()
            failed = path
        }
    }

    /** Plays [path] from [atMs], or moves to it when the player already holds it. A file the player cannot play becomes [failed]. */
    fun play(path: String, atMs: Long = 0) {
        if (!canPlayAudio(path)) {
            stop()
            failed = path
            return
        }
        failed = null
        val player = player ?: trace("Audio.build") { create() }.also {
            it.addListener(listener)
            it.repeatMode = Player.REPEAT_MODE_OFF
            // The player asks for audio focus when it plays, and pauses when another app takes it.
            it.setAudioAttributes(AUDIO_SOUND, true)
            player = it
        }
        onReset()
        if (loaded == path) {
            player.seekTo(atMs)
        } else {
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))), atMs)
            player.prepare()
            loaded = path
        }
        player.playbackParameters = PlaybackParameters(speed)
        player.playWhenReady = true
        sync()
    }

    /** Pauses [path] when it plays, plays it again when it is paused or ended, and starts it when it is not the file loaded. */
    fun toggle(path: String) {
        val player = player
        if (player == null || loaded != path) return play(path)
        if (playing) {
            player.playWhenReady = false
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                onReset()
                player.seekTo(0)
            }
            player.playWhenReady = true
        }
        sync()
    }

    /** Moves [path] to [ms], and starts it there when it is not the file loaded. */
    fun seekTo(path: String, ms: Long) {
        if (loaded != path) return play(path, ms)
        onReset()
        player?.seekTo(ms)
        sync()
    }

    /** The next of [AUDIO_SPEEDS], back to 1x after the last. */
    fun cycleSpeed() {
        speed = AUDIO_SPEEDS[(AUDIO_SPEEDS.indexOfFirst { it == speed } + 1) % AUDIO_SPEEDS.size]
        player?.playbackParameters = PlaybackParameters(speed)
    }

    /**
     * The paths the list now shows. A page, filter or tab change, or a trash, that takes the file loaded or the one that could
     * not play off the list stops it, so nothing plays that the screen no longer shows.
     */
    fun setQueue(paths: List<String>) {
        queue = paths
        val current = current ?: return
        if (current !in paths) stop()
    }

    /** The file loaded ended: with [advance], the next playable file of the [queue] starts. */
    private fun ended() {
        val at = queue.indexOf(loaded)
        val next = if (advance && at >= 0) queue.drop(at + 1).firstOrNull(::canPlayAudio) else null
        if (next != null) play(next)
    }

    /** Pauses, as headphones coming out and the app leaving the screen do. The file stays loaded where it was. */
    fun pause() {
        player?.playWhenReady = false
        sync()
    }

    /** Lets go of the file, and of a "Can't play", and keeps the player for the next one. */
    fun stop() {
        onReset()
        player?.run {
            trace("Audio.stop") {
                stop()
                clearMediaItems()
            }
        }
        loaded = null
        failed = null
        playing = false
        positionMs = 0
        durationMs = 0
    }

    /** Lets go of the player itself. The next [play] makes another, at normal speed. */
    fun release() {
        player?.run {
            removeListener(listener)
            trace("Audio.release") { release() }
        }
        player = null
        stop()
        speed = 1f
    }

    /** Reads the player's state into what the screen shows. */
    fun sync() {
        val player = player ?: return
        playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE
        positionMs = player.currentPosition.coerceAtLeast(0)
        durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
    }
}

/**
 * The [AudioPlayback] of the screen that calls this: released when the screen leaves, and paused when the app leaves the
 * screen or headphones come out. [advance] is on for a list, whose files play one after the other, and off for AudioFullSize.
 * [sound], AudioFullSize's spectrum, also gets what the player plays, and forgets it on a new file, a seek or a stop.
 */
@OptIn(UnstableApi::class) // the tee's sink, see AudioSpectrum
@Composable
internal fun rememberAudioPlayback(advance: Boolean, sound: AudioSpectrum? = null): AudioPlayback {
    val context = LocalContext.current.applicationContext
    val factory = LocalPlayerFactory.current
    val playback = remember(context, factory, advance, sound) { AudioPlayback(advance, { sound?.clear() }) { factory(context, Looper.getMainLooper(), sound) } }
    DisposableEffect(playback) { onDispose { playback.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.pause() }
    DisposableEffect(playback) {
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = playback.pause()
        }
        // A system broadcast, so the receiver needs no export.
        ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(noisy) }
    }
    return playback
}
