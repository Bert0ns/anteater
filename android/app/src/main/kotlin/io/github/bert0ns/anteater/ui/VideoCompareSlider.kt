// The before and after of the videos' summary (docs/design.md §8): a short clip of the original and its real compressed copy, playing in step under a draggable line.
package io.github.bert0ns.anteater.ui

import android.net.Uri
import android.os.Looper
import android.view.TextureView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
import kotlin.math.roundToInt

/** How far a preview zooms, as a multiple of its fitted size. */
internal const val VIDEO_MAX_ZOOM = 8f

/**
 * The preview of each video the summary compares, one tab each: what it is and what it would become, then a few seconds of
 * it before and after. The line keeps its place across the tabs, and each tab its zoom. The preview plays once the grid's
 * [loops] have released their players.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoBeforeAfter(state: CompressState, loops: LoopPlayers, onTab: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val previews = state.videoPreviews
    val current = state.activeVideoPreviewTab.coerceIn(0, previews.lastIndex)
    val item = previews[current]
    val video = item.video
    val line = remember { mutableFloatStateOf(0.5f) }
    // By video, not by tab: a change of the caps can change which videos are compared.
    val zooms = remember { HashMap<String, Zoom>() }
    val zoom = zooms.getOrPut(video.path) { Zoom(IntSize(video.width, video.height), VIDEO_MAX_ZOOM) }
    val clip = (item.state as? VideoPreviewState.Ready)?.clip
    val playback = clip?.let { rememberPreviewPlayback(File(video.path), it, loops) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (previews.size > 1) {
            PrimaryTabRow(current) {
                previews.forEachIndexed { index, other ->
                    val description = stringResource(R.string.compress_video_compare_tab_description, index + 1, previews.size, fileSize(other.video.size), fileSize(other.video.estimatedBytes(state.resolution, state.frameRate)))
                    Tab(
                        index == current,
                        {
                            if (index != current) {
                                haptics.performHapticFeedback(Haptic.TICK.type)
                                onTab(index)
                            }
                        },
                        Modifier.semantics { contentDescription = description },
                        text = { Text(stringResource(R.string.compress_video_compare_tab, index + 1), Modifier.clearAndSetSemantics {}) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val shortSide = minOf(video.width, video.height)
                val fps = video.frameRate.roundToInt()
                val plan = video.plan(state.resolution, state.frameRate)
                Text(stringResource(R.string.compress_video_preview_before, fileSize(video.size), shortSide, fps), style = MaterialTheme.typography.labelMedium)
                Text(stringResource(R.string.compress_video_preview_after, fileSize(video.estimatedBytes(state.resolution, state.frameRate)), plan.shortSide ?: shortSide, plan.fps ?: fps), style = MaterialTheme.typography.labelMedium)
            }
            if (playback != null && playback.ready && !playback.failed) {
                IconButton(playback::toggle) {
                    Icon(if (playback.playing) Pause else Icons.Filled.PlayArrow, stringResource(if (playback.playing) R.string.video_pause else R.string.video_play))
                }
            }
        }
        when (val preview = item.state) {
            VideoPreviewState.Idle, VideoPreviewState.Loading -> {
                Text(stringResource(R.string.compress_video_preview_loading), style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is VideoPreviewState.Refused -> Text(stringResource(R.string.compress_video_preview_refused, pluralStringResource(preview.reason.plural(), 1, 1)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            is VideoPreviewState.Ready -> if (playback?.failed == true) {
                Text(stringResource(R.string.compress_video_preview_play_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            } else if (!preview.clip.canCompareSplit) {
                Text(stringResource(R.string.compress_video_preview_alone), style = MaterialTheme.typography.bodyMedium)
            }
        }
        // A node of its own for each video, so its zoom learns the size of the box.
        key(video.path) { VideoCompareSlider(video, playback, zoom, line) }
    }
}

/**
 * The still frame of [video] at the preview's start, and over it what [playback] plays: the original under its copy, which
 * shows right of [line], or the copy alone when they cannot be compared. Without a playback, or once it failed, only the
 * frame shows, so nothing decodes next to the encode. A tap pauses and plays. It takes the video's shape, or the size
 * [modifier] gives it when not [shaped].
 */
@Composable
internal fun VideoCompareSlider(video: CompressibleVideo, playback: PreviewPlayback?, zoom: Zoom, line: MutableFloatState, modifier: Modifier = Modifier, shaped: Boolean = true) {
    val live = playback?.takeIf { !it.failed }
    val compare = live?.clip?.canCompareSplit == true
    val description = if (live == null) {
        stringResource(R.string.compress_preview_before_description)
    } else {
        stringResource(if (compare) R.string.compress_video_compare else R.string.compress_video_compare_alone) + " " + stringResource(R.string.compress_video_preview_hint)
    }
    val canToggle = live?.ready == true
    val tap = remember(live, canToggle) { if (canToggle) ({ live.toggle() }) else null }
    val shape = video.width.toFloat() / video.height
    CompareBox(zoom, line, shape.coerceIn(0.5f, 2f).takeIf { shaped }, description, compare, modifier.testTag("videoPreview"), tap) {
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
