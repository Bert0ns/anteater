// The before and after of the videos' summary (docs/design.md §8): a short clip of the original and its real compressed copy, playing in step under a draggable line.
package io.github.bert0ns.anteater.ui

import android.net.Uri
import android.os.Looper
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.previewWindow
import java.io.File

/** How far a preview zooms, as a multiple of its fitted size. */
internal const val VIDEO_MAX_ZOOM = 8f

/**
 * The still frame of [video] at the preview's start, and over it what [playback] plays: the original under its copy, which
 * shows right of [line], or the copy alone when they cannot be compared. Without a playback, or once it failed, only the
 * frame shows, so nothing decodes next to the encode. A tap pauses and plays. It is as tall as [modifier] says.
 */
@Composable
internal fun VideoCompareSlider(video: CompressibleVideo, playback: PreviewPlayback?, zoom: Zoom, line: MutableFloatState, modifier: Modifier = Modifier) {
    val live = playback?.takeIf { !it.failed }
    val compare = live?.clip?.canCompareSplit == true
    val description = if (live == null) {
        stringResource(R.string.compress_preview_before_description)
    } else {
        stringResource(if (compare) R.string.compress_video_compare else R.string.compress_video_compare_alone) + " " + stringResource(R.string.compress_video_preview_hint)
    }
    val canToggle = live?.ready == true
    val tap = remember(live, canToggle) { if (canToggle) ({ live.toggle() }) else null }
    CompareBox(zoom, line, description, compare, modifier.testTag("videoPreview"), tap) {
        ClipStill(video, zoom)
        live?.players?.forEachIndexed { index, player ->
            // The copy is the second layer of a comparison.
            val side = if (compare && index == 1) Modifier.rightOfLine(line) else Modifier
            key(player) { Box(Modifier.fillMaxSize().then(side)) { PlayerLayer(live, player, video, zoom) } }
        }
    }
}

/** The frame of [video] where the preview starts, under its players. */
@Composable
internal fun ClipStill(video: CompressibleVideo, zoom: Zoom) {
    // Where the compressor starts the clip, but for the keyframe it moves back to.
    val startMs = remember(video) { previewWindow(video.durationMs, video.slowMotion) { it }.first.startMs }
    Box(Modifier.fillMaxSize().zoomed(zoom)) { VideoFrame(File(video.path), "Compress.preview", Modifier.fillMaxSize(), ContentScale.Fit, atMillis = startMs) }
}

/** What [player], one of [playback]'s, draws of [video], zoomed by [zoom]. */
@Composable
internal fun PlayerLayer(playback: PreviewPlayback, player: Player, video: CompressibleVideo, zoom: Zoom) {
    Box(Modifier.fillMaxSize().zoomed(zoom), Alignment.Center) {
        // A TextureView, not a SurfaceView: it scrolls, clips and zooms with the summary like any view.
        AndroidView(
            factory = { TextureView(it).also(player::setVideoTextureView) },
            modifier = Modifier.aspectRatio(video.width.toFloat() / video.height),
            onRelease = { playback.detach(player, it) },
        )
    }
}

/** The [PreviewPlayback] of [clip], started once the grid's [loops] have released their players, paused when the app leaves the screen, and released with its caller. */
@Composable
internal fun rememberPreviewPlayback(original: File, clip: VideoPreview.Ready, loops: LoopPlayers): PreviewPlayback {
    val context = LocalContext.current.applicationContext
    val factory = LocalPlayerFactory.current
    val playback = remember(original, clip, factory) { PreviewPlayback(original, clip) { factory(context, Looper.getMainLooper(), null) } }
    DisposableEffect(playback) {
        loops.afterRelease(playback::start)
        onDispose { playback.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.pause() }
    return playback
}

/**
 * The players of one preview, made by [create] on the main thread: the [original], clipped to the part the clip was made
 * of, and the clip's own file, or the clip alone when they cannot be compared. They are muted, with no audio track, and
 * play only while all of them are ready, so they start together, also each time the first to end sends both back to the
 * start. A player that fails releases them all.
 */
internal class PreviewPlayback(private val original: File, val clip: VideoPreview.Ready, private val create: () -> Player) {
    /** The original first when there is one, empty before [start] and after [release]. */
    var players by mutableStateOf(emptyList<Player>())
        private set

    /** Whether the players have been ready to play. */
    var ready by mutableStateOf(false)
        private set

    /** Whether the user lets it play. */
    var playing by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    private var released = false
    private var changing = false

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) = keepInStep()

        override fun onPlayerError(error: PlaybackException) {
            failed = true
            release()
        }
    }

    fun start() {
        if (released) return
        val copy = MediaItem.fromUri(Uri.fromFile(clip.file))
        val items = if (clip.canCompareSplit) {
            val part = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.startMs).setEndPositionMs(clip.endMs).build()
            listOf(MediaItem.Builder().setUri(Uri.fromFile(original)).setClippingConfiguration(part).build(), copy)
        } else {
            listOf(copy)
        }
        val created = mutableListOf<Player>()
        try {
            items.forEach { item ->
                val player = create()
                created += player
                player.volume = 0f
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                player.addListener(listener)
                player.setMediaItem(item)
                player.prepare()
            }
        } catch (e: Throwable) {
            created.forEach {
                it.removeListener(listener)
                it.release()
            }
            throw e
        }
        players = created
        keepInStep()
    }

    /** Pauses on the same frame of both, or plays on. */
    fun toggle() {
        if (playing) return pause()
        playing = true
        keepInStep()
    }

    fun pause() {
        playing = false
        keepInStep { seekAll(players.minOf { it.currentPosition }) }
    }

    private fun seekAll(ms: Long) {
        players.forEach { it.playWhenReady = false }
        players.forEach { it.seekTo(ms) }
    }

    /** Makes [change], then plays all the players or none. What they report while it is made is read after it. */
    private fun keepInStep(change: () -> Unit = {}) {
        if (changing || players.isEmpty()) return
        changing = true
        try {
            change()
            if (players.any { it.playbackState == Player.STATE_ENDED }) seekAll(0)
            val all = players.all { it.playbackState == Player.STATE_READY }
            if (all) ready = true
            players.forEach { it.playWhenReady = playing && all }
        } finally {
            changing = false
        }
    }

    fun detach(player: Player, view: TextureView) {
        if (player in players) player.clearVideoTextureView(view)
    }

    fun release() {
        released = true
        val old = players
        players = emptyList()
        old.forEach {
            it.removeListener(listener)
            it.release()
        }
    }
}
