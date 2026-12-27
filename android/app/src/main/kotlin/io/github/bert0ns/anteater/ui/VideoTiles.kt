// What a video's tile shows, on the trash screen, on Storage and in the review (docs/design.md §8, §9): a frame, the length and the size, and a clip playing or a slideshow of its frames.
package io.github.bert0ns.anteater.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.LruCache
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.tracing.trace
import androidx.window.core.layout.WindowSizeClass
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.decode.Decoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.size.Scale
import coil3.toBitmap
import coil3.video.VideoFrameDecoder
import coil3.video.videoFrameMillis
import coil3.video.videoFrameOption
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.tracing.OpenSection
import io.github.bert0ns.anteater.tracing.traced
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Decodes a frame of the file whatever its name says, since the screen that draws it knows it holds a video, from the frames'
 * disk cache or under a permit of [frameQueue]: the still frames in its first queue, and [slideFrames] in the slideshows' one.
 */
private val videoFrames = FrameDecoderFactory(frameQueue, slide = false) { result, options -> VideoFrameDecoder(result.source, options) }
private val slideFrames = FrameDecoderFactory(frameQueue, slide = true) { result, options -> VideoFrameDecoder(result.source, options) }

/** A video frame's request, through the frames' disk cache ([TileCache.frames]) and [decoder]. */
private fun ImageRequest.Builder.frame(decoder: Decoder.Factory) = fetcherFactory(TileCache.frameFetcherFactory, coil3.Uri::class).decoderFactory(decoder)

/**
 * A frame of the video, the first one or the one at [atMillis]. A file that is [unreadable] or whose frame does not decode
 * draws [UnreadableVideo] instead of an empty tile (docs/design.md §8, decision 17 of #382), or, for a [small] frame that has no
 * room for its note, a plain block.
 */
@Composable
internal fun VideoFrame(file: File, section: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop, unreadable: Boolean = false, atMillis: Long? = null, small: Boolean = false) {
    val context = LocalContext.current
    var failed by remember(file) { mutableStateOf(false) }
    if (unreadable || failed) {
        if (small) Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) else UnreadableVideo(modifier)
    } else {
        val request = remember(file, section, context, atMillis) { videoFrameRequest(context, file, section, atMillis) }
        AsyncImage(request, null, modifier, contentScale = contentScale, onError = { failed = true })
    }
}

private fun videoFrameRequest(context: Context, file: File, section: String, atMillis: Long?) = ImageRequest.Builder(context).data(file).frame(videoFrames).apply { if (atMillis != null) videoFrameMillis(atMillis) }.traced(section).build()

/**
 * How many tiles of a video review play at once: a decoder each. The phone measured it (#438): at 4, Android already takes
 * decoders back from the app and the scroll stalls for 250 ms, and at 8 the decoders run out of memory.
 */
internal const val LOOPING_CLIPS = 2

/** How much of a video that can be long a tile loops: its first 10 seconds. A short clip or a take loops whole. */
internal const val LONG_LOOP_MS = 10_000L

/** The thread every loop's player lives on (#457): building, starting and releasing one blocks it, and not the main thread. */
internal val clipLoops: Looper by lazy { HandlerThread("ClipLoops").apply { start() }.looper }

/** How long the full size view waits at most for the loops to release their players: two releases of up to 500 ms each, and some room. */
internal const val RELEASE_WAIT_MS = 2_000L

/**
 * The players the loops of a grid hold or have not finished releasing (#482), so its full size view's player starts only once
 * they are gone: started beside them, it made Android reclaim 1 to 3 hardware decoders in every measured run. Everything runs
 * on the main thread, and a release that ends on the loops' thread is posted back to it.
 */
internal class LoopPlayers {
    private val main = Handler(Looper.getMainLooper())
    private var live = 0
    private val waiting = ArrayList<Runnable>()

    /** A loop asked for a player. */
    fun taken() {
        live++
    }

    /** A loop's player is released, from any thread. */
    fun released() {
        main.post {
            live--
            if (live == 0) {
                val ready = waiting.toList()
                waiting.clear()
                ready.forEach(Runnable::run)
            }
        }
    }

    /** Runs [start] once no loop holds a player, at once when none does, and after [RELEASE_WAIT_MS] at most. */
    fun afterRelease(start: Runnable) {
        if (live == 0) return start.run()
        waiting += start
        main.postDelayed({ if (waiting.remove(start)) start.run() }, RELEASE_WAIT_MS)
    }
}

/**
 * A clip playing muted and in a loop in a tile, on a player made by [create] on [clipLoops]. Every call on the player is
 * posted there, and what the tile shows of it comes back to the main thread. The player draws on a [Surface] of the tile's
 * [TextureView], handed over on that thread too: Media3's own TextureView listener would call the player from the main thread,
 * and wait there for the codec to let go of the surface. [positions] holds where each clip was when its player was
 * released, and only that thread touches it: a release and the next play of the same clip are queued there in order, so
 * the play always finds where the release left it. [players] counts the player from a play until its release has ended.
 */
internal class ClipLoop(private val positions: MutableMap<String, Long> = HashMap(), private val players: LoopPlayers = LoopPlayers(), private val create: (Looper) -> Player) : TextureView.SurfaceTextureListener {
    private val loops = Handler(clipLoops)
    private val main = Handler(Looper.getMainLooper())

    /** Whether [players] counts this loop's player. Only touched on the main thread. */
    private var counted = false

    // Only touched on the loops' thread.
    private var player: Player? = null
    private var surface: Surface? = null
    private var path: String? = null

    /** From a play to the loop's first frame (android/README.md). */
    private val starting = OpenSection("Clip.start")

    var videoSize by mutableStateOf<VideoSize?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(size: VideoSize) {
            if (size.width > 0 && size.height > 0) main.post { videoSize = size }
        }

        override fun onRenderedFirstFrame() = starting.end()

        override fun onPlayerError(error: PlaybackException) {
            starting.end()
            main.post { failed = true }
        }
    }

    /**
     * Plays [file] again and again from where it was last released, only its first [endMs] when that is set. Muted from the
     * first frame, with its audio track off, so it takes no audio focus, no audio decoder and no AudioTrack.
     */
    fun play(file: File, endMs: Long?) {
        if (!counted) {
            counted = true
            players.taken()
        }
        loops.post {
            path = file.path
            starting.begin()
            val player = player ?: trace("Clip.build") { create(clipLoops) }.also {
                it.addListener(listener)
                it.volume = 0f
                it.repeatMode = Player.REPEAT_MODE_ONE
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                player = it
            }
            val item = MediaItem.Builder().setUri(Uri.fromFile(file))
            if (endMs != null) item.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(endMs).build())
            player.setMediaItem(item.build(), positions[file.path] ?: 0)
            surface?.let(player::setVideoSurface)
            player.prepare()
            player.playWhenReady = true
        }
    }

    /** Lets go of the player, and keeps where in the clip it was. */
    fun release() {
        val count = counted
        counted = false
        loops.post {
            player?.run {
                path?.let { positions[it] = currentPosition }
                removeListener(listener)
                trace("Clip.release") { release() }
            }
            starting.end()
            player = null
            if (count) players.released()
        }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        val surface = Surface(texture)
        loops.post {
            this.surface = surface
            player?.setVideoSurface(surface)
        }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        loops.post {
            // Waits for the codec to let go of the surface, so only then are the surface and its texture released.
            surface?.let { surface -> player?.let { trace("Clip.detach") { it.clearVideoSurface(surface) } } }
            surface?.release()
            surface = null
            texture.release()
        }
        return false
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}

/**
 * A clip playing muted and in a loop over its tile's frame from where it was in [positions], its first [endMs] only when
 * that is set, cropped to the tile as the frame is once the player knows the video's size. Its view is empty, and so
 * transparent, until the first frame arrives, and goes once the clip fails to play, so the frame under it shows through. A
 * clip that fails releases its player and calls [onFailed], so the grid can give its place to another tile. Its player is
 * released when the tile leaves the composition, and [positions] keeps where the clip was. [players] counts it until then.
 */
@Composable
internal fun LoopingClip(file: File, endMs: Long?, positions: MutableMap<String, Long>, players: LoopPlayers, modifier: Modifier, onFailed: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val factory = LocalPlayerFactory.current
    val loop = remember(file, factory, positions, players) { ClipLoop(positions, players) { factory(context, it, null) } }
    DisposableEffect(loop) {
        loop.play(file, endMs)
        onDispose { loop.release() }
    }
    LaunchedEffect(loop.failed) {
        if (loop.failed) {
            loop.release()
            onFailed()
        }
    }
    if (loop.failed) return
    val size = loop.videoSize
    // A TextureView, not a SurfaceView: it scrolls with the grid and is clipped to the tile like any view. Keyed by the
    // loop, so a loop made again gets a view of its own, whose surface goes to it and not to the one before.
    key(loop) {
        AndroidView(
            factory = { TextureView(it).apply { surfaceTextureListener = loop } },
            modifier = modifier.clipToBounds().testTag("clipLoop").layout { measurable, constraints ->
                val width = size?.let { it.width * it.pixelWidthHeightRatio } ?: constraints.maxWidth.toFloat()
                val height = size?.height?.toFloat() ?: constraints.maxHeight.toFloat()
                val scale = maxOf(constraints.maxWidth / width, constraints.maxHeight / height)
                val placeable = measurable.measure(Constraints.fixed((width * scale).roundToInt(), (height * scale).roundToInt()))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2) }
            },
        )
    }
}

/**
 * The columns of a grid of videos laid out as "Short clips" is (#457): 2 on a compact width and 4 on a medium or expanded
 * one, by the window size class and not by fold detection, so a tablet, landscape and split screen behave the same.
 */
@Composable
internal fun videoColumnCount(): Int = if (currentWindowAdaptiveInfo().windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)) 4 else 2

@Composable
internal fun videoColumns(): GridCells = GridCells.Fixed(videoColumnCount())

/**
 * Which video tiles on screen move (docs/design.md §8, #457, #482), by key: the ones in [loops] play their clip and the ones
 * in [slides] show the slideshow. A tile plays the file in [sources] for it: the video up to 1080p, or the preview [clips]
 * made of a larger one. A tile with no source yet shows the slideshow. It also keeps, for the life of the screen, the clips
 * that failed to play, the previews that could not be made, and where each clip was when its player was released, so it
 * plays on from there. [players] counts the loops' players until their releases end.
 */
@Stable
internal class TileMotion(private val clips: Clips, private val players: LoopPlayers) {
    var loops by mutableStateOf(emptySet<Any>())
        private set
    var slides by mutableStateOf(emptySet<Any>())
        private set
    var failed by mutableStateOf(emptySet<String>())
        private set

    /** The file each moving tile loops, by key, once it has one. */
    var sources by mutableStateOf(emptyMap<Any, File>())
        private set

    /** The tiles whose size did not read or whose preview could not be made: they keep the slideshow. */
    var unmade by mutableStateOf(emptySet<Any>())
        private set

    /** The tiles that move, by key. */
    var movers by mutableStateOf(emptyMap<Any, Mover>())
        private set

    /** Where each clip was when its player was released. Only the loops' thread touches it (see [ClipLoop]). */
    private val positions = HashMap<String, Long>()

    /**
     * Takes the tiles that move: a video up to 1080p loops its file at once, and a larger one the preview the cache holds,
     * once it is found there. The others wait for [make]. A tile whose video and loop did not change keeps what it had, so a
     * trash, a keep or a heart that changes the list restarts no loop and makes nothing again.
     */
    suspend fun find(movers: List<Mover>) {
        val before = this.movers
        val same = movers.filter { new -> before[new.video.path]?.let { it.video == new.video && it.loopEndMs == new.loopEndMs } == true }.mapTo(HashSet()) { it.video.path }
        this.movers = movers.associateBy { it.video.path }
        sources = movers.mapNotNull { mover ->
            val key = mover.video.path
            val source = if (mover.playsFile) File(key) else sources[key]?.takeIf { key in same }
            source?.let { key to it }
        }.toMap()
        unmade = unmade.filterTo(HashSet()) { it in same }
        for (mover in movers) {
            val key = mover.video.path
            if (key in sources || key in unmade) continue
            clips.find(mover)?.let { sources = sources + (key to it) }
        }
    }

    /** The first tile [onScreen], in grid order, that has nothing to loop yet and has not failed to get it. */
    fun next(onScreen: List<Any>): Mover? = onScreen.firstOrNull { it in movers && it !in sources && it !in unmade }?.let(movers::get)

    /** Gets [mover]'s tile something to loop, or leaves it on the slideshow when that fails. */
    suspend fun make(mover: Mover) {
        val key = mover.video.path
        val made = clips.make(mover)
        if (made != null) sources = sources + (key to made) else unmade = unmade + key
    }

    /**
     * Moves the [onScreen] tiles, in grid order. A tile that plays keeps its player for as long as it is on screen, scroll or
     * not, and the places left free go to the first tiles on screen that have something to loop, only once the grid is
     * [settled], so a fling builds no player for the rows it passes. The others on screen show the slideshow.
     */
    fun update(onScreen: List<Any>, settled: Boolean, canPlay: Boolean) {
        val playable = onScreen.filter { it in sources && it !in failed }
        val kept = playable.filter { it in loops }
        loops = when {
            !canPlay -> emptySet()
            !settled -> kept.toSet()
            else -> (kept + playable.filter { it !in kept }).take(LOOPING_CLIPS).toSet()
        }
        slides = onScreen.toSet() - loops
    }

    /** The clip that plays, or the slideshow, over a moving tile's frame of [video], whose length is [durationMs] when known. */
    @Composable
    fun Over(video: MediaRef, durationMs: Long?, modifier: Modifier) {
        val file = File(video.path)
        when (video.path) {
            in loops -> {
                val source = sources[video.path] ?: return
                // A preview holds only what the tile loops, so it plays whole.
                val endMs = if (source == file) movers[video.path]?.endMs else null
                LoopingClip(source, endMs, positions, players, modifier, onFailed = { failed = failed + video.path })
            }
            in slides -> {
                val length = durationMs ?: rememberLengthMillis(file, "${video.path}|${video.size}|${video.mtimeNs}")
                if (length != null && length > 0) Slideshow(file, length, modifier)
            }
        }
    }
}

/** Where the moving tiles' clips come from: the video, or its preview (#482). A test hands in others. */
internal val LocalClips = staticCompositionLocalOf<(Context) -> Clips> { { VideoPreviews.get(it) } }

/** Wait before starting a hardware preview transcode after entering a video grid so quick tab hops do not launch and cancel it. */
internal const val PREVIEW_SETTLE_MS = 350L
internal val LocalPreviewSettleMs = staticCompositionLocalOf { PREVIEW_SETTLE_MS }

/**
 * The [TileMotion] of a grid whose [movers] move, while they may: not while the system removes animations (read when the
 * screen opens), the full size view is [open] or the app is in the background. Unless [canPlay], they all show the
 * slideshow. A tile on screen whose preview the job after a scan has not made gets one here, one at a time and only once
 * the grid has settled, while the tiles may play. [players] counts the loops' players, for the grid's full size view.
 */
@Composable
internal fun rememberTileMotion(grid: LazyGridState, movers: List<Mover>, open: Boolean, canPlay: Boolean, players: LoopPlayers): TileMotion {
    val context = LocalContext.current
    val animations = remember(context) { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
    val started = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val moves = animations && started && !open
    val clips = LocalClips.current
    val previewSettleMs = LocalPreviewSettleMs.current
    val motion = remember(context, clips, players) { TileMotion(clips(context.applicationContext), players) }
    var settled by remember(motion, previewSettleMs) { mutableStateOf(previewSettleMs <= 0L) }
    LaunchedEffect(motion, moves, previewSettleMs) {
        if (!moves) {
            settled = previewSettleMs <= 0L
            return@LaunchedEffect
        }
        if (!settled) {
            delay(previewSettleMs)
            settled = true
        }
    }
    LaunchedEffect(motion, movers) { motion.find(movers) }
    // The tiles' keys are their paths.
    val onScreen = { grid.layoutInfo.visibleItemsInfo.map { it.key }.filter { it in motion.movers } }
    LaunchedEffect(motion, grid, moves, canPlay, settled) {
        // This emits when a tile comes or goes, the grid settles, a clip fails or a tile gets something to loop.
        snapshotFlow { Triple(onScreen(), grid.isScrollInProgress, motion.failed to motion.sources) }
            .collect { (shown, scrolling, _) -> motion.update(if (moves && settled) shown else emptyList(), !scrolling, canPlay) }
    }
    LaunchedEffect(motion, grid, movers, moves && canPlay && settled) {
        if (!moves || !canPlay || !settled) return@LaunchedEffect
        while (true) {
            val next = snapshotFlow { if (grid.isScrollInProgress) null else motion.next(onScreen()) }.filterNotNull().first()
            motion.make(next)
        }
    }
    return motion
}

/** How many frames a slideshow steps through, and how long it shows each: a cycle of 4 seconds. */
internal const val SLIDE_FRAMES = 8
internal const val SLIDE_MS = 500L

/**
 * The short side a slideshow's frames decode at: below the tile, about 440 px in 4 columns on an unfolded Fold and 540 px
 * in 2 folded, and still sharp there once the frame moves every half second.
 */
internal const val SLIDE_FRAME_PX = 320

/**
 * A tile that would move but has no player (#457): [SLIDE_FRAMES] frames from across the video, the middle of each eighth
 * of its length, one every [SLIDE_MS], over the tile's still frame, which shows until the first is decoded. Each frame is
 * decoded once, at the closest sync frame and [SLIDE_FRAME_PX] in RGB_565, and kept by the tile while it is on screen,
 * out of Coil's memory cache, so the slideshows never push the grid's still frames out of it: about 2.9 MB a tile for a
 * 16:9 video (8 × 569 × 320 × 2 bytes). A frame stays until the next one is decoded, so nothing flashes, and one that does
 * not decode is skipped. The first waits [SLIDE_MS] too, so a tile a fling only passes through decodes nothing, and a tile
 * that leaves cancels the decode it waits for.
 */
@Composable
internal fun Slideshow(file: File, durationMs: Long, modifier: Modifier) {
    val context = LocalContext.current
    val times = remember(durationMs) { stripTimes(durationMs, SLIDE_FRAMES) }
    var shown by remember(file, times) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file, times) {
        val loader = SingletonImageLoader.get(context)
        // Null for a frame that did not decode, so it is not tried again.
        val frames = HashMap<Int, ImageBitmap?>()
        var step = 0
        while (true) {
            delay(SLIDE_MS)
            val frame = step++ % times.size
            if (frame !in frames) frames[frame] = (loader.execute(slideFrameRequest(context, file, times[frame])) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
            frames[frame]?.let { shown = it }
        }
    }
    Box(modifier.testTag("slideshow")) { shown?.let { Image(it, null, Modifier.fillMaxSize().testTag("slide"), contentScale = ContentScale.Crop) } }
}

private fun slideFrameRequest(context: Context, file: File, atMillis: Long) = ImageRequest.Builder(context).data(file).frame(slideFrames)
    .videoFrameMillis(atMillis).videoFrameOption(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    .size(SLIDE_FRAME_PX).scale(Scale.FILL).bitmapConfig(Bitmap.Config.RGB_565).allowHardware(false)
    .memoryCachePolicy(CachePolicy.DISABLED).traced("Review.slideshow").build()

/** The tile of a video that cannot be read: a warning and a note, in place of a frame. */
@Composable
internal fun UnreadableVideo(modifier: Modifier = Modifier) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Filled.Warning, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.video_unreadable), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}

/**
 * Video lengths in ms by key, [NO_LENGTH] for one that cannot be read, so a tile that scrolls back in opens no new
 * retriever. The key says which file it was: a file in the trash never changes, and a library video's key holds its size and mtime.
 */
private val lengths = LruCache<String, Long>(500)

internal const val NO_LENGTH = -1L

/** The video's length as a player shows it ("01:42"), or null until it is read or when it cannot be. */
@Composable
internal fun rememberDuration(file: File, key: String = file.path): String? = rememberLengthMillis(file, key)?.let(::formatLength)

/** The video's length in ms, or null until it is read or when it cannot be. */
@Composable
internal fun rememberLengthMillis(file: File, key: String = file.path): Long? = rememberLengthRead(file, key)?.takeIf { it != NO_LENGTH }

/** What reading the video's length gave: null until it is read, [NO_LENGTH] when it cannot be, else the length in ms. */
@Composable
internal fun rememberLengthRead(file: File, key: String = file.path): Long? {
    // Keyed on the video, so a caller that stays in place while the video changes, such as the full size view's bar, never
    // shows the last video's length, not even for a frame.
    val read = remember(file, key) { mutableStateOf(lengths[key]) }
    LaunchedEffect(file, key) {
        if (read.value != null) return@LaunchedEffect
        val millis = withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use {
                    it.setDataSource(file.path)
                    it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                }
            }.getOrNull()
        } ?: NO_LENGTH
        lengths.put(key, millis)
        read.value = millis
    }
    return read.value
}

/** A length in ms as a player shows it ("01:42"). */
internal fun formatLength(millis: Long): String = DateUtils.formatElapsedTime(millis / 1000)

/** What a screen reader says of a video: "Video, 01:42, 412 MB", with no length when it is not known. */
@Composable
internal fun videoDetails(size: Long, duration: String?): String = stringResource(R.string.video_details, lengthAndSize(size, duration))

/** A video's length and size, "01:42, 412 MB", with no length when it is not known. */
@Composable
internal fun lengthAndSize(size: Long, duration: String?): String = listOfNotNull(duration, Formatter.formatShortFileSize(LocalContext.current, size)).joinToString(", ")
